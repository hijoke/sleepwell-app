package com.sleeppulse.app.audio

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.sleeppulse.app.MainActivity
import com.sleeppulse.app.R
import com.sleeppulse.app.SleepPulseApp
import com.sleeppulse.app.data.local.entity.AudioClipEntity
import com.sleeppulse.app.domain.model.AudioMonitorState
import com.sleeppulse.app.domain.model.SnoreClip
import com.sleeppulse.app.domain.model.SnoreSensitivity
import com.sleeppulse.app.domain.model.SpeakerLabel
import com.sleeppulse.app.domain.model.WatchContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Bulletproof Low-Power Night Snore & Apnea Monitoring Foreground Service (V2.0.2):
 * - Opens & starts `AudioRecord` IMMEDIATELY on launch (even during bedtime delay!) while the app is
 *   in the foreground, preventing Android 11–16 background-mic silencing (`all-zero PCM`) and OEM
 *   HyperOS/MIUI/ColorOS idle process freezing during 15/30-min countdowns.
 * - Uses `MIC` first (full calibrated bedside pre-amp gain) -> fallback `VOICE_RECOGNITION` -> `UNPROCESSED`,
 *   with automatic dead/zero-PCM source recovery if the OS silences a source mid-session.
 * - 15-second circular PCM ring buffer + peak-energy-guided Google YAMNet LiteRT + 13-dim MFCC speaker match.
 * - Writes a 2-minute persistent diagnostic heartbeat to prefs so you always know exact overnight mic health.
 */
class NightAudioMonitorService : Service() {

    private data class CapturedClipJob(
        val pcm: ShortArray,
        val startMs: Long,
        val endMs: Long,
        val peakDb: Float,
        val avgDb: Float,
        val apneaPauseSec: Int?
    )

    private data class AudioSourceOption(val source: Int, val label: String)

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var monitorJob: Job? = null
    private var encoderJob: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var yamnet: YamnetAudioClassifier? = null
    private val clipQueue = Channel<CapturedClipJob>(capacity = 6)

