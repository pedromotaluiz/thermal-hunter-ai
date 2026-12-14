package com.thermalhunter.ai.engine

import android.content.Context
import com.thermalhunter.ai.model.FlightSummary
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.abs

class IgcRecorder(context: Context, pilotName: String, wingModel: String) {
    val file: File
    private val writer: FileWriter
    private val utcFormat = SimpleDateFormat("HHmmss", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }

    init {
        val dir = File(context.getExternalFilesDir(null), "igc_tracks")
        if (!dir.exists()) dir.mkdirs()
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        file = File(dir, "TH_${stamp}.igc")
        writer = FileWriter(file, true)
        val dateHeader = SimpleDateFormat("ddMMyy", Locale.US).format(Date())
        writer.append("AXTH001 ThermalHunterAI\n")
        writer.append("HFDTE$dateHeader\n")
        writer.append("HFPLTPILOTINCHARGE:$pilotName\n")
        writer.append("HFGTYGLIDERTYPE:$wingModel\n")
        writer.flush()
    }

    fun writeFix(lat: Double, lon: Double, baroAltM: Double, gpsAltM: Double) {
        try {
            val timeStr = utcFormat.format(Date())
            val latStr = formatLat(lat)
            val lonStr = formatLon(lon)
            val baro = baroAltM.toInt().coerceIn(0, 99999).toString().padStart(5, '0')
            val gps = gpsAltM.toInt().coerceIn(0, 99999).toString().padStart(5, '0')
            writer.append("B$timeStr$latStr$lonStr" + "A$baro$gps\n")
            writer.flush()
        } catch (_: Exception) {}
    }

    fun close() {
        try {
            writer.flush()
            writer.close()
        } catch (_: Exception) {}
    }

    private fun formatLat(lat: Double): String {
        val hemi = if (lat >= 0) "N" else "S"
        val absLat = abs(lat)
        val deg = absLat.toInt()
        val min = (absLat - deg) * 60.0
        val minInt = min.toInt()
        val minDec = ((min - minInt) * 1000).toInt()
        return "%02d%02d%03d%s".format(Locale.US, deg, minInt, minDec, hemi)
    }

    private fun formatLon(lon: Double): String {
        val hemi = if (lon >= 0) "E" else "W"
        val absLon = abs(lon)
        val deg = absLon.toInt()
        val min = (absLon - deg) * 60.0
        val minInt = min.toInt()
        val minDec = ((min - minInt) * 1000).toInt()
        return "%03d%02d%03d%s".format(Locale.US, deg, minInt, minDec, hemi)
    }
}

object IgcAnalyzer {
    fun summarizeIgcText(content: String): FlightSummary {
        var maxAlt = 0.0
        var lastAlt: Double? = null
        var maxClimb = 0.0
        var climbSum = 0.0
        var climbSamples = 0
        var thermals = 0
        var inThermal = false
        var points = 0

        content.lineSequence().forEach { line ->
            if (line.startsWith("B") && line.length >= 35) {
                points++
                val gpsAlt = line.substring(30, 35).toDoubleOrNull() ?: 0.0
                if (gpsAlt > maxAlt) maxAlt = gpsAlt
                if (lastAlt != null) {
                    val climb = gpsAlt - lastAlt!!
                    if (climb > maxClimb && climb < 15.0) maxClimb = climb
                    if (climb > 0.6 && climb < 12.0) {
                        climbSum += climb
                        climbSamples++
                        if (!inThermal) {
                            thermals++
                            inThermal = true
                        }
                    } else if (climb < 0.0) {
                        inThermal = false
                    }
                }
                lastAlt = gpsAlt
            }
        }

        val avgClimb = if (climbSamples > 0) climbSum / climbSamples else 0.0
        return FlightSummary(
            durationSec = points.toLong(),
            maxAltitudeM = maxAlt,
            avgClimbMs = avgClimb,
            maxClimbMs = maxClimb,
            thermalsCount = thermals,
            distanceKm = (points * 0.008),
            observedGlide = 8.0,
            shadowSuggestionsCount = 0,
            shadowHitsCount = 0,
            mode = "IGC Importado",
            timestampMillis = System.currentTimeMillis()
        )
    }
}
