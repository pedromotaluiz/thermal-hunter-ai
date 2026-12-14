package com.thermalhunter.ai

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.*
import android.graphics.Color
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.util.*

class HudActivity : AppCompatActivity() {

    private lateinit var hudView: FlightHudView
    private lateinit var hudMapWebView: WebView
    private lateinit var btnToggleHudView: Button
    private lateinit var btnFinishFlight: Button
    private lateinit var tvModeBadge: TextView
    private lateinit var tvHudGlideStatus: TextView
    private lateinit var tvTacticalAdvice: TextView
    private lateinit var tvAlt: TextView
    private lateinit var tvVario: TextView
    private lateinit var tvSpeed: TextView

    private lateinit var repo: DiaryRepository
    private var profile = PilotProfile()
    private var spots: List<ThermalSpot> = emptyList()
    private var targetWp: TargetWaypoint? = null
    private var windFromDeg = 135.0
    private var flightMode = "XC"
    private var shadowMode = true
    private var showingMap = false
    private var mapReady = false
    private var isFinishingFlight = false
    private var previousDndFilter = NotificationManager.INTERRUPTION_FILTER_ALL
    private var toneGen: ToneGenerator? = null
    private var lastBeepMs = 0L

    private val telemetryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent == null) return
            when (intent.action) {
                FlightForegroundService.BROADCAST_TELEMETRY -> {
                    val lat = intent.getDoubleExtra("lat", -29.1159)
                    val lon = intent.getDoubleExtra("lon", -49.6879)
                    val altM = intent.getDoubleExtra("altM", 0.0)
                    val varioMs = intent.getDoubleExtra("varioMs", 0.0)
                    val speedKmh = intent.getDoubleExtra("speedKmh", 0.0)
                    val bearing = intent.getFloatExtra("bearing", 0f)
                    val pts = intent.getIntExtra("pointsCount", 0)
                    onTelemetryUpdated(lat, lon, altM, varioMs, speedKmh, bearing, pts)
                }
                FlightForegroundService.BROADCAST_FLIGHT_SAVED -> {
                    val fileName = intent.getStringExtra("fileName") ?: "voo.igc"
                    val pointsCount = intent.getIntExtra("pointsCount", 0)
                    val distanceKm = intent.getDoubleExtra("distanceKm", 0.0)
                    val maxAltM = intent.getIntExtra("maxAltM", 0)
                    val thermalsDetected = intent.getIntExtra("thermalsDetected", 0)
                    val obsGlide = intent.getDoubleExtra("observedGlide", -1.0)
                    showPostFlightLearningDialog(fileName, pointsCount, distanceKm, maxAltM, thermalsDetected, obsGlide)
                }
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_hud)

        flightMode = intent.getStringExtra("flightMode") ?: "XC"
        shadowMode = intent.getBooleanExtra("shadowMode", true)

        repo = DiaryRepository(this)
        profile = repo.getPilotProfile()
        spots = repo.getThermalSpots()
        targetWp = repo.getTargetWaypoint(flightMode)
        windFromDeg = repo.getWeather()?.windDirDeg ?: 135.0

        hudView = findViewById(R.id.flightHudView)
        hudMapWebView = findViewById(R.id.hudMapWebView)
        btnToggleHudView = findViewById(R.id.btnToggleHudView)
        btnFinishFlight = findViewById(R.id.btnFinishFlight)
        tvModeBadge = findViewById(R.id.tvHudModeBadge)
        tvHudGlideStatus = findViewById(R.id.tvHudGlideStatus)
        tvTacticalAdvice = findViewById(R.id.tvHudTacticalAdvice)
        tvAlt = findViewById(R.id.tvHudAlt)
        tvVario = findViewById(R.id.tvHudVario)
        tvSpeed = findViewById(R.id.tvHudSpeed)

        val shadowLabel = if (shadowMode) "SOMBRA" else "ÁUDIO"
        tvModeBadge.text = "VOO $flightMode • $shadowLabel • GRAVANDO RASTREIO"

        setupInFlightGoogleMap()

        btnToggleHudView.setOnClickListener {
            showingMap = !showingMap
            if (showingMap) {
                hudView.visibility = View.GONE
                hudMapWebView.visibility = View.VISIBLE
                btnToggleHudView.text = "VER RADAR"
            } else {
                hudMapWebView.visibility = View.GONE
                hudView.visibility = View.VISIBLE
                btnToggleHudView.text = "VER MAPA"
            }
        }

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

        btnFinishFlight.setOnClickListener {
            if (isFinishingFlight) return@setOnClickListener
            isFinishingFlight = true
            btnFinishFlight.isEnabled = false
            btnFinishFlight.text = "GERANDO RASTREIO E ENVIANDO AO APRENDIZADO..."
            val stopIntent = Intent(this, FlightForegroundService::class.java).apply {
                action = FlightForegroundService.ACTION_STOP
            }
            startService(stopIntent)
            restoreDnd()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupInFlightGoogleMap() {
        hudMapWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
        }
        hudMapWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                mapReady = true
                val startLat = targetWp?.lat ?: spots.firstOrNull()?.lat ?: -29.1159
                val startLon = targetWp?.lon ?: spots.firstOrNull()?.lon ?: -49.6879
                val wpLat = targetWp?.lat?.toString() ?: "null"
                val wpLon = targetWp?.lon?.toString() ?: "null"
                val spotsArr = JSONArray()
                for (s in spots) {
                    spotsArr.put(JSONObject().apply {
                        put("id", s.id); put("lat", s.lat); put("lon", s.lon); put("avg", s.avgClimbMs)
                    })
                }
                hudMapWebView.evaluateJavascript(
                    "if(window.setupHudMap){window.setupHudMap($startLat, $startLon, $wpLat, $wpLon, '$flightMode', ${spotsArr});}",
                    null
                )
            }
        }
        val html = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<style>
  html, body, #map { margin:0; padding:0; width:100%; height:100%; background:#000; }
  .leaflet-control-attribution, .leaflet-control-zoom { display:none !important; }
