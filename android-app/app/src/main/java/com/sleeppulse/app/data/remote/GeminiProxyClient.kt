package com.sleeppulse.app.data.remote

import android.util.Base64
import com.sleeppulse.app.data.prefs.SecurePreferencesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class GeminiInlineMedia(val mimeType: String, val bytes: ByteArray)

data class GeminiTurn(
    val role: String, // "user" or "model"
    val text: String,
    val media: List<GeminiInlineMedia> = emptyList()
)

data class GeminiProxyConfig(
    val baseUrl: String,
    val authToken: String,
    val provider: AiProvider = AiProvider.GEMINI_WORKER
)

data class AiProviderRoute(
    val provider: AiProvider,
    val baseUrl: String,
    val authToken: String,
    val preferredModel: String
)

class GeminiProxyException(message: String, val httpStatus: Int = 0) : IOException(message)

/**
 * Unified, resilient HTTP/SSE AI client with FULL multi-model + cross-provider seamless failover:
 * 1. Gemini via Cloudflare Worker Proxy (`X-App-Auth-Token`, China direct, hides `GEMINI_API_KEY`).
 * 2. Google Gemini Direct (`x-goog-api-key`, native multimodal audio + Gemini 3.x thinkingConfig).
 * 3. OpenAI-Compatible APIs: DeepSeek, Qwen (DashScope), MiniMax, OpenAI, Custom OpenAI
 *    (`Authorization: Bearer`, JSON mode with graceful fallback, SSE streaming, real-time `<think>` filter).
 *
 * Resilience guarantees:
 * - On HTTP 503/429/502/504/404/403 or transient IOException, automatically cascades across ALL
 *   available models within the active provider (12 Gemini models across 2.5/3.x/2.0, or all OpenAI presets).
 * - If every model on the active provider is busy or unavailable, seamlessly fails over across ALL
 *   other configured providers in `SecurePreferencesStore` (for both JSON reports AND SSE chat!).
 * - Maintains a 3-minute per-model cooldown cache so consecutive requests immediately pick a healthy model.
 */
