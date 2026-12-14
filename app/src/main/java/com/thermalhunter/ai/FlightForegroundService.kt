package com.thermalhunter.ai

import android.annotation.SuppressLint
import android.app.*
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.*
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.pow

class FlightForegroundService : Service(), LocationListener, SensorEventListener {

    companion object {
        const val CHANNEL_ID = "thermal_hunter_flight_channel"
        const val NOTIF_ID = 1001
        const val ACTION_START = "com.thermalhunter.ai.START_FLIGHT"
        const val ACTION_STOP = "com.thermalhunter.ai.STOP_FLIGHT"
        const val BROADCAST_TELEMETRY = "com.thermalhunter.ai.TELEMETRY"
        const val BROADCAST_FLIGHT_SAVED = "com.thermalhunter.ai.FLIGHT_SAVED"

        @Volatile
        var isRunning = false
    }

    private lateinit var locationManager: LocationManager
    private lateinit var sensorManager: SensorManager
    private var pressureSensor: Sensor? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastBaroAltM: Double? = null
    private var prevAltM: Double? = null
    private var prevAltTimeMs: Long = 0L
    private var currentVarioMs: Double = 0.0

    private val igcLines = mutableListOf<String>()
    private var trackPointsCount = 0
    private var lastKnownLoc: Location? = null
    private var flightMode = "XC"
    private var shadowMode = true

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        pressureSensor = sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopFlightAndSaveIgc()
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                flightMode = intent?.getStringExtra("flightMode") ?: "XC"
                shadowMode = intent?.getBooleanExtra("shadowMode", true) ?: true
                startFlight()
            }
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startFlight() {
        if (isRunning) return
        isRunning = true

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ThermalHunterAI::FlightLock").apply {
            acquire(6 * 60 * 60 * 1000L)
        }

        val repo = DiaryRepository(this)
        val profile = repo.getPilotProfile()
        val utcDate = SimpleDateFormat("ddMMyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        igcLines.clear()
        trackPointsCount = 0
        igcLines.add("AXTH140 ThermalHunterAI v1.4")
        igcLines.add("HFDTE$utcDate")
        igcLines.add("HFPLTPILOTINCHARGE:${profile.name}")
        igcLines.add("HFGTYGLIDERTYPE:${profile.wingBrand} ${profile.wingModel}")

        val notif = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Thermal Hunter AI • Voo $flightMode Ativo")
            .setContentText("Gravando rastreio .IGC e monitorando térmicas e planeio")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()

        startForeground(NOTIF_ID, notif)

        pressureSensor?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }

        try {
            // Registra imediatamente a última posição conhecida como ponto inicial do rastreio
            val initialLoc = locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: locationManager.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (initialLoc != null) {
                lastKnownLoc = initialLoc
                appendIgcBRecord(
                    initialLoc.latitude,
                    initialLoc.longitude,
                    lastBaroAltM?.toInt() ?: initialLoc.altitude.toInt(),
                    initialLoc.altitude.toInt()
                )
            }

            if (locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
            }
            if (locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 2500L, 3f, this)
            }
        } catch (_: Exception) {
        }
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_PRESSURE) {
            val hpa = event.values[0].toDouble()
            val alt = 44330.0 * (1.0 - (hpa / 1013.25).pow(0.1903))
            val now = System.currentTimeMillis()
            val pAlt = prevAltM
            if (pAlt != null && now - prevAltTimeMs >= 800L) {
                val dt = (now - prevAltTimeMs) / 1000.0
                val rawVario = (alt - pAlt) / dt
                currentVarioMs = currentVarioMs * 0.65 + rawVario * 0.35
                prevAltM = alt
                prevAltTimeMs = now
            } else if (pAlt == null) {
                prevAltM = alt
                prevAltTimeMs = now
            }
            lastBaroAltM = alt
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onLocationChanged(loc: Location) {
        lastKnownLoc = loc
        val altM = lastBaroAltM ?: loc.altitude
        if (lastBaroAltM == null) {
            val now = System.currentTimeMillis()
            val pAlt = prevAltM
            if (pAlt != null && now - prevAltTimeMs >= 900L) {
                val dt = (now - prevAltTimeMs) / 1000.0
                currentVarioMs = (loc.altitude - pAlt) / dt
            }
            prevAltM = loc.altitude
            prevAltTimeMs = now
        }

        appendIgcBRecord(loc.latitude, loc.longitude, lastBaroAltM?.toInt() ?: loc.altitude.toInt(), loc.altitude.toInt())

        val b = Intent(BROADCAST_TELEMETRY).apply {
            setPackage(packageName)
            putExtra("lat", loc.latitude)
            putExtra("lon", loc.longitude)
            putExtra("altM", altM)
            putExtra("varioMs", currentVarioMs)
            putExtra("speedKmh", loc.speed * 3.6)
            putExtra("bearing", loc.bearing)
            putExtra("pointsCount", trackPointsCount)
        }
        sendBroadcast(b)
    }

    private fun appendIgcBRecord(lat: Double, lon: Double, baroAlt: Int, gpsAlt: Int) {
        val utcTime = SimpleDateFormat("HHmmss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val latHem = if (lat < 0) 'S' else 'N'
        val absLat = kotlin.math.abs(lat)
        val latDeg = absLat.toInt()
        val latMin = (absLat - latDeg) * 60.0
        val latStr = String.format(Locale.US, "%02d%02d%03d%c", latDeg, latMin.toInt(), ((latMin % 1.0) * 1000).toInt(), latHem)

        val lonHem = if (lon < 0) 'W' else 'E'
        val absLon = kotlin.math.abs(lon)
        val lonDeg = absLon.toInt()
        val lonMin = (absLon - lonDeg) * 60.0
        val lonStr = String.format(Locale.US, "%03d%02d%03d%c", lonDeg, lonMin.toInt(), ((lonMin % 1.0) * 1000).toInt(), lonHem)

        val bAlt = baroAlt.coerceIn(0, 99999)
        val gAlt = gpsAlt.coerceIn(0, 99999)
        igcLines.add(String.format(Locale.US, "B%s%s%sA%05d%05d", utcTime, latStr, lonStr, bAlt, gAlt))
        trackPointsCount++
    }

    private fun stopFlightAndSaveIgc() {
        isRunning = false
        try {
            locationManager.removeUpdates(this)
            sensorManager.unregisterListener(this)
        } catch (_: Exception) {
        }
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }

        // Garante ao menos 3 pontos B se o piloto encerrou logo após testar no solo
        lastKnownLoc?.let { loc ->
            while (trackPointsCount < 3) {
                appendIgcBRecord(loc.latitude, loc.longitude, lastBaroAltM?.toInt() ?: loc.altitude.toInt(), loc.altitude.toInt())
            }
        }

        val stamp = SimpleDateFormat("yyyy-MM-dd_HHmmss", Locale.US).format(Date())
        val fileName = "ThermalHunter_${flightMode}_$stamp.igc"
        val content = igcLines.joinToString("\n") + "\n"

        var savedRecord: FlightRecord? = null
        var downloadLocation = "Downloads/$fileName"

        try {
            val repo = DiaryRepository(this)
            savedRecord = repo.importIgcTracklog(content, fileName)

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                    contentResolver.openOutputStream(uri)?.use { it.write(content.toByteArray(Charsets.UTF_8)) }
                }
            } else {
                @Suppress("DEPRECATION")
                val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                if (!dir.exists()) dir.mkdirs()
                val f = File(dir, fileName)
                f.writeText(content, Charsets.UTF_8)
                downloadLocation = f.absolutePath
            }
        } catch (_: Exception) {
        }

        val doneIntent = Intent(BROADCAST_FLIGHT_SAVED).apply {
            setPackage(packageName)
            putExtra("fileName", fileName)
            putExtra("downloadLocation", downloadLocation)
            putExtra("pointsCount", trackPointsCount)
            putExtra("distanceKm", savedRecord?.distanceKm ?: 0.0)
            putExtra("maxAltM", savedRecord?.maxAltM ?: 0)
            putExtra("thermalsDetected", savedRecord?.thermalsDetected ?: 0)
            putExtra("observedGlide", savedRecord?.observedGlide ?: -1.0)
        }
        sendBroadcast(doneIntent)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Gravação de Voo Thermal Hunter AI",
                NotificationManager.IMPORTANCE_LOW
            )
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(ch)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
