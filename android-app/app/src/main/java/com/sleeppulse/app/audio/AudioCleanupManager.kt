package com.sleeppulse.app.audio

import com.sleeppulse.app.data.local.dao.AudioClipDao
import java.io.File

/**
 * Enforces the 14-day default local audio retention policy while PERMANENTLY preserving:
 * - Starred/pinned clips (`isPinned == true`)
 * - Voiceprint reference clips (`isReferenceSample == true`)
 */
class AudioCleanupManager(
    private val audioClipDao: AudioClipDao
) {
    suspend fun cleanupExpiredClips(
        retentionDays: Int = 14,
        nowEpochMs: Long = System.currentTimeMillis()
    ): Int {
        val cutoffMs = nowEpochMs - retentionDays.coerceAtLeast(1) * 24L * 3600L * 1000L
        val expired = audioClipDao.getExpiredClips(cutoffMs)
        if (expired.isEmpty()) return 0

        for (clip in expired) {
            if (clip.filePath.isNotBlank()) {
                runCatching {
                    val f = File(clip.filePath)
                    if (f.exists()) f.delete()
                }
            }
        }
        audioClipDao.deleteClipsByIds(expired.map { it.id })
        return expired.size
    }
}
