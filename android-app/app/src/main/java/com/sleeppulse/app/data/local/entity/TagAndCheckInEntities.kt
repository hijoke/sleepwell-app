package com.sleeppulse.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleeppulse.app.domain.model.MicroTag
import com.sleeppulse.app.domain.model.StandardTagType
import com.sleeppulse.app.domain.model.SubjectiveCheckIn
import com.sleeppulse.app.domain.model.TagSource

@Entity(
    tableName = "micro_tags",
    indices = [
        Index(value = ["date"], name = "idx_micro_tags_date"),
        Index(value = ["eventEpochMs"], name = "idx_micro_tags_epoch"),
        Index(value = ["tagType", "date"], name = "idx_micro_tags_type_date")
    ]
)
data class MicroTagEntity(
    @PrimaryKey
    val id: String,
    val date: String,
    val eventTime: String?,
    val eventEpochMs: Long,
    val tagType: String,
    val displayLabel: String,
    val rawText: String,
    val source: String,
    val createdAtEpochMs: Long
) {
    fun toDomain(): MicroTag = MicroTag(
        id = id,
        date = date,
        eventTime = eventTime,
        eventEpochMs = eventEpochMs,
        tagType = runCatching { StandardTagType.valueOf(tagType) }.getOrDefault(StandardTagType.CUSTOM),
        displayLabel = displayLabel,
        rawText = rawText,
        source = runCatching { TagSource.valueOf(source) }.getOrDefault(TagSource.NATURAL_LANGUAGE),
        createdAtEpochMs = createdAtEpochMs
    )

    companion object {
        fun fromDomain(tag: MicroTag): MicroTagEntity = MicroTagEntity(
            id = tag.id,
            date = tag.date,
            eventTime = tag.eventTime,
            eventEpochMs = tag.eventEpochMs,
            tagType = tag.tagType.name,
            displayLabel = tag.displayLabel,
            rawText = tag.rawText,
            source = tag.source.name,
            createdAtEpochMs = tag.createdAtEpochMs
        )
    }
}

@Entity(tableName = "subjective_checkins")
data class SubjectiveCheckInEntity(
    @PrimaryKey
    val wakeDate: String,
    val score: Int,
    val note: String?,
    val recordedAtEpochMs: Long
) {
    fun toDomain(): SubjectiveCheckIn = SubjectiveCheckIn(
        wakeDate = wakeDate,
        score = score,
        note = note,
        recordedAtEpochMs = recordedAtEpochMs
    )

    companion object {
        fun fromDomain(item: SubjectiveCheckIn): SubjectiveCheckInEntity = SubjectiveCheckInEntity(
            wakeDate = item.wakeDate,
            score = item.score,
            note = item.note,
            recordedAtEpochMs = item.recordedAtEpochMs
        )
    }
}
