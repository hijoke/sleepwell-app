package com.sleeppulse.app.audio

import android.media.MediaPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class AudioPlaybackState(
    val playingClipId: String? = null,
    val isPlaying: Boolean = false,
    val progress: Float = 0f,
    val errorMessage: String? = null
)

/**
 * Simple one-tap playback controller for `.m4a` snore clips in the Night & Tags screen.
 */
class AudioClipPlayer(
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Main.immediate)
) {
    private var mediaPlayer: MediaPlayer? = null
    private var progressJob: Job? = null

    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    fun togglePlay(clipId: String, filePath: String) {
        val current = _state.value
        if (current.playingClipId == clipId && current.isPlaying) {
            stop()
            return
        }

        stop()

        val file = File(filePath)
        if (!file.exists() || file.length() == 0L) {
            _state.value = AudioPlaybackState(
                playingClipId = null,
                isPlaying = false,
                errorMessage = "该切片音频文件不存在（可能为演示数据或已过期清理）"
            )
            return
        }

        try {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    stop()
                }
                setOnErrorListener { _, _, _ ->
                    stop()
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = mp
            _state.value = AudioPlaybackState(
                playingClipId = clipId,
                isPlaying = true,
                progress = 0f,
                errorMessage = null
            )

            progressJob = scope.launch {
                while (mediaPlayer?.isPlaying == true) {
                    val dur = mediaPlayer?.duration?.coerceAtLeast(1) ?: 1
                    val pos = mediaPlayer?.currentPosition ?: 0
                    _state.value = _state.value.copy(
                        progress = (pos.toFloat() / dur.toFloat()).coerceIn(0f, 1f)
                    )
                    delay(120)
                }
            }
        } catch (e: Exception) {
            stop()
            _state.value = AudioPlaybackState(
                errorMessage = "音频播放失败：${e.message ?: "格式异常"}"
            )
        }
    }

    fun stop() {
        progressJob?.cancel()
        progressJob = null
        runCatching {
            mediaPlayer?.stop()
        }
        runCatching {
            mediaPlayer?.release()
        }
        mediaPlayer = null
        _state.value = AudioPlaybackState()
    }
}
