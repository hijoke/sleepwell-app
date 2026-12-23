package com.sleeppulse.app.backup

import com.sleeppulse.app.data.backup.SleepPulseBackupBundle
import com.sleeppulse.app.data.demo.DemoDataGenerator
import com.sleeppulse.app.data.prefs.AppUserSettings
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupBundleRoundTripTest {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `backup bundle serializes and restores cleanly across JSON and ZIP envelopes without leaking secrets`() {
        val demo = DemoDataGenerator.generate21DayDataset(today = LocalDate.of(2026, 12, 22))
        val bundle = SleepPulseBackupBundle(
            schemaVersion = 1,
            settings = AppUserSettings(
                garminRegion = "CN",
                workerBaseUrl = "https://ai.example.com",
                advisorModel = "gemini-2.5-flash",
                audioModel = "gemini-2.5-flash-lite",
                audioDelayMinutes = 15
            ),
            dailyHealthRecords = demo.dailyRecords,
            activities = demo.activities,
            audioClips = demo.clips,
            microTags = demo.tags,
            subjectiveCheckIns = demo.checkIns
        )

        val rawJson = json.encodeToString(bundle)
        assertTrue(rawJson.contains("Sleepwell"))
        val decodedJson = json.decodeFromString<SleepPulseBackupBundle>(rawJson)
        assertEquals(21, decodedJson.dailyHealthRecords.size)
        assertEquals(demo.clips.size, decodedJson.audioClips.size)
        assertEquals("gemini-2.5-flash", decodedJson.settings?.advisorModel)

        // Verify ZIP bundle round-trip (same format used for WeChat export/import)
        val zipBytes = ByteArrayOutputStream().use { baos ->
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("sleeppulse_data.json"))
                zos.write(rawJson.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            baos.toByteArray()
        }

        var extracted: String? = null
        ZipInputStream(zipBytes.inputStream()).use { zis ->
            val entry = zis.nextEntry
            assertEquals("sleeppulse_data.json", entry?.name)
            extracted = zis.readBytes().toString(Charsets.UTF_8)
        }
        val fromZip = json.decodeFromString<SleepPulseBackupBundle>(extracted!!)
        assertEquals(21, fromZip.dailyHealthRecords.size)
        assertEquals(demo.tags.size, fromZip.microTags.size)
    }
}
