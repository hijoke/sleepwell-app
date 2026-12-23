package com.sleeppulse.app.data

import com.sleeppulse.app.data.adapter.GarminApiClient
import com.sleeppulse.app.data.adapter.GarminPersonalApiAdapter
import com.sleeppulse.app.data.adapter.GarminRegion
import com.sleeppulse.app.data.prefs.TokenCacheStore
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

class GarminApiClientTest {

    private lateinit var server: MockWebServer

    private class FakeTokenStore(
        var region: GarminRegion = GarminRegion.CN,
        var apiKey: String = "pk_live_test_12345"
    ) : TokenCacheStore {
        var cachedToken: String? = null
        var expiryMs: Long = 0L
        var cachedRegion: String? = null

        override fun getGarminRegion(): GarminRegion = region
        override fun getGarminApiKey(): String = apiKey
        override fun getCachedGarminToken(): String? = cachedToken
        override fun getCachedGarminTokenExpiryMs(): Long = expiryMs
        override fun getCachedGarminTokenRegion(): String? = cachedRegion
        override fun saveCachedGarminToken(token: String, expiresAtEpochMs: Long, region: GarminRegion) {
            cachedToken = token
            expiryMs = expiresAtEpochMs
            cachedRegion = region.name
        }
        override fun clearCachedGarminToken() {
            cachedToken = null
            expiryMs = 0L
            cachedRegion = null
        }
    }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun `exchanges ApiKey for 24h Bearer token, caches it, and refreshes on 401`() = runTest {
        var nowMs = 1_700_000_000_000L
        val store = FakeTokenStore()
        val client = GarminApiClient(
            tokenStore = store,
            baseUrlOverride = server.url("/").toString(),
            clockMs = { nowMs }
        )

        // 1. Token exchange response
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"bearer_tok_1","expires_in":86400}""")
        )
        // 2. First GET succeeds
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"restingHeartRate":52}"""))
        // 3. Second GET succeeds using CACHED token (no new token exchange!)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"restingHeartRate":53}"""))
        // 4. Third GET returns 401 -> triggers fresh token exchange -> retries GET -> 200
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"expired"}"""))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setBody("""{"access_token":"bearer_tok_2","expires_in":86400}""")
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"restingHeartRate":54}"""))

        val r1 = client.getEndpoint("/wellness-service/wellness/dailyHeartRate?date=2026-12-22", "2026-12-22")
        val r2 = client.getEndpoint("/wellness-service/wellness/dailyHeartRate?date=2026-12-21", "2026-12-21")
        val r3 = client.getEndpoint("/wellness-service/wellness/dailyHeartRate?date=2026-12-20", "2026-12-20")

        assertEquals(200, r1.httpStatus)
        assertEquals(200, r2.httpStatus)
        assertEquals(200, r3.httpStatus)
        assertEquals("bearer_tok_2", store.cachedToken)

        val req1 = server.takeRequest()
        assertEquals("POST", req1.method)
        assertEquals(GarminApiClient.TOKEN_EXCHANGE_ENDPOINT, req1.path)
        assertEquals("ApiKey pk_live_test_12345", req1.getHeader("Authorization"))

        val req2 = server.takeRequest()
        assertEquals("Bearer bearer_tok_1", req2.getHeader("Authorization"))

        val req3 = server.takeRequest()
        assertEquals("Bearer bearer_tok_1", req3.getHeader("Authorization"))
    }

    @Test
    fun `GarminPersonalApiAdapter handles text_plain JWT, nested v2 dailysummaries, and SpO2 204 degradation`() = runTest {
        val store = FakeTokenStore()
        val client = GarminApiClient(
            tokenStore = store,
            baseUrlOverride = server.url("/").toString()
        )
        val adapter = GarminPersonalApiAdapter(store, client)

        // Real Garmin CN token endpoint returns text/plain raw JWT string with exp claim
        val header = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"RS256"}""".toByteArray())
        val expSec = (System.currentTimeMillis() / 1000L) + 86400L
        val payload = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString("""{"exp":$expSec}""".toByteArray())
        val rawJwt = "$header.$payload.sig"

        var tokenAcceptHeader: String? = null
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                return when {
                    path.startsWith(GarminApiClient.TOKEN_EXCHANGE_ENDPOINT) -> {
                        tokenAcceptHeader = request.getHeader("Accept")
                        MockResponse().setHeader("Content-Type", "text/plain").setBody(rawJwt)
                    }
                    path.startsWith("/sleep-service/sleep/dailySleepSummariesByDate") ->
                        MockResponse().setBody("""[{"calendarDate":"2026-12-22","sleepTimeSeconds":27000,"sleepScores":{"overall":{"value":84}}}]""")
                    path.startsWith("/hrv-service/hrv/daily/") ->
                        MockResponse().setBody("""{"hrvSummaries":[{"calendarDate":"2026-12-22","lastNightAvg":63.5}]}""")
                    path.startsWith("/usersummary-service/stats/stress/daily/") ->
                        MockResponse().setBody("""[{"calendarDate":"2026-12-22","values":{"overallStressLevel":28}}]""")
                    path.startsWith("/wellness-service/wellness/bodyBattery/reports/daily") ->
                        MockResponse().setBody("""[{"date":"2026-12-22","charged":62,"drained":45}]""")
                    path.startsWith("/usersummary-service/v2/dailysummaries") ->
                        MockResponse().setBody(
                            """{"data":[{"calendarDate":"2026-12-22","movement":{"steps":9120},"calories":{"burnedActive":480},"heartRate":{"restingValue":52},"intensityMinutes":{"moderate":30,"vigorous":10},"stress":{"avgLevel":26},"bodyBattery":{"chargedValue":62,"drainedValue":45},"respiration":{"avgValue":14.3}}]}"""
                        )
                    path.startsWith("/activitylist-service/activities/") ->
                        MockResponse().setBody("""[]""")
                    path.startsWith("/sleep-service/sleep/dailySleep") ->
                        MockResponse().setBody("""{"calendarDate":"2026-12-22","sleepTimeSeconds":27000,"deepSleepSeconds":5400,"averageRespirationValue":14.2}""")
                    path.startsWith("/hrv-service/hrv/2026-12-22") ->
                        MockResponse().setBody("""{"hrvSummary":{"calendarDate":"2026-12-22","lastNightAvg":63.5}}""")
                    path.startsWith("/wellness-service/wellness/dailyHeartRate") ->
                        MockResponse().setBody("""{"restingHeartRate":52}""")
                    path.startsWith("/wellness-service/wellness/daily/spo2acclimation/") ->
                        MockResponse().setResponseCode(204)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }

        val date = LocalDate.of(2026, 12, 22)
        val result = adapter.fetchRange(date, date).getOrThrow()

        assertEquals("*/*", tokenAcceptHeader)
        assertEquals(expSec * 1000L, store.expiryMs)

        assertEquals(1, result.dailyRecords.size)
        val rec = result.dailyRecords.first()
        assertEquals(450, rec.sleepDurationMin)
        assertEquals(84, rec.sleepScore)
        assertEquals(63.5, rec.hrvOvernightAvgMs!!, 0.01)
        assertEquals(52, rec.restingHeartRateBpm)
        assertEquals(9120, rec.steps)
        assertEquals(480, rec.activeCalories)
        assertEquals(50, rec.intensityMinutes)
        assertNull("SpO2 should degrade cleanly to null when 204", rec.spo2AvgPercent)
        assertTrue(result.rawDebugSnapshots.size >= 10)
        assertTrue(result.warnings.any { it.contains("血氧") })
    }
}
