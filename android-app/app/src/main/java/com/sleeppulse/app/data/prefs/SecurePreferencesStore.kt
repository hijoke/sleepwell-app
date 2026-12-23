package com.sleeppulse.app.data.prefs

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.sleeppulse.app.data.adapter.GarminRegion
import com.sleeppulse.app.data.remote.AiProvider
import com.sleeppulse.app.domain.model.PersonalCalibrationProfile
import com.sleeppulse.app.domain.model.SnoreSensitivity
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Serializable
enum class ThemeMode(val displayZh: String) {
    AUTO_NIGHT("自动护眼（晚间暗黑）"),
    LIGHT("柔和浅色"),
    DARK("OLED 暗夜")
}

@Serializable
data class AppUserSettings(
    val garminRegion: String = GarminRegion.CN.name,
    val aiProvider: String = AiProvider.GEMINI_WORKER.name,
    val workerBaseUrl: String = "",
    val aiBaseUrl: String = "",
    val advisorModel: String = SecurePreferencesStore.DEFAULT_ADVISOR_MODEL,
    val audioModel: String = SecurePreferencesStore.DEFAULT_AUDIO_MODEL,
    val audioDelayMinutes: Int = 15,
    val audioSensitivity: String = SnoreSensitivity.MEDIUM.name,
    val audioRetentionDays: Int = 14,
    val yamnetEnabled: Boolean = true,
    val maxMonitorHours: Int = 10,
    val themeMode: String = ThemeMode.AUTO_NIGHT.name,
    val autoSyncEnabled: Boolean = true,
    val autoMorningBriefEnabled: Boolean = true,
    val bedtimeReminderEnabled: Boolean = true,
    val caffeineReminderEnabled: Boolean = true,
    val bedtimeLeadMinutes: Int = 30,
    val autoSyncHour: Int = 8,
    val customQuickTags: List<String> = emptyList(),
    val personalCalibration: PersonalCalibrationProfile = PersonalCalibrationProfile(),
    val developerDemoModeEnabled: Boolean = false
)

interface TokenCacheStore {
    fun getGarminRegion(): GarminRegion
    fun getGarminApiKey(): String
    fun getCachedGarminToken(): String?
    fun getCachedGarminTokenExpiryMs(): Long
    fun getCachedGarminTokenRegion(): String?
    fun saveCachedGarminToken(token: String, expiresAtEpochMs: Long, region: GarminRegion)
    fun clearCachedGarminToken()
}

/**
 * Local-first storage splitting non-secret preferences from hardware-backed Android Keystore
 * AES-256-GCM encrypted secrets (zero deprecated security-crypto dependency, zero silent plaintext fallback).
 * Non-secret prefs can be read instantaneously by Alarm Receivers / Glance widgets without waking Keystore.
 */
class SecurePreferencesStore(context: Context) : TokenCacheStore {

    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val appPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(APP_PREFS_NAME, Context.MODE_PRIVATE)
    private val secretPrefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(SECRET_PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    var keystoreHealthy: Boolean = true
        private set

    // ==================== Hardware-Backed AES-256-GCM Secret Storage ====================

    private fun getOrCreateKeystoreKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (ks.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun putSecret(key: String, plain: String) {
        if (plain.isEmpty()) {
            secretPrefs.edit().remove(key).apply()
            return
        }
        runCatching {
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKeystoreKey())
            val iv = cipher.iv
            val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(1 + iv.size + ct.size)
            combined[0] = iv.size.toByte()
            System.arraycopy(iv, 0, combined, 1, iv.size)
            System.arraycopy(ct, 0, combined, 1 + iv.size, ct.size)
            secretPrefs.edit().putString(key, Base64.encodeToString(combined, Base64.NO_WRAP)).apply()
            keystoreHealthy = true
        }.onFailure {
            // Never silently write plaintext secrets to disk!
            keystoreHealthy = false
            throw IllegalStateException("Android Keystore 加密失败，已拒绝明文存储密钥：${it.message}", it)
        }
    }

    private fun getSecret(key: String): String {
        val encoded = secretPrefs.getString(key, null) ?: return ""
        return runCatching {
            val raw = Base64.decode(encoded, Base64.NO_WRAP)
            if (raw.size < 14) return ""
            val ivLen = raw[0].toInt() and 0xFF
            if (raw.size <= 1 + ivLen) return ""
            val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKeystoreKey(), GCMParameterSpec(128, raw, 1, ivLen))
            keystoreHealthy = true
            String(cipher.doFinal(raw, 1 + ivLen, raw.size - 1 - ivLen), Charsets.UTF_8)
        }.getOrElse {
            // Corrupted ciphertext or invalidated Keystore key -> wipe stale blob rather than crashing
            secretPrefs.edit().remove(key).apply()
            keystoreHealthy = false
            ""
        }
    }