</style>
</head>
<body>
<div id="map"></div>
<script>
  var hMap = null, pMark = null, gLine = null, trackPoly = null, trackPts = [], gLat = null, gLon = null;
  window.setupHudMap = function(lat, lon, wpLat, wpLon, mode, spots) {
    if (typeof L === 'undefined') return;
    gLat = wpLat; gLon = wpLon;
    hMap = L.map('map', { zoomControl: false }).setView([lat, lon], (mode === 'XC') ? 11 : 14);
    L.tileLayer('https://mt1.google.com/vt/lyrs=y&x={x}&y={y}&z={z}', { maxZoom: 20 }).addTo(hMap);
    spots.forEach(function(s) {
      L.circleMarker([s.lat, s.lon], { radius: 6, color: '#FF9100', fillColor: '#FF9100', fillOpacity: 0.78, weight: 1 }).addTo(hMap);
    });
    if (wpLat !== null && wpLon !== null) {
      var col = (mode === 'XC') ? '#FF4081' : '#29B6F6';
      L.circleMarker([wpLat, wpLon], { radius: 11, color: '#FFF', fillColor: col, fillOpacity: 0.95, weight: 3 }).addTo(hMap);
    }
    trackPoly = L.polyline([], { color: '#00E676', weight: 4 }).addTo(hMap);
    pMark = L.circleMarker([lat, lon], { radius: 9, color: '#FFF', fillColor: '#00E676', fillOpacity: 1, weight: 2 }).addTo(hMap);
  };
  window.updatePilotHudPos = function(lat, lon) {
    if (!hMap || !pMark) return;
    pMark.setLatLng([lat, lon]);
    trackPts.push([lat, lon]);
    if (trackPoly) trackPoly.setLatLngs(trackPts);
    hMap.panTo([lat, lon]);
    if (gLat !== null && gLon !== null) {
      if (gLine) hMap.removeLayer(gLine);
      gLine = L.polyline([[lat, lon], [gLat, gLon]], { color: '#29B6F6', weight: 3, dashArray: '8,6' }).addTo(hMap);
    }
  };
