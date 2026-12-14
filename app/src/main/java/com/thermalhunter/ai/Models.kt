package com.thermalhunter.ai

data class PilotProfile(
    val name: String = "Pedro",
    val age: Int = 40,
    val experienceYears: Int = 8,
    val frequency: String = "Semanal",
    val wingBrand: String = "U-TURN",
    val wingModel: String = "VISION",
    val wingClass: String = "EN-B High",
    val totalWeightKg: Int = 97,
    val floorAltMeters: Int = 300,
    val geminiApiKey: String = "",
    val calibratedGlide: Double = 8.8,
    val calibrationNote: String = "Calibração local (sem chave API): planeio conservador 8.8:1 para EN-B High."
)

data class ThermalSpot(
    val id: String,
    val lat: Double,
    val lon: Double,
    val avgClimbMs: Double,
    val maxClimbMs: Double,
    val occurrences: Int,
    val predominantWindDeg: Double,
    val peakHoursUtc: List<Int>,
    val lastSeenMillis: Long,
    val sourceRegion: String = "Local"
)

data class FlightRecord(
    val id: String,
    val date: String,
    val glider: String,
    val wingClass: String,
    val distanceKm: Double,
    val maxAltM: Int,
    val thermalsDetected: Int,
    val observedGlide: Double?,
    val source: String
)

data class WeatherSnapshot(
    val tempC: Double,
    val dewPointC: Double,
    val cloudBaseEstM: Int,
    val windSpeedKmh: Double,
    val windDirDeg: Double,
    val updatedAt: String,
    val aiBriefing: String
)

data class RegionalImportResult(
    val regionName: String,
    val flightsAnalyzed: Int,
    val spotsAdded: Int,
    val spotsUpdated: Int,
    val totalSpotsNow: Int
)

data class TargetWaypoint(
    val mode: String,
    val label: String,
    val lat: Double,
    val lon: Double,
    val updatedAtMillis: Long = System.currentTimeMillis()
)
