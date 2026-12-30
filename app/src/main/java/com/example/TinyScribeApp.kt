package com.example

import android.app.Application
import com.example.audio.AudioPlaybackController
import com.example.audio.AudioRecorder
import com.example.data.AppPreferences
import com.example.data.TinyScribeDatabase
import com.example.data.TranscriptRepository
import com.example.engine.AudioFileTranscriber
import com.example.engine.ModelDownloadManager
import com.example.engine.SpeechRecognitionManager
import com.example.service.RecordingForegroundService

class AppContainer(application: Application) {
    val appContext = application.applicationContext
    val database = TinyScribeDatabase.getInstance(application)
    val repository = TranscriptRepository(database.transcriptionDao(), database.recordingDao())
    val preferences = AppPreferences(application)
    val modelManager = ModelDownloadManager(application)
    val speechManager = SpeechRecognitionManager(application)
    val audioRecorder = AudioRecorder(application)
    val fileTranscriber = AudioFileTranscriber(application)
    val playbackController = AudioPlaybackController(application)

    init {
        RecordingForegroundService.onTogglePauseCallback = {
            if (audioRecorder.isRecording.value) {
                if (audioRecorder.isPaused.value) audioRecorder.resume() else audioRecorder.pause()
            } else if (speechManager.state.value is com.example.engine.LiveSpeechState.Paused) {
                speechManager.resume()
            } else {
                speechManager.pause()
            }
        }
        RecordingForegroundService.onStopCallback = {
            if (audioRecorder.isRecording.value) {
                audioRecorder.stop()
            } else {
                speechManager.stop()
            }
        }
    }
}

class TinyScribeApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
