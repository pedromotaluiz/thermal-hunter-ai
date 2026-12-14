package com.thermalhunter.ai.model

enum class FlightMode {
    LOCAL, XC
}

enum class ConfidenceLevel {
    HIGH, MODERATE, LOW, INSUFFICIENT
}

enum class AlertSeverity {
    URGENT, TACTICAL, INFO
}

data class PilotProfile(
    val name: String = "",
    val age: Int = 0,
    val experienceValue: Int = 0,
    val experienceUnit: String = "anos", // "meses" ou "anos"
    val frequency: String = "Semanal",
    val wingBrand: String = "",
    val wingModel: String = "",
    val wingClass: String = "EN-B Low",
    val totalWeightKg: Int = 95,
    val calibratedGlide: Double = 8.0,
    val safetyFloorAglM: Double = 300.0,
    val trimSpeedKmh: Double = 37.0,
    val flightsLogged: Int = 0,
    val aiNotes: String = "Perfil conservador inicial.",
    val geminiApiKey: String = ""
)

data class WeatherBriefing(
    val temperatureC: Double = 24.0,
    val dewPointC: Double = 14.0,
    val windSpeedKmh: Double = 15.0,
    val windDirectionDeg: Double = 45.0,
    val precipitationProb: Int = 10,
    val cloudBaseEstimateM: Double = 1250.0,
    val fetchedAtMillis: Long = 0L,
    val summary: String = "Aguardando previsão..."
)

data class ThermalSpot(
    val lat: Double,
    val lon: Double,
    val avgClimbMs: Double,
    val occurrences: Int,
    val predominantWindDeg: Double,
    val lastSeenMillis: Long
)

data class FlightAlert(
    val id: String,
    val title: String,
    val guidance: String,
    val severity: AlertSeverity,
    val active: Boolean = true
)

data class FlightTelemetry(
    val flightMode: FlightMode = FlightMode.LOCAL,
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val gpsAltitudeM: Double = 0.0,
    val baroAltitudeM: Double = 0.0,
    val fusedAltitudeM: Double = 0.0,
    val pressureHpa: Double = 1013.25,
    val varioMs: Double = 0.0,
    val groundSpeedKmh: Double = 0.0,
    val trackDeg: Double = 0.0,
    val suggestedHeadingDeg: Double? = null,
    val suggestionConfidence: ConfidenceLevel = ConfidenceLevel.INSUFFICIENT,
    val suggestionReason: String = "",
    val targetDistanceKm: Double = 0.0,
    val requiredAltitudeM: Double = 0.0,
    val marginAltitudeM: Double = 0.0,
    val expectedNextThermalMs: Double = 1.8,
    val mcCreadyAdvice: String = "AGUARDANDO",
    val radarRangeM: Double = 2000.0,
    val isCircling: Boolean = false,
    val sensorDegraded: Boolean = false,
    val degradedMessage: String = "",
    val activeAlert: FlightAlert? = null,
    val shadowMode: Boolean = false
)

data class FlightSummary(
    val durationSec: Long,
    val maxAltitudeM: Double,
    val avgClimbMs: Double,
    val maxClimbMs: Double,
    val thermalsCount: Int,
    val distanceKm: Double,
    val observedGlide: Double,
    val shadowSuggestionsCount: Int,
    val shadowHitsCount: Int,
    val mode: String,
    val timestampMillis: Long
)
