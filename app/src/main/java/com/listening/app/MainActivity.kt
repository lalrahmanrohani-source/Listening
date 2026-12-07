package com.listening.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var tvBtStatus: TextView
    private lateinit var btnBtSettings: Button
    private lateinit var btnToggle: Button
    private lateinit var tvGainLabel: TextView
    private lateinit var seekGain: SeekBar
    private lateinit var switchFilter: SwitchCompat
    private lateinit var progressLevel: ProgressBar
    private lateinit var tvStatusInfo: TextView
    private lateinit var audioManager: AudioManager

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            updateAudioDeviceStatus()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            updateAudioDeviceStatus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        tvBtStatus = findViewById(R.id.tvBtStatus)
        btnBtSettings = findViewById(R.id.btnBtSettings)
        btnToggle = findViewById(R.id.btnToggle)
        tvGainLabel = findViewById(R.id.tvGainLabel)
        seekGain = findViewById(R.id.seekGain)
        switchFilter = findViewById(R.id.switchFilter)
        progressLevel = findViewById(R.id.progressLevel)
        tvStatusInfo = findViewById(R.id.tvStatusInfo)

        btnBtSettings.setOnClickListener {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        }

        seekGain.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val boost = progress + 1
                AudioService.gainMultiplier = boost.toFloat()
                tvGainLabel.text = "د لرې غږ پیاوړتیا (Boost): " + boost + "x"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        switchFilter.setOnCheckedChangeListener { _, isChecked ->
            AudioService.clearVoiceFilter = isChecked
        }

        btnToggle.setOnClickListener {
            if (AudioService.isRunning) {
                stopListening()
            } else {
                if (hasRequiredPermissions()) {
                    startListening()
                } else {
                    requestRequiredPermissions()
                }
            }
        }

        AudioService.onLevelUpdate = { level ->
            runOnUiThread {
                progressLevel.progress = level
            }
        }

        audioManager.registerAudioDeviceCallback(deviceCallback, null)
        updateAudioDeviceStatus()
        syncUiState()
    }

    private fun updateAudioDeviceStatus() {
        val outputs = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        val connectedDevice = outputs.firstOrNull {
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET || it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
        }

        if (connectedDevice != null) {
            val name = connectedDevice.productName?.toString() ?: "Headset"
            tvBtStatus.text = "✅ وصل دی: " + name
            tvBtStatus.setTextColor(Color.parseColor("#4ADE80"))
        } else {
            tvBtStatus.text = "⚠️ بلوتوت یا هیډفون وصل نه دی"
            tvBtStatus.setTextColor(Color.parseColor("#FBBF24"))
        }
    }

    private fun startListening() {
        val intent = Intent(this, AudioService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
        btnToggle.text = "اورېدل ودروئ (STOP)"
        btnToggle.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
        tvStatusInfo.text = "ژوندۍ اورېدنه فعاله ده! تاسو کولی شئ سکرین هم قفل کړئ."
    }

    private fun stopListening() {
        AudioService.isRunning = false
        stopService(Intent(this, AudioService::class.java))
        progressLevel.progress = 0
        syncUiState()
    }

    private fun syncUiState() {
        if (AudioService.isRunning) {
            btnToggle.text = "اورېدل ودروئ (STOP)"
            btnToggle.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#EF4444"))
            tvStatusInfo.text = "ژوندۍ اورېدنه فعاله ده!"
        } else {
            btnToggle.text = "اورېدل پیل کړئ (START)"
            btnToggle.backgroundTintList = ColorStateList.valueOf(Color.parseColor("#22C55E"))
            tvStatusInfo.text = "لومړی بلوتوت یا هیډفون وصل کړئ او بیا پیل کېکاږئ."
        }
    }

    private fun hasRequiredPermissions(): Boolean {
        val micGranted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        val btGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(
                this, Manifest.permission.BLUETOOTH_CONNECT
            ) == PackageManager.PERMISSION_GRANTED
        } else true

        return micGranted && btGranted
    }

    private fun requestRequiredPermissions() {
        val list = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, list.toTypedArray(), 200)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 200 && hasRequiredPermissions()) {
            startListening()
        } else {
            Toast.makeText(this, "د مایک او بلوتوت اجازه اړینه ده!", Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        AudioService.onLevelUpdate = null
        audioManager.unregisterAudioDeviceCallback(deviceCallback)
        super.onDestroy()
    }
}
