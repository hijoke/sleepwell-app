package com.sleeppulse.app.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.sleeppulse.app.data.local.entity.AudioClipEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AudioClipDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClip(clip: AudioClipEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClips(clips: List<AudioClipEntity>)

    @Query("SELECT * FROM audio_clips WHERE wakeDate = :wakeDate ORDER BY startEpochMs ASC")
    fun observeClipsForDate(wakeDate: String): Flow<List<AudioClipEntity>>

    @Query("SELECT * FROM audio_clips WHERE wakeDate = :wakeDate ORDER BY startEpochMs ASC")
    suspend fun getClipsForDate(wakeDate: String): List<AudioClipEntity>

    @Query("SELECT * FROM audio_clips WHERE wakeDate BETWEEN :fromDate AND :toDate ORDER BY startEpochMs ASC")
    suspend fun getClipsInDateRange(fromDate: String, toDate: String): List<AudioClipEntity>

    @Query("SELECT * FROM audio_clips ORDER BY startEpochMs DESC LIMIT :limit")
    fun observeRecentClips(limit: Int = 80): Flow<List<AudioClipEntity>>

    @Query("SELECT * FROM audio_clips ORDER BY startEpochMs ASC")
    suspend fun getAllClips(): List<AudioClipEntity>

    @Query(
        """
        SELECT * FROM audio_clips
        WHERE userSpeakerLabel = :speakerLabel
        ORDER BY isReferenceSample DESC, createdAtEpochMs DESC
        LIMIT :limit
        """
    )
    suspend fun getReferenceClipsForSpeaker(speakerLabel: String, limit: Int = 2): List<AudioClipEntity>

    @Query(
        """
        UPDATE audio_clips
        SET userSpeakerLabel = :speakerLabel,
            isReferenceSample = CASE WHEN :markAsRef = 1 THEN 1 ELSE isReferenceSample END
        WHERE id = :clipId
        """
    )
    suspend fun updateUserSpeakerLabel(clipId: String, speakerLabel: String?, markAsRef: Boolean)

    @Query("UPDATE audio_clips SET isPinned = :pinned WHERE id = :clipId")
    suspend fun updatePinned(clipId: String, pinned: Boolean)

    @Query("UPDATE audio_clips SET isReferenceSample = :isRef WHERE id = :clipId")
    suspend fun updateReferenceSample(clipId: String, isRef: Boolean)

    @Query(
        """
        UPDATE audio_clips
        SET aiSpeakerLabel = :speaker,
            aiSoundType = :soundType,
            aiSeverity = :severity,
            aiConfidence = :confidence,
            aiNotes = :notes
        WHERE id = :clipId
        """
    )
    suspend fun updateAiClassification(
        clipId: String,
        speaker: String,
        soundType: String,
        severity: Int,
        confidence: Float,
        notes: String?
    )

    @Query("SELECT * FROM audio_clips WHERE isPinned = 0 AND isReferenceSample = 0 AND createdAtEpochMs < :cutoffEpochMs")
    suspend fun getExpiredClips(cutoffEpochMs: Long): List<AudioClipEntity>

    @Query("DELETE FROM audio_clips WHERE id IN (:ids)")
    suspend fun deleteClipsByIds(ids: List<String>)

    @Query("DELETE FROM audio_clips WHERE id LIKE 'demo_%'")
    suspend fun deleteDemoClips()

    @Query("DELETE FROM audio_clips")
    suspend fun clearAllClips()
}
