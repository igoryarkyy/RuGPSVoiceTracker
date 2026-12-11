package com.example.rugpsvoicetracker

import android.app.*
import android.content.Context
import android.content.Intent
import android.location.GnssStatus
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import androidx.core.app.NotificationCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.gms.location.*
import java.util.*

class GpsTrackingService : Service(), TextToSpeech.OnInitListener {

    companion object {
        const val ACTION_LOCATION_UPDATE = "com.example.rugpsvoicetracker.LOCATION_UPDATE"
        const val ACTION_SATELLITE_UPDATE = "com.example.rugpsvoicetracker.SATELLITE_UPDATE"
        const val ACTION_SERVICE_STATE = "com.example.rugpsvoicetracker.SERVICE_STATE"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LON = "lon"
        const val EXTRA_ACCURACY = "accuracy"
        const val EXTRA_SAT_VISIBLE = "sat_visible"
        const val EXTRA_SAT_USED = "sat_used"
        const val EXTRA_SERVICE_RUNNING = "service_running"
    }

    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var connectivityManager: ConnectivityManager
    private lateinit var locationManager: LocationManager
    private lateinit var gnssStatusCallback: GnssStatus.Callback
    private var tts: TextToSpeech? = null
    private var isTtsReady = false
    private var isVoiceEnabled = true

    private var signalWasLost = false
    private var hasEverHadFix = false
    private var isServiceRunning = false

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            speak("Соединение восстановлено.")
        }
        override fun onLost(network: Network) {
            speak("Соединение потеряно.")
        }
    }

    override fun onCreate() {
        super.onCreate()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        connectivityManager = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        tts = TextToSpeech(this, this)

        val networkRequest = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        connectivityManager.registerNetworkCallback(networkRequest, networkCallback)

        setupLocationCallback()
        setupGnssCallback()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Обработка команды "Стоп" из уведомления
        if (intent?.action == "STOP_SERVICE") {
            stopSelf()
            return START_NOT_STICKY
        }

        isVoiceEnabled = getSharedPreferences("settings", MODE_PRIVATE)
            .getBoolean("voice_enabled", true)
        isServiceRunning = true
        broadcastServiceState(true)
        startForegroundServiceNotification()
        startLocationUpdates()
        registerGnssCallback()
        return START_STICKY
    }

    private fun broadcastServiceState(running: Boolean) {
        val intent = Intent(ACTION_SERVICE_STATE).apply {
            putExtra(EXTRA_SERVICE_RUNNING, running)
        }
        LocalBroadcastManager.getInstance(this).sendBroadcast(intent)
    }

    private fun setupLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                locationResult.lastLocation?.let { location ->
                    hasEverHadFix = true
                    val intent = Intent(ACTION_LOCATION_UPDATE).apply {
                        putExtra(EXTRA_LAT, location.latitude)
                        putExtra(EXTRA_LON, location.longitude)
                        putExtra(EXTRA_ACCURACY, location.accuracy)
                    }
                    LocalBroadcastManager.getInstance(this@GpsTrackingService).sendBroadcast(intent)
                    updateNotification("Точность: ${location.accuracy.toInt()} м")
                }
            }
        }
    }

    private fun setupGnssCallback() {
        gnssStatusCallback = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                val visible = status.satelliteCount
                val usedInFix = (0 until visible).count { status.usedInFix(it) }

                val intent = Intent(ACTION_SATELLITE_UPDATE).apply {
                    putExtra(EXTRA_SAT_VISIBLE, visible)
                    putExtra(EXTRA_SAT_USED, usedInFix)
                }
                LocalBroadcastManager.getInstance(this@GpsTrackingService).sendBroadcast(intent)

                if (hasEverHadFix) {
                    val currentlyLost = (usedInFix == 0)
                    if (currentlyLost && !signalWasLost) {
                        signalWasLost = true
                        vibrateSignalChange(false)
                        speak("Сигнал GPS потерян.")
                    } else if (!currentlyLost && signalWasLost) {
                        signalWasLost = false
                        vibrateSignalChange(true)
                        speak("Сигнал GPS восстановлен.")
                    }
                }
            }
        }
    }

    private fun registerGnssCallback() {
        try {
            locationManager.registerGnssStatusCallback(gnssStatusCallback, null)
        } catch (e: SecurityException) { }
    }

    private fun startLocationUpdates() {
        val locationRequest = LocationRequest.Builder(
            Priority.PRIORITY_HIGH_ACCURACY, 5000L
        ).apply {
            setMinUpdateIntervalMillis(2000L)
            setWaitForAccurateLocation(false)
        }.build()

        try {
            fusedLocationClient.requestLocationUpdates(
                locationRequest, locationCallback, Looper.getMainLooper()
            )
        } catch (e: SecurityException) { }
    }

    private fun vibrateSignalChange(isRestored: Boolean) {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        } ?: return

        if (!vibrator.hasVibrator()) return

        val pattern = if (isRestored) {
            longArrayOf(0, 100, 100, 100)
        } else {
            longArrayOf(0, 400)
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createWaveform(pattern, -1))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(pattern, -1)
        }
    }

    private fun startForegroundServiceNotification() {
        val channelId = "gps_tracking_channel"
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "GPS Запись", NotificationManager.IMPORTANCE_LOW)
            notificationManager.createNotificationChannel(channel)
        }

        // Кнопка "Стоп" в уведомлении
        val stopIntent = Intent(this, GpsTrackingService::class.java).apply {
            action = "STOP_SERVICE"
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("GPS активен")
            .setContentText("Ожидание сигнала...")
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stopPendingIntent)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(1, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(1, notification)
        }
    }

    private fun updateNotification(text: String) {
        val channelId = "gps_tracking_channel"
        val stopIntent = Intent(this, GpsTrackingService::class.java).apply {
            action = "STOP_SERVICE"
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("GPS активен")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_mylocation)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_media_pause, "Стоп", stopPendingIntent)
            .build()
        val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.notify(1, notification)
    }

    private fun speak(text: String) {
        if (isVoiceEnabled && isTtsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "GPS_ALERT")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            val result = tts?.setLanguage(Locale("ru", "RU"))
            if (result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED) {
                isTtsReady = true
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isServiceRunning = false
        broadcastServiceState(false)
        fusedLocationClient.removeLocationUpdates(locationCallback)
        connectivityManager.unregisterNetworkCallback(networkCallback)
        try { locationManager.unregisterGnssStatusCallback(gnssStatusCallback) } catch (e: Exception) { }
        tts?.shutdown()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
