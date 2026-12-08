package com.musheer360.swiftslate.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.musheer360.swiftslate.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer

class VoiceCommandService : Service() {
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var listeningJob: Job? = null
    @Volatile private var audioRecord: AudioRecord? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Log.w(TAG, "Voice assistant start rejected: microphone permission is missing")
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIFICATION_ID, buildNotification(getString(R.string.voice_state_starting)))
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, true).apply()
        if (listeningJob?.isActive != true) {
            listeningJob = serviceScope.launch {
                try {
                    val modelDir = VoskModelInstaller.ensureModel(this@VoiceCommandService) { progress ->
                        if (serviceScope.isActive) {
                            updateNotification(getString(R.string.voice_state_downloading, progress))
                        }
                    }
                    ensureActive()
                    val loadedModel = Model(modelDir.absolutePath)
                    try {
                        ensureActive()
                        updateNotification(getString(R.string.voice_state_listening))
                        listen(loadedModel)
                    } finally {
                        loadedModel.close()
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.e(TAG, "Offline voice recognition failed", e)
                    updateNotification(getString(R.string.voice_error_unavailable))
                    stopSelf()
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun listen(activeModel: Model) {
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val audioSource = MediaRecorder.AudioSource.VOICE_RECOGNITION
        val channelConfig = AudioFormat.CHANNEL_IN_MONO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val sampleRate = 16_000
        val minimumBuffer = AudioRecord.getMinBufferSize(sampleRate, channelConfig, encoding)
        check(minimumBuffer > 0) { "AudioRecord is unavailable" }
        val recorder = AudioRecord(
            audioSource,
            sampleRate,
            channelConfig,
            encoding,
            (minimumBuffer * 2).coerceAtLeast(sampleRate)
        )
        audioRecord = recorder
        var awaitingCommandUntil = 0L
        try {
            check(recorder.state == AudioRecord.STATE_INITIALIZED) { "Microphone could not be initialized" }
            val activeRecognizer = Recognizer(activeModel, sampleRate.toFloat())
            try {
                val buffer = ByteArray(minimumBuffer)
                serviceScope.ensureActive()
                recorder.startRecording()
                while (serviceScope.isActive && recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    val count = recorder.read(buffer, 0, buffer.size)
                    if (count == 0) continue
                    check(count > 0) { "AudioRecord read failed: $count" }
                    if (activeRecognizer.acceptWaveForm(buffer, count)) {
                        val phrase = JSONObject(activeRecognizer.result).optString("text")
                        val result = VoiceCommandCoordinator.interpret(
                            phrase,
                            awaitingCommandUntil,
                            SystemClock.elapsedRealtime()
                        )
                        awaitingCommandUntil = result.awaitingUntil
                        result.command?.let {
                            VoiceCommandConfirmationReceiver.notifyConfirmation(this@VoiceCommandService, it)
                        }
                    }
                }
            } finally {
                activeRecognizer.close()
            }
        } finally {
            try { recorder.stop() } catch (_: Exception) { }
            recorder.release()
            if (audioRecord === recorder) audioRecord = null
        }
    }

    private fun buildNotification(message: String): Notification {
        ensureNotificationChannel()
        val stopIntent = Intent(this, VoiceCommandService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = android.app.PendingIntent.getService(
            this,
            1,
            stopIntent,
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.voice_notification_title))
            .setContentText(message)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(R.drawable.ic_notification, getString(R.string.voice_stop), stopPendingIntent)
            .build()
    }

    private fun updateNotification(message: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.voice_notification_channel),
                    NotificationManager.IMPORTANCE_LOW
                )
            )
        }
    }

    override fun onDestroy() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean(PREF_ENABLED, false).apply()
        listeningJob?.cancel()
        try { audioRecord?.stop() } catch (_: Exception) { }
        serviceScope.cancel()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.cancel(NOTIFICATION_ID)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.musheer360.swiftslate.voice.START"
        const val ACTION_STOP = "com.musheer360.swiftslate.voice.STOP"
        const val PREFS = "settings"
        const val PREF_ENABLED = "voice_assistant_enabled"
        private const val TAG = "SwiftSlateVoice"
        private const val CHANNEL_ID = "voice_assistant"
        private const val NOTIFICATION_ID = 2840
    }
}
