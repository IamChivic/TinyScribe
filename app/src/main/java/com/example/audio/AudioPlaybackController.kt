package com.example.audio

import android.content.Context
import android.media.MediaPlayer
import android.net.Uri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

class AudioPlaybackController(private val context: Context) {
    private var mediaPlayer: MediaPlayer? = null
    private var pollJob: Job? = null

    private val _playingPath = MutableStateFlow<String?>(null)
    val playingPath: StateFlow<String?> = _playingPath.asStateFlow()

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    private val _positionMs = MutableStateFlow(0L)
    val positionMs: StateFlow<Long> = _positionMs.asStateFlow()

    private val _durationMs = MutableStateFlow(0L)
    val durationMs: StateFlow<Long> = _durationMs.asStateFlow()

    fun togglePlayFile(file: File, scope: CoroutineScope) {
        if (!file.exists()) return
        val path = file.absolutePath
        if (_playingPath.value == path) {
            togglePauseResume()
            return
        }
        stop()
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(path)
                prepare()
                setOnCompletionListener {
                    _isPlaying.value = false
                    _positionMs.value = duration.toLong()
                    pollJob?.cancel()
                }
                start()
            }
            mediaPlayer = mp
            _playingPath.value = path
            _durationMs.value = mp.duration.toLong()
            _isPlaying.value = true
            startPolling(scope)
        }
    }

    fun togglePlayUri(uri: Uri, scope: CoroutineScope) {
        val key = uri.toString()
        if (_playingPath.value == key) {
            togglePauseResume()
            return
        }
        stop()
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(context, uri)
                prepare()
                setOnCompletionListener {
                    _isPlaying.value = false
                    _positionMs.value = duration.toLong()
                    pollJob?.cancel()
                }
                start()
            }
            mediaPlayer = mp
            _playingPath.value = key
            _durationMs.value = mp.duration.toLong()
            _isPlaying.value = true
            startPolling(scope)
        }
    }

    private fun togglePauseResume() {
        val mp = mediaPlayer ?: return
        if (mp.isPlaying) {
            mp.pause()
            _isPlaying.value = false
        } else {
            mp.start()
            _isPlaying.value = true
        }
    }

    fun seekTo(ms: Long) {
        val mp = mediaPlayer ?: return
        runCatching {
            mp.seekTo(ms.toInt().coerceIn(0, mp.duration))
            _positionMs.value = ms.coerceIn(0L, mp.duration.toLong())
        }
    }

    private fun startPolling(scope: CoroutineScope) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive && mediaPlayer != null) {
                runCatching {
                    _positionMs.value = mediaPlayer?.currentPosition?.toLong() ?: 0L
                }
                delay(120L)
            }
        }
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        _playingPath.value = null
        _isPlaying.value = false
        _positionMs.value = 0L
        _durationMs.value = 0L
    }
}