</script>
</body>
</html>
        """.trimIndent()
        hudMapWebView.loadDataWithBaseURL("https://www.google.com/", html, "text/html", "UTF-8", null)
    }

    private fun onTelemetryUpdated(
        lat: Double,
        lon: Double,
        altM: Double,
        varioMs: Double,
        speedKmh: Double,
        bearing: Float,
        pointsCount: Int
    ) {
        val shadowLabel = if (shadowMode) "SOMBRA" else "ÁUDIO"
        tvModeBadge.text = "VOO $flightMode • $shadowLabel • RASTREIO: ${pointsCount} pts"
        tvAlt.text = String.format(Locale.US, "ALT\n%.0f m", altM)
        tvVario.text = String.format(Locale.US, "VARIO\n%+.1f m/s", varioMs)
        tvSpeed.text = String.format(Locale.US, "VEL\n%.0f km/h", speedKmh)

        if (mapReady) {
            hudMapWebView.evaluateJavascript("if(window.updatePilotHudPos){window.updatePilotHudPos($lat, $lon);}", null)
        }

        val currentHourUtc = Calendar.getInstance(TimeZone.getTimeZone("UTC")).get(Calendar.HOUR_OF_DAY)

        val bestSpot = spots
            .map { spot ->
                val distM = GeoUtils.haversineMeters(lat, lon, spot.lat, spot.lon)
                val windDiff = GeoUtils.angleDiffDegrees(windFromDeg, spot.predominantWindDeg)
                val windBonus = if (windDiff <= 45.0) 1.5 else 0.8
                val hourBonus = if (spot.peakHoursUtc.any { kotlin.math.abs(it - currentHourUtc) <= 1 }) 1.3 else 1.0
                val score = (spot.avgClimbMs * (1.0 + spot.occurrences * 0.1) * windBonus * hourBonus) / (1.0 + distM / 1500.0)
                Pair(spot, score)
            }
            .filter { GeoUtils.haversineMeters(lat, lon, it.first.lat, it.first.lon) <= 20000.0 }
            .maxByOrNull { it.second }
            ?.first

        hudView.updateState(lat, lon, bearing, windFromDeg, spots, bestSpot, targetWp)

        var glideWarningAlert = false
        val wp = targetWp
        if (wp != null) {
            val distM = GeoUtils.haversineMeters(lat, lon, wp.lat, wp.lon)
            val distKm = distM / 1000.0
            val wpBrg = GeoUtils.bearingDegrees(lat, lon, wp.lat, wp.lon).toInt()
            val reqGlide = GeoUtils.requiredGlideRatio(distM, altM, profile.floorAltMeters)
            val arrAlt = GeoUtils.estimatedArrivalAltMeters(distM, altM, profile.calibratedGlide)
            val reqStr = if (reqGlide != null && reqGlide < 99.0) String.format(Locale.US, "%.1f:1", reqGlide) else "ALTO"

            if (flightMode == "LOCAL") {
                tvHudGlideStatus.text = String.format(
                    Locale.US,
                    "POUSO: %.2f km (%03d°) • Nec. %s (Vela %.1f:1) • Chega %.0fm",
                    distKm, wpBrg, reqStr, profile.calibratedGlide, arrAlt
                )
                if (altM > 30.0 && (reqGlide == null || reqGlide > profile.calibratedGlide * 0.92)) {
                    tvHudGlideStatus.setTextColor(Color.parseColor("#FF5252"))
                    glideWarningAlert = true
                } else if (altM > 30.0 && reqGlide != null && reqGlide > profile.calibratedGlide * 0.75) {
                    tvHudGlideStatus.setTextColor(Color.parseColor("#FFAB00"))
                } else {
                    tvHudGlideStatus.setTextColor(Color.parseColor("#00E676"))
                }
            } else {
                tvHudGlideStatus.text = String.format(
                    Locale.US,
                    "GOAL XC: %.1f km (%03d°) • Planeio direto %s (Vela %.1f:1)",
                    distKm, wpBrg, reqStr, profile.calibratedGlide
                )
                tvHudGlideStatus.setTextColor(Color.parseColor("#29B6F6"))
            }
        } else {
            tvHudGlideStatus.text = String.format(Locale.US, "Sem pouso marcado • Planeio calibrado: %.1f:1", profile.calibratedGlide)
        }

        val urgentLowFloor = altM > 20.0 && altM <= profile.floorAltMeters
        val strongSink = varioMs <= -2.6

        if (urgentLowFloor) {
            tvTacticalAdvice.text = "ALERTA PISO (${altM.toInt()}m): PRIORIZE POUSO IMEDIATO!"
            triggerAlertTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 300)
        } else if (glideWarningAlert) {
            tvTacticalAdvice.text = "ALERTA RETORNO: NO LIMITE DO PLANEIO PARA O POUSO!"
            triggerAlertTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 260)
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
                "TÉRMICA ${bestSpot.id}: %.1f km (proa %03d°) • Média +%.1f m/s",
                distKm, brg, bestSpot.avgClimbMs
            )
        } else {
            tvTacticalAdvice.text = String.format(Locale.US, "TRANSITANDO • PLANEIO ALVO %.1f:1", profile.calibratedGlide)
        }
    }

    private fun showPostFlightLearningDialog(
        fileName: String,
        pointsCount: Int,
        distanceKm: Double,
        maxAltM: Int,
        thermalsDetected: Int,
        obsGlide: Double
    ) {
        val glideLine = if (obsGlide > 0.0) {
            String.format(Locale.US, "• Planeio real medido: %.1f:1 (calibração atualizada)\n", obsGlide)
        } else {
            "• Planeio base mantido em ${repo.getPilotProfile().calibratedGlide}:1\n"
        }

        val totalSpotsNow = repo.getThermalSpots().size
        val totalFlightsNow = repo.getFlightRecords().size

        AlertDialog.Builder(this)
            .setTitle("Voo Encerrado e Enviado ao Aprendizado!")
            .setCancelable(false)
            .setMessage(
                "Rastreio gerado e salvo:\n" +
                "Downloads/$fileName ($pointsCount pontos GPS)\n\n" +
                "Resumo enviado para a Base de Aprendizado:\n" +
                String.format(Locale.US, "• Distância percorrida: %.2f km\n", distanceKm) +
                "• Altitude máxima: ${maxAltM} m\n" +
                "• Térmicas extraídas neste voo: $thermalsDetected\n" +
                glideLine +
                "\nBase de Conhecimento atualizada:\n" +
                "$totalSpotsNow térmicas • $totalFlightsNow voos estudados"
            )
            .setPositiveButton("VOLTAR À TELA INICIAL") { _, _ ->
                finish()
            }
            .show()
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

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(FlightForegroundService.BROADCAST_TELEMETRY)
            addAction(FlightForegroundService.BROADCAST_FLIGHT_SAVED)
        }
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
