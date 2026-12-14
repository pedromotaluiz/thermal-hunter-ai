package com.thermalhunter.ai

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.thermalhunter.ai.data.StorageManager
import com.thermalhunter.ai.model.AlertSeverity
import com.thermalhunter.ai.service.FlightForegroundService
import com.thermalhunter.ai.ui.ThermalRadarView
import kotlinx.coroutines.launch

class FlightActivity : AppCompatActivity() {

    private lateinit var radarView: ThermalRadarView
    private lateinit var txtTopStatus: TextView
    private lateinit var txtMetrics: TextView
    private lateinit var alertOverlay: LinearLayout
    private lateinit var txtAlertTitle: TextView
    private lateinit var txtAlertBody: TextView
    private lateinit var txtPersistentWarn: TextView

    private var toneGen: ToneGenerator? = null
    private var lastAlertIdDismissed: String? = null
    private var previousDndFilter: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContentView(R.layout.activity_flight)
        enableImmersiveMode()
        enableShieldModeDnd()

        radarView = findViewById(R.id.radarView)
        txtTopStatus = findViewById(R.id.txtTopStatus)
        txtMetrics = findViewById(R.id.txtMetrics)
        alertOverlay = findViewById(R.id.alertOverlay)
        txtAlertTitle = findViewById(R.id.txtAlertTitle)
        txtAlertBody = findViewById(R.id.txtAlertBody)
        txtPersistentWarn = findViewById(R.id.txtPersistentWarn)

        toneGen = try { ToneGenerator(AudioManager.STREAM_ALARM, 95) } catch (_: Exception) { null }

        // 1 toque fecha o banner, mas mantém aviso discreto no topo enquanto o risco persistir
        alertOverlay.setOnClickListener {
            alertOverlay.visibility = View.GONE
            lastAlertIdDismissed = FlightForegroundService.telemetry.value.activeAlert?.id
        }

        findViewById<Button>(R.id.btnFinishFlight).setOnClickListener {
            stopService(Intent(this, FlightForegroundService::class.java))
            disableShieldModeDnd()
            finish()
        }

        val storage = StorageManager(this)
        val thermals = storage.loadThermalSpots()

        lifecycleScope.launch {
            FlightForegroundService.telemetry.collect { t ->
                radarView.updateData(t, thermals)

                val modeTag = if (t.shadowMode) "SOMBRA" else "ATIVO"
                val sugText = if (t.shadowMode) "OCULTA" else (t.suggestedHeadingDeg?.toInt()?.toString()?.plus("°") ?: "--")
                val mcTag = if (t.shadowMode) "" else " | ${t.mcCreadyAdvice}"
                txtTopStatus.text = "$modeTag | TRK: ${t.trackDeg.toInt()}° | SUG: $sugText$mcTag"

                txtMetrics.text = "ALT: ${t.fusedAltitudeM.toInt()}m  VARIO: ${"%+.1f".format(t.varioMs)}m/s  " +
                    "VEL: ${t.groundSpeedKmh.toInt()}km/h  ALVO: ${"%.1f".format(t.targetDistanceKm)}km"

                // No Modo Sombra, apenas alertas URGENTES de segurança aparecem; dicas táticas ficam ocultas
                val rawAlert = t.activeAlert
                val alert = if (t.shadowMode && rawAlert?.severity != AlertSeverity.URGENT) null else rawAlert

                if (alert != null) {
                    txtPersistentWarn.visibility = View.VISIBLE
                    txtPersistentWarn.text = "⚠ ${alert.title}"
                    if (lastAlertIdDismissed != alert.id) {
                        txtAlertTitle.text = alert.title
                        txtAlertBody.text = "${alert.guidance}\n\n[ TOQUE NA TELA PARA FECHAR ]"
                        alertOverlay.setBackgroundColor(
                            if (alert.severity == AlertSeverity.URGENT) 0xEEB71C1C.toInt() else 0xEEB26A00.toInt()
                        )
                        if (alertOverlay.visibility != View.VISIBLE) {
                            alertOverlay.visibility = View.VISIBLE
                            toneGen?.startTone(
                                if (alert.severity == AlertSeverity.URGENT) ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK
                                else ToneGenerator.TONE_PROP_BEEP2,
                                450
                            )
                        }
                    }
                } else {
                    alertOverlay.visibility = View.GONE
                    txtPersistentWarn.visibility = View.GONE
                    lastAlertIdDismissed = null
                }
            }
        }
    }

    private fun enableShieldModeDnd() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted) {
            try {
                previousDndFilter = nm.currentInterruptionFilter
                nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALARMS)
            } catch (_: Exception) {}
        }
    }

    private fun disableShieldModeDnd() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.isNotificationPolicyAccessGranted && previousDndFilter != null) {
            try {
                nm.setInterruptionFilter(previousDndFilter!!)
            } catch (_: Exception) {}
        }
    }

    private fun enableImmersiveMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.insetsController?.let {
                it.hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        disableShieldModeDnd()
        toneGen?.release()
    }
}
