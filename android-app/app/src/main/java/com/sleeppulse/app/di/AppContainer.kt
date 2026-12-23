package com.sleeppulse.app.di

import android.content.Context
import com.sleeppulse.app.audio.AudioCleanupManager
import com.sleeppulse.app.audio.AudioClipPlayer
import com.sleeppulse.app.data.adapter.GarminApiClient
import com.sleeppulse.app.data.adapter.GarminPersonalApiAdapter
import com.sleeppulse.app.data.backup.BackupManager
import com.sleeppulse.app.data.local.SleepPulseDatabase
import com.sleeppulse.app.data.prefs.SecurePreferencesStore
import com.sleeppulse.app.data.remote.GeminiAdvisorService
import com.sleeppulse.app.data.remote.GeminiProxyClient
import com.sleeppulse.app.data.repository.SleepPulseRepository
import com.sleeppulse.app.engine.DeterministicAnalysisEngine
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Lightweight manual DI container with a single shared HTTP/2 OkHttpClient pool. */
class AppContainer(context: Context) {
    val appContext: Context = context.applicationContext

    val sharedHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(60, TimeUnit.SECONDS)
            .readTimeout(105, TimeUnit.SECONDS)
            .build()
    }

    val prefs: SecurePreferencesStore by lazy { SecurePreferencesStore(appContext) }
    val database: SleepPulseDatabase by lazy { SleepPulseDatabase.create(appContext) }

    val garminApiClient: GarminApiClient by lazy { GarminApiClient(prefs, sharedHttpClient) }
    val garminAdapter: GarminPersonalApiAdapter by lazy { GarminPersonalApiAdapter(prefs, garminApiClient) }

    val geminiProxyClient: GeminiProxyClient by lazy { GeminiProxyClient(prefs, sharedHttpClient) }
    val geminiAdvisorService: GeminiAdvisorService by lazy { GeminiAdvisorService(geminiProxyClient) }

    val analysisEngine: DeterministicAnalysisEngine by lazy { DeterministicAnalysisEngine() }
    val backupManager: BackupManager by lazy { BackupManager(appContext, database, prefs) }
    val audioCleanupManager: AudioCleanupManager by lazy { AudioCleanupManager(database.audioClipDao()) }
    val audioClipPlayer: AudioClipPlayer by lazy { AudioClipPlayer() }

    val repository: SleepPulseRepository by lazy {
        SleepPulseRepository(
            context = appContext,
            database = database,
            prefs = prefs,
            garminAdapter = garminAdapter,
            geminiProxyClient = geminiProxyClient,
            geminiAdvisorService = geminiAdvisorService,
            analysisEngine = analysisEngine,
            backupManager = backupManager,
            audioCleanupManager = audioCleanupManager
        )
    }
}
