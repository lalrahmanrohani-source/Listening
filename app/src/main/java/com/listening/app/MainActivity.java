package com.listening.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.media.AudioDeviceCallback;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.ProgressBar;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;
import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {

    private TextView tvBtStatus;
    private Button btnBtSettings;
    private Button btnToggle;
    private TextView tvGainLabel;
    private SeekBar seekGain;
    private Switch switchFilter;
    private ProgressBar progressLevel;
    private TextView tvStatusInfo;
    private AudioManager audioManager;

    private final AudioDeviceCallback deviceCallback = new AudioDeviceCallback() {
        @Override
        public void onAudioDevicesAdded(AudioDeviceInfo[] addedDevices) {
            updateAudioDeviceStatus();
        }

        @Override
        public void onAudioDevicesRemoved(AudioDeviceInfo[] removedDevices) {
            updateAudioDeviceStatus();
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);

        tvBtStatus = findViewById(R.id.tvBtStatus);
        btnBtSettings = findViewById(R.id.btnBtSettings);
        btnToggle = findViewById(R.id.btnToggle);
        tvGainLabel = findViewById(R.id.tvGainLabel);
        seekGain = findViewById(R.id.seekGain);
        switchFilter = findViewById(R.id.switchFilter);
        progressLevel = findViewById(R.id.progressLevel);
        tvStatusInfo = findViewById(R.id.tvStatusInfo);

        btnBtSettings.setOnClickListener(v ->
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        );

        seekGain.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int boost = progress + 1;
                AudioService.gainMultiplier = (float) boost;
                tvGainLabel.setText("د لرې غږ پیاوړتیا (Boost): " + boost + "x");
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });

        switchFilter.setOnCheckedChangeListener((buttonView, isChecked) ->
                AudioService.clearVoiceFilter = isChecked
        );

        btnToggle.setOnClickListener(v -> {
            if (AudioService.isRunning) {
                stopListening();
            } else {
                if (hasRequiredPermissions()) {
                    startListening();
                } else {
                    requestRequiredPermissions();
                }
            }
        });

        AudioService.levelListener = level -> runOnUiThread(() ->
                progressLevel.setProgress(level)
        );

        if (audioManager != null) {
            audioManager.registerAudioDeviceCallback(deviceCallback, null);
        }
        updateAudioDeviceStatus();
        syncUiState();
    }

    private void updateAudioDeviceStatus() {
        if (audioManager == null) return;
        AudioDeviceInfo[] outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
        AudioDeviceInfo connectedDevice = null;

        for (AudioDeviceInfo dev : outputs) {
            int type = dev.getType();
            boolean isBtOrHeadset =
                    type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                            (type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                             type == AudioDeviceInfo.TYPE_BLE_SPEAKER));
            if (isBtOrHeadset) {
                connectedDevice = dev;
                break;
            }
        }

        if (connectedDevice != null) {
            CharSequence pName = connectedDevice.getProductName();
            String name = (pName != null && pName.length() > 0) ? pName.toString() : "Bluetooth/Headset";
            tvBtStatus.setText("✅ وصل دی: " + name);
            tvBtStatus.setTextColor(Color.parseColor("#4ADE80"));
        } else {
            tvBtStatus.setText("⚠️ بلوتوت یا هیډفون وصل نه دی");
            tvBtStatus.setTextColor(Color.parseColor("#FBBF24"));
        }
    }

    private void startListening() {
        Intent intent = new Intent(this, AudioService.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent);
        } else {
            startService(intent);
        }
        btnToggle.setText("اورېدل ودروئ (STOP)");
        btnToggle.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));
        tvStatusInfo.setText("ژوندۍ اورېدنه فعاله ده! تاسو کولی شئ سکرین هم قفل کړئ.");
    }

    private void stopListening() {
        AudioService.isRunning = false;
        stopService(new Intent(this, AudioService.class));
        progressLevel.setProgress(0);
        syncUiState();
    }

    private void syncUiState() {
        if (AudioService.isRunning) {
            btnToggle.setText("اورېدل ودروئ (STOP)");
            btnToggle.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#EF4444")));
            tvStatusInfo.setText("ژوندۍ اورېدنه فعاله ده!");
        } else {
            btnToggle.setText("اورېدل پیل کړئ (START)");
            btnToggle.setBackgroundTintList(ColorStateList.valueOf(Color.parseColor("#22C55E")));
            tvStatusInfo.setText("لومړی بلوتوت یا هیډفون وصل کړئ او بیا پیل کېکاږئ.");
        }
    }

    private boolean hasRequiredPermissions() {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                == PackageManager.PERMISSION_GRANTED;
        boolean bt = true;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            bt = checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return mic && bt;
    }

    private void requestRequiredPermissions() {
        List<String> list = new ArrayList<>();
        list.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        requestPermissions(list.toArray(new String[0]), 200);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 200 && hasRequiredPermissions()) {
            startListening();
        } else {
            Toast.makeText(this, "د مایک او بلوتوت اجازه اړینه ده!", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onDestroy() {
        AudioService.levelListener = null;
        if (audioManager != null) {
            audioManager.unregisterAudioDeviceCallback(deviceCallback);
        }
        super.onDestroy();
    }
}
