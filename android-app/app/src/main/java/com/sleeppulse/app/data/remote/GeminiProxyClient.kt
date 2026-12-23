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

class GeminiProxyException(message: String, val httpStatus: Int = 0) : IOException(message)

/**
 * Unified, hardened HTTP/SSE AI client supporting:
 * 1. Gemini via Cloudflare Worker Proxy (`X-App-Auth-Token`, China direct, hides `GEMINI_API_KEY`).
 * 2. Google Gemini Direct (`x-goog-api-key`, native multimodal audio + Gemini 3.x thinkingConfig).
 * 3. OpenAI-Compatible APIs: OpenAI, DeepSeek, Qwen (DashScope), MiniMax, and any Custom OpenAI endpoint
 *    (`Authorization: Bearer`, JSON mode with graceful fallback, SSE streaming, automatic `<think>` tag filter).
 *
 * Includes automatic backoff retry + secondary Gemini model fallback on transient HTTP 503/429/502 spikes,
 * and enforces HTTPS for all remote hosts (permits `http://` only for localhost/127.0.0.1/10.0.2.2 or LAN).
 */
class GeminiProxyClient(
    private val configProvider: () -> GeminiProxyConfig,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val retryDelayMs: Long = DEFAULT_RETRY_DELAY_MS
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
        httpClient = sharedHttpClient
    )

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val mediaTypeJson = "application/json; charset=utf-8".toMediaType()

    fun activeProvider(): AiProvider = configProvider().provider
    fun supportsMultimodalAudio(): Boolean = activeProvider().supportsMultimodalAudio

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
                        "Cloudflare Worker 连接正常（HTTP 200）"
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
                    // Fallback tiny ping for providers that don't expose GET /models (e.g. some MiniMax/proxy gateways)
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
            val cfg = requireValidConfig()
            val cleanModel = requireValidModel(model, cfg.provider)
            if (cfg.provider.usesOpenAiProtocol) {
                executeOpenAiCompletion(cfg, cleanModel, systemPrompt, turns, responseMimeType == "application/json")
            } else {
                executeGeminiCompletion(cfg, cleanModel, systemPrompt, turns, responseMimeType, responseSchema, thinkingLevel)
            }
        }
    }

    /**
     * Real-time SSE token streaming across both Gemini (`:streamGenerateContent?alt=sse`)
     * and OpenAI-compatible (`/chat/completions` with `stream: true`) backends.
     */
    fun streamGenerateContent(
        model: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        thinkingLevel: String? = null
    ): Flow<String> = flow {
        val cfg = requireValidConfig()
        val cleanModel = requireValidModel(model, cfg.provider)

        if (cfg.provider.usesOpenAiProtocol) {
            val endpointBase = normalizeOpenAiBaseUrl(cfg.baseUrl)
            val payload = buildOpenAiPayload(cleanModel, systemPrompt, turns, jsonMode = false, stream = true)
            val req = Request.Builder()
                .url("$endpointBase/chat/completions")
                .post(payload.toString().toRequestBody(mediaTypeJson))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
                .header("Authorization", "Bearer ${cfg.authToken}")
                .build()

            var emittedAny = false
            val thinkFilter = StreamingThinkFilter()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, resp.body?.string().orEmpty()), resp.code)
                }
                val reader = resp.body?.charStream()?.buffered()
                    ?: throw GeminiProxyException("${cfg.provider.shortZh} 流式响应为空")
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
            if (!emittedAny) {
                throw GeminiProxyException("${cfg.provider.shortZh} 未返回有效回答文本")
            }
            return@flow
        }

        // Gemini Worker or Gemini Direct SSE with automatic retry + fallback on transient 503/429/502 spikes
        val attemptPlan = buildGeminiAttemptPlan(cleanModel)
        var lastErrorCode = 0
        var lastErrorBody = ""
        var triedFallback = false

        for ((idx, candidateModel) in attemptPlan.withIndex()) {
            if (idx > 0) {
                if (candidateModel != cleanModel) triedFallback = true
                if (retryDelayMs > 0L) delay(retryDelayMs)
            }
            val payload = buildGeminiPayload(systemPrompt, turns, null, null, thinkingLevel, candidateModel)
            val reqBuilder = Request.Builder()
                .url("${cfg.baseUrl}/v1beta/models/$candidateModel:streamGenerateContent?alt=sse")
                .post(payload.toString().toRequestBody(mediaTypeJson))
                .header("Content-Type", "application/json")
                .header("Accept", "text/event-stream")
            applyGeminiAuthHeader(reqBuilder, cfg)

            var emittedAny = false
            var shouldTryNext = false
            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    val errBody = resp.body?.string().orEmpty()
                    if (cfg.provider == AiProvider.GEMINI_WORKER && idx == 0 && (resp.code == 403 || resp.code == 404)) {
                        val full = executeGeminiCompletion(cfg, cleanModel, systemPrompt, turns, null, null, thinkingLevel)
                        emit(full)
                        return@flow
                    }
                    if (isTransientRetryCode(resp.code) || (candidateModel != cleanModel && (resp.code == 403 || resp.code == 404))) {
                        lastErrorCode = resp.code
                        lastErrorBody = errBody
                        shouldTryNext = true
                    } else {
                        throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, errBody, triedFallback), resp.code)
                    }
                } else {
                    val reader = resp.body?.charStream()?.buffered()
                        ?: throw GeminiProxyException("Gemini SSE 流为空")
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
            if (emittedAny) return@flow
            if (!shouldTryNext) throw GeminiProxyException("Gemini 流式响应未返回文本内容")
        }
        throw GeminiProxyException(
            mapHttpError(cfg.provider, if (lastErrorCode > 0) lastErrorCode else 503, lastErrorBody, triedFallback),
            lastErrorCode
        )
    }.flowOn(Dispatchers.IO)

    // ==================== Gemini Protocol Implementation ====================

    private suspend fun executeGeminiCompletion(
        cfg: GeminiProxyConfig,
        cleanModel: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        responseMimeType: String?,
        responseSchema: JsonObject?,
        thinkingLevel: String?
    ): String {
        val attemptPlan = buildGeminiAttemptPlan(cleanModel)
        var lastCode = 0
        var lastBody = ""
        var triedFallback = false

        for ((idx, candidateModel) in attemptPlan.withIndex()) {
            if (idx > 0) {
                if (candidateModel != cleanModel) triedFallback = true
                if (retryDelayMs > 0L) delay(retryDelayMs)
            }
            val payload = buildGeminiPayload(systemPrompt, turns, responseMimeType, responseSchema, thinkingLevel, candidateModel)
            val reqBuilder = Request.Builder()
                .url("${cfg.baseUrl}/v1beta/models/$candidateModel:generateContent")
                .post(payload.toString().toRequestBody(mediaTypeJson))
                .header("Content-Type", "application/json")
            applyGeminiAuthHeader(reqBuilder, cfg)

            httpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    return extractGeminiCandidateText(rawBody)
                }
                if (isTransientRetryCode(resp.code) || (candidateModel != cleanModel && (resp.code == 403 || resp.code == 404))) {
                    lastCode = resp.code
                    lastBody = rawBody
                } else {
                    throw GeminiProxyException(mapHttpError(cfg.provider, resp.code, rawBody, triedFallback), resp.code)
                }
            }
        }
        throw GeminiProxyException(
            mapHttpError(cfg.provider, if (lastCode > 0) lastCode else 503, lastBody, triedFallback),
            lastCode
        )
    }

    /** Retries the selected Gemini model once, then falls back through secondary allowlisted Gemini models on 503/429 spikes. */
    private fun buildGeminiAttemptPlan(primaryModel: String): List<String> =
        listOf(primaryModel, primaryModel) + GEMINI_FALLBACK_MODELS.filter { it != primaryModel }

    private fun isTransientRetryCode(code: Int): Boolean = code == 503 || code == 502 || code == 429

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

    // ==================== OpenAI-Compatible Protocol (OpenAI / DeepSeek / Qwen / MiniMax / Custom) ====================

    private suspend fun executeOpenAiCompletion(
        cfg: GeminiProxyConfig,
        cleanModel: String,
        systemPrompt: String,
        turns: List<GeminiTurn>,
        jsonMode: Boolean
    ): String {
        val endpointUrl = "${normalizeOpenAiBaseUrl(cfg.baseUrl)}/chat/completions"

        fun send(withJsonFormat: Boolean): Pair<Int, String> {
            val payload = buildOpenAiPayload(cleanModel, systemPrompt, turns, jsonMode = withJsonFormat, stream = false)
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

        var effectiveJsonMode = jsonMode
        var (code, body) = send(withJsonFormat = effectiveJsonMode)
        // Some reasoning/third-party models reject `response_format: json_object` with 400 -> auto-retry without it
        if (effectiveJsonMode && code == 400) {
            effectiveJsonMode = false
            val retry = send(withJsonFormat = false)
            code = retry.first
            body = retry.second
        }
        // Retry once on transient upstream 503/502/504 spike
        if (code == 503 || code == 502 || code == 504) {
            if (retryDelayMs > 0L) delay(retryDelayMs)
            val retry = send(withJsonFormat = effectiveJsonMode)
            code = retry.first
            body = retry.second
        }
        if (code !in 200..299) {
            throw GeminiProxyException(mapHttpError(cfg.provider, code, body), code)
        }
        return extractOpenAiMessageText(body, cfg.provider)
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
        triedFallback: Boolean = false
    ): String {
        val cleanDetail = extractCleanErrorMessage(rawBody)
        return when (code) {
            401 -> "${provider.shortZh} 鉴权失败（401）：请检查 ${provider.keyLabelZh} 是否正确或已过期。"
            402 -> "${provider.shortZh} 余额不足（402）：请前往对应平台检查 API 额度。"
            403 -> "${provider.shortZh} 拒绝访问（403）：请检查密钥权限、地区限制或模型白名单。"
            404 -> "${provider.shortZh} 接口或模型不存在（404）：请检查 Base URL 与模型名称是否拼写正确。"
            413 -> "音频或文本负载超出限制（413），请减少单次批量切片数量。"
            429 -> "${provider.shortZh} 触发限流或额度耗尽（429），请稍后重试或切换其他模型。"
            500, 502 -> "${provider.shortZh} 上游服务临时波动（$code），请稍后重试。"
            503 -> if (triedFallback) {
                "${provider.shortZh} 当前高峰拥堵（503），已自动重试并尝试备选模型仍繁忙，请稍后再试或在设置中切换其他 AI。"
            } else {
                "${provider.shortZh} 当前访问高峰繁忙（503），请稍后重试或在设置中切换其他模型。"
            }
            504 -> "${provider.shortZh} 响应超时（504），请稍后重试。"
            else -> if (cleanDetail != null) {
                "${provider.shortZh} 请求失败（HTTP $code）：$cleanDetail"
            } else {
                "${provider.shortZh} 请求失败（HTTP $code），请稍后重试。"
            }
        }
    }

    /** Extracts a concise single-line message from JSON error payloads so raw `{ "error": ... }` never floods UI toasts. */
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
        private const val DEFAULT_RETRY_DELAY_MS = 850L
        private val GEMINI_FALLBACK_MODELS = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.6-flash"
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
                    // Hold back trailing potential partial "<think" prefix (up to 7 chars)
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
