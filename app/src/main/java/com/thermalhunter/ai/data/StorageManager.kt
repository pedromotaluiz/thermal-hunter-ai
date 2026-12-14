package com.thermalhunter.ai.data

import android.content.Context
import com.thermalhunter.ai.model.FlightSummary
import com.thermalhunter.ai.model.PilotProfile
import com.thermalhunter.ai.model.ThermalSpot
import org.json.JSONArray
import org.json.JSONObject

class StorageManager(context: Context) {
    private val prefs = context.getSharedPreferences("thermal_hunter_store", Context.MODE_PRIVATE)

    fun saveProfile(p: PilotProfile) {
        val obj = JSONObject().apply {
            put("name", p.name)
            put("age", p.age)
            put("experienceValue", p.experienceValue)
            put("experienceUnit", p.experienceUnit)
            put("frequency", p.frequency)
            put("wingBrand", p.wingBrand)
            put("wingModel", p.wingModel)
            put("wingClass", p.wingClass)
            put("totalWeightKg", p.totalWeightKg)
            put("calibratedGlide", p.calibratedGlide)
            put("safetyFloorAglM", p.safetyFloorAglM)
            put("trimSpeedKmh", p.trimSpeedKmh)
            put("flightsLogged", p.flightsLogged)
            put("aiNotes", p.aiNotes)
            put("geminiApiKey", p.geminiApiKey)
        }
        prefs.edit().putString("pilot_wing_profile", obj.toString()).apply()
    }

    fun loadProfile(): PilotProfile {
        val raw = prefs.getString("pilot_wing_profile", null) ?: return PilotProfile()
        return try {
            val o = JSONObject(raw)
            PilotProfile(
                name = o.optString("name", ""),
                age = o.optInt("age", 0),
                experienceValue = o.optInt("experienceValue", 0),
                experienceUnit = o.optString("experienceUnit", "anos"),
                frequency = o.optString("frequency", "Semanal"),
                wingBrand = o.optString("wingBrand", ""),
                wingModel = o.optString("wingModel", ""),
                wingClass = o.optString("wingClass", "EN-B Low"),
                totalWeightKg = o.optInt("totalWeightKg", 95),
                calibratedGlide = o.optDouble("calibratedGlide", 8.0),
                safetyFloorAglM = o.optDouble("safetyFloorAglM", 300.0),
                trimSpeedKmh = o.optDouble("trimSpeedKmh", 37.0),
                flightsLogged = o.optInt("flightsLogged", 0),
                aiNotes = o.optString("aiNotes", "Perfil conservador inicial."),
                geminiApiKey = o.optString("geminiApiKey", "")
            )
        } catch (e: Exception) {
            PilotProfile()
        }
    }

    fun saveLastLanding(lat: Double, lon: Double, elevM: Double) {
        prefs.edit()
            .putString("landing_lat", lat.toString())
            .putString("landing_lon", lon.toString())
            .putString("landing_elev", elevM.toString())
            .apply()
    }

    fun loadLastLanding(): Triple<Double, Double, Double>? {
        val lat = prefs.getString("landing_lat", null)?.toDoubleOrNull() ?: return null
        val lon = prefs.getString("landing_lon", null)?.toDoubleOrNull() ?: return null
        val elev = prefs.getString("landing_elev", null)?.toDoubleOrNull() ?: 0.0
        return Triple(lat, lon, elev)
    }

    fun saveThermalSpots(spots: List<ThermalSpot>) {
        val arr = JSONArray()
        spots.forEach { s ->
            arr.put(JSONObject().apply {
                put("lat", s.lat)
                put("lon", s.lon)
                put("avgClimbMs", s.avgClimbMs)
                put("occurrences", s.occurrences)
                put("predominantWindDeg", s.predominantWindDeg)
                put("lastSeenMillis", s.lastSeenMillis)
            })
        }
        prefs.edit().putString("region_thermals", arr.toString()).apply()
    }

    fun loadThermalSpots(): MutableList<ThermalSpot> {
        val raw = prefs.getString("region_thermals", null) ?: return mutableListOf()
        val list = mutableListOf<ThermalSpot>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    ThermalSpot(
                        lat = o.getDouble("lat"),
                        lon = o.getDouble("lon"),
                        avgClimbMs = o.getDouble("avgClimbMs"),
                        occurrences = o.getInt("occurrences"),
                        predominantWindDeg = o.optDouble("predominantWindDeg", 0.0),
                        lastSeenMillis = o.optLong("lastSeenMillis", 0L)
                    )
                )
            }
        } catch (_: Exception) {}
        return list
    }

    fun enqueuePendingSummary(summary: FlightSummary) {
        val raw = prefs.getString("pending_postflight_queue", "[]") ?: "[]"
        val arr = JSONArray(raw)
        arr.put(JSONObject().apply {
            put("durationSec", summary.durationSec)
            put("maxAltitudeM", summary.maxAltitudeM)
            put("avgClimbMs", summary.avgClimbMs)
            put("maxClimbMs", summary.maxClimbMs)
            put("thermalsCount", summary.thermalsCount)
            put("distanceKm", summary.distanceKm)
            put("observedGlide", summary.observedGlide)
            put("shadowSuggestionsCount", summary.shadowSuggestionsCount)
            put("shadowHitsCount", summary.shadowHitsCount)
            put("mode", summary.mode)
            put("timestampMillis", summary.timestampMillis)
        })
        prefs.edit().putString("pending_postflight_queue", arr.toString()).apply()
    }

    fun getPendingQueueCount(): Int {
        val raw = prefs.getString("pending_postflight_queue", "[]") ?: "[]"
        return try { JSONArray(raw).length() } catch (_: Exception) { 0 }
    }

    fun clearPendingQueue() {
        prefs.edit().putString("pending_postflight_queue", "[]").apply()
    }
}
