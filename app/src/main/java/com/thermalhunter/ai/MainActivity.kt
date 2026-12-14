package com.thermalhunter.ai

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.thermalhunter.ai.data.StorageManager
import com.thermalhunter.ai.engine.IgcAnalyzer
import com.thermalhunter.ai.model.FlightMode
import com.thermalhunter.ai.model.PilotProfile
import com.thermalhunter.ai.model.WeatherBriefing
import com.thermalhunter.ai.network.GeminiClient
import com.thermalhunter.ai.network.OpenMeteoClient
import com.thermalhunter.ai.service.FlightForegroundService
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var storage: StorageManager
    private lateinit var txtProfileStatus: TextView
    private lateinit var txtWeatherStatus: TextView
    private lateinit var txtAiOutput: TextView
    private lateinit var switchShadow: Switch

    private var currentLat = -29.3220
    private var currentLon = -49.7260
    private var currentElev = 20.0
    private var currentWeather = WeatherBriefing()

    private val igcPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri?.let { importIgcForLearning(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        storage = StorageManager(this)

        txtProfileStatus = findViewById(R.id.txtProfileStatus)
        txtWeatherStatus = findViewById(R.id.txtWeatherStatus)
        txtAiOutput = findViewById(R.id.txtAiOutput)
        switchShadow = findViewById(R.id.switchShadowMode)

        requestRuntimePermissions()
        refreshUi()

        findViewById<Button>(R.id.btnEditProfile).setOnClickListener { showProfileDialog() }
        findViewById<Button>(R.id.btnFetchWeather).setOnClickListener { loadWeatherAndBriefing() }
        findViewById<Button>(R.id.btnVooLocal).setOnClickListener { startPreFlightDialog(FlightMode.LOCAL) }
        findViewById<Button>(R.id.btnVooXc).setOnClickListener { startPreFlightDialog(FlightMode.XC) }
        findViewById<Button>(R.id.btnModoAprendizado).setOnClickListener {
            igcPicker.launch(arrayOf("*/*"))
        }
        findViewById<Button>(R.id.btnGrantDnd).setOnClickListener {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        }

        if (storage.loadProfile().name.isBlank()) {
            showProfileDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        val summary = FlightForegroundService.lastFlightSummary
        if (summary != null && !FlightForegroundService.isRunning) {
            storage.enqueuePendingSummary(summary)
            runAutoPostFlightAudit(summary)
        }
    }

    private fun refreshUi() {
        val p = storage.loadProfile()
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val dndOk = if (nm.isNotificationPolicyAccessGranted) "OK" else "PENDENTE"
        txtProfileStatus.text = if (p.name.isBlank()) {
            "Piloto não cadastrado. Toque em Cadastro Inicial."
        } else {
            "${p.name} (${p.age}a) • ${p.wingBrand} ${p.wingModel} (${p.wingClass})\n" +
                "Planeio calibrado: ${p.calibratedGlide}:1 | Piso: ${p.safetyFloorAglM.toInt()}m | Não Perturbe: $dndOk"
        }
    }

    private fun showProfileDialog() {
        val p = storage.loadProfile()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val edtName = EditText(this).apply { hint = "Nome do piloto"; setText(p.name) }
        val edtAge = EditText(this).apply { hint = "Idade"; setText(if (p.age > 0) p.age.toString() else "") }
        val edtExp = EditText(this).apply { hint = "Tempo de voo (número)"; setText(if (p.experienceValue > 0) p.experienceValue.toString() else "") }
        val spUnit = Spinner(this).apply {
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, listOf("anos", "meses"))
            setSelection(if (p.experienceUnit == "meses") 1 else 0)
        }
        val edtFreq = EditText(this).apply { hint = "Frequência (ex: 1x/semana, 1x/mês)"; setText(p.frequency) }
        val edtBrand = EditText(this).apply { hint = "Marca da vela (ex: Sky, Sol)"; setText(p.wingBrand) }
        val edtModel = EditText(this).apply { hint = "Modelo da vela (ex: Kudos 2, Atis)"; setText(p.wingModel) }
        val spClass = Spinner(this).apply {
            val classes = listOf("EN-A", "EN-B Low", "EN-B High", "EN-C", "EN-D", "CCC")
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, classes)
            setSelection(classes.indexOf(p.wingClass).coerceAtLeast(1))
        }
        val edtWeight = EditText(this).apply { hint = "Peso total em voo (kg)"; setText(p.totalWeightKg.toString()) }
        val edtKey = EditText(this).apply { hint = "Chave API Gemini (opcional - gratuita no AI Studio)"; setText(p.geminiApiKey) }

        listOf(edtName, edtAge, edtExp, spUnit, edtFreq, edtBrand, edtModel, spClass, edtWeight, edtKey).forEach {
            layout.addView(it)
        }

        val scroll = ScrollView(this).apply { addView(layout) }
        AlertDialog.Builder(this)
            .setTitle("Cadastro Inicial do Piloto")
            .setView(scroll)
            .setPositiveButton("Salvar e Calibrar IA") { _, _ ->
                val updated = p.copy(
                    name = edtName.text.toString().trim(),
                    age = edtAge.text.toString().toIntOrNull() ?: 30,
                    experienceValue = edtExp.text.toString().toIntOrNull() ?: 1,
                    experienceUnit = spUnit.selectedItem.toString(),
                    frequency = edtFreq.text.toString().trim(),
                    wingBrand = edtBrand.text.toString().trim(),
                    wingModel = edtModel.text.toString().trim(),
                    wingClass = spClass.selectedItem.toString(),
                    totalWeightKg = edtWeight.text.toString().toIntOrNull() ?: 95,
                    geminiApiKey = edtKey.text.toString().trim()
                )
                storage.saveProfile(updated)
                txtAiOutput.text = "Calibrando perfil com Gemini..."
                lifecycleScope.launch {
                    val (glide, notes) = GeminiClient.calibrateProfile(updated)
                    storage.saveProfile(updated.copy(calibratedGlide = glide, aiNotes = notes))
                    txtAiOutput.text = "Perfil Calibrado (${glide}:1):\n$notes"
                    refreshUi()
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun loadWeatherAndBriefing() {
        updateLastKnownLocation()
        txtWeatherStatus.text = "Buscando Open-Meteo (${"%.4f".format(currentLat)}, ${"%.4f".format(currentLon)})..."
        lifecycleScope.launch {
            try {
                currentWeather = OpenMeteoClient.fetchBriefing(currentLat, currentLon)
                txtWeatherStatus.text = currentWeather.summary
                val briefing = GeminiClient.preFlightBriefing(storage.loadProfile(), currentWeather, "Pré-Voo")
                txtAiOutput.text = "Briefing Gemini:\n$briefing"
            } catch (e: Exception) {
                txtWeatherStatus.text = "Erro ao buscar clima (modo offline): ${e.message}"
            }
        }
    }

    private fun startPreFlightDialog(mode: FlightMode) {
        updateLastKnownLocation()
        val lastLanding = storage.loadLastLanding()
        val title = if (mode == FlightMode.LOCAL) "Marcar Pouso Local (Cone de Pouso)" else "Definir Destino XC (Goal)"
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 24, 40, 12)
        }
        val edtLat = EditText(this).apply {
            hint = "Latitude"
            setText((if (mode == FlightMode.LOCAL && lastLanding != null) lastLanding.first else currentLat).toString())
        }
        val edtLon = EditText(this).apply {
            hint = "Longitude"
            setText((if (mode == FlightMode.LOCAL && lastLanding != null) lastLanding.second else currentLon).toString())
        }
        val edtElev = EditText(this).apply {
            hint = "Altitude do pouso/alvo (m)"
            setText((if (mode == FlightMode.LOCAL && lastLanding != null) lastLanding.third else currentElev).toInt().toString())
        }
        layout.addView(edtLat); layout.addView(edtLon); layout.addView(edtElev)

        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage("Posição GPS atual: ${"%.5f".format(currentLat)}, ${"%.5f".format(currentLon)}\nConfirme o ponto de referência para decolar:")
            .setView(layout)
            .setPositiveButton("DECOLAR") { _, _ ->
                val tLat = edtLat.text.toString().toDoubleOrNull() ?: currentLat
                val tLon = edtLon.text.toString().toDoubleOrNull() ?: currentLon
                val tElev = edtElev.text.toString().toDoubleOrNull() ?: currentElev
                if (mode == FlightMode.LOCAL) storage.saveLastLanding(tLat, tLon, tElev)

                val svcIntent = Intent(this, FlightForegroundService::class.java).apply {
                    putExtra(FlightForegroundService.EXTRA_MODE, mode.name)
                    putExtra(FlightForegroundService.EXTRA_TARGET_LAT, tLat)
                    putExtra(FlightForegroundService.EXTRA_TARGET_LON, tLon)
                    putExtra(FlightForegroundService.EXTRA_TARGET_ELEV, tElev)
                    putExtra(FlightForegroundService.EXTRA_SHADOW, switchShadow.isChecked)
                    putExtra(FlightForegroundService.EXTRA_WIND_SPD, currentWeather.windSpeedKmh)
                    putExtra(FlightForegroundService.EXTRA_WIND_DIR, currentWeather.windDirectionDeg)
                }
                ContextCompat.startForegroundService(this, svcIntent)
                startActivity(Intent(this, FlightActivity::class.java))
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun importIgcForLearning(uri: Uri) {
        txtAiOutput.text = "Processando arquivo .IGC localmente..."
        lifecycleScope.launch {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: ""
                val summary = IgcAnalyzer.summarizeIgcText(text)
                val audit = GeminiClient.auditPostFlight(storage.loadProfile(), summary)
                txtAiOutput.text = "Modo Aprendizado (.IGC):\n$audit"
            } catch (e: Exception) {
                txtAiOutput.text = "Erro ao ler .IGC: ${e.message}"
            }
        }
    }

    private fun runAutoPostFlightAudit(summary: com.thermalhunter.ai.model.FlightSummary) {
        txtAiOutput.text = "Auditando voo recém-finalizado..."
        lifecycleScope.launch {
            val audit = GeminiClient.auditPostFlight(storage.loadProfile(), summary)
            txtAiOutput.text = "Auditoria Pós-Voo Automática:\n$audit"
            if (!audit.startsWith("Offline")) {
                storage.clearPendingQueue()
            }
        }
    }

    private fun updateLastKnownLocation() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            val loc = lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            if (loc != null) {
                currentLat = loc.latitude
                currentLon = loc.longitude
                currentElev = loc.altitude
            }
        }
    }

    private fun requestRuntimePermissions() {
        val perms = mutableListOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        ActivityCompat.requestPermissions(this, perms.toTypedArray(), 200)
    }
}
