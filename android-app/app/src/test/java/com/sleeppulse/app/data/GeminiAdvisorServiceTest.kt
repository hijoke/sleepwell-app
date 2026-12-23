package com.sleeppulse.app.data

import com.sleeppulse.app.data.remote.AiProvider
import com.sleeppulse.app.data.remote.GeminiAdvisorService
import com.sleeppulse.app.data.remote.GeminiProxyClient
import com.sleeppulse.app.data.remote.GeminiProxyConfig
import com.sleeppulse.app.data.remote.GeminiTurn
import com.sleeppulse.app.domain.model.AudioWatchCouplingStats
import com.sleeppulse.app.domain.model.DailyAnalysisResult
import com.sleeppulse.app.domain.model.DailyHealthRecord
import com.sleeppulse.app.domain.model.DeviationLevel
import com.sleeppulse.app.domain.model.HighRiskResonanceEvent
import com.sleeppulse.app.domain.model.MetricBaseline
import com.sleeppulse.app.domain.model.RecoveryStatus
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.WatchContext
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class GeminiAdvisorServiceTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleAnalysisWithApnea(): DailyAnalysisResult = DailyAnalysisResult(
        wakeDate = "2026-12-22",
        baselineWindowDays = 21,
        hrvBaseline = MetricBaseline(64.0, 5.0, 61.0, 66.0, 21),
        hrvDeviation = DeviationLevel.MILDLY_DEGRADED,
        rhrBaseline = MetricBaseline(52.0, 2.0, 51.0, 53.0, 21),
        rhrDeviation = DeviationLevel.MILDLY_DEGRADED,
        stressBaseline = MetricBaseline(15.0, 3.0, 14.0, 17.0, 21),
        stressDeviation = DeviationLevel.SIGNIFICANTLY_DEGRADED,
        respirationBaseline = MetricBaseline(14.0, 0.5, 13.8, 14.3, 21),
        respirationDeviation = DeviationLevel.NORMAL,
        falseHighScore = true,
        audioCoupling = AudioWatchCouplingStats(
            apneaEventCount = 2,
            highRiskResonanceEvents = listOf(
                HighRiskResonanceEvent("c1", 1000L, SoundType.APNEA_PAUSE_GASP, 14, 4.0, 89.0, "呼吸停顿叠加心率突跳")
            )
        ),
        recoveryStatus = RecoveryStatus.RED
    )

    private val sampleReportJson = """
        {
          "headline": "前半夜修复受阻，疑似晚食或饮酒所致",
          "root_cause_analysis": "入睡前3小时身体电量充能迟缓且前半夜重鼾集中，符合晚消化负荷特征。",
          "action_prescriptions": [
            {"category": "CAFFEINE_CUTOFF", "title": "今日停茶/咖啡", "action": "13:00前结束咖啡摄入", "rationale": "保护今晚前半夜深睡"},
            {"category": "WORKOUT_CAP", "title": "今日运动建议", "action": "仅做30分钟轻有氧", "rationale": "昨日修复不足"},
            {"category": "TONIGHT_SLEEP_ACTION", "title": "今晚睡眠调整", "action": "睡前3小时停止进食并改侧睡", "rationale": "减轻气道与消化负荷"}
          ],
          "single_confirmation_question": {
            "question": "昨晚前半夜充能停滞且鼾声偏重，是否晚餐吃太晚/撑，或喝了酒？",
            "options": [
              {"label": "吃晚/撑了", "mapped_tag_type": "LATE_HEAVY_MEAL"},
              {"label": "喝了酒", "mapped_tag_type": "ALCOHOL"},
              {"label": "都没有，纯累", "mapped_tag_type": "MENTAL_OVERLOAD"}
            ]
          },
          "medical_safety_notice": null
        }
    """.trimIndent()

    @Test
    fun `calls Worker proxy with X-App-Auth-Token, omits deprecated temperature on Gemini 3, and enforces safety notice`() = runTest {
        val proxyClient = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    authToken = "app-secret-token-xyz",
                    provider = AiProvider.GEMINI_WORKER
                )
            }
        )
        val service = GeminiAdvisorService(proxyClient)

        val geminiEnvelope = """
            {"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer<String>(), sampleReportJson)}}]}}]}
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(geminiEnvelope))

        val rec = DailyHealthRecord(wakeDate = "2026-12-22", sourceId = "test", sourceLabel = "test")
        val report = service.generateDailyReport(
            model = "gemini-3.5-flash-lite",
            todayRecord = rec,
            analysis = sampleAnalysisWithApnea(),
            recent7Days = listOf(rec),
            previousDayActivities = emptyList(),
            recent48hTags = emptyList(),
            subjectiveCheckIn = null
        ).getOrThrow()

        val recorded = server.takeRequest()
        val reqBody = recorded.body.readUtf8()
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", recorded.path)
        assertEquals("app-secret-token-xyz", recorded.getHeader("X-App-Auth-Token"))
        assertFalse("Gemini 3.x request must NOT include deprecated temperature", reqBody.contains("\"temperature\""))
        assertTrue("Gemini 3.x request should include thinkingConfig", reqBody.contains("\"thinkingConfig\""))

        assertEquals("前半夜修复受阻，疑似晚食或饮酒所致", report.headline)
        assertEquals(3, report.actionPrescriptions.size)
        assertNotNull(report.singleConfirmationQuestion)
        assertNotNull(report.medicalSafetyNotice)
        assertTrue(report.medicalSafetyNotice!!.contains("呼吸暂停"))
    }

    @Test
    fun `supports DeepSeek, Qwen, MiniMax, and OpenAI chat completions with Bearer auth and strips think tags`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/v1").toString().trimEnd('/'),
                    authToken = "sk-minimax-or-deepseek-test",
                    provider = AiProvider.MINIMAX
                )
            }
        )
        val service = GeminiAdvisorService(client)

        val wrappedWithThink = "<think>分析用户睡眠和心率指标...</think>\n```json\n$sampleReportJson\n```"
        val openAiResp = """
            {"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer<String>(), wrappedWithThink)}}}]}
        """.trimIndent()
        server.enqueue(MockResponse().setResponseCode(200).setBody(openAiResp))

        val rec = DailyHealthRecord(wakeDate = "2026-12-22", sourceId = "test", sourceLabel = "test")
        val report = service.generateDailyReport(
            model = "MiniMax-M4",
            todayRecord = rec,
            analysis = sampleAnalysisWithApnea(),
            recent7Days = listOf(rec),
            previousDayActivities = emptyList(),
            recent48hTags = emptyList(),
            subjectiveCheckIn = null
        ).getOrThrow()

        val recorded = server.takeRequest()
        assertEquals("/v1/chat/completions", recorded.path)
        assertEquals("Bearer sk-minimax-or-deepseek-test", recorded.getHeader("Authorization"))
        assertEquals("前半夜修复受阻，疑似晚食或饮酒所致", report.headline)
        assertEquals(3, report.actionPrescriptions.size)
    }

    @Test
    fun `OpenAI-compatible SSE streaming filters out think blocks cleanly across chunk boundaries`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/v1").toString().trimEnd('/'),
                    authToken = "sk-deepseek-stream",
                    provider = AiProvider.DEEPSEEK
                )
            }
        )

        val sseBody = listOf(
            """data: {"choices":[{"delta":{"content":"<thi"}}]}""",
            """data: {"choices":[{"delta":{"content":"nk>内部推理过程</think>今晚建议"}}]}""",
            """data: {"choices":[{"delta":{"content":" **22:45** 前上床。"}}]}""",
            "data: [DONE]"
        ).joinToString("\n") + "\n"

        server.enqueue(MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream").setBody(sseBody))

        val chunks = client.streamGenerateContent(
            model = "deepseek-reasoner",
            systemPrompt = "You are a sleep coach.",
            turns = listOf(GeminiTurn("user", "今晚几点睡？"))
        ).toList()

        val merged = chunks.joinToString("")
        assertFalse("Raw <think> tags must never leak to UI", merged.contains("<think>"))
        assertFalse("Internal reasoning must be stripped", merged.contains("内部推理"))
        assertEquals("今晚建议 **22:45** 前上床。", merged)
    }

    @Test
    fun `Gemini Direct sends x-goog-api-key header and attaches SELF and PARTNER audio references`() = runTest {
        val proxyClient = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    authToken = "test-direct-gemini-key",
                    provider = AiProvider.GEMINI_DIRECT
                )
            }
        )
        val service = GeminiAdvisorService(proxyClient)

        val tempSelf = File.createTempFile("self_ref", ".m4a").apply { writeBytes(byteArrayOf(1, 2, 3, 4)) }
        val tempPartner = File.createTempFile("partner_ref", ".m4a").apply { writeBytes(byteArrayOf(5, 6, 7, 8)) }
        val tempTarget = File.createTempFile("target_clip", ".m4a").apply { writeBytes(byteArrayOf(9, 10, 11, 12)) }

        try {
            val aiResp = """
                {"results":[{"clip_id":"clip_target_1","speaker":"SELF","sound_type":"HEAVY_IRREGULAR_SNORE","severity":4,"confidence":0.91,"notes":"匹配本人参考样本"}]}
            """.trimIndent()
            val envelope = """{"candidates":[{"content":{"parts":[{"text":${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer<String>(), aiResp)}}]}}]}"""
            server.enqueue(MockResponse().setResponseCode(200).setBody(envelope))

            val refSelf = SnoreClip("ref_s", "2026-12-20", 1000, 20000, 19, -18f, -24f, tempSelf.absolutePath, 4, userSpeakerLabel = SpeakerLabel.SELF)
            val refPartner = SnoreClip("ref_p", "2026-12-20", 1000, 20000, 19, -22f, -28f, tempPartner.absolutePath, 4, userSpeakerLabel = SpeakerLabel.PARTNER)
            val target = SnoreClip("clip_target_1", "2026-12-22", 1000, 22000, 21, -16f, -23f, tempTarget.absolutePath, 4, watchContext = WatchContext.SLEEP_LATE_REM)

            val classified = service.classifyNightClips(
                model = "gemini-3.5-flash-lite",
                targetClips = listOf(target),
                selfReferenceClips = listOf(refSelf),
                partnerReferenceClips = listOf(refPartner)
            ).getOrThrow()

            val recorded = server.takeRequest()
            val reqBody = recorded.body.readUtf8()
            assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", recorded.path)
            assertEquals("test-direct-gemini-key", recorded.getHeader("x-goog-api-key"))
            assertTrue("Must contain audio/mp4 inline_data parts", reqBody.contains("audio/mp4"))
            assertTrue("Must label SELF reference", reqBody.contains("本人 SELF"))
            assertTrue("Must label PARTNER reference", reqBody.contains("伴侣 PARTNER"))
            assertEquals(1, classified.size)
            assertEquals(SpeakerLabel.SELF, classified[0].speaker)
        } finally {
            tempSelf.delete(); tempPartner.delete(); tempTarget.delete()
        }
    }

    @Test
    fun `text-only OpenAI provider gracefully declines cloud audio classification with YAMNet explanation`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/v1").toString().trimEnd('/'),
                    authToken = "sk-qwen-key",
                    provider = AiProvider.QWEN
                )
            }
        )
        val service = GeminiAdvisorService(client)
        val res = service.classifyNightClips("qwen-plus", emptyList(), emptyList(), emptyList())
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull()!!.message!!.contains("YAMNet"))
    }

    @Test
    fun `calibrateLocalEngine parses AI feedback JSON and clamps out-of-range values safely`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/v1").toString().trimEnd('/'),
                    authToken = "sk-deepseek-cal",
                    provider = AiProvider.DEEPSEEK
                )
            }
        )
        val service = GeminiAdvisorService(client)
        val calJson = """
            {
              "sleep_need_adjust_min": 20,
              "caffeine_lead_hours": 10.5,
              "bb_slope_false_high_threshold": 3.6,
              "late_workout_cutoff_hours": 3.5,
              "hrv_weight_multiplier": 1.2,
              "sleep_duration_weight_multiplier": 0.9,
              "personal_sensitivities": ["咖啡因敏感", "晚餐过晚易缓降"],
              "learned_sleep_tip": "睡前保持卧室 20°C 并提前停喝下午茶。",
              "rationale_zh": "根据近14天体感与咖啡标签对比，将停茶提前窗从9h调至10.5h。"
            }
        """.trimIndent()
        val envelope = """{"choices":[{"message":{"role":"assistant","content":${kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.serializer<String>(), calJson)}}}]}"""
        server.enqueue(MockResponse().setResponseCode(200).setBody(envelope))

        val profile = service.calibrateLocalEngine(
            model = "deepseek-chat",
            anchorDate = "2026-12-22",
            summaries = emptyList(),
            analyses = emptyList(),
            checkIns = emptyList(),
            recent7dActivities = emptyList(),
            tags = emptyList(),
            currentCalibration = com.sleeppulse.app.domain.model.PersonalCalibrationProfile()
        ).getOrThrow()

        assertTrue(profile.isCustomized)
        assertEquals(20, profile.sleepNeedAdjustMin)
        assertEquals(10.5, profile.caffeineLeadHours, 0.01)
        assertEquals(3.6, profile.bbSlopeFalseHighThreshold, 0.01)
        assertEquals(2, profile.personalSensitivities.size)
        assertEquals("deepseek-chat", profile.calibratedByModel)
    }

    @Test
    fun `Gemini 503 high demand cascades seamlessly across models and skips congested model on next call`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    authToken = "tok-worker-503",
                    provider = AiProvider.GEMINI_WORKER
                )
            },
            retryDelayMs = 0L
        )
        val highDemand503 = """
            {"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}
        """.trimIndent()
        // Attempt 1 (gemini-3.5-flash-lite) -> 503; Attempt 2 (gemini-2.5-flash) -> 404 fast-skip; Attempt 3 (gemini-2.5-flash-lite) -> 200
        server.enqueue(MockResponse().setResponseCode(503).setBody(highDemand503))
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":{"code":404,"message":"not found"}}"""))
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"parts":[{"text":"备用模型恢复成功"}]}}]}"""
            )
        )
        // Follow-up request should immediately jump straight to healthy gemini-2.5-flash-lite (skipping cooled-down 3.5-flash-lite & 2.5-flash)
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"candidates":[{"content":{"parts":[{"text":"第二次直达健康模型"}]}}]}"""
            )
        )

        val result = client.generateContent(
            model = "gemini-3.5-flash-lite",
            systemPrompt = "coach",
            turns = listOf(GeminiTurn("user", "hello"))
        ).getOrThrow()

        assertEquals("备用模型恢复成功", result)
        assertEquals("gemini-2.5-flash-lite · 自动热备", client.lastResolvedModelLabel)
        assertEquals("/v1beta/models/gemini-3.5-flash-lite:generateContent", server.takeRequest().path)
        assertEquals("/v1beta/models/gemini-2.5-flash:generateContent", server.takeRequest().path)
        assertEquals("/v1beta/models/gemini-2.5-flash-lite:generateContent", server.takeRequest().path)

        val second = client.generateContent(
            model = "gemini-3.5-flash-lite",
            systemPrompt = "coach",
            turns = listOf(GeminiTurn("user", "follow-up"))
        ).getOrThrow()
        assertEquals("第二次直达健康模型", second)
        assertEquals("/v1beta/models/gemini-2.5-flash-lite:generateContent", server.takeRequest().path)
    }

    @Test
    fun `Gemini SSE 503 cascades seamlessly to backup model and cross-provider DeepSeek SSE`() = runTest {
        val baseUrl = server.url("/").toString().trimEnd('/')
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = baseUrl,
                    authToken = "tok-sse-503",
                    provider = AiProvider.GEMINI_WORKER
                )
            },
            retryDelayMs = 0L,
            fallbackRoutesProvider = {
                listOf(
                    com.sleeppulse.app.data.remote.AiProviderRoute(
                        provider = AiProvider.DEEPSEEK,
                        baseUrl = "$baseUrl/v1",
                        authToken = "sk-backup-deepseek",
                        preferredModel = "deepseek-chat"
                    )
                )
            }
        )
        // All 12 Gemini models return 503 -> must seamlessly fail over to backup DeepSeek SSE!
        repeat(12) {
            server.enqueue(MockResponse().setResponseCode(503).setBody("""{"error":{"code":503,"message":"busy"}}"""))
        }
        server.enqueue(
            MockResponse().setResponseCode(200)
                .setHeader("Content-Type", "text/event-stream")
                .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"DeepSeek 跨渠道热备接管成功\"}}]}\ndata: [DONE]\n")
        )

        val merged = client.streamGenerateContent(
            model = "gemini-3.5-flash-lite",
            systemPrompt = "coach",
            turns = listOf(GeminiTurn("user", "建议？"))
        ).toList().joinToString("")

        assertEquals("DeepSeek 跨渠道热备接管成功", merged)
        assertTrue(client.lastResolvedModelLabel!!.contains("DeepSeek") && client.lastResolvedModelLabel!!.contains("跨渠道热备"))
    }

    @Test
    fun `all Gemini models returning 503 produces concise Chinese message without raw JSON`() = runTest {
        val client = GeminiProxyClient(
            configProvider = {
                GeminiProxyConfig(
                    baseUrl = server.url("/").toString().trimEnd('/'),
                    authToken = "tok-all-503",
                    provider = AiProvider.GEMINI_WORKER
                )
            },
            retryDelayMs = 0L
        )
        val raw503 = """{"error":{"code":503,"message":"This model is currently experiencing high demand.","status":"UNAVAILABLE"}}"""
        repeat(12) { server.enqueue(MockResponse().setResponseCode(503).setBody(raw503)) }

        val res = client.generateContent(
            model = "gemini-3.5-flash-lite",
            systemPrompt = "coach",
            turns = listOf(GeminiTurn("user", "hi"))
        )
        assertTrue(res.isFailure)
        val msg = res.exceptionOrNull()!!.message!!
        assertTrue("Expected friendly Chinese 503 message, got: $msg", msg.contains("503") && msg.contains("12 个可用模型"))
        assertFalse("Must never dump raw JSON braces into toast: $msg", msg.contains("{") || msg.contains("\"error\""))
    }
}
