package com.listening.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import kotlin.math.abs

class AudioService : Service() {

    companion object {
        @Volatile var isRunning = false
        @Volatile var gainMultiplier = 6.0f
        @Volatile var clearVoiceFilter = true
        var onLevelUpdate: ((Int) -> Unit)? = null
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioThread: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = createNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(101, notification)
        }

        acquireWakeLock()

        if (!isRunning) {
            isRunning = true
            startAudioStream()
        }

        return START_STICKY
    }

    @Suppress("MissingPermission")
    private fun startAudioStream() {
        audioThread = Thread {
            val sampleRate = 44100
            val recBufSize = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val trackBufSize = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val bufferSize = maxOf(recBufSize, trackBufSize, 2048)

            var audioRecord: AudioRecord? = null
            var audioTrack: AudioTrack? = null
            var noiseSuppressor: NoiseSuppressor? = null
            var echoCanceler: AcousticEchoCanceler? = null

            try {
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audioManager.mode = AudioManager.MODE_NORMAL

                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )

                val builtInMic = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
                    .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
                if (builtInMic != null) {
                    audioRecord.setPreferredDevice(builtInMic)
                }

                try {
                    if (NoiseSuppressor.isAvailable()) {
                        noiseSuppressor = NoiseSuppressor.create(audioRecord.audioSessionId)
                        noiseSuppressor?.enabled = true
                    }
                    if (AcousticEchoCanceler.isAvailable()) {
                        echoCanceler = AcousticEchoCanceler.create(audioRecord.audioSessionId)
                        echoCanceler?.enabled = true
                    }
                } catch (_: Exception) {}

                val trackBuilder = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufferSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                }

                audioTrack = trackBuilder.build()

                audioRecord.startRecording()
                audioTrack.play()

                val buffer = ShortArray(bufferSize / 2)
                var hpPrevIn = 0f
                var hpPrevOut = 0f
                var lpPrevOut = 0f
                val hpAlpha = 0.985f
                val lpAlpha = 0.65f

                while (isRunning) {
                    val readCount = audioRecord.read(buffer, 0, buffer.size)
                    if (readCount > 0) {
                        var maxPeak = 0
                        val gain = gainMultiplier
                        val filterOn = clearVoiceFilter

                        for (i in 0 until readCount) {
                            var sample = buffer[i].toFloat()

                            if (filterOn) {
                                val hpOut = hpAlpha * (hpPrevOut + sample - hpPrevIn)
                                hpPrevIn = sample
                                hpPrevOut = hpOut

                                val lpOut = lpPrevOut + lpAlpha * (hpOut - lpPrevOut)
                                lpPrevOut = lpOut
                                sample = lpOut
                            }

                            var boosted = sample * gain

                            if (boosted > 22000f) {
                                boosted = 22000f + (boosted - 22000f) * 0.18f
                            } else if (boosted < -22000f) {
                                boosted = -22000f + (boosted + 22000f) * 0.18f
                            }

                            val pcmOut = boosted.toInt().coerceIn(-32768, 32767).toShort()
                            buffer[i] = pcmOut

                            val absVal = abs(pcmOut.toInt())
                            if (absVal > maxPeak) maxPeak = absVal
                        }

                        audioTrack.write(buffer, 0, readCount)
                        val level = ((maxPeak / 32767f) * 100).toInt().coerceIn(0, 100)
                        onLevelUpdate?.invoke(level)
                    }
                }
            } catch (_: Exception) {
                isRunning = false
            } finally {
                try { noiseSuppressor?.release() } catch (_: Exception) {}
                try { echoCanceler?.release() } catch (_: Exception) {}
                try {
                    audioRecord?.stop()
                    audioRecord?.release()
                } catch (_: Exception) {}
                try {
                    audioTrack?.stop()
                    audioTrack?.release()
                } catch (_: Exception) {}
            }
        }
        audioThread?.priority = Thread.MAX_PRIORITY
        audioThread?.start()
    }

    private fun createNotification(): Notification {
        val channelId = "listening_live_channel"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "Listening Live Audio",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }

        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle("Listening فعال دی")
            .setContentText("د موبایل مایک په ژوندۍ بڼه بلوتوت ته لېږل کېږي...")
            .setSmallIcon(R.drawable.ic_mic)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .build()
    }

    private fun acquireWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Listening::MicWakeLock")
        wakeLock?.acquire(4 * 60 * 60 * 1000L)
    }

    override fun onDestroy() {
        isRunning = false
        try {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        } catch (_: Exception) {}
        super.onDestroy()
    }
}
