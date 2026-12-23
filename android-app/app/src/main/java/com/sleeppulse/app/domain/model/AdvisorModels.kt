package com.sleeppulse.app.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ActionPrescription(
    val category: String, // CAFFEINE_CUTOFF | WORKOUT_CAP | TONIGHT_SLEEP_ACTION
    val title: String,
    val action: String,
    val rationale: String = ""
)

@Serializable
data class ConfirmationOption(
    val label: String,
    @SerialName("mapped_tag_type")
    val mappedTagType: String = "CUSTOM"
)

@Serializable
data class ConfirmationQuestion(
    val question: String,
    val options: List<ConfirmationOption>
)

@Serializable
data class AdvisorDailyReport(
    val wakeDate: String,
    val headline: String,
    val rootCauseAnalysis: String,
    val actionPrescriptions: List<ActionPrescription>,
    val singleConfirmationQuestion: ConfirmationQuestion? = null,
    val answeredOptionLabel: String? = null,
    val medicalSafetyNotice: String? = null,
    val modelUsed: String,
    val evidenceBundleJson: String = "",
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class WeeklyHealthReport(
    val weekEndDate: String, // YYYY-MM-DD (Sunday or latest date of 7d digest)
    val title: String,
    val summaryMarkdown: String,
    val nextWeekGoal: String,
    val modelUsed: String,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class AdvisorChatMessage(
    val id: String,
    val wakeDate: String,
    val role: String, // "USER" or "MODEL"
    val content: String,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class AudioClassificationItem(
    @SerialName("clip_id")
    val clipId: String,
    val speaker: SpeakerLabel,
    @SerialName("sound_type")
    val soundType: SoundType,
    val severity: Int, // 1..5
    val confidence: Float, // 0.0..1.0
    val notes: String = ""
)
