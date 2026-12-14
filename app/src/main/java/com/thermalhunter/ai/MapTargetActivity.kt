package com.thermalhunter.ai

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.*
import kotlin.concurrent.thread

class MapTargetActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var tvMapTitle: TextView
    private lateinit var tvMapSubtitle: TextView
    private lateinit var tvSelectedPointInfo: TextView
    private lateinit var tvSelectedGlidePreview: TextView
    private lateinit var tvMapGeminiBriefing: TextView

    private lateinit var repo: DiaryRepository
    private var profile = PilotProfile()
    private var spots: List<ThermalSpot> = emptyList()

    private var flightMode = "LOCAL"
    private var shadowMode = true

    private var pilotLat = -29.1159
    private var pilotLon = -49.6879
    private var pilotAltM = 450.0

    private var selectedLat: Double? = null
    private var selectedLon: Double? = null

    @SuppressLint("SetJavaScriptEnabled", "MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_map_target)

        repo = DiaryRepository(this)
        profile = repo.getPilotProfile()
        spots = repo.getThermalSpots()

        flightMode = intent.getStringExtra("flightMode") ?: "LOCAL"
        shadowMode = intent.getBooleanExtra("shadowMode", true)

        webView = findViewById(R.id.mapWebView)
        tvMapTitle = findViewById(R.id.tvMapTitle)
        tvMapSubtitle = findViewById(R.id.tvMapSubtitle)
        tvSelectedPointInfo = findViewById(R.id.tvSelectedPointInfo)
        tvSelectedGlidePreview = findViewById(R.id.tvSelectedGlidePreview)
        tvMapGeminiBriefing = findViewById(R.id.tvMapGeminiBriefing)

        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            null
        }
        if (loc != null) {
            pilotLat = loc.latitude
            pilotLon = loc.longitude
            if (loc.hasAltitude() && loc.altitude > 10.0) {
                pilotAltM = loc.altitude
            }
        } else if (spots.isNotEmpty()) {
            pilotLat = spots.first().lat
            pilotLon = spots.first().lon
        }

        val savedWp = repo.getTargetWaypoint(flightMode)
        if (savedWp != null) {
            selectedLat = savedWp.lat
            selectedLon = savedWp.lon
        }

        val btnConfirm = findViewById<Button>(R.id.btnConfirmTargetAndFly)
        if (flightMode == "XC") {
            tvMapTitle.text = "VOO XC • TOQUE NO GOOGLE MAPS PARA MARCAR O GOAL"
            tvMapTitle.setTextColor(android.graphics.Color.parseColor("#FF5252"))
            tvMapSubtitle.text = "Marque o Goal do seu Cross-Country para calcular rota, térmicas e briefing Gemini."
            btnConfirm.text = "CONFIRMAR GOAL XC E INICIAR RASTREIO"
        } else {
            tvMapTitle.text = "VOO LOCAL • TOQUE NO GOOGLE MAPS PARA MARCAR O POUSO"
            tvMapTitle.setTextColor(android.graphics.Color.parseColor("#00E676"))
            tvMapSubtitle.text = "Marque o pouso oficial para monitorar distância, altura e planeio de retorno."
            btnConfirm.text = "CONFIRMAR POUSO E INICIAR RASTREIO"
        }

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            cacheMode = WebSettings.LOAD_DEFAULT
            allowContentAccess = true
        }
        webView.webChromeClient = WebChromeClient()
        webView.addJavascriptInterface(MapBridge(), "AndroidMap")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                pushInitialStateToMap()
            }
        }
        webView.loadDataWithBaseURL("https://www.google.com/", buildGoogleMapsHtml(), "text/html", "UTF-8", null)

        findViewById<Button>(R.id.btnToggleMapLayer).setOnClickListener {
            webView.evaluateJavascript("if(window.toggleBaseLayer){window.toggleBaseLayer();}", null)
        }

        findViewById<Button>(R.id.btnMapCenterGps).setOnClickListener {
            webView.evaluateJavascript("if(window.centerOnPilot){window.centerOnPilot();}", null)
        }

        findViewById<Button>(R.id.btnMapGeminiRoute).setOnClickListener {
            generateRouteGeminiBriefing()
        }

        btnConfirm.setOnClickListener {
            val lat = selectedLat
            val lon = selectedLon
            if (lat == null || lon == null) {
                Toast.makeText(this, "Toque no mapa para marcar o ponto antes de iniciar!", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val label = if (flightMode == "XC") "Goal XC" else "Pouso Oficial"
            repo.saveTargetWaypoint(TargetWaypoint(flightMode, label, lat, lon))

            val hudIntent = Intent(this, HudActivity::class.java).apply {
                putExtra("flightMode", flightMode)
                putExtra("shadowMode", shadowMode)
            }
            startActivity(hudIntent)
            finish()
        }

        updateSelectionBanner()
    }

    private fun pushInitialStateToMap() {
        val spotsJson = JSONArray()
        for (s in spots) {
            spotsJson.put(JSONObject().apply {
                put("id", s.id)
                put("lat", s.lat)
                put("lon", s.lon)
                put("avg", s.avgClimbMs)
                put("occ", s.occurrences)
                put("wind", s.predominantWindDeg.toInt())
            })
        }
        val selLatStr = selectedLat?.toString() ?: "null"
        val selLonStr = selectedLon?.toString() ?: "null"
        val js = "if(window.initMapData){window.initMapData($pilotLat, $pilotLon, '$flightMode', $selLatStr, $selLonStr, ${spotsJson});}"
        webView.evaluateJavascript(js, null)
    }

    inner class MapBridge {
        @JavascriptInterface
        fun onTargetSelected(lat: Double, lon: Double) {
            selectedLat = lat
            selectedLon = lon
            runOnUiThread {
                updateSelectionBanner()
            }
        }
    }

    private fun updateSelectionBanner() {
        val lat = selectedLat ?: return
        val lon = selectedLon ?: return
        val distM = GeoUtils.haversineMeters(pilotLat, pilotLon, lat, lon)
        val distKm = distM / 1000.0
        val brg = GeoUtils.bearingDegrees(pilotLat, pilotLon, lat, lon)
        val card = GeoUtils.cardinalDirection(brg)

        val titlePrefix = if (flightMode == "XC") "Goal XC" else "Pouso Oficial"
        tvSelectedPointInfo.text = String.format(
            Locale.US,
            "%s: %.2f km (proa %03d° %s) • %.5f, %.5f",
            titlePrefix, distKm, brg.toInt(), card, lat, lon
        )

        val reqGlide = GeoUtils.requiredGlideRatio(distM, pilotAltM, profile.floorAltMeters)
        val arrivalAlt = GeoUtils.estimatedArrivalAltMeters(distM, pilotAltM, profile.calibratedGlide)
        val reqText = if (reqGlide != null && reqGlide < 99.0) {
            String.format(Locale.US, "%.1f:1", reqGlide)
        } else {
            "fora de planeio direto"
        }

        if (flightMode == "LOCAL") {
            val marginOk = arrivalAlt >= profile.floorAltMeters
            tvSelectedGlidePreview.text = String.format(
                Locale.US,
                "Planeio nec. (alt ~%.0fm / piso %dm): %s | Vela: %.1f:1 | Chegada est.: %.0fm",
                pilotAltM, profile.floorAltMeters, reqText, profile.calibratedGlide, arrivalAlt
            )
            tvSelectedGlidePreview.setTextColor(
                android.graphics.Color.parseColor(if (marginOk) "#00E676" else "#FF9100")
            )
        } else {
            val corridorSpots = spots.count { s ->
                val dToGoal = GeoUtils.haversineMeters(s.lat, s.lon, lat, lon)
                val dFromStart = GeoUtils.haversineMeters(pilotLat, pilotLon, s.lat, s.lon)
                dToGoal + dFromStart <= distM * 1.25
            }
            tvSelectedGlidePreview.text = String.format(
                Locale.US,
                "Rota XC: %.1f km • Planeio direto: %s | %d gatilhos térmicos no corredor",
                distKm, reqText, corridorSpots
            )
            tvSelectedGlidePreview.setTextColor(android.graphics.Color.parseColor("#29B6F6"))
        }
    }

    private fun generateRouteGeminiBriefing() {
        val lat = selectedLat
        val lon = selectedLon
        if (lat == null || lon == null) {
            Toast.makeText(this, "Toque no mapa para marcar o ponto primeiro!", Toast.LENGTH_SHORT).show()
            return
        }
        val distKm = GeoUtils.haversineMeters(pilotLat, pilotLon, lat, lon) / 1000.0
        val brg = GeoUtils.bearingDegrees(pilotLat, pilotLon, lat, lon).toInt()
        val card = GeoUtils.cardinalDirection(brg.toDouble())
        val cachedW = repo.getWeather()

        if (profile.geminiApiKey.isEmpty()) {
            val windInfo = cachedW?.let { "Vento ${it.windDirDeg.toInt()}° a ${it.windSpeedKmh.toInt()} km/h, teto ${it.cloudBaseEstM}m." }
                ?: "Atualize a meteorologia na tela inicial para ver vento e teto."
            tvMapGeminiBriefing.text = String.format(
                Locale.US,
                "Briefing Offline: Rumo %03d° (%s), distância %.1f km. %s Configure sua chave Gemini no Cadastro para análise tática completa.",
                brg, card, distKm, windInfo
            )
            return
        }

        tvMapGeminiBriefing.text = "Consultando Gemini sobre a rota até o ponto marcado..."
        val windDesc = cachedW?.let {
            "Temperatura ${it.tempC}°C, teto ${it.cloudBaseEstM}m, vento ${it.windDirDeg.toInt()}° a ${it.windSpeedKmh.toInt()} km/h."
        } ?: "Meteorologia local ainda não baixada."

        val modeDesc = if (flightMode == "XC") {
            "voo de Cross-Country (XC) com Goal marcado a ${String.format(Locale.US, "%.1f", distKm)} km na proa $brg° ($card)"
        } else {
            "voo local com pouso oficial marcado a ${String.format(Locale.US, "%.1f", distKm)} km na proa $brg° ($card) e piso de segurança em ${profile.floorAltMeters}m"
        }

        val prompt = "Você é um copiloto tático de parapente. Piloto ${profile.name}, vela ${profile.wingBrand} ${profile.wingModel} (${profile.wingClass}, planeio ${profile.calibratedGlide}:1). Ele marcou um $modeDesc. Clima atual: $windDesc Base tem ${spots.size} térmicas mapeadas na região. Dê um briefing tático direto em português (máximo 3 frases) sobre componente de vento, altura mínima de segurança e estratégia."

        thread {
            val reply = callGemini(profile.geminiApiKey, prompt)
            runOnUiThread {
                tvMapGeminiBriefing.text = reply ?: "Não foi possível obter resposta do Gemini agora. Verifique sua conexão."
            }
        }
    }

    private fun callGemini(apiKey: String, prompt: String): String? {
        return try {
            val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
            val payload = JSONObject().apply {
                put("contents", JSONArray().put(JSONObject().apply {
                    put("parts", JSONArray().put(JSONObject().apply {
                        put("text", prompt)
                    }))
                }))
            }
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                doOutput = true
                connectTimeout = 12000
                readTimeout = 12000
            }
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(payload.toString()) }
            val resp = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            val candidates = JSONObject(resp).getJSONArray("candidates")
            candidates.getJSONObject(0).getJSONObject("content").getJSONArray("parts").getJSONObject(0).getString("text").trim()
        } catch (_: Exception) {
            null
        }
    }

    private fun buildGoogleMapsHtml(): String {
        return """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" />
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js"></script>
<style>
  html, body, #map { margin:0; padding:0; width:100%; height:100%; background:#0b1015; }
  .leaflet-control-attribution { display:none !important; }
  .leaflet-top { top: 76px !important; }
</style>
</head>
<body>
<div id="map"></div>
<script>
  var map = null;
  var googleHybridLayer = null;
  var googleRoadLayer = null;
  var isSatellite = true;
  var pilotMarker = null;
  var targetMarker = null;
  var glideLine = null;
  var pLat = -29.1159, pLon = -49.6879;
  var curMode = 'LOCAL';

  function initFallbackCanvas(lat, lon, mode, selLat, selLon, spots) {
    var div = document.getElementById('map');
    div.innerHTML = '<canvas id="offCanvas" style="width:100%;height:100%;display:block;"></canvas>';
    var c = document.getElementById('offCanvas');
    c.width = window.innerWidth;
    c.height = window.innerHeight;
    var ctx = c.getContext('2d');
    var scaleDeg = (mode === 'XC') ? 0.35 : 0.08;
    var tLat = selLat, tLon = selLon;

    function toXY(la, lo) {
      var x = c.width/2 + ((lo - lon) / scaleDeg) * (c.width * 0.42);
      var y = c.height/2 - ((la - lat) / scaleDeg) * (c.width * 0.42);
      return [x, y];
    }
    function fromXY(x, y) {
      var lo = lon + ((x - c.width/2) / (c.width * 0.42)) * scaleDeg;
      var la = lat - ((y - c.height/2) / (c.width * 0.42)) * scaleDeg;
      return [la, lo];
    }
    function draw() {
      ctx.fillStyle = '#0b1015';
      ctx.fillRect(0, 0, c.width, c.height);
      ctx.strokeStyle = '#1e2733';
      ctx.lineWidth = 1;
      for (var r=60; r<c.width; r+=60) {
        ctx.beginPath(); ctx.arc(c.width/2, c.height/2, r, 0, Math.PI*2); ctx.stroke();
      }
      spots.forEach(function(s) {
        var pt = toXY(s.lat, s.lon);
        ctx.fillStyle = '#FF9100';
        ctx.beginPath(); ctx.arc(pt[0], pt[1], 5, 0, Math.PI*2); ctx.fill();
      });
      var pXY = toXY(lat, lon);
      ctx.fillStyle = '#00E676';
      ctx.beginPath(); ctx.arc(pXY[0], pXY[1], 8, 0, Math.PI*2); ctx.fill();
      if (tLat !== null && tLon !== null) {
        var tXY = toXY(tLat, tLon);
        ctx.strokeStyle = (mode === 'XC') ? '#FF5252' : '#29B6F6';
        ctx.lineWidth = 3;
        ctx.beginPath(); ctx.moveTo(pXY[0], pXY[1]); ctx.lineTo(tXY[0], tXY[1]); ctx.stroke();
        ctx.fillStyle = (mode === 'XC') ? '#FF5252' : '#29B6F6';
        ctx.beginPath(); ctx.arc(tXY[0], tXY[1], 10, 0, Math.PI*2); ctx.fill();
      }
    }
    c.addEventListener('click', function(ev) {
      var coords = fromXY(ev.clientX, ev.clientY);
      tLat = coords[0]; tLon = coords[1];
      draw();
      if (window.AndroidMap) window.AndroidMap.onTargetSelected(tLat, tLon);
    });
    draw();
  }

  window.initMapData = function(lat, lon, mode, selLat, selLon, spots) {
    pLat = lat; pLon = lon; curMode = mode;
    if (typeof L === 'undefined') {
      initFallbackCanvas(lat, lon, mode, selLat, selLon, spots);
      return;
    }
    var zoom = (mode === 'XC') ? 10 : 14;
    map = L.map('map', { zoomControl: true }).setView([lat, lon], zoom);

    // Google Maps Satélite Híbrido (Imagens de Satélite Google + Nomes de Ruas/Cidades)
    googleHybridLayer = L.tileLayer('https://mt1.google.com/vt/lyrs=y&x={x}&y={y}&z={z}', {
      maxZoom: 20
    }).addTo(map);

    // Google Maps Mapa Padrão (Ruas e Estradas Google)
    googleRoadLayer = L.tileLayer('https://mt1.google.com/vt/lyrs=m&x={x}&y={y}&z={z}', {
      maxZoom: 20
    });

    spots.forEach(function(s) {
      L.circleMarker([s.lat, s.lon], {
        radius: 6 + Math.min(s.occ, 15) * 0.4,
        color: '#FF9100',
        fillColor: '#FF9100',
        fillOpacity: 0.78,
        weight: 1
      }).bindPopup('<b>' + s.id + '</b><br/>Média: +' + s.avg + ' m/s (' + s.occ + 'x)<br/>Vento: ' + s.wind + '°').addTo(map);
    });

    pilotMarker = L.circleMarker([lat, lon], {
      radius: 9,
      color: '#FFFFFF',
      fillColor: '#00E676',
      fillOpacity: 1.0,
      weight: 2
    }).bindPopup('Sua Posição / Decolagem').addTo(map);

    function setPin(la, lo) {
      var pinColor = (curMode === 'XC') ? '#FF1744' : '#29B6F6';
      var pinTitle = (curMode === 'XC') ? 'GOAL XC' : 'POUSO OFICIAL';
      if (targetMarker) map.removeLayer(targetMarker);
      if (glideLine) map.removeLayer(glideLine);

      targetMarker = L.circleMarker([la, lo], {
        radius: 12,
        color: '#FFFFFF',
        fillColor: pinColor,
        fillOpacity: 0.95,
        weight: 3
      }).bindPopup(pinTitle).addTo(map).openPopup();

      glideLine = L.polyline([[pLat, pLon], [la, lo]], {
        color: pinColor,
        weight: 3,
        dashArray: '8, 6'
      }).addTo(map);

      if (window.AndroidMap) {
        window.AndroidMap.onTargetSelected(la, lo);
      }
    }

    if (selLat !== null && selLon !== null) {
      setPin(selLat, selLon);
    }

    map.on('click', function(e) {
      setPin(e.latlng.lat, e.latlng.lng);
    });
  };

  window.toggleBaseLayer = function() {
    if (!map) return;
    if (isSatellite) {
      map.removeLayer(googleHybridLayer);
      googleRoadLayer.addTo(map);
    } else {
      map.removeLayer(googleRoadLayer);
      googleHybridLayer.addTo(map);
    }
    isSatellite = !isSatellite;
  };

  window.centerOnPilot = function() {
    if (map) map.setView([pLat, pLon], (curMode === 'XC') ? 10 : 14);
  };
</script>
</body>
</html>
        """.trimIndent()
    }
}
