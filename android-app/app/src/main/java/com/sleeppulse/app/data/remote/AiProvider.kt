package com.sleeppulse.app.data.remote

import kotlinx.serialization.Serializable

/**
 * Supported AI backends for Sleepwell coaching, weekly reviews, and multimodal audio audit.
 * - Gemini Worker / Direct natively support multimodal `.m4a` audio + structured JSON + SSE streaming.
 * - OpenAI / DeepSeek / Qwen / MiniMax / Custom use the OpenAI Chat Completions + SSE protocol
 *   (snore detection still runs 100% offline on-device via YAMNet LiteRT + 512-FFT DSP + MFCC).
 */
@Serializable
enum class AiProvider(
    val displayZh: String,
    val shortZh: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val presetModels: List<String>,
    val supportsMultimodalAudio: Boolean,
    val usesOpenAiProtocol: Boolean,
    val keyLabelZh: String,
    val baseUrlLabelZh: String,
    val baseUrlPlaceholder: String,
    val helperTipZh: String
) {
    GEMINI_WORKER(
        displayZh = "Gemini · Cloudflare 代理（推荐）",
        shortZh = "Gemini 代理",
        defaultBaseUrl = "",
        defaultModel = "gemini-2.5-flash",
        presetModels = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-3.6-flash",
            "gemini-3.8-flash",
            "gemini-2.5-pro"
        ),
        supportsMultimodalAudio = true,
        usesOpenAiProtocol = false,
        keyLabelZh = "Worker X-App-Auth-Token",
        baseUrlLabelZh = "Cloudflare Worker 地址（HTTPS）",
        baseUrlPlaceholder = "https://sleepwell-proxy.your-subdomain.workers.dev",
        helperTipZh = "国内直连稳定、支持云端听鼾声复核；遇到高峰 503/429 时会自动无缝切换同系列全部可用模型。"
    ),
    GEMINI_DIRECT(
        displayZh = "Google Gemini 官方直连",
        shortZh = "Gemini 直连",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultModel = "gemini-2.5-flash",
        presetModels = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-3.5-flash-lite",
            "gemini-3.6-flash",
            "gemini-3.8-flash",
            "gemini-2.5-pro"
        ),
        supportsMultimodalAudio = true,
        usesOpenAiProtocol = false,
        keyLabelZh = "Google AI Studio API Key",
        baseUrlLabelZh = "Gemini API Base URL",
        baseUrlPlaceholder = "https://generativelanguage.googleapis.com",
        helperTipZh = "填写自己的 Google AI Studio Key，原生支持听鼾声音频与全模型自动热备切换。"
    ),
    DEEPSEEK(
        displayZh = "DeepSeek 深度求索",
        shortZh = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-chat",
        presetModels = listOf("deepseek-chat", "deepseek-reasoner"),
        supportsMultimodalAudio = false,
        usesOpenAiProtocol = true,
        keyLabelZh = "DeepSeek API Key (sk-...)",
        baseUrlLabelZh = "DeepSeek 接口地址",
        baseUrlPlaceholder = "https://api.deepseek.com/v1",
        helperTipZh = "国内直连、中文归因细腻且性价比极高；鼾声已由本地 YAMNet 神经网络离线识别。"
    ),
    QWEN(
        displayZh = "通义千问 Qwen（阿里云百炼）",
        shortZh = "通义千问",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-plus",
        presetModels = listOf("qwen-plus", "qwen3.7-plus", "qwen3.8-flash", "qwen-turbo"),
        supportsMultimodalAudio = false,
        usesOpenAiProtocol = true,
        keyLabelZh = "阿里云百炼 DashScope Key (sk-...)",
        baseUrlLabelZh = "DashScope 兼容地址（海外可换 dashscope-intl）",
        baseUrlPlaceholder = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        helperTipZh = "阿里云国内直连低延迟，新用户常含免费额度；支持自由填写任意 Qwen 模型名。"
    ),
    MINIMAX(
        displayZh = "MiniMax 开放平台",
        shortZh = "MiniMax",
        defaultBaseUrl = "https://api.minimaxi.com/v1",
        defaultModel = "MiniMax-M4",
        presetModels = listOf("MiniMax-M4", "MiniMax-M4-Highspeed", "MiniMax-M3.1-Flash", "MiniMax-M2.7"),
        supportsMultimodalAudio = false,
        usesOpenAiProtocol = true,
        keyLabelZh = "MiniMax API Key",
        baseUrlLabelZh = "MiniMax 接口地址（海外账号改 api.minimax.io/v1）",
        baseUrlPlaceholder = "https://api.minimaxi.com/v1",
        helperTipZh = "国内直连、语气自然贴心，客户端自动过滤 <think> 思考过程只展示清晰建议。"
    ),
    OPENAI(
        displayZh = "OpenAI (GPT)",
        shortZh = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        presetModels = listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-5-mini"),
        supportsMultimodalAudio = false,
        usesOpenAiProtocol = true,
        keyLabelZh = "OpenAI API Key (sk-...)",
        baseUrlLabelZh = "OpenAI 接口地址（可填合规中转站）",
        baseUrlPlaceholder = "https://api.openai.com/v1",
        helperTipZh = "兼容 OpenAI 官方接口与各类中转网关，JSON 结构化报告极其稳定。"
    ),
    CUSTOM_OPENAI(
        displayZh = "自定义 OpenAI 兼容接口",
        shortZh = "自定义 API",
        defaultBaseUrl = "",
        defaultModel = "",
        presetModels = emptyList(),
        supportsMultimodalAudio = false,
        usesOpenAiProtocol = true,
        keyLabelZh = "API Key (Bearer Token)",
        baseUrlLabelZh = "自定义 OpenAI 兼容 Base URL（以 /v1 结尾）",
        baseUrlPlaceholder = "https://api.siliconflow.cn/v1",
        helperTipZh = "支持硅基流动、OpenRouter、Kimi、智谱 GLM、One-API 或局域网 Ollama 等所有兼容服务。"
    );

    companion object {
        fun fromNameOrDefault(name: String?): AiProvider =
            entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: GEMINI_WORKER
    }
}
