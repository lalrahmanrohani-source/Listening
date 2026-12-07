package com.listening.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;

public class AudioService extends Service {

    public interface LevelListener {
        void onLevel(int level);
    }

    public static volatile boolean isRunning = false;
    public static volatile float gainMultiplier = 6.0f;
    public static volatile boolean clearVoiceFilter = true;
    public static volatile LevelListener levelListener = null;

    private PowerManager.WakeLock wakeLock;
    private Thread audioThread;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification notification = createNotification();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(101, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(101, notification);
        }

        acquireWakeLock();

        if (!isRunning) {
            isRunning = true;
            startAudioStream();
        }

        return START_STICKY;
    }

    @SuppressWarnings("MissingPermission")
    private void startAudioStream() {
        audioThread = new Thread(() -> {
            int sampleRate = 44100;
            int recBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            int trackBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
            );
            int bufferSize = Math.max(Math.max(recBuf, trackBuf), 2048);

            AudioRecord audioRecord = null;
            AudioTrack audioTrack = null;
            NoiseSuppressor noiseSuppressor = null;
            AcousticEchoCanceler echoCanceler = null;

            try {
                AudioManager audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (audioManager != null) {
                    audioManager.setMode(AudioManager.MODE_NORMAL);
                }

                audioRecord = new AudioRecord(
                        MediaRecorder.AudioSource.MIC,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        bufferSize
                );

                if (audioManager != null) {
                    AudioDeviceInfo[] inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS);
                    for (AudioDeviceInfo dev : inputs) {
                        if (dev.getType() == AudioDeviceInfo.TYPE_BUILTIN_MIC) {
                            audioRecord.setPreferredDevice(dev);
                            break;
                        }
                    }
                }

                try {
                    if (NoiseSuppressor.isAvailable()) {
                        noiseSuppressor = NoiseSuppressor.create(audioRecord.getAudioSessionId());
                        if (noiseSuppressor != null) noiseSuppressor.setEnabled(true);
                    }
                    if (AcousticEchoCanceler.isAvailable()) {
                        echoCanceler = AcousticEchoCanceler.create(audioRecord.getAudioSessionId());
                        if (echoCanceler != null) echoCanceler.setEnabled(true);
                    }
                } catch (Exception ignored) {}

                AudioTrack.Builder trackBuilder = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build())
                        .setBufferSizeInBytes(bufferSize)
                        .setTransferMode(AudioTrack.MODE_STREAM);

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY);
                }

                audioTrack = trackBuilder.build();
                audioRecord.startRecording();
                audioTrack.play();

                short[] buffer = new short[bufferSize / 2];
                float hpPrevIn = 0f;
                float hpPrevOut = 0f;
                float lpPrevOut = 0f;
                float hpAlpha = 0.985f;
                float lpAlpha = 0.65f;

                while (isRunning) {
                    int readCount = audioRecord.read(buffer, 0, buffer.length);
                    if (readCount > 0) {
                        int maxPeak = 0;
                        float gain = gainMultiplier;
                        boolean filterOn = clearVoiceFilter;

                        for (int i = 0; i < readCount; i++) {
                            float sample = buffer[i];

                            if (filterOn) {
                                float hpOut = hpAlpha * (hpPrevOut + sample - hpPrevIn);
                                hpPrevIn = sample;
                                hpPrevOut = hpOut;

                                float lpOut = lpPrevOut + lpAlpha * (hpOut - lpPrevOut);
                                lpPrevOut = lpOut;
                                sample = lpOut;
                            }

                            float boosted = sample * gain;

                            if (boosted > 22000f) {
                                boosted = 22000f + (boosted - 22000f) * 0.18f;
                            } else if (boosted < -22000f) {
                                boosted = -22000f + (boosted + 22000f) * 0.18f;
                            }

                            int clamped = Math.max(-32768, Math.min(32767, (int) boosted));
                            buffer[i] = (short) clamped;

                            int absVal = Math.abs(clamped);
                            if (absVal > maxPeak) maxPeak = absVal;
                        }

                        audioTrack.write(buffer, 0, readCount);
                        int level = Math.max(0, Math.min(100, (int) ((maxPeak / 32767f) * 100)));
                        LevelListener listener = levelListener;
                        if (listener != null) {
                            listener.onLevel(level);
                        }
                    }
                }
            } catch (Exception e) {
                isRunning = false;
            } finally {
                try { if (noiseSuppressor != null) noiseSuppressor.release(); } catch (Exception ignored) {}
                try { if (echoCanceler != null) echoCanceler.release(); } catch (Exception ignored) {}
                try {
                    if (audioRecord != null) {
                        audioRecord.stop();
                        audioRecord.release();
                    }
                } catch (Exception ignored) {}
                try {
                    if (audioTrack != null) {
                        audioTrack.stop();
                        audioTrack.release();
                    }
                } catch (Exception ignored) {}
            }
        });
        audioThread.setPriority(Thread.MAX_PRIORITY);
        audioThread.start();
    }

    @SuppressWarnings("deprecation")
    private Notification createNotification() {
        String channelId = "listening_live_channel";
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId,
                    "Listening Live Audio",
                    NotificationManager.IMPORTANCE_LOW
            );
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
            builder = new Notification.Builder(this, channelId);
        } else {
            builder = new Notification.Builder(this);
        }

        PendingIntent pendingIntent = PendingIntent.getActivity(
                this,
                0,
                new Intent(this, MainActivity.class),
                PendingIntent.FLAG_IMMUTABLE
        );

        return builder
                .setContentTitle("Listening فعال دی")
                .setContentText("د موبایل مایک په ژوندۍ بڼه بلوتوت ته لېږل کېږي...")
                .setSmallIcon(R.drawable.ic_mic)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .build();
    }

    private void acquireWakeLock() {
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Listening::MicWakeLock");
            wakeLock.acquire(4 * 60 * 60 * 1000L);
        }
    }

    @Override
    public void onDestroy() {
        isRunning = false;
        try {
            if (wakeLock != null && wakeLock.isHeld()) {
                wakeLock.release();
            }
        } catch (Exception ignored) {}
        super.onDestroy();
    }
}
