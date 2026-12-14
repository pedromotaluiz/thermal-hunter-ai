package com.thermalhunter.ai.service

import android.Manifest
import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import com.thermalhunter.ai.data.StorageManager
import com.thermalhunter.ai.engine.IgcRecorder
import com.thermalhunter.ai.engine.LocalFlightEngine
import com.thermalhunter.ai.model.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class FlightForegroundService : Service(), SensorEventListener, LocationListener {

    companion object {
        private val _telemetry = MutableStateFlow(FlightTelemetry())
        val telemetry: StateFlow<FlightTelemetry> = _telemetry

        var isRunning = false
            private set

        var lastFlightSummary: FlightSummary? = null
            private set

        const val EXTRA_MODE = "mode"
        const val EXTRA_TARGET_LAT = "target_lat"
        const val EXTRA_TARGET_LON = "target_lon"
        const val EXTRA_TARGET_ELEV = "target_elev"
        const val EXTRA_SHADOW = "shadow"
        const val EXTRA_WIND_SPD = "wind_spd"
        const val EXTRA_WIND_DIR = "wind_dir"
    }

    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager
    private var engine: LocalFlightEngine? = null
    private var igcRecorder: IgcRecorder? = null

    private var latestPressureHpa: Double = 1013.25
    private var latestBaroAltM: Double? = null
    private var startTimeMillis: Long = 0L
    private var maxAltM: Double = 0.0
    private var maxClimbMs: Double = 0.0
    private var climbSum: Double = 0.0
    private var climbSamples: Int = 0
    private var flightModeName: String = "LOCAL"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        isRunning = true
        startTimeMillis = System.currentTimeMillis()

        val storage = StorageManager(this)
        val profile = storage.loadProfile()
        val mode = if (intent?.getStringExtra(EXTRA_MODE) == "XC") FlightMode.XC else FlightMode.LOCAL
        flightModeName = mode.name
        val targetLat = intent?.getDoubleExtra(EXTRA_TARGET_LAT, 0.0) ?: 0.0
        val targetLon = intent?.getDoubleExtra(EXTRA_TARGET_LON, 0.0) ?: 0.0
        val targetElev = intent?.getDoubleExtra(EXTRA_TARGET_ELEV, 0.0) ?: 0.0
        val shadow = intent?.getBooleanExtra(EXTRA_SHADOW, false) ?: false
        val windSpd = intent?.getDoubleExtra(EXTRA_WIND_SPD, 12.0) ?: 12.0
        val windDir = intent?.getDoubleExtra(EXTRA_WIND_DIR, 45.0) ?: 45.0

        val weather = WeatherBriefing(windSpeedKmh = windSpd, windDirectionDeg = windDir)
        engine = LocalFlightEngine(
            profile = profile,
            mode = mode,
            targetLat = targetLat,
            targetLon = targetLon,
            targetElevM = targetElev,
            weather = weather,
            knownThermals = storage.loadThermalSpots(),
            shadowMode = shadow
        )

        igcRecorder = IgcRecorder(this, profile.name.ifBlank { "Piloto" }, "${profile.wingBrand} ${profile.wingModel}")

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        sensorManager.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let { baro ->
            sensorManager.registerListener(this, baro, SensorManager.SENSOR_DELAY_GAME)
        }

        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, this)
        }

        return START_STICKY
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type == Sensor.TYPE_PRESSURE) {
            latestPressureHpa = event.values[0].toDouble()
            latestBaroAltM = SensorManager.getAltitude(SensorManager.PRESSURE_STANDARD_ATMOSPHERE, event.values[0]).toDouble()
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onLocationChanged(location: Location) {
        val e = engine ?: return
        val t = e.processTick(
            lat = location.latitude,
            lon = location.longitude,
            gpsAltM = location.altitude,
            baroAltM = latestBaroAltM,
            pressureHpa = latestPressureHpa,
            groundSpeedKmh = (location.speed * 3.6),
            trackDeg = location.bearing.toDouble(),
            nowMillis = System.currentTimeMillis()
        )
        _telemetry.value = t

        if (t.fusedAltitudeM > maxAltM) maxAltM = t.fusedAltitudeM
        if (t.varioMs > maxClimbMs) maxClimbMs = t.varioMs
        if (t.varioMs > 0.5) {
            climbSum += t.varioMs
            climbSamples++
        }

        igcRecorder?.writeFix(location.latitude, location.longitude, t.baroAltitudeM, location.altitude)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        try { sensorManager.unregisterListener(this) } catch (_: Exception) {}
        try { locationManager.removeUpdates(this) } catch (_: Exception) {}
        igcRecorder?.close()

        val durationSec = ((System.currentTimeMillis() - startTimeMillis) / 1000L).coerceAtLeast(1L)
        val avgClimb = if (climbSamples > 0) climbSum / climbSamples else 0.0
        lastFlightSummary = FlightSummary(
            durationSec = durationSec,
            maxAltitudeM = maxAltM,
            avgClimbMs = avgClimb,
            maxClimbMs = maxClimbMs,
            thermalsCount = (climbSamples / 15).coerceAtLeast(0),
            distanceKm = 0.0,
            observedGlide = StorageManager(this).loadProfile().calibratedGlide,
            shadowSuggestionsCount = engine?.shadowSuggestions ?: 0,
            shadowHitsCount = engine?.shadowHits ?: 0,
            mode = flightModeName,
            timestampMillis = System.currentTimeMillis()
        )
    }

    private fun startForegroundNotification() {
        val channelId = "thermal_hunter_flight"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(channelId, "Voo Ativo - Thermal Hunter AI", NotificationManager.IMPORTANCE_LOW)
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(this, channelId)
            .setContentTitle("Thermal Hunter AI em Voo")
            .setContentText("Sensores locais e gravação .IGC ativos")
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .build()
        startForeground(101, notification)
    }
}
