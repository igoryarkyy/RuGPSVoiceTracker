package com.example.rugpsvoicetracker

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var tvCoords: TextView
    private lateinit var tvAccuracy: TextView
    private lateinit var tvSatellites: TextView
    private lateinit var tvServiceState: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private var serviceRunning = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                GpsTrackingService.ACTION_LOCATION_UPDATE -> {
                    val lat = intent.getDoubleExtra(GpsTrackingService.EXTRA_LAT, 0.0)
                    val lon = intent.getDoubleExtra(GpsTrackingService.EXTRA_LON, 0.0)
                    val acc = intent.getFloatExtra(GpsTrackingService.EXTRA_ACCURACY, 0f)
                    tvCoords.text = String.format(Locale.US, "Координаты: %.6f, %.6f", lat, lon)
                    tvAccuracy.text = "Точность: ${acc.toInt()} м"
                }
                GpsTrackingService.ACTION_SATELLITE_UPDATE -> {
                    val visible = intent.getIntExtra(GpsTrackingService.EXTRA_SAT_VISIBLE, 0)
                    val used = intent.getIntExtra(GpsTrackingService.EXTRA_SAT_USED, 0)
                    tvSatellites.text = "Спутники: видимых $visible, в фиксе $used"
                }
                GpsTrackingService.ACTION_SERVICE_STATE -> {
                    val running = intent.getBooleanExtra(GpsTrackingService.EXTRA_SERVICE_RUNNING, false)
                    updateServiceState(running)
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Тёмная тема вручную (можно переключать)
        AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

        val switchVoice = findViewById<Switch>(R.id.switchVoice)
        btnStart = findViewById(R.id.btnStart)
        btnStop = findViewById(R.id.btnStop)
        tvCoords = findViewById(R.id.tvCoords)
        tvAccuracy = findViewById(R.id.tvAccuracy)
        tvSatellites = findViewById(R.id.tvSatellites)
        tvServiceState = findViewById(R.id.tvServiceState)

        val prefs = getSharedPreferences("settings", MODE_PRIVATE)
        switchVoice.isChecked = prefs.getBoolean("voice_enabled", true)

        switchVoice.setOnCheckedChangeListener { _, isChecked ->
            prefs.edit().putBoolean("voice_enabled", isChecked).apply()
        }

        btnStart.setOnClickListener {
            if (checkPermissions()) {
                startForegroundService(Intent(this, GpsTrackingService::class.java))
            } else {
                requestPermissions()
            }
        }

        btnStop.setOnClickListener {
            val intent = Intent(this, GpsTrackingService::class.java).apply {
                action = "STOP_SERVICE"
            }
            startService(intent)
        }

        updateServiceState(false)
    }

    private fun updateServiceState(running: Boolean) {
        serviceRunning = running
        if (running) {
            tvServiceState.text = "Сервис: РАБОТАЕТ"
            tvServiceState.setTextColor(0xFF4CAF50.toInt()) // зелёный
            btnStart.isEnabled = false
            btnStop.isEnabled = true
        } else {
            tvServiceState.text = "Сервис: остановлен"
            tvServiceState.setTextColor(0xFFF44336.toInt()) // красный
            btnStart.isEnabled = true
            btnStop.isEnabled = false
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(GpsTrackingService.ACTION_LOCATION_UPDATE)
            addAction(GpsTrackingService.ACTION_SATELLITE_UPDATE)
            addAction(GpsTrackingService.ACTION_SERVICE_STATE)
        }
        LocalBroadcastManager.getInstance(this).registerReceiver(receiver, filter)
    }

    override fun onPause() {
        super.onPause()
        LocalBroadcastManager.getInstance(this).unregisterReceiver(receiver)
    }

    private fun checkPermissions(): Boolean {
        return ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissions() {
        val permissions = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            permissions.add(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), 100)
    }
}
