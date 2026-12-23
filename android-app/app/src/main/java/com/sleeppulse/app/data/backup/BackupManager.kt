package com.sleeppulse.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.room.withTransaction
import com.sleeppulse.app.data.local.SleepPulseDatabase
import com.sleeppulse.app.data.local.entity.ActivityEntity
import com.sleeppulse.app.data.local.entity.AdvisorChatEntity
import com.sleeppulse.app.data.local.entity.AdvisorReportEntity
import com.sleeppulse.app.data.local.entity.AudioClipEntity
import com.sleeppulse.app.data.local.entity.DailyAnalysisEntity
import com.sleeppulse.app.data.local.entity.DailyHealthEntity
import com.sleeppulse.app.data.local.entity.MicroTagEntity
import com.sleeppulse.app.data.local.entity.SubjectiveCheckInEntity
import com.sleeppulse.app.data.prefs.AppUserSettings
import com.sleeppulse.app.data.prefs.SecurePreferencesStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class ExportedBackupFile(
    val file: File,
    val shareUri: Uri,
    val mimeType: String,
    val fileName: String
)

/**
 * Local-first backup & migration manager with ZIP-bomb size caps (30 MiB) and
 * atomic SQLite transaction restores. Deliberately strips API keys & auth tokens.
 */
class BackupManager(
    private val context: Context,
    private val database: SleepPulseDatabase,
    private val prefs: SecurePreferencesStore
) {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }
    private val timestampFmt = DateTimeFormatter.ofPattern("yyyyMMdd_HHmm")

    suspend fun buildBackupBundle(): SleepPulseBackupBundle = withContext(Dispatchers.IO) {
        SleepPulseBackupBundle(
            schemaVersion = 2,
            exportedAtEpochMs = System.currentTimeMillis(),
            settings = prefs.exportNonSecretSettings(),
            dailyHealthRecords = database.healthDao().getAllDailyRecords().map { it.toDomain() },
            activities = database.healthDao().getAllActivities().map { it.toDomain() },
            audioClips = database.audioClipDao().getAllClips().map { it.toDomain() },
            microTags = database.microTagDao().getAllTags().map { it.toDomain() },
            subjectiveCheckIns = database.microTagDao().getAllCheckIns().map { it.toDomain() },
            dailyAnalyses = database.analysisAndAdvisorDao().getAllAnalyses().map { it.toDomain() },
            advisorReports = database.analysisAndAdvisorDao().getAllReports().map { it.toDomain() },
            advisorChatMessages = database.analysisAndAdvisorDao().getAllChatMessages().map { it.toDomain() }
        )
    }

    suspend fun exportBackup(asZip: Boolean): Result<ExportedBackupFile> = withContext(Dispatchers.IO) {
        runCatching {
            val bundle = buildBackupBundle()
            val exportDir = File(context.cacheDir, "backups").apply { mkdirs() }
            val stamp = LocalDateTime.now().format(timestampFmt)
            val fileName = "Sleepwell_Backup_${stamp}.${if (asZip) "zip" else "json"}"
            val outFile = File(exportDir, fileName)

            if (asZip) {
                ZipOutputStream(FileOutputStream(outFile)).use { zos ->
                    zos.putNextEntry(ZipEntry("sleeppulse_data.json"))
                    zos.write(serializeBundleToJson(bundle).toByteArray(Charsets.UTF_8))
                    zos.closeEntry()
                    bundle.settings?.let { settings ->
                        zos.putNextEntry(ZipEntry("settings.json"))
                        zos.write(json.encodeToString(settings).toByteArray(Charsets.UTF_8))
                        zos.closeEntry()
                    }
                }
            } else {
                outFile.writeText(serializeBundleToJson(bundle), Charsets.UTF_8)
            }

            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", outFile)
            ExportedBackupFile(outFile, uri, if (asZip) "application/zip" else "application/json", fileName)
        }
    }

    suspend fun importFromUri(uri: Uri): Result<BackupImportSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val stream = context.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选备份文件")
            stream.use { restoreBundle(parseBackupBytes(readStreamBounded(it, MAX_BACKUP_BYTES))) }
        }
    }

    suspend fun restoreBundle(bundle: SleepPulseBackupBundle): BackupImportSummary = withContext(Dispatchers.IO) {
        database.withTransaction {
            if (bundle.dailyHealthRecords.isNotEmpty()) {
                database.healthDao().upsertDailyRecords(bundle.dailyHealthRecords.map { DailyHealthEntity.fromDomain(it) })
            }
            if (bundle.activities.isNotEmpty()) {
                database.healthDao().upsertActivities(bundle.activities.map { ActivityEntity.fromDomain(it) })
            }
            if (bundle.audioClips.isNotEmpty()) {
                database.audioClipDao().upsertClips(bundle.audioClips.map { AudioClipEntity.fromDomain(it) })
            }
            if (bundle.microTags.isNotEmpty()) {
                database.microTagDao().upsertTags(bundle.microTags.map { MicroTagEntity.fromDomain(it) })
            }
            if (bundle.subjectiveCheckIns.isNotEmpty()) {
                database.microTagDao().upsertCheckIns(bundle.subjectiveCheckIns.map { SubjectiveCheckInEntity.fromDomain(it) })
            }
            if (bundle.dailyAnalyses.isNotEmpty()) {
                database.analysisAndAdvisorDao().upsertAnalyses(bundle.dailyAnalyses.map { DailyAnalysisEntity.fromDomain(it) })
            }
            if (bundle.advisorReports.isNotEmpty()) {
                database.analysisAndAdvisorDao().upsertReports(bundle.advisorReports.map { AdvisorReportEntity.fromDomain(it) })
            }
            if (bundle.advisorChatMessages.isNotEmpty()) {
                database.analysisAndAdvisorDao().upsertChatMessages(bundle.advisorChatMessages.map { AdvisorChatEntity.fromDomain(it) })
            }
        }
        bundle.settings?.let { prefs.importNonSecretSettings(it) }

        BackupImportSummary(
            healthRecordsCount = bundle.dailyHealthRecords.size,
            activitiesCount = bundle.activities.size,
            audioClipsCount = bundle.audioClips.size,
            microTagsCount = bundle.microTags.size,
            reportsCount = bundle.advisorReports.size,
            settingsRestored = bundle.settings != null
        )
    }

    fun serializeBundleToJson(bundle: SleepPulseBackupBundle): String = json.encodeToString(bundle)

    fun parseBackupBytes(bytes: ByteArray): SleepPulseBackupBundle {
        require(bytes.size <= MAX_BACKUP_BYTES) { "备份文件超过 30 MB 安全上限" }
        val isZip = bytes.size >= 4 &&
            bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte() &&
            bytes[2] == 0x03.toByte() && bytes[3] == 0x04.toByte()
        if (!isZip) return json.decodeFromString(String(bytes, Charsets.UTF_8))

        var dataJson: String? = null
        var settingsJson: String? = null
        var totalUncompressed = 0
        ZipInputStream(BufferedInputStream(bytes.inputStream())).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val remaining = (MAX_BACKUP_BYTES - totalUncompressed).coerceAtLeast(1)
                    val entryBytes = readStreamBounded(zis, remaining)
                    totalUncompressed += entryBytes.size
                    val content = String(entryBytes, Charsets.UTF_8)
                    when {
                        entry.name.endsWith("sleeppulse_data.json") -> dataJson = content
                        entry.name.endsWith("settings.json") -> settingsJson = content
                        entry.name.endsWith(".json") && dataJson == null -> dataJson = content
                    }
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val bundle = dataJson?.let { json.decodeFromString<SleepPulseBackupBundle>(it) }
            ?: throw IllegalArgumentException("ZIP 压缩包中未找到有效的佳眠 Sleepwell 数据 JSON 文件")
        val settingsOverride = settingsJson?.let { runCatching { json.decodeFromString<AppUserSettings>(it) }.getOrNull() }
        return if (bundle.settings == null && settingsOverride != null) bundle.copy(settings = settingsOverride) else bundle
    }

    private fun readStreamBounded(input: InputStream, maxBytes: Int): ByteArray {
        val baos = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0
        while (true) {
            val n = input.read(buf)
            if (n <= 0) break
            total += n
            if (total > maxBytes) throw IllegalArgumentException("备份文件解压体积超过安全上限（30 MB），已中止读取")
            baos.write(buf, 0, n)
        }
        return baos.toByteArray()
    }

    companion object {
        private const val MAX_BACKUP_BYTES = 30 * 1024 * 1024
    }
}
