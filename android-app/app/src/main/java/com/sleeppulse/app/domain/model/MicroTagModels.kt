package com.sleeppulse.app.domain.model

import kotlinx.serialization.Serializable

@Serializable
enum class StandardTagType(val defaultLabelZh: String) {
    CAFFEINE("咖啡因"),
    ALCOHOL("饮酒"),
    LATE_HEAVY_MEAL("宵夜/吃撑"),
    LATE_WORKOUT("晚间运动"),
    PILLOW_CHANGE("换枕头/调高度"),
    NASAL_CONGESTION_DRY("鼻塞/干燥"),
    MENTAL_OVERLOAD("脑力过载"),
    NECK_STIFF_DRY_MOUTH("肩颈紧/口干"),
    CUSTOM("自定义")
}

@Serializable
enum class TagSource {
    QUICK_PILL,
    NATURAL_LANGUAGE,
    AI_CONFIRMATION
}

@Serializable
data class MicroTag(
    val id: String,
    val date: String,          // YYYY-MM-DD
    val eventTime: String?,    // HH:mm or null if unspecified
    val eventEpochMs: Long,
    val tagType: StandardTagType,
    val displayLabel: String,
    val rawText: String,
    val source: TagSource,
    val createdAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class SubjectiveCheckIn(
    val wakeDate: String,
    val score: Int, // 1..5 (1=头沉困倦 -> 5=精力充沛)
    val note: String? = null,
    val recordedAtEpochMs: Long = System.currentTimeMillis()
) {
    companion object {
        fun labelForScore(score: Int): String = when (score) {
            1 -> "头沉困倦"
            2 -> "略显疲惫"
            3 -> "状态平平"
            4 -> "清醒轻快"
            5 -> "精力充沛"
            else -> "未记录"
        }
    }
}