    // ==================== Credentials ====================

    override fun getGarminRegion(): GarminRegion =
        runCatching { GarminRegion.valueOf(appPrefs.getString(KEY_GARMIN_REGION, GarminRegion.CN.name)!!) }
            .getOrDefault(GarminRegion.CN)

    fun setGarminRegion(region: GarminRegion) {
        if (getGarminRegion() != region) {
            appPrefs.edit().putString(KEY_GARMIN_REGION, region.name).apply()
            clearCachedGarminToken()
        }
    }

    override fun getGarminApiKey(): String = getSecret(KEY_GARMIN_API_KEY)
    fun setGarminApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        if (getGarminApiKey() != trimmed) {
            putSecret(KEY_GARMIN_API_KEY, trimmed)
            clearCachedGarminToken()
        }
    }

    override fun getCachedGarminToken(): String? = getSecret(KEY_GARMIN_BEARER_TOKEN).takeIf { it.isNotBlank() }
    override fun getCachedGarminTokenExpiryMs(): Long = appPrefs.getLong(KEY_GARMIN_BEARER_EXPIRY, 0L)
    override fun getCachedGarminTokenRegion(): String? = appPrefs.getString(KEY_GARMIN_BEARER_REGION, null)

    override fun saveCachedGarminToken(token: String, expiresAtEpochMs: Long, region: GarminRegion) {
        putSecret(KEY_GARMIN_BEARER_TOKEN, token)
        appPrefs.edit()
            .putLong(KEY_GARMIN_BEARER_EXPIRY, expiresAtEpochMs)
            .putString(KEY_GARMIN_BEARER_REGION, region.name)
            .apply()
    }

    override fun clearCachedGarminToken() {
        secretPrefs.edit().remove(KEY_GARMIN_BEARER_TOKEN).apply()
        appPrefs.edit().remove(KEY_GARMIN_BEARER_EXPIRY).remove(KEY_GARMIN_BEARER_REGION).apply()
    }

    fun getWorkerBaseUrl(): String = appPrefs.getString(KEY_WORKER_BASE_URL, "") ?: ""
    fun setWorkerBaseUrl(url: String) = appPrefs.edit().putString(KEY_WORKER_BASE_URL, url.trim().trimEnd('/')).apply()

    fun getWorkerAuthToken(): String = getSecret(KEY_WORKER_AUTH_TOKEN)
    fun setWorkerAuthToken(token: String) = putSecret(KEY_WORKER_AUTH_TOKEN, token.trim())

    // ==================== Multi-Provider AI Configuration ====================

    fun getAiProvider(): AiProvider =
        AiProvider.fromNameOrDefault(appPrefs.getString(KEY_AI_PROVIDER, AiProvider.GEMINI_WORKER.name))

    fun setAiProvider(provider: AiProvider) =
        appPrefs.edit().putString(KEY_AI_PROVIDER, provider.name).apply()

    fun getProviderBaseUrl(provider: AiProvider = getAiProvider()): String {
        if (provider == AiProvider.GEMINI_WORKER) return getWorkerBaseUrl()
        val stored = appPrefs.getString("${KEY_AI_BASE_URL_PREFIX}${provider.name.lowercase()}", null)
        return if (!stored.isNullOrBlank()) stored else provider.defaultBaseUrl
    }

    fun setProviderBaseUrl(provider: AiProvider, url: String) {
        val clean = url.trim().trimEnd('/')
        if (provider == AiProvider.GEMINI_WORKER) {
            setWorkerBaseUrl(clean)
        } else {
            appPrefs.edit().putString("${KEY_AI_BASE_URL_PREFIX}${provider.name.lowercase()}", clean).apply()
        }
    }

    fun getProviderApiKey(provider: AiProvider = getAiProvider()): String =
        if (provider == AiProvider.GEMINI_WORKER) getWorkerAuthToken()
        else getSecret("${KEY_AI_API_KEY_PREFIX}${provider.name.lowercase()}")

    fun setProviderApiKey(provider: AiProvider, key: String) {
        val clean = key.trim()
        if (provider == AiProvider.GEMINI_WORKER) setWorkerAuthToken(clean)
        else putSecret("${KEY_AI_API_KEY_PREFIX}${provider.name.lowercase()}", clean)
    }

    fun getProviderModel(provider: AiProvider = getAiProvider()): String {
        val stored = appPrefs.getString("${KEY_AI_MODEL_PREFIX}${provider.name.lowercase()}", null)
        if (!stored.isNullOrBlank()) return stored
        if (provider == AiProvider.GEMINI_WORKER || provider == AiProvider.GEMINI_DIRECT) {
            return appPrefs.getString(KEY_ADVISOR_MODEL, provider.defaultModel) ?: provider.defaultModel
        }
        return provider.defaultModel
    }

    fun setProviderModel(provider: AiProvider, model: String) {
        val clean = model.trim().ifEmpty { provider.defaultModel }
        appPrefs.edit().putString("${KEY_AI_MODEL_PREFIX}${provider.name.lowercase()}", clean).apply()
        if (provider == getAiProvider()) {
            appPrefs.edit().putString(KEY_ADVISOR_MODEL, clean).apply()
        }
    }

    fun isAiConfigured(provider: AiProvider = getAiProvider()): Boolean {
        val url = getProviderBaseUrl(provider)
        val key = getProviderApiKey(provider)
        val model = getProviderModel(provider)
        return url.isNotBlank() && key.isNotBlank() && (model.isNotBlank() || provider != AiProvider.CUSTOM_OPENAI)
    }

    /** Returns all OTHER configured providers (non-blank URL + Key) as automatic hot-standby failover routes. */
    fun getConfiguredBackupProviders(exclude: AiProvider = getAiProvider()): List<AiProvider> =
        AiProvider.entries.filter { it != exclude && isAiConfigured(it) }

    // ==================== Non-Secret Preferences ====================

    fun getAdvisorModel(): String = getProviderModel(getAiProvider())
    fun setAdvisorModel(model: String) = setProviderModel(getAiProvider(), model)

    fun getAudioModel(): String = appPrefs.getString(KEY_AUDIO_MODEL, DEFAULT_AUDIO_MODEL) ?: DEFAULT_AUDIO_MODEL
    fun setAudioModel(model: String) = appPrefs.edit().putString(KEY_AUDIO_MODEL, model.trim().ifEmpty { DEFAULT_AUDIO_MODEL }).apply()

    fun getAudioDelayMinutes(): Int = appPrefs.getInt(KEY_AUDIO_DELAY_MIN, 15)
    fun setAudioDelayMinutes(min: Int) = appPrefs.edit().putInt(KEY_AUDIO_DELAY_MIN, min.coerceIn(0, 60)).apply()

    fun getAudioSensitivity(): SnoreSensitivity =
        runCatching { SnoreSensitivity.valueOf(appPrefs.getString(KEY_AUDIO_SENSITIVITY, SnoreSensitivity.MEDIUM.name)!!) }
            .getOrDefault(SnoreSensitivity.MEDIUM)
    fun setAudioSensitivity(s: SnoreSensitivity) = appPrefs.edit().putString(KEY_AUDIO_SENSITIVITY, s.name).apply()

    fun getAudioRetentionDays(): Int = appPrefs.getInt(KEY_AUDIO_RETENTION_DAYS, 14)
    fun setAudioRetentionDays(days: Int) = appPrefs.edit().putInt(KEY_AUDIO_RETENTION_DAYS, days.coerceIn(3, 90)).apply()

    fun isYamnetEnabled(): Boolean = appPrefs.getBoolean(KEY_YAMNET_ENABLED, true)
    fun setYamnetEnabled(enabled: Boolean) = appPrefs.edit().putBoolean(KEY_YAMNET_ENABLED, enabled).apply()

    fun getMaxMonitorHours(): Int = appPrefs.getInt(KEY_MAX_MONITOR_HOURS, 10)
    fun setMaxMonitorHours(h: Int) = appPrefs.edit().putInt(KEY_MAX_MONITOR_HOURS, h.coerceIn(4, 14)).apply()

    fun getThemeMode(): ThemeMode =
        runCatching { ThemeMode.valueOf(appPrefs.getString(KEY_THEME_MODE, ThemeMode.AUTO_NIGHT.name)!!) }
            .getOrDefault(ThemeMode.AUTO_NIGHT)
    fun setThemeMode(mode: ThemeMode) = appPrefs.edit().putString(KEY_THEME_MODE, mode.name).apply()

    fun isAutoSyncEnabled(): Boolean = appPrefs.getBoolean(KEY_AUTO_SYNC_ENABLED, true)
    fun setAutoSyncEnabled(e: Boolean) = appPrefs.edit().putBoolean(KEY_AUTO_SYNC_ENABLED, e).apply()

    fun isAutoMorningBriefEnabled(): Boolean = appPrefs.getBoolean(KEY_AUTO_MORNING_BRIEF, true)
    fun setAutoMorningBriefEnabled(e: Boolean) = appPrefs.edit().putBoolean(KEY_AUTO_MORNING_BRIEF, e).apply()

    fun isBedtimeReminderEnabled(): Boolean = appPrefs.getBoolean(KEY_BEDTIME_REMINDER_ENABLED, true)
    fun setBedtimeReminderEnabled(e: Boolean) = appPrefs.edit().putBoolean(KEY_BEDTIME_REMINDER_ENABLED, e).apply()

    fun isCaffeineReminderEnabled(): Boolean = appPrefs.getBoolean(KEY_CAFFEINE_REMINDER_ENABLED, true)
    fun setCaffeineReminderEnabled(e: Boolean) = appPrefs.edit().putBoolean(KEY_CAFFEINE_REMINDER_ENABLED, e).apply()

    fun getBedtimeLeadMinutes(): Int = appPrefs.getInt(KEY_BEDTIME_LEAD_MIN, 30)
    fun setBedtimeLeadMinutes(m: Int) = appPrefs.edit().putInt(KEY_BEDTIME_LEAD_MIN, m.coerceIn(10, 60)).apply()

    fun getLastCoachBedtimeWindow(): String = appPrefs.getString(KEY_COACH_BEDTIME_WINDOW, DEFAULT_BEDTIME_WINDOW) ?: DEFAULT_BEDTIME_WINDOW
    fun getLastCoachCaffeineCutoff(): String = appPrefs.getString(KEY_COACH_CAFFEINE_CUTOFF, DEFAULT_CAFFEINE_CUTOFF) ?: DEFAULT_CAFFEINE_CUTOFF
    fun getLastCoachTonightTip(): String = appPrefs.getString(KEY_COACH_TONIGHT_TIP, DEFAULT_TONIGHT_TIP) ?: DEFAULT_TONIGHT_TIP

    fun saveCoachScheduleSnapshot(bedtimeWindow: String, caffeineCutoff: String, tonightTip: String? = null) {
        appPrefs.edit().apply {
            if (bedtimeWindow.isNotBlank()) putString(KEY_COACH_BEDTIME_WINDOW, bedtimeWindow.trim())
            if (caffeineCutoff.isNotBlank()) putString(KEY_COACH_CAFFEINE_CUTOFF, caffeineCutoff.trim())
            if (!tonightTip.isNullOrBlank()) putString(KEY_COACH_TONIGHT_TIP, tonightTip.trim())
        }.apply()
    }

    fun getLastNotifiedBriefDate(): String = appPrefs.getString(KEY_LAST_NOTIFIED_BRIEF_DATE, "") ?: ""
    fun setLastNotifiedBriefDate(d: String) = appPrefs.edit().putString(KEY_LAST_NOTIFIED_BRIEF_DATE, d).apply()

    fun getAutoSyncHour(): Int = appPrefs.getInt(KEY_AUTO_SYNC_HOUR, 8)
    fun setAutoSyncHour(h: Int) = appPrefs.edit().putInt(KEY_AUTO_SYNC_HOUR, h.coerceIn(5, 12)).apply()

    fun getCustomQuickTags(): List<String> =
        appPrefs.getString(KEY_CUSTOM_QUICK_TAGS, null)?.let { runCatching { json.decodeFromString<List<String>>(it) }.getOrNull() } ?: emptyList()
    fun setCustomQuickTags(tags: List<String>) {
        val clean = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12)
        appPrefs.edit().putString(KEY_CUSTOM_QUICK_TAGS, json.encodeToString(clean)).apply()
    }

    fun isDeveloperDemoModeEnabled(): Boolean = appPrefs.getBoolean(KEY_DEMO_MODE, false)
    fun setDeveloperDemoModeEnabled(e: Boolean) = appPrefs.edit().putBoolean(KEY_DEMO_MODE, e).apply()

    fun getPersonalCalibration(): PersonalCalibrationProfile =
        appPrefs.getString(KEY_PERSONAL_CALIBRATION, null)
            ?.let { runCatching { json.decodeFromString<PersonalCalibrationProfile>(it).sanitized() }.getOrNull() }
            ?: PersonalCalibrationProfile()

    fun savePersonalCalibration(profile: PersonalCalibrationProfile) {
        appPrefs.edit().putString(KEY_PERSONAL_CALIBRATION, json.encodeToString(profile.sanitized())).apply()
    }

    fun resetPersonalCalibration() {
        appPrefs.edit().remove(KEY_PERSONAL_CALIBRATION).apply()
    }

    fun getLastSyncEpochMs(): Long = appPrefs.getLong(KEY_LAST_SYNC_EPOCH, 0L)
    fun setLastSyncEpochMs(ms: Long) = appPrefs.edit().putLong(KEY_LAST_SYNC_EPOCH, ms).apply()

    fun getLastMonitorSummary(): String = appPrefs.getString(KEY_LAST_MONITOR_SUMMARY, "") ?: ""
    fun setLastMonitorSummary(summary: String) = appPrefs.edit().putString(KEY_LAST_MONITOR_SUMMARY, summary).apply()

    fun exportNonSecretSettings(): AppUserSettings = AppUserSettings(
        garminRegion = getGarminRegion().name,
        aiProvider = getAiProvider().name,
        workerBaseUrl = getWorkerBaseUrl(),
        aiBaseUrl = getProviderBaseUrl(getAiProvider()),
        advisorModel = getAdvisorModel(), audioModel = getAudioModel(),
        audioDelayMinutes = getAudioDelayMinutes(), audioSensitivity = getAudioSensitivity().name,
        audioRetentionDays = getAudioRetentionDays(), yamnetEnabled = isYamnetEnabled(),
        maxMonitorHours = getMaxMonitorHours(), themeMode = getThemeMode().name,
        autoSyncEnabled = isAutoSyncEnabled(), autoMorningBriefEnabled = isAutoMorningBriefEnabled(),
        bedtimeReminderEnabled = isBedtimeReminderEnabled(), caffeineReminderEnabled = isCaffeineReminderEnabled(),
        bedtimeLeadMinutes = getBedtimeLeadMinutes(), autoSyncHour = getAutoSyncHour(),
        customQuickTags = getCustomQuickTags(), personalCalibration = getPersonalCalibration(),
        developerDemoModeEnabled = isDeveloperDemoModeEnabled()
    )

    fun importNonSecretSettings(s: AppUserSettings) {
        runCatching { GarminRegion.valueOf(s.garminRegion) }.getOrNull()?.let { setGarminRegion(it) }
        val provider = AiProvider.fromNameOrDefault(s.aiProvider)
        setAiProvider(provider)
        if (s.workerBaseUrl.isNotBlank()) setWorkerBaseUrl(s.workerBaseUrl)
        if (s.aiBaseUrl.isNotBlank() && provider != AiProvider.GEMINI_WORKER) setProviderBaseUrl(provider, s.aiBaseUrl)
        setProviderModel(provider, s.advisorModel)
        setAudioModel(s.audioModel)
        setAudioDelayMinutes(s.audioDelayMinutes)
        runCatching { SnoreSensitivity.valueOf(s.audioSensitivity) }.getOrNull()?.let { setAudioSensitivity(it) }
        setAudioRetentionDays(s.audioRetentionDays)
        setYamnetEnabled(s.yamnetEnabled)
        setMaxMonitorHours(s.maxMonitorHours)
        runCatching { ThemeMode.valueOf(s.themeMode) }.getOrNull()?.let { setThemeMode(it) }
        setAutoSyncEnabled(s.autoSyncEnabled)
        setAutoMorningBriefEnabled(s.autoMorningBriefEnabled)
        setBedtimeReminderEnabled(s.bedtimeReminderEnabled)
        setCaffeineReminderEnabled(s.caffeineReminderEnabled)
        setBedtimeLeadMinutes(s.bedtimeLeadMinutes)
        setAutoSyncHour(s.autoSyncHour)
        setCustomQuickTags(s.customQuickTags)
        if (s.personalCalibration.isCustomized) savePersonalCalibration(s.personalCalibration)
        setDeveloperDemoModeEnabled(s.developerDemoModeEnabled)
    }

    companion object {
        const val DEFAULT_ADVISOR_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_AUDIO_MODEL = "gemini-3.5-flash-lite"
        const val DEFAULT_BEDTIME_WINDOW = "22:45 - 23:15"
        const val DEFAULT_CAFFEINE_CUTOFF = "14:00 前"
        const val DEFAULT_TONIGHT_TIP = "睡前 30 分钟放下手机、调暗卧室灯光，保持卧室微凉更好入睡。"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "sleepwell_aes256_gcm_master"
        private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val APP_PREFS_NAME = "sleepwell_app_prefs"
        private const val SECRET_PREFS_NAME = "sleepwell_secret_vault"

        private const val KEY_GARMIN_REGION = "garmin_region"
        private const val KEY_GARMIN_API_KEY = "garmin_api_key"
        private const val KEY_GARMIN_BEARER_TOKEN = "garmin_bearer_token"
        private const val KEY_GARMIN_BEARER_EXPIRY = "garmin_bearer_expiry"
        private const val KEY_GARMIN_BEARER_REGION = "garmin_bearer_region"
        private const val KEY_AI_PROVIDER = "ai_provider"
        private const val KEY_AI_BASE_URL_PREFIX = "ai_base_url_"
        private const val KEY_AI_API_KEY_PREFIX = "ai_api_key_"
        private const val KEY_AI_MODEL_PREFIX = "ai_model_"
        private const val KEY_WORKER_BASE_URL = "worker_base_url"
        private const val KEY_WORKER_AUTH_TOKEN = "worker_auth_token"
        private const val KEY_ADVISOR_MODEL = "advisor_model"
        private const val KEY_AUDIO_MODEL = "audio_model"
        private const val KEY_AUDIO_DELAY_MIN = "audio_delay_min"
        private const val KEY_AUDIO_SENSITIVITY = "audio_sensitivity"
        private const val KEY_AUDIO_RETENTION_DAYS = "audio_retention_days"
        private const val KEY_YAMNET_ENABLED = "yamnet_enabled"
        private const val KEY_MAX_MONITOR_HOURS = "max_monitor_hours"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_AUTO_SYNC_ENABLED = "auto_sync_enabled"
        private const val KEY_AUTO_MORNING_BRIEF = "auto_morning_brief_enabled"
        private const val KEY_BEDTIME_REMINDER_ENABLED = "bedtime_reminder_enabled"
        private const val KEY_CAFFEINE_REMINDER_ENABLED = "caffeine_reminder_enabled"
        private const val KEY_BEDTIME_LEAD_MIN = "bedtime_lead_min"
        private const val KEY_COACH_BEDTIME_WINDOW = "coach_bedtime_window"
        private const val KEY_COACH_CAFFEINE_CUTOFF = "coach_caffeine_cutoff"
        private const val KEY_COACH_TONIGHT_TIP = "coach_tonight_tip"
        private const val KEY_LAST_NOTIFIED_BRIEF_DATE = "last_notified_brief_date"
        private const val KEY_AUTO_SYNC_HOUR = "auto_sync_hour"
        private const val KEY_CUSTOM_QUICK_TAGS = "custom_quick_tags"
        private const val KEY_PERSONAL_CALIBRATION = "personal_calibration_profile"
        private const val KEY_DEMO_MODE = "developer_demo_mode"
        private const val KEY_LAST_SYNC_EPOCH = "last_sync_epoch"
        private const val KEY_LAST_MONITOR_SUMMARY = "last_night_monitor_summary"
    }
}
