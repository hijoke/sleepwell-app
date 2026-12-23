package com.sleeppulse.app.data.adapter

import com.sleeppulse.app.data.prefs.TokenCacheStore
import com.sleeppulse.app.domain.model.RawApiDebugSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

data class GarminHttpResponse(
    val endpoint: String,
    val httpStatus: Int,
    val body: String?,
    val parsedJson: JsonElement?,
    val errorMessage: String? = null
)

class GarminAuthException(message: String, val httpStatus: Int = 401) : IOException(message)

/**
 * Low-level HTTP client for Garmin Personal API (both China `.cn` and Global `.com`).
 *
 * Authentication protocol:
 *   POST {baseUrl}/personalapitoken-service/personal-api/personal-api-key/token
 *   Header: Authorization: ApiKey {PERSONAL_API_KEY}
 * Returns a Bearer Access Token valid up to 24 hours (no refresh token).
 * This client caches the Bearer token + expiration epoch and automatically exchanges a fresh
 * token whenever expired or upon HTTP 401.
 *
 * Strictly omits Training Readiness & Training Status (not exposed by Personal API).
 */
class GarminApiClient(
    private val tokenStore: TokenCacheStore,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .build(),
    private val baseUrlOverride: String? = null,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val tokenMutex = Mutex()

    private fun resolveBaseUrl(): String {
        return (baseUrlOverride ?: tokenStore.getGarminRegion().baseUrl).trimEnd('/')
    }

    /**
     * Returns a valid Bearer token from cache or exchanges the Personal API Key for a new one.
     */
    suspend fun getValidBearerToken(forceRefresh: Boolean = false): String = tokenMutex.withLock {
        val region = tokenStore.getGarminRegion()
        val apiKey = tokenStore.getGarminApiKey()
        if (apiKey.isBlank()) {
            throw GarminAuthException("请先在「趋势与配置」中填写佳明 Personal API Key。")
        }

        val now = clockMs()
        if (!forceRefresh) {
            val cached = tokenStore.getCachedGarminToken()
            val expiry = tokenStore.getCachedGarminTokenExpiryMs()
            val cachedRegion = tokenStore.getCachedGarminTokenRegion()
            if (!cached.isNullOrBlank() &&
                cachedRegion == region.name &&
                expiry - TOKEN_EXPIRY_SAFETY_MARGIN_MS > now
            ) {
                return cached
            }
        }

        exchangeApiKeyForBearerToken(apiKey, region)
    }

    private suspend fun exchangeApiKeyForBearerToken(
        apiKey: String,
        region: GarminRegion
    ): String = withContext(Dispatchers.IO) {
        val url = "${resolveBaseUrl()}$TOKEN_EXCHANGE_ENDPOINT"
        val request = Request.Builder()
            .url(url)
            .post(ByteArray(0).toRequestBody(null))
            .header("Authorization", "ApiKey $apiKey")
            // Garmin Personal API token endpoint returns text/plain raw JWT; sending Accept: application/json causes HTTP 406
            .header("Accept", "*/*")
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty().trim()
            if (!response.isSuccessful) {
                tokenStore.clearCachedGarminToken()
                val hint = when (response.code) {
                    401, 403, 404 -> "佳明 API Key 无效或区服选择错误（当前：${region.displayZh}），请检查。"
                    429 -> "佳明鉴权请求过于频繁（HTTP 429），请稍后重试。"
                    else -> "佳明换取 Token 失败（HTTP ${response.code}）：${rawBody.take(180)}"
                }
                throw GarminAuthException(hint, response.code)
            }

            if (rawBody.isBlank()) {
                throw GarminAuthException("佳明 Token 响应为空。", response.code)
            }

            val now = clockMs()
            val (accessToken, expiresAtMs) = if (rawBody.startsWith("{")) {
                val parsed = runCatching { json.parseToJsonElement(rawBody).jsonObject }.getOrNull()
                    ?: throw GarminAuthException("佳明 Token JSON 响应解析失败。", response.code)
                val tok = extractTokenString(parsed)
                    ?: throw GarminAuthException("佳明 Token 响应缺少 access_token/token 字段。", response.code)
                tok to extractExpiresAtMs(parsed, now)
            } else {
                // Standard Garmin Personal API returns raw JWT string (`eyJ...`) as text/plain
                val unquoted = rawBody.trim().trim('"')
                val expMs = decodeJwtExpiryMs(unquoted) ?: (now + DEFAULT_TOKEN_TTL_MS)
                unquoted to expMs
            }

            tokenStore.saveCachedGarminToken(accessToken, expiresAtMs, region)
            accessToken
        }
    }

    private fun decodeJwtExpiryMs(jwt: String): Long? {
        val parts = jwt.split('.')
        if (parts.size < 2) return null
        return runCatching {
            val payloadBytes = java.util.Base64.getUrlDecoder().decode(parts[1])
            val claims = json.parseToJsonElement(String(payloadBytes, Charsets.UTF_8)).jsonObject
            val expSec = claims["exp"]?.jsonPrimitive?.longOrNull ?: return null
            expSec * 1000L
        }.getOrNull()
    }

    private fun extractTokenString(obj: JsonObject): String? {
        return obj["access_token"]?.jsonPrimitive?.contentOrNull
            ?: obj["accessToken"]?.jsonPrimitive?.contentOrNull
            ?: obj["token"]?.jsonPrimitive?.contentOrNull
    }

    private fun extractExpiresAtMs(obj: JsonObject, nowMs: Long): Long {
        val expiresInSec = obj["expires_in"]?.jsonPrimitive?.longOrNull
            ?: obj["expiresIn"]?.jsonPrimitive?.longOrNull
        if (expiresInSec != null && expiresInSec > 0) {
            return nowMs + expiresInSec.coerceAtMost(MAX_TOKEN_TTL_SEC) * 1000L
        }
        val expiresAt = obj["expires_at"]?.jsonPrimitive?.longOrNull
            ?: obj["expiresAt"]?.jsonPrimitive?.longOrNull
        if (expiresAt != null && expiresAt > 0) {
            return if (expiresAt < 10_000_000_000L) expiresAt * 1000L else expiresAt
        }
        // Personal API tokens are valid up to 24 hours; default conservatively to 23h
        return nowMs + DEFAULT_TOKEN_TTL_MS
    }

    /**
     * Executes an authenticated GET request against Garmin Personal API.
     * Automatically refreshes the Bearer token once upon HTTP 401 and captures raw JSON
     * for the in-app Raw Response JSON Debug Viewer.
     */
    suspend fun getEndpoint(
        pathWithQuery: String,
        targetDate: String,
        debugSink: MutableList<RawApiDebugSnapshot>? = null
    ): GarminHttpResponse {
        val firstResponse = executeAuthorizedGet(pathWithQuery, forceRefreshToken = false)
        val finalResponse = if (firstResponse.httpStatus == 401) {
            tokenStore.clearCachedGarminToken()
            executeAuthorizedGet(pathWithQuery, forceRefreshToken = true)
        } else {
            firstResponse
        }

        debugSink?.add(
            RawApiDebugSnapshot(
                id = UUID.randomUUID().toString(),
                sourceId = SOURCE_ID,
                endpoint = pathWithQuery,
                targetDate = targetDate,
                httpStatus = finalResponse.httpStatus,
                payloadJson = finalResponse.body?.take(MAX_DEBUG_PAYLOAD_CHARS) ?: "",
                errorMessage = finalResponse.errorMessage,
                fetchedAtEpochMs = clockMs()
            )
        )
        return finalResponse
    }

    private suspend fun executeAuthorizedGet(
        pathWithQuery: String,
        forceRefreshToken: Boolean
    ): GarminHttpResponse = withContext(Dispatchers.IO) {
        val token = getValidBearerToken(forceRefresh = forceRefreshToken)
        val url = "${resolveBaseUrl()}$pathWithQuery"
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/json")
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val rawBody = response.body?.string()
                val parsed = if (response.isSuccessful && !rawBody.isNullOrBlank()) {
                    runCatching { json.parseToJsonElement(rawBody) }.getOrNull()
                } else {
                    null
                }
                val errMsg = if (!response.isSuccessful) {
                    "HTTP ${response.code}: ${rawBody?.take(200).orEmpty()}"
                } else {
                    null
                }
                GarminHttpResponse(
                    endpoint = pathWithQuery,
                    httpStatus = response.code,
                    body = rawBody,
                    parsedJson = parsed,
                    errorMessage = errMsg
                )
            }
        } catch (e: IOException) {
            GarminHttpResponse(
                endpoint = pathWithQuery,
                httpStatus = 0,
                body = null,
                parsedJson = null,
                errorMessage = "网络异常：${e.message ?: e.javaClass.simpleName}"
            )
        }
    }

    companion object {
        const val SOURCE_ID = "garmin_personal_api"
        const val TOKEN_EXCHANGE_ENDPOINT =
            "/personalapitoken-service/personal-api/personal-api-key/token"
        private const val TOKEN_EXPIRY_SAFETY_MARGIN_MS = 5 * 60 * 1000L
        private const val MAX_TOKEN_TTL_SEC = 24 * 3600L
        private const val DEFAULT_TOKEN_TTL_MS = 23 * 3600 * 1000L
        private const val MAX_DEBUG_PAYLOAD_CHARS = 32_000
    }
}
