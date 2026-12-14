package com.thermalhunter.ai

import android.app.NotificationManager
import android.content.*
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.*

class HudActivity : AppCompatActivity() {

    private lateinit var hudView: FlightHudView
    private lateinit var tvModeBadge: TextView
    private lateinit var tvTacticalAdvice: TextView
    private lateinit var tvAlt: TextView
    private lateinit var tvVario: TextView
    private lateinit var tvSpeed: TextView

    private lateinit var repo: DiaryRepository
    private var profile = PilotProfile()
    private var spots: List<ThermalSpot> = emptyList()
    private var windFromDeg = 135.0
    private var flightMode = "XC"
    private var shadowMode = true
    private var previousDndFilter = NotificationManager.INTERRUPTION_FILTER_ALL
    private var toneGen: ToneGenerator? = null
    private var lastBeepMs = 0L

    private val telemetryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            val lat = intent.getDoubleExtra("lat", -29.1159)
            val lon = intent.getDoubleExtra("lon", -49.6879)
            val altM = intent.getDoubleExtra("altM", 0.0)
            val varioMs = intent.getDoubleExtra("varioMs", 0.0)
            val speedKmh = intent.getDoubleExtra("speedKmh", 0.0)
            val bearing = intent.getFloatExtra("bearing", 0f)
            onTelemetryUpdated(lat, lon, altM, varioMs, speedKmh, bearing)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_hud)

        repo = DiaryRepository(this)
        profile = repo.getPilotProfile()
        spots = repo.getThermalSpots()
        windFromDeg = repo.getWeather()?.windDirDeg ?: 135.0

        flightMode = intent.getStringExtra("flightMode") ?: "XC"
        shadowMode = intent.getBooleanExtra("shadowMode", true)

        hudView = findViewById(R.id.flightHudView)
        tvModeBadge = findViewById(R.id.tvHudModeBadge)
        tvTacticalAdvice = findViewById(R.id.tvHudTacticalAdvice)
        tvAlt = findViewById(R.id.tvHudAlt)
        tvVario = findViewById(R.id.tvHudVario)
        tvSpeed = findViewById(R.id.tvHudSpeed)

        val shadowLabel = if (shadowMode) "MODO SOMBRA" else "ÁUDIO ATIVO"
        tvModeBadge.text = "VOO $flightMode • $shadowLabel • ${spots.size} TÉRMICAS NO RADAR"

        try {
            toneGen = ToneGenerator(AudioManager.STREAM_ALARM, 85)
        } catch (_: Exception) {
        }

        enableShieldedDnd()

        val svcIntent = Intent(this, FlightForegroundService::class.java).apply {
            action = FlightForegroundService.ACTION_START
            putExtra("flightMode", flightMode)
            putExtra("shadowMode", shadowMode)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(svcIntent)
        } else {
            startService(svcIntent)
        }

        findViewById<Button>(R.id.btnFinishFlight).setOnClickListener {
            finishFlightCleanly()
        }
    }

    private fun onTelemetryUpdated(lat: Double, lon: Double, altM: Double, varioMs: Double, speedKmh: Double, bearing: Float) {
        tvAlt.text = String.format(Locale.US, "ALT
%.0f m", altM)
        tvVario.text = String.format(Locale.US, "VARIO
%+.1f m/s", varioMs)
        tvSpeed.text = String.format(Locale.US, "VEL
%.0f km/h", speedKmh)

        val currentHourUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.HOUR_OF_DAY)

        // Seleciona o melhor gatilho térmico próximo compatível com o vento e horário
        val bestSpot = spots
            .map { spot ->
                val distM = GeoUtils.haversineMeters(lat, lon, spot.lat, spot.lon)
                val windDiff = GeoUtils.angleDiffDegrees(windFromDeg, spot.predominantWindDeg)
                val windBonus = if (windDiff <= 45.0) 1.5 else 0.8
                val hourBonus = if (spot.peakHoursUtc.any { kotlin.math.abs(it - currentHourUtc) <= 1 }) 1.3 else 1.0
                val score = (spot.avgClimbMs * (1.0 + spot.occurrences * 0.1) * windBonus * hourBonus) / (1.0 + distM / 1500.0)
                Pair(spot, score)
            }
            .filter { GeoUtils.haversineMeters(lat, lon, it.first.lat, it.first.lon) <= 15000.0 }
            .maxByOrNull { it.second }
            ?.first

        hudView.updateState(lat, lon, bearing, windFromDeg, spots, bestSpot)

        // Lógica McCready simplificada + alertas de piso
        val urgentLowFloor = altM > 20.0 && altM <= profile.floorAltMeters
        val strongSink = varioMs <= -2.6

        if (urgentLowFloor) {
            tvTacticalAdvice.text = "ALERTA PISO (${altM.toInt()}m): PRIORIZE POUSO SEGURO!"
            triggerAlertTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 300)
        } else if (varioMs >= 1.2) {
            tvTacticalAdvice.text = String.format(Locale.US, "NÚCLEO FORTE (%+.1f m/s): CENTRALIZE E SUBA!", varioMs)
            if (!shadowMode) triggerAlertTone(ToneGenerator.TONE_PROP_BEEP, 120)
        } else if (strongSink) {
            tvTacticalAdvice.text = "DESCENDENTE FORTE: ACELERE PARA SAIR DO SOTAVENTO!"
            triggerAlertTone(ToneGenerator.TONE_PROP_NACK, 200)
        } else if (bestSpot != null) {
            val distKm = GeoUtils.haversineMeters(lat, lon, bestSpot.lat, bestSpot.lon) / 1000.0
            val brg = GeoUtils.bearingDegrees(lat, lon, bestSpot.lat, bestSpot.lon).toInt()
            tvTacticalAdvice.text = String.format(
                Locale.US,
                "ALVO ${bestSpot.id}: %.1f km (proa %03d°) • Média +%.1f m/s",
                distKm, brg, bestSpot.avgClimbMs
            )
        } else {
            tvTacticalAdvice.text = String.format(Locale.US, "TRANSITANDO • PLANEIO ALVO %.1f:1", profile.calibratedGlide)
        }
    }

    private fun triggerAlertTone(toneType: Int, durationMs: Int) {
        val now = System.currentTimeMillis()
        if (now - lastBeepMs >= 1600L) {
            lastBeepMs = now
            try {
                toneGen?.startTone(toneType, durationMs)
            } catch (_: Exception) {
            }
        }
    }

    private fun enableShieldedDnd() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                previousDndFilter = nm.currentInterruptionFilter
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
            }
        } catch (_: Exception) {
        }
    }

    private fun restoreDnd() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.isNotificationPolicyAccessGranted) {
                nm.setInterruptionFilter(previousDndFilter)
            }
        } catch (_: Exception) {
        }
    }

    private fun finishFlightCleanly() {
        val stopIntent = Intent(this, FlightForegroundService::class.java).apply {
            action = FlightForegroundService.ACTION_STOP
        }
        startService(stopIntent)
        restoreDnd()
        Toast.makeText(this, "Voo finalizado! Tracklog .IGC salvo em Downloads e estudado.", Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(FlightForegroundService.BROADCAST_TELEMETRY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(telemetryReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(telemetryReceiver, filter)
        }
    }

    override fun onPause() {
        super.onPause()
        try {
            unregisterReceiver(telemetryReceiver)
        } catch (_: Exception) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            toneGen?.release()
        } catch (_: Exception) {
        }
    }
}
