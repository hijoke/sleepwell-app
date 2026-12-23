package com.sleeppulse.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class SpeakerLabel(val displayZh: String) {
    SELF("是我"),
    PARTNER("伴侣"),
    ENVIRONMENT("环境噪音"),
    UNCERTAIN("不确定")
}

@Serializable
enum class SoundType(val displayZh: String) {
    LIGHT_SNORE("轻度打鼾"),
    HEAVY_IRREGULAR_SNORE("重度不规则鼾声"),
    APNEA_PAUSE_GASP("疑似呼吸停顿/喘息"),
    COUGH("咳嗽"),
    BRUXISM("磨牙"),
    TALKING("梦话/交谈"),
    NOISE("环境噪音")
}

@Serializable
enum class WatchContext(val displayZh: String) {
    UNKNOWN("未对齐手表"),
    SLEEP_FIRST_2H("前半夜入睡2h内"),
    SLEEP_LATE_REM("后半夜/REM期"),
    SLEEP_GENERAL("睡眠中段"),
    SLEEP_AROUSAL_TRANSITION("睡眠惊醒过渡"),
    AWAKE_LIKELY_OTHER("手表清醒态(降权)")
}

@Serializable
enum class SnoreSensitivity(
    val displayZh: String,
    val dbAboveFloorThreshold: Float,
    val minAbsoluteDb: Float,
    val descriptionZh: String
) {
    LOW("低（双人同床推荐）", 11.5f, -40.0f, "强近场过滤，优先只录床边较响的本人声源"),
    MEDIUM("中（均衡模式）", 8.0f, -46.0f, "兼顾轻中度打鼾与抗环境底噪"),
    HIGH("高（单人静室推荐）", 5.5f, -52.0f, "捕捉轻度鼾声、咳嗽与呼吸喘息细节")
}

@Serializable
data class SnoreClip(
    val id: String,
    val wakeDate: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationSec: Int,
    val peakDb: Float,
    val avgDb: Float,
    val filePath: String,
    val fileSizeBytes: Long,
    val watchContext: WatchContext = WatchContext.UNKNOWN,
    val userSpeakerLabel: SpeakerLabel? = null,
    val aiSpeakerLabel: SpeakerLabel? = null,
    val aiSoundType: SoundType? = null,
    val aiSeverity: Int? = null,
    val aiConfidence: Float? = null,
    val aiNotes: String? = null,
    // V2.0 on-device DSP + YAMNet + local MFCC speaker features
    val localSoundType: SoundType? = null,
    val localConfidence: Float? = null,
    val apneaPauseSec: Int? = null,
    val mfccSummary: List<Float> = emptyList(),
    val isPinned: Boolean = false,
    val isReferenceSample: Boolean = false,
    val createdAtEpochMs: Long = System.currentTimeMillis()
) {
    val effectiveSpeaker: SpeakerLabel
        get() = userSpeakerLabel ?: aiSpeakerLabel ?: SpeakerLabel.UNCERTAIN

    val effectiveSoundType: SoundType?
        get() = aiSoundType ?: localSoundType

    val isLikelySelfSleepEvent: Boolean
        get() {
            if (userSpeakerLabel == SpeakerLabel.PARTNER || userSpeakerLabel == SpeakerLabel.ENVIRONMENT) return false
            if (userSpeakerLabel == SpeakerLabel.SELF) return true
            if (watchContext == WatchContext.AWAKE_LIKELY_OTHER) return false
            if (aiSpeakerLabel == SpeakerLabel.PARTNER || aiSpeakerLabel == SpeakerLabel.ENVIRONMENT) return false
            return true
        }
}

data class AudioMonitorState(
    val isRunning: Boolean = false,
    val isWaitingDelay: Boolean = false,
    val delayRemainingSec: Int = 0,
    val isRecordingClip: Boolean = false,
    val currentRmsDb: Float = -60f,
    val noiseFloorDb: Float = -55f,
    val recentWaveformLevels: List<Float> = List(32) { 0f },
    val clipsCapturedTonight: Int = 0,
    val yamnetActive: Boolean = false,
    val micSourceLabel: String = "",
    val lastDetectedLabel: String = "",
    val activeWakeDate: String = "",
    val errorMessage: String? = null
)