    // Session diagnostic counters
    private val dspTriggerCount = AtomicInteger(0)
    private val yamnetDiscardCount = AtomicInteger(0)
    private val savedClipCount = AtomicInteger(0)
    private val encodeFailCount = AtomicInteger(0)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopMonitoringAndSelf("已手动停止")
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                val prefs = (application as SleepPulseApp).container.prefs
                val delayMin = intent?.getIntExtra(EXTRA_DELAY_MINUTES, prefs.getAudioDelayMinutes())
                    ?: 0 // On START_STICKY process restart mid-night, resume immediately without repeating delay!
                val sensName = intent?.getStringExtra(EXTRA_SENSITIVITY)
                val sensitivity = sensName?.let { runCatching { SnoreSensitivity.valueOf(it) }.getOrNull() }
                    ?: prefs.getAudioSensitivity()
                startMonitoring(delayMin, sensitivity, prefs.isYamnetEnabled(), prefs.getMaxMonitorHours())
            }
        }
        return START_STICKY
    }

    private fun startMonitoring(
        delayMinutes: Int,
        sensitivity: SnoreSensitivity,
        useYamnet: Boolean,
        maxHours: Int
    ) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _monitorState.update { it.copy(isRunning = false, errorMessage = "缺少麦克风录音权限，请在系统设置中授权后再启动夜间监测。") }
            stopSelf()
            return
        }

        ensureNotificationChannel()
        val notification = buildNotification(
            if (delayMinutes > 0) "麦克风已预热 · ${delayMinutes} 分钟后正式记录鼾声" else "正在低功耗监测打鼾与呼吸停顿"
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        acquireWakeLock(maxHours)
        monitorJob?.cancel()
        encoderJob?.cancel()

        dspTriggerCount.set(0)
        yamnetDiscardCount.set(0)
        savedClipCount.set(0)
        encodeFailCount.set(0)

        val activeWakeDate = computeTargetWakeDate().toString()
        yamnet?.close()
        yamnet = if (useYamnet) YamnetAudioClassifier(applicationContext) else null
        val yamnetReady = yamnet?.isAvailable == true

        _monitorState.value = AudioMonitorState(
            isRunning = true,
            isWaitingDelay = delayMinutes > 0,
            delayRemainingSec = delayMinutes * 60,
            yamnetActive = yamnetReady,
            activeWakeDate = activeWakeDate
        )

        startSequentialClipWorker(activeWakeDate)

        monitorJob = serviceScope.launch {
            try {
                // Start AudioRecord IMMEDIATELY (even when delayMinutes > 0) so Android 11–16 never silences
                // background mic opens and OEM battery savers see an active foreground audio session!
                runAudioCaptureLoop(delayMinutes, sensitivity, maxHours, yamnetReady)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = "夜间监测中断：${e.message ?: e.javaClass.simpleName}"
                (application as SleepPulseApp).container.prefs.setLastMonitorSummary(msg)
                _monitorState.update {
                    it.copy(isRunning = false, isRecordingClip = false, errorMessage = msg)
                }
                stopMonitoringAndSelf(null)
            }
        }
    }

    private fun startSequentialClipWorker(wakeDate: String) {
        val appContainer = (application as SleepPulseApp).container
        val audioDao = appContainer.database.audioClipDao()
        val clipsDir = File(filesDir, "snore_clips").apply { mkdirs() }

        encoderJob = serviceScope.launch(Dispatchers.IO) {
            val selfRefs = audioDao.getReferenceClipsForSpeaker(SpeakerLabel.SELF.name, 3)
                .map { it.toDomain().mfccSummary }.filter { it.isNotEmpty() }
            val partnerRefs = audioDao.getReferenceClipsForSpeaker(SpeakerLabel.PARTNER.name, 3)
                .map { it.toDomain().mfccSummary }.filter { it.isNotEmpty() }

            for (job in clipQueue) {
                val verdict = yamnet?.classifyClip(job.pcm, job.peakDb, job.apneaPauseSec)
                if (verdict != null && verdict.shouldDiscardAsNoise) {
                    yamnetDiscardCount.incrementAndGet()
                    continue
                }
                val (localType, localConf) = if (verdict != null) {
                    verdict.soundType to verdict.confidence
                } else {
                    SnoreDetector.classifyDspFallback(job.peakDb, job.apneaPauseSec)
                }

                val mfcc = SnoreDetector.extractCompactVoiceprint(job.pcm, SAMPLE_RATE_HZ)
                val localSpeaker = matchLocalSpeaker(mfcc, selfRefs, partnerRefs)

                val clipId = UUID.randomUUID().toString()
                val outFile = File(clipsDir, "clip_${wakeDate}_${job.startMs}_${clipId.take(6)}.m4a")
                val durationSec = (job.pcm.size.toDouble() / SAMPLE_RATE_HZ).roundToInt().coerceIn(1, 45)

                val encodeResult = AacAudioEncoder.encodePcmToM4a(job.pcm, SAMPLE_RATE_HZ, outFile)
                encodeResult.onSuccess { encoded ->
                    val clip = SnoreClip(
                        id = clipId,
                        wakeDate = wakeDate,
                        startEpochMs = job.startMs,
                        endEpochMs = job.endMs,
                        durationSec = durationSec,
                        peakDb = job.peakDb,
                        avgDb = job.avgDb,
                        filePath = encoded.absolutePath,
                        fileSizeBytes = encoded.length(),
                        watchContext = WatchContext.UNKNOWN,
                        aiSpeakerLabel = localSpeaker,
                        localSoundType = localType,
                        localConfidence = localConf,
                        apneaPauseSec = job.apneaPauseSec,
                        mfccSummary = mfcc,
                        createdAtEpochMs = System.currentTimeMillis()
                    )
                    audioDao.upsertClip(AudioClipEntity.fromDomain(clip))
                    val savedNow = savedClipCount.incrementAndGet()
                    _monitorState.update {
                        it.copy(
                            clipsCapturedTonight = savedNow,
                            lastDetectedLabel = verdict?.labelSummary ?: localType.displayZh
                        )
                    }
                    updateNotification("监测中 · 今晚已捕获 $savedNow 条（最近：${localType.displayZh}）")
                }.onFailure { err ->
                    encodeFailCount.incrementAndGet()
                    _monitorState.update {
                        it.copy(errorMessage = "音频编码保存失败：${err.message ?: err.javaClass.simpleName}")
                    }
                }
            }
        }
    }

    private fun matchLocalSpeaker(
        mfcc: List<Float>,
        selfRefs: List<List<Float>>,
        partnerRefs: List<List<Float>>
    ): SpeakerLabel? {
        if (mfcc.isEmpty() || (selfRefs.isEmpty() && partnerRefs.isEmpty())) return null
        val selfSim = selfRefs.maxOfOrNull { SnoreDetector.cosineSimilarity(mfcc, it) } ?: -1f
        val partnerSim = partnerRefs.maxOfOrNull { SnoreDetector.cosineSimilarity(mfcc, it) } ?: -1f
        return when {
            selfSim >= 0.86f && selfSim > partnerSim + 0.06f -> SpeakerLabel.SELF
            partnerSim >= 0.86f && partnerSim > selfSim + 0.06f -> SpeakerLabel.PARTNER
            else -> null
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun runAudioCaptureLoop(
        delayMinutes: Int,
        sensitivity: SnoreSensitivity,
        maxHours: Int,
        yamnetReady: Boolean
    ) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
        val prefs = (application as SleepPulseApp).container.prefs
        val minBufBytes = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bufferSizeBytes = maxOf(minBufBytes * 2, FRAME_SAMPLES * 2 * 4)

        var sourceIndex = 0
        var activePair = createAudioRecordFromIndex(bufferSizeBytes, sourceIndex)
            ?: throw IllegalStateException("无法初始化麦克风 AudioRecord（可能被其他应用占用）")
        var audioRecord = activePair.first
        var activeSource = activePair.second
        sourceIndex = activePair.third

        _monitorState.update { it.copy(micSourceLabel = activeSource.label) }

        val ringBuffer = PcmRingBuffer(APNEA_PRE_ROLL_SAMPLES) // 15s circular buffer (480 KB)
        val detector = SnoreDetector(SAMPLE_RATE_HZ, sensitivity, requiredConsecutiveTriggerFrames = 2)
        val frameBuf = ShortArray(FRAME_SAMPLES)
        val clipBuffer = ShortArray(MAX_APNEA_CLIP_SAMPLES)

        val sessionStartWallMs = System.currentTimeMillis()
        val sessionStartElapsedMs = SystemClock.elapsedRealtime()
        val captureEnableElapsedMs = sessionStartElapsedMs + delayMinutes * 60_000L
        val deadlineElapsedMs = captureEnableElapsedMs + maxHours * 3600_000L

        var delayFinishedNotified = delayMinutes <= 0
        var lastCountdownNotifMin = -1
        var lastHeartbeatElapsedMs = sessionStartElapsedMs
        var maxDbSeen = -96f
        var silentFramesStreak = 0
        var micSilencedWarning = false

        var capturing = false
        var clipTargetMax = MAX_NORMAL_CLIP_SAMPLES
        var clipSampleCount = 0
        var clipStartMs = 0L
        var clipPeakDb = -96f
        var clipDbSum = 0.0
        var clipDbFrames = 0
        var clipApneaPauseSec: Int? = null
        var quietTailFrames = 0

        fun persistHeartbeat(stopNote: String?) {
            val nowWallMs = System.currentTimeMillis()
            val runMin = ((SystemClock.elapsedRealtime() - sessionStartElapsedMs) / 60_000L).toInt().coerceAtLeast(0)
            val startStr = TIME_FMT.format(Instant.ofEpochMilli(sessionStartWallMs))
            val endStr = TIME_FMT.format(Instant.ofEpochMilli(nowWallMs))
            val durStr = if (runMin >= 60) "${runMin / 60}h${runMin % 60}m" else "${runMin}分钟"
            val micHealth = if (micSilencedWarning && maxDbSeen <= -90f) {
                "⚠️ 麦克风被系统静音（请关闭后台录音限制或检查隐私开关）"
            } else {
                "麦克风正常（${activeSource.label}，底噪 ${detector.noiseFloorDb.roundToInt()} dB，峰值 ${maxDbSeen.roundToInt()} dB）"
            }
            val stats = "触发 ${dspTriggerCount.get()} 次，过滤杂音 ${yamnetDiscardCount.get()} 条，保存 ${savedClipCount.get()} 条" +
                if (encodeFailCount.get() > 0) "（编码失败 ${encodeFailCount.get()}）" else ""
            val suffix = stopNote?.let { " · $it" } ?: "（进行中/如意外中止可能被系统省电杀后台）"
            prefs.setLastMonitorSummary("上次监测（$startStr~$endStr · $durStr）：$micHealth；$stats$suffix")
        }

        try {
            audioRecord.startRecording()
            persistHeartbeat(null)

            while (serviceScope.isActive && SystemClock.elapsedRealtime() < deadlineElapsedMs) {
                val read = audioRecord.read(frameBuf, 0, FRAME_SAMPLES)
                if (read <= 0) {
                    delay(50)
                    continue
                }

                val nowElapsedMs = SystemClock.elapsedRealtime()
                val nowWallMs = System.currentTimeMillis()
                val analysis = detector.analyzeFrame(frameBuf, read)
                if (analysis.rmsDb > maxDbSeen) maxDbSeen = analysis.rmsDb

                // Auto-detect Android background-silenced or dead audio source (20 consecutive -96dB frames ~= 3s)
                if (analysis.rmsDb <= -95f) {
                    silentFramesStreak++
                    if (silentFramesStreak == 20) {
                        val nextPair = createAudioRecordFromIndex(bufferSizeBytes, sourceIndex + 1)
                        if (nextPair != null) {
                            runCatching { audioRecord.stop() }
                            runCatching { audioRecord.release() }
                            audioRecord = nextPair.first
                            activeSource = nextPair.second
                            sourceIndex = nextPair.third
                            audioRecord.startRecording()
                            silentFramesStreak = 0
                            _monitorState.update { it.copy(micSourceLabel = activeSource.label) }
                        } else {
                            micSilencedWarning = true
                        }
                    }
                } else {
                    silentFramesStreak = 0
                    micSilencedWarning = false
                }

                val waitingDelay = nowElapsedMs < captureEnableElapsedMs
                val remainingSec = if (waitingDelay) ((captureEnableElapsedMs - nowElapsedMs + 999L) / 1000L).toInt() else 0

                if (waitingDelay) {
                    val remMin = (remainingSec + 59) / 60
                    if (remMin != lastCountdownNotifMin) {
                        lastCountdownNotifMin = remMin
                        updateNotification("麦克风已预热 · 延迟开录还剩 $remMin 分钟（当前 ${analysis.rmsDb.roundToInt()} dB）")
                    }
                } else if (!delayFinishedNotified) {
                    delayFinishedNotified = true
                    _monitorState.update { it.copy(isWaitingDelay = false, delayRemainingSec = 0) }
                    updateNotification(
                        if (yamnetReady) "YAMNet 神经网络 + DSP 监测中（${activeSource.label} · 自动过滤杂音）"
                        else "低功耗频谱 DSP 监测中（${activeSource.label}）"
                    )
                }

                // Emit live dB & waveform whenever UI is subscribed (including during bedtime delay so user sees mic is alive!)
                if (_monitorState.subscriptionCount.value > 0) {
                    val normLevel = detector.normalizeDbForWaveform(analysis.rmsDb)
                    _monitorState.update { prev ->
                        prev.copy(
                            isWaitingDelay = waitingDelay,
                            delayRemainingSec = remainingSec,
                            currentRmsDb = analysis.rmsDb,
                            noiseFloorDb = analysis.noiseFloorDb,
                            recentWaveformLevels = prev.recentWaveformLevels.drop(1) + normLevel,
                            isRecordingClip = capturing,
                            micSourceLabel = activeSource.label,
                            errorMessage = if (micSilencedWarning) "系统当前向麦克风返回静音，请检查手机隐私/省电后台限制" else prev.errorMessage
                        )
                    }
                }

                // Keep ring buffer fed even in final seconds of countdown so first post-delay snore has full pre-roll
                ringBuffer.write(frameBuf, read)

                // Persist overnight heartbeat every 2 minutes
                if (nowElapsedMs - lastHeartbeatElapsedMs >= 120_000L) {
                    lastHeartbeatElapsedMs = nowElapsedMs
                    persistHeartbeat(null)
                }

                // Suppress clip triggers during bedtime delay countdown (mic stays hot & noise floor adapts!)
                if (waitingDelay) continue

                if (!capturing) {
                    if (analysis.triggerFired) {
                        dspTriggerCount.incrementAndGet()
                        val isApneaTrigger = analysis.apneaPauseSecDetected != null
                        val wantPreSamples = if (isApneaTrigger) APNEA_PRE_ROLL_SAMPLES else NORMAL_PRE_ROLL_SAMPLES
                        val takeLen = ringBuffer.copyTailInto(clipBuffer, wantPreSamples)

                        clipSampleCount = takeLen
                        clipTargetMax = if (isApneaTrigger) MAX_APNEA_CLIP_SAMPLES else MAX_NORMAL_CLIP_SAMPLES
                        clipStartMs = nowWallMs - (takeLen.toLong() * 1000L) / SAMPLE_RATE_HZ
                        clipPeakDb = analysis.rmsDb
                        clipDbSum = analysis.rmsDb.toDouble()
                        clipDbFrames = 1
                        clipApneaPauseSec = analysis.apneaPauseSecDetected
                        quietTailFrames = 0
                        capturing = true
                    }
                } else {
                    val toCopy = read.coerceAtMost(clipTargetMax - clipSampleCount)
                    if (toCopy > 0) {
                        System.arraycopy(frameBuf, 0, clipBuffer, clipSampleCount, toCopy)
                        clipSampleCount += toCopy
                    }
                    if (analysis.rmsDb > clipPeakDb) clipPeakDb = analysis.rmsDb
                    if (analysis.apneaPauseSecDetected != null) {
                        clipApneaPauseSec = maxOf(clipApneaPauseSec ?: 0, analysis.apneaPauseSecDetected)
                        clipTargetMax = MAX_APNEA_CLIP_SAMPLES
                    }
                    clipDbSum += analysis.rmsDb.toDouble()
                    clipDbFrames++
                    quietTailFrames = if (analysis.isAcousticEvent) 0 else quietTailFrames + 1

                    val reachedMax = clipSampleCount >= clipTargetMax
                    val reachedMinAndQuiet = clipSampleCount >= MIN_CLIP_SAMPLES && quietTailFrames >= QUIET_TAIL_FRAMES
                    if (reachedMax || reachedMinAndQuiet) {
                        val pcmCopy = clipBuffer.copyOf(clipSampleCount)
                        val avgDb = (clipDbSum / clipDbFrames.coerceAtLeast(1)).toFloat()
                        clipQueue.trySend(CapturedClipJob(pcmCopy, clipStartMs, nowWallMs, clipPeakDb, avgDb, clipApneaPauseSec))
                        capturing = false
                    }
                }
            }

            if (SystemClock.elapsedRealtime() >= deadlineElapsedMs) {
                persistHeartbeat("已达 ${maxHours}h 自动停止上限")
                stopMonitoringAndSelf(null)
            }
        } finally {
            if (SystemClock.elapsedRealtime() < deadlineElapsedMs) {
                persistHeartbeat("已结束")
            }
            runCatching { audioRecord.stop() }
            runCatching { audioRecord.release() }
        }
    }

    @SuppressLint("MissingPermission")
    private fun createAudioRecordFromIndex(bufferSizeBytes: Int, startIndex: Int): Triple<AudioRecord, AudioSourceOption, Int>? {
        val sources = listOf(
            AudioSourceOption(MediaRecorder.AudioSource.MIC, "标准 MIC"),
            AudioSourceOption(MediaRecorder.AudioSource.VOICE_RECOGNITION, "语音 MIC"),
            AudioSourceOption(MediaRecorder.AudioSource.UNPROCESSED, "原始 PCM")
        )
        for (idx in startIndex until sources.size) {
            val opt = sources[idx]
            val rec = runCatching {
                AudioRecord(opt.source, SAMPLE_RATE_HZ, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufferSizeBytes)
            }.getOrNull()
            if (rec != null && rec.state == AudioRecord.STATE_INITIALIZED) {
                return Triple(rec, opt, idx)
            }
            runCatching { rec?.release() }
        }
        return null
    }

    private fun computeTargetWakeDate(): LocalDate {
        val now = LocalTime.now()
        val today = LocalDate.now()
        return if (now.hour >= 17) today.plusDays(1) else today
    }

    private fun acquireWakeLock(maxHours: Int) {
        releaseWakeLock()
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SleepWell:NightAudioMonitor").apply {
            setReferenceCounted(false)
            acquire((maxHours.coerceIn(4, 14) + 1) * 3600_000L)
        }
    }

    private fun releaseWakeLock() {
        runCatching { if (wakeLock?.isHeld == true) wakeLock?.release() }
        wakeLock = null
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "夜间声音监测", NotificationManager.IMPORTANCE_LOW).apply {
                description = "YAMNet + DSP 低功耗打鼾与呼吸停顿监测"
                setShowBadge(false)
            }
        )
    }

    private fun buildNotification(contentText: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).apply { flags = Intent.FLAG_ACTIVITY_SINGLE_TOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1, Intent(this, NightAudioMonitorService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("佳眠 · 夜间 AI 声学监测中")
            .setContentText(contentText)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止监测", stopIntent)
            .build()
    }

    private fun updateNotification(contentText: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(contentText))
    }

    private fun stopMonitoringAndSelf(reason: String?) {
        monitorJob?.cancel(); monitorJob = null
        releaseWakeLock()
        _monitorState.update { it.copy(isRunning = false, isWaitingDelay = false, isRecordingClip = false, delayRemainingSec = 0) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        monitorJob?.cancel()
        encoderJob?.cancel()
        clipQueue.close()
        yamnet?.close(); yamnet = null
        releaseWakeLock()
        serviceScope.cancel()
        _monitorState.update { it.copy(isRunning = false, isWaitingDelay = false, isRecordingClip = false) }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.sleeppulse.app.action.START_AUDIO_MONITOR"
        const val ACTION_STOP = "com.sleeppulse.app.action.STOP_AUDIO_MONITOR"
        const val EXTRA_DELAY_MINUTES = "extra_delay_minutes"
        const val EXTRA_SENSITIVITY = "extra_sensitivity"

        private const val CHANNEL_ID = "sleeppulse_night_audio"
        private const val NOTIFICATION_ID = 4102

        private const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_SAMPLES = 2_400             // 150 ms frame
        private const val NORMAL_PRE_ROLL_SAMPLES = 16_000 * 5
        private const val APNEA_PRE_ROLL_SAMPLES = 16_000 * 15
        private const val MIN_CLIP_SAMPLES = 16_000 * 12
        private const val MAX_NORMAL_CLIP_SAMPLES = 16_000 * 28
        private const val MAX_APNEA_CLIP_SAMPLES = 16_000 * 42
        private const val QUIET_TAIL_FRAMES = 22

        private val TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

        private val _monitorState = MutableStateFlow(AudioMonitorState())
        val monitorState: StateFlow<AudioMonitorState> = _monitorState.asStateFlow()

        fun start(context: Context, delayMinutes: Int, sensitivity: SnoreSensitivity) {
            val intent = Intent(context, NightAudioMonitorService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_DELAY_MINUTES, delayMinutes)
                putExtra(EXTRA_SENSITIVITY, sensitivity.name)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.startService(Intent(context, NightAudioMonitorService::class.java).apply { action = ACTION_STOP })
        }
    }
}