class GeminiProxyClient(
    private val configProvider: () -> GeminiProxyConfig,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS,
    private val fallbackRoutesProvider: () -> List<AiProviderRoute> = { emptyList() }
) {
    constructor(prefs: SecurePreferencesStore, sharedHttpClient: OkHttpClient = defaultHttpClient()) : this(
        configProvider = {
            val provider = prefs.getAiProvider()
            GeminiProxyConfig(
                baseUrl = prefs.getProviderBaseUrl(provider),
                authToken = prefs.getProviderApiKey(provider),
                provider = provider
            )
        },
        httpClient = sharedHttpClient,
        fallbackRoutesProvider = {
            val active = prefs.getAiProvider()
            prefs.getConfiguredBackupProviders(exclude = active).map { p ->
                AiProviderRoute(
                    provider = p,
                    baseUrl = prefs.getProviderBaseUrl(p),
                    authToken = prefs.getProviderApiKey(p),
                    preferredModel = prefs.getProviderModel(p)
                )
            }
        }
    )

    private data class AttemptTarget(
        val cfg: GeminiProxyConfig,
        val model: String,
        val isPrimaryProvider: Boolean,
        val isPrimaryModel: Boolean
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()
    private val modelCooldownUntilMs = ConcurrentHashMap<String, Long>()

    /** Human-readable label of the exact model/provider that served the most recent successful call. */
    @Volatile
    var lastResolvedModelLabel: String? = null
        private set

    fun activeProvider(): AiProvider = configProvider().provider
    fun supportsMultimodalAudio(): Boolean =
        activeProvider().supportsMultimodalAudio || fallbackRoutesProvider().any { it.provider.supportsMultimodalAudio }

    suspend fun checkHealth(modelForPing: String? = null): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = requireValidConfig()
            when (cfg.provider) {
                AiProvider.GEMINI_WORKER -> {
                    val req = Request.Builder()
                        .url("${cfg.baseUrl}/health")
                        .get()
                        .header("X-App-Auth-Token", cfg.authToken)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, body), resp.code)
                        "Cloudflare Worker 连接正常（HTTP 200 · 支持全模型热备切换）"
                    }
                }
                AiProvider.GEMINI_DIRECT -> {
                    val req = Request.Builder()
                        .url("${cfg.baseUrl}/v1beta/models?pageSize=1")
                        .get()
                        .header("x-goog-api-key", cfg.authToken)
                        .build()
                    httpClient.newCall(req).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, body), resp.code)
                        "Google Gemini 直连鉴权成功（HTTP 200）"
                    }
                }
                else -> {
                    val endpointBase = normalizeOpenAiBaseUrl(cfg.baseUrl)
                    val modelsReq = Request.Builder()
                        .url("$endpointBase/models")
                        .get()
                        .header("Authorization", "Bearer ${cfg.authToken}")
                        .build()
                    httpClient.newCall(modelsReq).execute().use { resp ->
                        if (resp.isSuccessful) {
                            return@runCatching "${cfg.provider.shortZh} 接口连通且 Key 有效（HTTP 200）"
                        }
                        if (resp.code == 401 || resp.code == 403) {
                            throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, resp.body?.string().orEmpty()), resp.code)
                        }
                    }
                    val pingModel = (modelForPing?.takeIf { it.isNotBlank() } ?: cfg.provider.defaultModel)
                        .ifBlank { throw GeminiProxyException("请先填写模型名称后再测试连接。") }
                    val pingPayload = buildOpenAiPayload(
                        model = pingModel,
                        systemPrompt = "",
                        turns = listOf(GeminiTurn("user", "ping")),
                        jsonMode = false,
                        stream = false,
                        maxTokens = 8
                    )
                    val pingReq = Request.Builder()
                        .url("$endpointBase/chat/completions")
                        .post(pingPayload.toString().toRequestBody(mediaTypeJson))
                        .header("Content-Type", "application/json")
                        .header("Authorization", "Bearer ${cfg.authToken}")
                        .build()
                    httpClient.newCall(pingReq).execute().use { resp ->
                        val body = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, body), resp.code)
                        "${cfg.provider.shortZh}（$pingModel）对话测试通过（HTTP 200）"
                    }
                }
            }
        }
    }

    suspend fun generateContent(
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        responseMimeType: String? = null,
        responseSchema: JsonObject? = null,
        thinkingLevel: String? = null
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val primaryCfg = requireValidConfig()
            val cleanPrimaryModel = requireValidModel(model, primaryCfg.provider)
            val requiresAudio = turns.any { it.media.isNotEmpty() }
            val targets = buildFailoverPlan(primaryCfg, cleanPrimaryModel, requiresAudio)

            var lastCode = 0
            var lastBody = ""
            var lastProvider = primaryCfg.provider
            var lastNetworkMsg: String? = null
            var triedCount = 0
            val deadProviders = HashSet<AiProvider>()

            for ((idx, target) in targets.withIndex()) {
                if (target.cfg.provider in deadProviders) continue
                triedCount++
                val outcome = try {
                    if (target.cfg.provider.usesOpenAiProtocol) {
                        executeSingleOpenAiCall(
                            cfg = target.cfg,
                            model = target.model,
                            systemPrompt = systemPrompt,
                            turns = turns,
                            jsonMode = responseMimeType == "application/json"
                        )
                    } else {
                        executeSingleGeminiCall(
                            cfg = target.cfg,
                            model = target.model,
                            systemPrompt = systemPrompt,
                            turns = turns,
                            responseMimeType = responseMimeType,
                            responseSchema = responseSchema,
                            thinkingLevel = thinkingLevel
                        )
                    }
                } catch (io: IOException) {
                    lastNetworkMsg = io.message ?: io.javaClass.simpleName
                    CallOutcome.Fail(502, io.message.orEmpty())
                }

                when (outcome) {
                    is CallOutcome.Success -> {
                        clearCooldown(target.cfg.provider, target.model)
                        lastResolvedModelLabel = formatResolvedLabel(target)
                        return@runCatching outcome.text
                    }
                    is CallOutcome.Fail -> {
                        lastCode = outcome.code
                        lastBody = outcome.body
                        lastProvider = target.cfg.provider

                        val hasBackupProvider = targets.drop(idx + 1).any {
                            it.cfg.provider != target.cfg.provider && it.cfg.provider !in deadProviders
                        }

                        if (outcome.code == 413) {
                            throw GeminiProxyException(mapHttpError(target.cfg.provider, 413, outcome.body), 413)
                        }
                        if (outcome.code == 401 || outcome.code == 402) {
                            deadProviders.add(target.cfg.provider)
                            if (!hasBackupProvider) {
                                throw GeminiProxyException(mapHttpError(target.cfg.provider, outcome.code, outcome.body), outcome.code)
                            }
                            continue
                        }
                        if (shouldCooldown(outcome.code)) {
                            markCooldown(target.cfg.provider, target.model)
                        }
                        val hasNext = targets.drop(idx + 1).any { it.cfg.provider !in deadProviders }
                        if (hasNext && shouldDelayBeforeNext(outcome.code) && retryDelayMs > 0L) {
                            delay(retryDelayMs)
                        }
                    }
                }
            }

            if (lastCode > 0) {
                throw GeminiProxyException(
                    mapHttpError(lastProvider, lastCode, lastBody, triedCount > 1, triedCount),
                    lastCode
                )
            }
            throw GeminiProxyException("已尝试 $triedCount 个模型均网络异常：${lastNetworkMsg ?: "请检查网络后重试"}")
        }
    }

    /**
     * Real-time SSE token streaming with FULL multi-model + cross-provider failover across
     * Gemini (`:streamGenerateContent?alt=sse`) and OpenAI-compatible (`/chat/completions` `stream: true`) backends.
     */
    fun streamGenerateContent(
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        thinkingLevel: String? = null
    ): Flow<String> = flow {
        val primaryCfg = requireValidConfig()
        val cleanPrimaryModel = requireValidModel(model, primaryCfg.provider)
        val requiresAudio = turns.any { it.media.isNotEmpty() }
        val targets = buildFailoverPlan(primaryCfg, cleanPrimaryModel, requiresAudio)

        var lastCode = 0
        var lastBody = ""
        var lastProvider = primaryCfg.provider
        var triedCount = 0

        for ((idx, target) in targets.withIndex()) {
            triedCount++
            var emittedAny = false
            var failedCode = 0
            var failedBody = ""

            try {
                if (target.cfg.provider.usesOpenAiProtocol) {
                    val endpointBase = normalizeOpenAiBaseUrl(target.cfg.baseUrl)
                    val payload = buildOpenAiPayload(target.model, systemPrompt, turns, jsonMode = false, stream = true)
                    val req = Request.Builder()
                        .url("$endpointBase/chat/completions")
                        .post(payload.toString().toRequestBody(mediaTypeJson))
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream")
                        .header("Authorization", "Bearer ${target.cfg.authToken}")
                        .build()

                    val thinkFilter = StreamingThinkFilter()
                    httpClient.newCall(req).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            failedCode = resp.code
                            failedBody = resp.body?.string().orEmpty()
                        } else {
                            val reader = resp.body?.charStream()?.buffered()
                            if (reader != null) {
                                var line: String?
                                while (reader.readLine().also { line = it } != null) {
                                    val trimmed = line!!.trim()
                                    if (!trimmed.startsWith("data:")) continue
                                    val dataJson = trimmed.removePrefix("data:").trim()
                                    if (dataJson.isEmpty() || dataJson == "[DONE]") continue
                                    val rawChunk = extractOpenAiDeltaOrNull(dataJson) ?: continue
                                    val visible = thinkFilter.push(rawChunk)
                                    if (visible.isNotEmpty()) {
                                        emittedAny = true
                                        emit(visible)
                                    }
                                }
                                val tail = thinkFilter.flush()
                                if (tail.isNotEmpty()) {
                                    emittedAny = true
                                    emit(tail)
                                }
                            }
                        }
                    }
                } else {
                    val payload = buildGeminiPayload(systemPrompt, turns, null, null, thinkingLevel, target.model)
                    val reqBuilder = Request.Builder()
                        .url("${target.cfg.baseUrl}/v1beta/models/${target.model}:streamGenerateContent?alt=sse")
                        .post(payload.toString().toRequestBody(mediaTypeJson))
                        .header("Content-Type", "application/json")
                        .header("Accept", "text/event-stream")
                    applyGeminiAuthHeader(reqBuilder, target.cfg)

                    httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) {
                            failedCode = resp.code
                            failedBody = resp.body?.string().orEmpty()
                            // Backward compatibility for older Workers that only expose :generateContent
                            if (target.cfg.provider == AiProvider.GEMINI_WORKER && target.isPrimaryModel && (resp.code == 403 || resp.code == 404)) {
                                val fallbackCall = executeSingleGeminiCall(target.cfg, target.model, systemPrompt, turns, null, null, thinkingLevel)
                                if (fallbackCall is CallOutcome.Success) {
                                    clearCooldown(target.cfg.provider, target.model)
                                    lastResolvedModelLabel = formatResolvedLabel(target)
                                    emit(fallbackCall.text)
                                    return@flow
                                } else if (fallbackCall is CallOutcome.Fail) {
                                    failedCode = fallbackCall.code
                                    failedBody = fallbackCall.body
                                }
                            }
                        } else {
                            val reader = resp.body?.charStream()?.buffered()
                            if (reader != null) {
                                var line: String?
                                while (reader.readLine().also { line = it } != null) {
                                    val trimmed = line!!.trim()
                                    if (!trimmed.startsWith("data:")) continue
                                    val dataJson = trimmed.removePrefix("data:").trim()
                                    if (dataJson.isEmpty() || dataJson == "[DONE]") continue
                                    val chunk = extractGeminiChunkTextOrNull(dataJson)
                                    if (!chunk.isNullOrEmpty()) {
                                        emittedAny = true
                                        emit(chunk)
                                    }
                                }
                            }
                        }
                    }
                }
            } catch (io: IOException) {
                if (emittedAny) throw io
                failedCode = 502
                failedBody = io.message.orEmpty()
            }

            if (emittedAny) {
                clearCooldown(target.cfg.provider, target.model)
                lastResolvedModelLabel = formatResolvedLabel(target)
                return@flow
            }

            lastCode = if (failedCode > 0) failedCode else 503
            lastBody = failedBody
            lastProvider = target.cfg.provider

            val hasBackupProvider = targets.drop(idx + 1).any { it.cfg.provider != target.cfg.provider }
            if (lastCode == 401 && !hasBackupProvider) {
                throw GeminiProxyException(mapHttpError(target.cfg.provider, 401, lastBody), 401)
            }
            if (shouldCooldown(lastCode)) markCooldown(target.cfg.provider, target.model)
            if (idx < targets.lastIndex && shouldDelayBeforeNext(lastCode)) {
                if (retryDelayMs > 0L) delay(retryDelayMs)
            }
        }

        throw GeminiProxyException(
            mapHttpError(lastProvider, if (lastCode > 0) lastCode else 503, lastBody, triedCount > 1, triedCount),
            lastCode
        )
    }.flowOn(Dispatchers.IO)

    // ==================== Failover Planning & Cooldown Cache ====================

    private fun buildFailoverPlan(
        primaryCfg: GeminiProxyConfig,
        primaryModel: String,
        requiresAudio: Boolean
    ): List<AttemptTarget> {
        val nowMs = System.currentTimeMillis()
        val plan = ArrayList<AttemptTarget>()

        // 1. Active provider: chosen model + full model pool for that provider (cooling-down models moved to tail)
        val primaryModels = orderedModelsForProvider(primaryCfg.provider, primaryModel, nowMs)
        primaryModels.forEach { m ->
            plan.add(
                AttemptTarget(
                    cfg = primaryCfg,
                    model = m,
                    isPrimaryProvider = true,
                    isPrimaryModel = (m == primaryModel)
                )
            )
        }

        // 2. All other configured backup providers (cross-provider hot standby!)
        val backupRoutes = runCatching { fallbackRoutesProvider() }.getOrDefault(emptyList())
        for (route in backupRoutes) {
            if (route.provider == primaryCfg.provider) continue
            if (requiresAudio && !route.provider.supportsMultimodalAudio) continue
            val validatedCfg = validateRouteOrNull(route) ?: continue
            val baseModel = route.preferredModel.trim().ifBlank { route.provider.defaultModel }
            if (baseModel.isBlank()) continue
            val cleanModel = runCatching { requireValidModel(baseModel, route.provider) }.getOrNull() ?: continue
            val backupModels = orderedModelsForProvider(route.provider, cleanModel, nowMs)
            backupModels.forEach { m ->
                plan.add(
                    AttemptTarget(
                        cfg = validatedCfg,
                        model = m,
                        isPrimaryProvider = false,
                        isPrimaryModel = false
                    )
                )
            }
        }
        return plan
    }

    private fun orderedModelsForProvider(provider: AiProvider, preferredModel: String, nowMs: Long): List<String> {
        val rawPool = if (!provider.usesOpenAiProtocol) {
            listOf(preferredModel) + GEMINI_FAILOVER_POOL.filter { it != preferredModel }
        } else {
            listOf(preferredModel) + provider.presetModels.filter { it != preferredModel }
        }.distinct()

        // Keep healthy models first (preserving user's preferred model at #1 if healthy), push recently failed models to tail
        val healthy = ArrayList<String>(rawPool.size)
        val cooled = ArrayList<String>()
        for (m in rawPool) {
            val until = modelCooldownUntilMs[cooldownKey(provider, m)] ?: 0L
            if (until > nowMs) cooled.add(m) else healthy.add(m)
        }
        return healthy + cooled
    }

    private fun cooldownKey(provider: AiProvider, model: String): String = "${provider.name}:$model"
    private fun markCooldown(provider: AiProvider, model: String) {
        modelCooldownUntilMs[cooldownKey(provider, model)] = System.currentTimeMillis() + MODEL_COOLDOWN_MS
    }
    private fun clearCooldown(provider: AiProvider, model: String) {
        modelCooldownUntilMs.remove(cooldownKey(provider, model))
    }

    private fun shouldCooldown(code: Int): Boolean =
        code == 503 || code == 429 || code == 502 || code == 504 || code == 404 || code == 403 || code == 402

    private fun shouldDelayBeforeNext(code: Int): Boolean =
        code == 503 || code == 429 || code == 502 || code == 504

    private fun formatResolvedLabel(target: AttemptTarget): String = when {
        target.isPrimaryProvider && target.isPrimaryModel -> target.model
        target.isPrimaryProvider -> "${target.model} · 自动热备"
        else -> "${target.cfg.provider.shortZh} · ${target.model} · 跨渠道热备"
    }

    private sealed class CallOutcome {
        data class Success(val text: String) : CallOutcome()
        data class Fail(val code: Int, val body: String) : CallOutcome()
    }

    // ==================== Gemini Protocol Implementation ====================

    private fun executeSingleGeminiCall(
        cfg: GeminiProxyConfig,
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        responseMimeType: String?,
        responseSchema: JsonObject?,
        thinkingLevel: String?
    ): CallOutcome {
        val payload = buildGeminiPayload(systemPrompt, turns, responseMimeType, responseSchema, thinkingLevel, model)
        val reqBuilder = Request.Builder()
            .url("${cfg.baseUrl}/v1beta/models/$model:generateContent")
            .post(payload.toString().toRequestBody(mediaTypeJson))
            .header("Content-Type", "application/json")
        applyGeminiAuthHeader(reqBuilder, cfg)

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val rawBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) return CallOutcome.Fail(resp.code, rawBody)
            return CallOutcome.Success(extractGeminiCandidateText(rawBody))
        }
    }

    private fun applyGeminiAuthHeader(builder: Request.Builder, cfg: GeminiProxyConfig) {
        if (cfg.provider == AiProvider.GEMINI_DIRECT) {
            builder.header("x-goog-api-key", cfg.authToken)
        } else {
            builder.header("X-App-Auth-Token", cfg.authToken)
        }
    }

    private fun buildGeminiPayload(
        systemPrompt: String,
        turns: List<GeminiTurn>,
        responseMimeType: String?,
        responseSchema: JsonObject?,
        thinkingLevel: String?,
        modelName: String
    ): JsonObject = buildJsonObject {
        if (systemPrompt.isNotBlank()) {
            put("system_instruction", buildJsonObject {
                put("parts", buildJsonArray { add(buildJsonObject { put("text", systemPrompt) }) })
            })
        }
        put("contents", buildJsonArray {
            for (turn in turns) {
                add(buildJsonObject {
                    put("role", turn.role)
                    put("parts", buildJsonArray {
                        if (turn.text.isNotBlank()) add(buildJsonObject { put("text", turn.text) })
                        for (item in turn.media) {
                            add(buildJsonObject {
                                put("inline_data", buildJsonObject {
                                    put("mime_type", item.mimeType)
                                    put("data", encodeBase64(item.bytes))
                                })
                            })
                        }
                    })
                })
            }
        })
        val hasGenConfig = !responseMimeType.isNullOrBlank() || responseSchema != null ||
            (!thinkingLevel.isNullOrBlank() && modelName.startsWith("gemini-3"))
        if (hasGenConfig) {
            put("generationConfig", buildJsonObject {
                if (!responseMimeType.isNullOrBlank()) put("responseMimeType", responseMimeType)
                if (responseSchema != null) put("responseSchema", responseSchema)
                if (!thinkingLevel.isNullOrBlank() && modelName.startsWith("gemini-3")) {
                    put("thinkingConfig", buildJsonObject { put("thinkingLevel", thinkingLevel) })
                }
            })
        }
    }

    private fun extractGeminiCandidateText(rawBody: String): String {
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
            ?: throw GeminiProxyException("Gemini 响应不是合法 JSON")
        val candidates = root["candidates"]?.jsonArray
        if (candidates.isNullOrEmpty()) {
            val block = root["promptFeedback"]?.jsonObject?.get("blockReason")?.jsonPrimitive?.contentOrNull
            throw GeminiProxyException("Gemini 未返回有效内容${block?.let { "（原因：$it）" }.orEmpty()}")
        }
        val parts = candidates[0].jsonObject["content"]?.jsonObject?.get("parts")?.jsonArray
            ?: throw GeminiProxyException("Gemini 响应缺少 content.parts")
        val text = parts
            .filter { it.jsonObject["thought"]?.jsonPrimitive?.contentOrNull != "true" }
            .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .normalizeLineBreaks()
        if (text.isBlank()) throw GeminiProxyException("Gemini 返回文本为空")
        return text
    }

    private fun extractGeminiChunkTextOrNull(chunkJson: String): String? {
        val root = runCatching { json.parseToJsonElement(chunkJson).jsonObject }.getOrNull() ?: return null
        val parts = root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray ?: return null
        return parts
            .filter { it.jsonObject["thought"]?.jsonPrimitive?.contentOrNull != "true" }
            .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            .joinToString("")
            .takeIf { it.isNotEmpty() }
    }

    // ==================== OpenAI-Compatible Protocol ====================

    private fun executeSingleOpenAiCall(
        cfg: GeminiProxyConfig,
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        jsonMode: Boolean
    ): CallOutcome {
        val endpointUrl = "${normalizeOpenAiBaseUrl(cfg.baseUrl)}/chat/completions"

        fun send(withJsonFormat: Boolean): Pair<Int, String> {
            val payload = buildOpenAiPayload(model, systemPrompt, turns, jsonMode = withJsonFormat, stream = false)
            val req = Request.Builder()
                .url(endpointUrl)
                .post(payload.toString().toRequestBody(mediaTypeJson))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer ${cfg.authToken}")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                return resp.code to resp.body?.string().orEmpty()
            }
        }

        var (code, body) = send(withJsonFormat = jsonMode)
        if (jsonMode && code == 400) {
            val retry = send(withJsonFormat = false)
            code = retry.first
            body = retry.second
        }
        if (code !in 200..299) return CallOutcome.Fail(code, body)
        return CallOutcome.Success(extractOpenAiMessageText(body, cfg.provider))
    }

    private fun buildOpenAiPayload(
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        jsonMode: Boolean,
        stream: Boolean,
        maxTokens: Int? = null
    ): JsonObject = buildJsonObject {
        put("model", model)
        put("messages", buildJsonArray {
            if (systemPrompt.isNotBlank()) {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
            }
            for (turn in turns) {
                val role = if (turn.role == "model") "assistant" else "user"
                add(buildJsonObject {
                    put("role", role)
                    put("content", turn.text)
                })
            }
        })
        if (jsonMode) {
            put("response_format", buildJsonObject { put("type", "json_object") })
        }
        if (stream) put("stream", true)
        if (maxTokens != null) put("max_tokens", maxTokens)
    }

    private fun extractOpenAiMessageText(rawBody: String, provider: AiProvider): String {
        val root = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
            ?: throw GeminiProxyException("${provider.shortZh} 响应不是合法 JSON")
        val content = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
            ?: throw GeminiProxyException("${provider.shortZh} 响应缺少 choices[0].message.content")
        val cleaned = stripThinkBlocks(content).normalizeLineBreaks()
        if (cleaned.isBlank()) throw GeminiProxyException("${provider.shortZh} 返回文本为空")
        return cleaned
    }

    private fun extractOpenAiDeltaOrNull(chunkJson: String): String? {
        val root = runCatching { json.parseToJsonElement(chunkJson).jsonObject }.getOrNull() ?: return null
        val delta = root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("delta")?.jsonObject ?: return null
        return delta["content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }
    }

    private fun normalizeOpenAiBaseUrl(rawBase: String): String {
        var url = rawBase.trim().trimEnd('/')
        if (url.endsWith("/chat/completions")) url = url.removeSuffix("/chat/completions")
        return url.trimEnd('/')
    }

    // ==================== Validation & Error Mapping ====================

    private fun requireValidModel(model: String, provider: AiProvider): String {
        val clean = model.trim().ifEmpty { provider.defaultModel }
        if (clean.isEmpty() || clean.contains("..") || clean.contains("?") || clean.contains("#")) {
            throw GeminiProxyException("请填写合法的模型名称（当前为空或含非法字符）。")
        }
        val regex = if (provider.usesOpenAiProtocol) OPENAI_MODEL_REGEX else GEMINI_MODEL_REGEX
        if (!regex.matches(clean)) throw GeminiProxyException("模型名称格式非法：$clean")
        return clean
    }

    private fun validateRouteOrNull(route: AiProviderRoute): GeminiProxyConfig? {
        val base = route.baseUrl.trim().trimEnd('/').ifBlank { route.provider.defaultBaseUrl }
        val isLocal = base.startsWith("http://localhost") || base.startsWith("http://127.0.0.1") ||
            base.startsWith("http://10.0.2.2") || base.startsWith("http://192.168.") || base.startsWith("http://10.")
        if (base.isBlank() || (!base.startsWith("https://") && !isLocal)) return null
        if (route.authToken.isBlank()) return null
        return GeminiProxyConfig(base, route.authToken.trim(), route.provider)
    }

    private fun requireValidConfig(): GeminiProxyConfig {
        val cfg = configProvider()
        val base = cfg.baseUrl.trim().trimEnd('/').ifBlank { cfg.provider.defaultBaseUrl }
        val isLocal = base.startsWith("http://localhost") || base.startsWith("http://127.0.0.1") ||
            base.startsWith("http://10.0.2.2") || base.startsWith("http://192.168.") || base.startsWith("http://10.")
        if (base.isBlank() || (!base.startsWith("https://") && !isLocal)) {
            throw GeminiProxyException("请先在「设置」中为 ${cfg.provider.shortZh} 填写 HTTPS 接口地址。")
        }
        if (cfg.authToken.isBlank()) {
            throw GeminiProxyException("请先在「设置」中填写 ${cfg.provider.keyLabelZh}。")
        }
        return GeminiProxyConfig(base, cfg.authToken.trim(), cfg.provider)
    }

    private fun mapHttpError(
        provider: AiProvider,
        code: Int,
        rawBody: String,
        triedFallback: Boolean = false,
        triedCount: Int = 1
    ): String {
        val cleanDetail = extractCleanErrorMessage(rawBody)
        return when (code) {
            401 -> "${provider.shortZh} 鉴权失败（401）：请检查 ${provider.keyLabelZh} 是否正确或已过期。"
            402 -> "${provider.shortZh} 余额不足（402）：请前往对应平台检查 API 额度。"
            403 -> "${provider.shortZh} 拒绝访问（403）：请检查密钥权限、地区限制或模型白名单。"
            404 -> if (triedFallback) {
                "已自动轮询 $triedCount 个模型均暂不可用（404），建议在设置中更新模型名或再配置 1 个备用 AI。"
            } else {
                "${provider.shortZh} 接口或模型不存在（404）：请检查 Base URL 与模型名称是否拼写正确。"
            }
            413 -> "音频或文本负载超出限制（413），请减少单次批量切片数量。"
            429 -> if (triedFallback) {
                "已自动轮询 $triedCount 个模型均触发限流（429），请稍后重试或在设置中多填 1 个备用 AI Key。"
            } else {
                "${provider.shortZh} 触发限流或额度耗尽（429），请稍后重试。"
            }
            500, 502 -> "${provider.shortZh} 上游服务临时波动（$code），已尝试 $triedCount 个模型，请稍后重试。"
            503 -> if (triedFallback) {
                "已自动轮询 $triedCount 个可用模型均处高峰拥堵（503），建议在设置中多填 1 个 DeepSeek/千问备用 Key 实现跨平台兜底。"
            } else {
                "${provider.shortZh} 当前访问高峰繁忙（503），请稍后重试。"
            }
            504 -> "${provider.shortZh} 响应超时（504），已尝试 $triedCount 个模型，请稍后重试。"
            else -> if (cleanDetail != null) {
                "${provider.shortZh} 请求失败（HTTP $code）：$cleanDetail"
            } else {
                "${provider.shortZh} 请求失败（HTTP $code），请稍后重试。"
            }
        }
    }

    private fun extractCleanErrorMessage(rawBody: String): String? {
        val trimmed = rawBody.trim()
        if (trimmed.isEmpty()) return null
        val parsed = runCatching {
            val root = json.parseToJsonElement(trimmed).jsonObject
            root["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
                ?: root["message"]?.jsonPrimitive?.contentOrNull
        }.getOrNull()
        val candidate = (parsed ?: trimmed.takeIf { !it.startsWith("{") && !it.startsWith("<") })
            ?.replace(Regex("\\s+"), " ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return if (candidate.length > 90) candidate.take(87) + "..." else candidate
    }

    private fun String.normalizeLineBreaks(): String =
        replace("\r\n", "\n").replace("\r", "\n").replace(Regex("\n{3,}"), "\n\n").trim()

    private fun encodeBase64(bytes: ByteArray): String = try {
        Base64.encodeToString(bytes, Base64.NO_WRAP)
    } catch (_: Throwable) {
        java.util.Base64.getEncoder().encodeToString(bytes)
    }

    companion object {
        private const val DEFAULT_RETRY_DELAY_MS = 250L
        private const val MODEL_COOLDOWN_MS = 3 * 60 * 1000L // 3-minute cooldown for congested/unavailable models

        /** Full Gemini failover pool ordered from highest global stability/capacity to fallback aliases. */
        internal val GEMINI_FAILOVER_POOL = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.6-flash",
            "gemini-3.8-flash",
            "gemini-3.5-flash-lite",
            "gemini-3-flash-preview",
            "gemini-3.1-flash-lite-preview",
            "gemini-2.5-pro",
            "gemini-2.0-flash",
            "gemini-2.0-flash-lite",
            "gemini-flash-latest",
            "gemini-flash-lite-latest"
        )

        private val GEMINI_MODEL_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._-]{0,99}$")
        private val OPENAI_MODEL_REGEX = Regex("^[a-zA-Z0-9][a-zA-Z0-9._:/-]{0,127}$")
        private val THINK_BLOCK_REGEX = Regex("<think>[\\s\\S]*?</think>\\s*", RegexOption.IGNORE_CASE)

        /** Strips `<think>...</think>` reasoning wrappers emitted by MiniMax / DeepSeek-R1 / Qwen thinking models. */
        internal fun stripThinkBlocks(text: String): String =
            THINK_BLOCK_REGEX.replace(text, "").trim()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(105, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * Stateful streaming filter that suppresses `<think>...</think>` blocks in real time during SSE chat
 * so users never see raw chain-of-thought XML tags while talking to MiniMax or DeepSeek reasoning models.
 */
internal class StreamingThinkFilter {
    private val buf = StringBuilder()
    private var insideThink = false

    fun push(chunk: String): String {
        buf.append(chunk)
        val out = StringBuilder()
        while (true) {
            if (insideThink) {
                val closeIdx = buf.indexOf("</think>", ignoreCase = true)
                if (closeIdx >= 0) {
                    buf.delete(0, closeIdx + "</think>".length)
                    insideThink = false
                } else {
                    if (buf.length > 16) buf.delete(0, buf.length - 16)
                    break
                }
            } else {
                val openIdx = buf.indexOf("<think>", ignoreCase = true)
                if (openIdx >= 0) {
                    out.append(buf.substring(0, openIdx))
                    buf.delete(0, openIdx + "<think>".length)
                    insideThink = true
                } else {
                    val safeLen = (buf.length - 7).coerceAtLeast(0)
                    if (safeLen > 0) {
                        out.append(buf.substring(0, safeLen))
                        buf.delete(0, safeLen)
                    }
                    break
                }
            }
        }
        return out.toString()
    }

    fun flush(): String {
        if (insideThink) {
            buf.clear()
            return ""
        }
        return buf.toString().also { buf.clear() }
    }
}
