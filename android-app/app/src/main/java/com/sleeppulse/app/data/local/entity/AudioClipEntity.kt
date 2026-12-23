package com.sleeppulse.app.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SoundType
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.WatchContext
import kotlinx.serialization.encodeToString

@Entity(
    tableName = "audio_clips",
    indices = [
        Index(value = ["wakeDate", "startEpochMs"], name = "idx_audio_wake_date_start"),
        Index(value = ["isReferenceSample", "userSpeakerLabel"], name = "idx_audio_reference_speaker"),
        Index(value = ["isPinned", "isReferenceSample", "createdAtEpochMs"], name = "idx_audio_retention")
    ]
)
data class AudioClipEntity(
    @PrimaryKey val id: String,
    val wakeDate: String,
    val startEpochMs: Long,
    val endEpochMs: Long,
    val durationSec: Int,
    val peakDb: Float,
    val avgDb: Float,
    val filePath: String,
    val fileSizeBytes: Long,
    val watchContext: String,
    val userSpeakerLabel: String?,
    val aiSpeakerLabel: String?,
    val aiSoundType: String?,
    val aiSeverity: Int?,
    val aiConfidence: Float?,
    val aiNotes: String?,
    val localSoundType: String? = null,
    val localConfidence: Float? = null,
    val apneaPauseSec: Int? = null,
    val mfccSummaryJson: String = "[]",
    val isPinned: Boolean,
    val isReferenceSample: Boolean,
    val createdAtEpochMs: Long
) {
    fun toDomain(): SnoreClip = SnoreClip(
        id = id, wakeDate = wakeDate, startEpochMs = startEpochMs, endEpochMs = endEpochMs,
        durationSec = durationSec, peakDb = peakDb, avgDb = avgDb, filePath = filePath,
        fileSizeBytes = fileSizeBytes,
        watchContext = runCatching { WatchContext.valueOf(watchContext) }.getOrDefault(WatchContext.UNKNOWN),
        userSpeakerLabel = userSpeakerLabel?.let { runCatching { SpeakerLabel.valueOf(it) }.getOrNull() },
        aiSpeakerLabel = aiSpeakerLabel?.let { runCatching { SpeakerLabel.valueOf(it) }.getOrNull() },
        aiSoundType = aiSoundType?.let { runCatching { SoundType.valueOf(it) }.getOrNull() },
        aiSeverity = aiSeverity, aiConfidence = aiConfidence, aiNotes = aiNotes,
        localSoundType = localSoundType?.let { runCatching { SoundType.valueOf(it) }.getOrNull() },
        localConfidence = localConfidence, apneaPauseSec = apneaPauseSec,
        mfccSummary = decodeOrDefault(mfccSummaryJson, emptyList()),
        isPinned = isPinned, isReferenceSample = isReferenceSample, createdAtEpochMs = createdAtEpochMs
    )

    companion object {
        fun fromDomain(c: SnoreClip): AudioClipEntity = AudioClipEntity(
            id = c.id, wakeDate = c.wakeDate, startEpochMs = c.startEpochMs, endEpochMs = c.endEpochMs,
            durationSec = c.durationSec, peakDb = c.peakDb, avgDb = c.avgDb, filePath = c.filePath,
            fileSizeBytes = c.fileSizeBytes, watchContext = c.watchContext.name,
            userSpeakerLabel = c.userSpeakerLabel?.name, aiSpeakerLabel = c.aiSpeakerLabel?.name,
            aiSoundType = c.aiSoundType?.name, aiSeverity = c.aiSeverity, aiConfidence = c.aiConfidence,
            aiNotes = c.aiNotes, localSoundType = c.localSoundType?.name,
            localConfidence = c.localConfidence, apneaPauseSec = c.apneaPauseSec,
            mfccSummaryJson = roomJson.encodeToString(c.mfccSummary),
            isPinned = c.isPinned, isReferenceSample = c.isReferenceSample,
            createdAtEpochMs = c.createdAtEpochMs
        )
    }
}
