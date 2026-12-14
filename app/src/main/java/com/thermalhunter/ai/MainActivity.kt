package com.thermalhunter.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.LayoutInflater
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.*
import kotlin.concurrent.thread

class MainActivity : AppCompatActivity() {

    private lateinit var repo: DiaryRepository
    private lateinit var tvPilotSummary: TextView
    private lateinit var tvSystemStatus: TextView
    private lateinit var tvKnowledgeCounter: TextView
    private lateinit var tvWeatherOutput: TextView
    private lateinit var switchShadowMode: SwitchCompat
    private lateinit var tvDiaryFooterTitle: TextView
    private lateinit var tvDiaryFooterBody: TextView

    private val wingClasses = arrayOf("EN-A", "EN-B Low", "EN-B High", "EN-C", "EN-D / CCC")

    private val pickRegionalJsonLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri != null) handleRegionalJsonImport(uri)
    }

    private val pickIgcLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris: List<Uri> ->
        if (uris.isNotEmpty()) handleMultipleIgcImport(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = DiaryRepository(this)

        tvPilotSummary = findViewById(R.id.tvPilotSummary)
        tvSystemStatus = findViewById(R.id.tvSystemStatus)
        tvKnowledgeCounter = findViewById(R.id.tvKnowledgeCounter)
        tvWeatherOutput = findViewById(R.id.tvWeatherOutput)
        switchShadowMode = findViewById(R.id.switchShadowMode)
        tvDiaryFooterTitle = findViewById(R.id.tvDiaryFooterTitle)
        tvDiaryFooterBody = findViewById(R.id.tvDiaryFooterBody)

        findViewById<Button>(R.id.btnCadastro).setOnClickListener { showPilotProfileDialog() }
        findViewById<Button>(R.id.btnModoBlindado).setOnClickListener { openDndSettings() }
        findViewById<Button>(R.id.btnWeatherBriefing).setOnClickListener { fetchWeatherAndBriefing() }

        findViewById<Button>(R.id.btnVooLocal).setOnClickListener { openMapTargetPicker("LOCAL") }
        findViewById<Button>(R.id.btnVooXc).setOnClickListener { openMapTargetPicker("XC") }

        findViewById<Button>(R.id.btnImportRegionalJson).setOnClickListener {
            pickRegionalJsonLauncher.launch(arrayOf("application/json", "*/*"))
        }

        findViewById<Button>(R.id.btnImportIgc).setOnClickListener {
            pickIgcLauncher.launch(arrayOf("*/*"))
        }

        findViewById<Button>(R.id.btnExportDiary).setOnClickListener {
            exportDiaryNow()
        }

        findViewById<LinearLayout>(R.id.cardDiaryFooter).setOnClickListener {
            showStudiedFlightsHistoryDialog()
        }

        requestEssentialPermissions()
        refreshDashboardUi()
    }

    override fun onResume() {
        super.onResume()
        refreshDashboardUi()
    }

    private fun refreshDashboardUi() {
        val p = repo.getPilotProfile()
        val spots = repo.getThermalSpots()
        val flights = repo.getFlightRecords()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndStatus = if (nm.isNotificationPolicyAccessGranted) "OK" else "PENDENTE"

        tvPilotSummary.text = "${p.name} (${p.age}a) • ${p.wingBrand} ${p.wingModel} (${p.wingClass})"
        tvSystemStatus.text = "Planeio calibrado: ${p.calibratedGlide}:1 | Piso: ${p.floorAltMeters}m | Não Perturbe: $dndStatus"
        tvKnowledgeCounter.text = "Base de Conhecimento: ${spots.size} térmicas • ${flights.size} voos estudados"

        val cachedWeather = repo.getWeather()
        if (cachedWeather != null) {
            tvWeatherOutput.text = buildWeatherText(cachedWeather)
        }

        tvDiaryFooterTitle.text = "Perfil (${p.calibratedGlide}:1) • Aprendizado (${flights.size} registros):"
        val lastFlightText = flights.lastOrNull()?.let {
            "\nÚltimo estudado: ${it.source} (${it.distanceKm} km • ${it.thermalsDetected} térmicas) [Toque para ver lista]"
        } ?: ""
        tvDiaryFooterBody.text = "${p.calibrationNote}$lastFlightText"
    }

    private fun showStudiedFlightsHistoryDialog() {
        val flights = repo.getFlightRecords()
        if (flights.isEmpty()) {
            Toast.makeText(this, "Nenhum voo estudado ainda. Encerre um voo ou importe um .IGC.", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder()
        for (f in flights.asReversed().take(15)) {
            val glideStr = f.observedGlide?.let { " | Planeio ${it}:1" } ?: ""
            sb.append("• ${f.date} — ${f.source}\n  Dist: ${f.distanceKm} km | Máx: ${f.maxAltM}m | Térmicas: ${f.thermalsDetected}$glideStr\n\n")
        }
        AlertDialog.Builder(this)
            .setTitle("Diário de Voos Estudados (${flights.size})")
            .setMessage(sb.toString().trim())
            .setPositiveButton("FECHAR", null)
            .show()
    }

    private fun showPilotProfileDialog() {
        val current = repo.getPilotProfile()
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_pilot_profile, null)

        val etName = view.findViewById<EditText>(R.id.etName).apply { setText(current.name) }
        val etAge = view.findViewById<EditText>(R.id.etAge).apply { setText(current.age.toString()) }
        val etExp = view.findViewById<EditText>(R.id.etExpYears).apply { setText(current.experienceYears.toString()) }
        val etFreq = view.findViewById<EditText>(R.id.etFrequency).apply { setText(current.frequency) }
        val etBrand = view.findViewById<EditText>(R.id.etWingBrand).apply { setText(current.wingBrand) }
        val etModel = view.findViewById<EditText>(R.id.etWingModel).apply { setText(current.wingModel) }
        val spClass = view.findViewById<Spinner>(R.id.spWingClass)
        val etWeight = view.findViewById<EditText>(R.id.etWeightKg).apply { setText(current.totalWeightKg.toString()) }
        val etFloor = view.findViewById<EditText>(R.id.etFloorAlt).apply { setText(current.floorAltMeters.toString()) }
        val etKey = view.findViewById<EditText>(R.id.etGeminiKey).apply { setText(current.geminiApiKey) }

        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, wingClasses)
        spClass.adapter = adapter
        val idx = wingClasses.indexOfFirst { it.equals(current.wingClass, ignoreCase = true) }
        if (idx >= 0) spClass.setSelection(idx)

        val dialog = AlertDialog.Builder(this)
            .setView(view)
            .create()

        view.findViewById<Button>(R.id.btnSaveProfile).setOnClickListener {
            val selectedClass = spClass.selectedItem?.toString() ?: "EN-B High"
            val apiKey = etKey.text.toString().trim()
            val baseGlide = GeoUtils.defaultGlideForClass(selectedClass)
            val note = if (apiKey.isEmpty()) {
                "Calibração local (sem chave API): planeio conservador ${baseGlide}:1 para $selectedClass."
            } else {
                "Calibração híbrida (IA + Telemetria): planeio base ${baseGlide}:1 para $selectedClass."
            }

            val updated = PilotProfile(
                name = etName.text.toString().trim().ifEmpty { "Pedro" },
                age = etAge.text.toString().toIntOrNull() ?: 40,
                experienceYears = etExp.text.toString().toIntOrNull() ?: 8,
                frequency = etFreq.text.toString().trim().ifEmpty { "Semanal" },
                wingBrand = etBrand.text.toString().trim().ifEmpty { "U-TURN" },
                wingModel = etModel.text.toString().trim().ifEmpty { "VISION" },
                wingClass = selectedClass,
                totalWeightKg = etWeight.text.toString().toIntOrNull() ?: 97,
                floorAltMeters = etFloor.text.toString().toIntOrNull() ?: 300,
                geminiApiKey = apiKey,
                calibratedGlide = baseGlide,
                calibrationNote = note
            )
            repo.savePilotProfile(updated)
            refreshDashboardUi()
            dialog.dismiss()
            Toast.makeText(this, "Perfil salvo e calibrado (${baseGlide}:1)!", Toast.LENGTH_SHORT).show()
        }

        view.findViewById<Button>(R.id.btnCancelProfile).setOnClickListener {
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun openDndSettings() {
        try {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        } catch (e: Exception) {
            Toast.makeText(this, "Abra Configurações > Notificações > Não Perturbe.", Toast.LENGTH_LONG).show()
        }
    }

    private fun handleRegionalJsonImport(uri: Uri) {
        try {
            val rawJson = contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: throw IllegalStateException("Não foi possível ler o arquivo selecionado.")
            val res = repo.importRegionalPackageJson(rawJson)
            refreshDashboardUi()
            AlertDialog.Builder(this)
                .setTitle("Pacote Regional Importado!")
                .setMessage(
                    "Região: ${res.regionName}\n" +
                    "Voos estudados no pacote: ${res.flightsAnalyzed}\n" +
                    "Novos gatilhos térmicos adicionados: ${res.spotsAdded}\n" +
                    "Gatilhos existentes reforçados: ${res.spotsUpdated}\n" +
                    "Total ativo no radar do celular: ${res.totalSpotsNow}"
                )
                .setPositiveButton("OK", null)
                .show()
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("Erro ao importar JSON")
                .setMessage("Verifique se você selecionou o arquivo 'pacote_termicas_regional.json'.\nDetalhe: ${e.message}")
                .setPositiveButton("OK", null)
                .show()
        }
    }

    private fun handleMultipleIgcImport(uris: List<Uri>) {
        var importedFlights = 0
        var totalThermals = 0
        for (u in uris) {
            try {
                val fname = queryFileName(u)
                val txt = contentResolver.openInputStream(u)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: continue
                val rec = repo.importIgcTracklog(txt, fname)
                if (rec != null) {
                    importedFlights++
                    totalThermals += rec.thermalsDetected
                }
            } catch (_: Exception) {
            }
        }
        refreshDashboardUi()
        AlertDialog.Builder(this)
            .setTitle("Modo Aprendizado Concluído")
            .setMessage(
                "Arquivos .IGC processados: $importedFlights de ${uris.size}\n" +
                "Térmicas extraídas e incorporadas: $totalThermals\n" +
                "Total de gatilhos no banco: ${repo.getThermalSpots().size}"
            )
            .setPositiveButton("OK", null)
            .show()
    }

    private fun exportDiaryNow() {
        try {
            val savedPath = repo.exportDiaryToDownloads()
            val spotsCount = repo.getThermalSpots().size
            val flightsCount = repo.getFlightRecords().size
            AlertDialog.Builder(this)
                .setTitle("Diário Exportado com Sucesso!")
                .setMessage(
                    "Arquivo salvo em:\n$savedPath\n\n" +
                    "Conteúdo exportado:\n" +
                    "• $spotsCount gatilhos térmicos consolidados\n" +
                    "• $flightsCount registros de voos/pacotes estudados\n" +
                    "• Calibração atual da vela e meteorologia"
                )
                .setPositiveButton("OK", null)
                .show()
        } catch (e: Exception) {
            Toast.makeText(this, "Erro ao exportar diário: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun queryFileName(uri: Uri): String {
        var name = "voo_importado.igc"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }

    @SuppressLint("MissingPermission")
    private fun fetchWeatherAndBriefing() {
        tvWeatherOutput.text = "Baixando meteorologia atual (Open-Meteo)..."
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val loc = try {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
        } catch (_: Exception) {
            null
        }
        val lat = loc?.latitude ?: -29.3200
        val lon = loc?.longitude ?: -49.7300
        val profile = repo.getPilotProfile()
        val spots = repo.getThermalSpots()

        thread {
            try {
                val urlStr = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f&current=temperature_2m,dew_point_2m,wind_speed_10m,wind_direction_10m&timezone=auto",
                    lat, lon
                )
                val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 10000
                    readTimeout = 10000
                }
                val jsonText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val cur = JSONObject(jsonText).getJSONObject("current")
                val temp = cur.getDouble("temperature_2m")
                val dew = cur.getDouble("dew_point_2m")
                val wSpd = cur.getDouble("wind_speed_10m")
                val wDir = cur.getDouble("wind_direction_10m")
                val baseM = ((temp - dew).coerceAtLeast(1.0) * 125.0).toInt()
                val timeLabel = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

                var briefing = "Teto convectivo estimado em ${baseM}m. Vento ${wDir.toInt()}° a ${wSpd.toInt()} km/h."
                if (profile.geminiApiKey.isNotEmpty()) {
                    val prompt = "Você é um copiloto tático de parapente. Piloto ${profile.name}, vela ${profile.wingBrand} ${profile.wingModel} (${profile.wingClass}, planeio ${profile.calibratedGlide}:1). Clima agora: ${temp}°C, orvalho ${dew}°C, teto ${baseM}m, vento ${wDir.toInt()}° a ${wSpd.toInt()} km/h. Base regional tem ${spots.size} térmicas mapeadas. Dê um briefing tático direto em português em até 3 frases curtas."
                    briefing = callGeminiBriefing(profile.geminiApiKey, prompt) ?: briefing
                }

                val snap = WeatherSnapshot(temp, dew, baseM, wSpd, wDir, timeLabel, briefing)
                repo.saveWeather(snap)

                runOnUiThread {
                    tvWeatherOutput.text = buildWeatherText(snap)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    tvWeatherOutput.text = "Falha ao atualizar meteorologia: ${e.message}"
                }
            }
        }
    }

    private fun callGeminiBriefing(apiKey: String, prompt: String): String? {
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

    private fun buildWeatherText(w: WeatherSnapshot): String {
        return String.format(
            Locale.US,
            "Atualizado %s | Temp: %.1f°C | Orvalho: %.1f°C | Teto Est.: %dm\nVento: %.0f° a %.0f km/h\n%s",
            w.updatedAt, w.tempC, w.dewPointC, w.cloudBaseEstM, w.windDirDeg, w.windSpeedKmh, w.aiBriefing
        )
    }

    private fun openMapTargetPicker(mode: String) {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Libere a permissão de Localização primeiro.", Toast.LENGTH_LONG).show()
            requestEssentialPermissions()
            return
        }
        val i = Intent(this, MapTargetActivity::class.java).apply {
            putExtra("flightMode", mode)
            putExtra("shadowMode", switchShadowMode.isChecked)
        }
        startActivity(i)
    }

    private fun requestEssentialPermissions() {
        val perms = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 201)
        }
    }
}
