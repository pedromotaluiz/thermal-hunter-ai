package com.thermalhunter.ai.engine

import com.thermalhunter.ai.model.*
import kotlin.math.*

class LocalFlightEngine(
    private val profile: PilotProfile,
    private val mode: FlightMode,
    private val targetLat: Double,
    private val targetLon: Double,
    private val targetElevM: Double,
    private val weather: WeatherBriefing,
    private val knownThermals: List<ThermalSpot>,
    private val shadowMode: Boolean
) {
    private var lastAltitudeM: Double? = null
    private var lastTimeMillis: Long = 0L
    private var filteredVarioMs: Double = 0.0
    private var filteredAltitudeM: Double? = null
    private var lastTrackDeg: Double? = null
    private var cumulativeTurnDeg: Double = 0.0
    private var lowGroundSpeedSeconds: Double = 0.0
    private var thermalAvgClimbMs: Double = 0.0

    var shadowSuggestions: Int = 0
        private set
    var shadowHits: Int = 0
        private set
    private var lastSuggestedBearing: Double? = null

    fun processTick(
        lat: Double,
        lon: Double,
        gpsAltM: Double,
        baroAltM: Double?,
        pressureHpa: Double,
        groundSpeedKmh: Double,
        trackDeg: Double,
        nowMillis: Long
    ): FlightTelemetry {
        // 1. Fusão complementar simples GPS + Barômetro
        val rawAlt = if (baroAltM != null) {
            val prev = filteredAltitudeM ?: gpsAltM
            0.85 * (prev + (baroAltM - (lastAltitudeM ?: baroAltM))) + 0.15 * gpsAltM
        } else {
            gpsAltM
        }

        val dtSec = if (lastTimeMillis > 0) ((nowMillis - lastTimeMillis) / 1000.0).coerceIn(0.1, 5.0) else 1.0
        val instantVario = if (filteredAltitudeM != null) (rawAlt - filteredAltitudeM!!) / dtSec else 0.0
        filteredVarioMs = 0.7 * filteredVarioMs + 0.3 * instantVario
        filteredAltitudeM = rawAlt
        lastAltitudeM = baroAltM ?: gpsAltM
        lastTimeMillis = nowMillis

        // 2. Detecção de giro (centralizando térmica vs voando reto)
        val prevTrack = lastTrackDeg
        if (prevTrack != null) {
            val delta = normalizeAngleSigned(trackDeg - prevTrack)
            cumulativeTurnDeg = (cumulativeTurnDeg * 0.88) + abs(delta)
        }
        lastTrackDeg = trackDeg
        val isCircling = cumulativeTurnDeg > 45.0

        if (isCircling && filteredVarioMs > 0.2) {
            thermalAvgClimbMs = if (thermalAvgClimbMs == 0.0) filteredVarioMs else (0.85 * thermalAvgClimbMs + 0.15 * filteredVarioMs)
        } else if (!isCircling) {
            thermalAvgClimbMs = 0.0
        }

        // 3. Auto-zoom do Radar Térmico (400m centralização / 2km busca local / 10km transição XC)
        val radarRangeM = when {
            isCircling -> 400.0
            mode == FlightMode.XC && filteredVarioMs < 0.5 -> 10000.0
            else -> 2000.0
        }

        // 4. Cálculo corrigido de Alcance / Altura Necessária até o Pouso ou Destino
        val distM = haversineMeters(lat, lon, targetLat, targetLon)
        val bearingToTarget = bearingDegrees(lat, lon, targetLat, targetLon)

        val windAngleRad = Math.toRadians(normalizeAngleSigned(weather.windDirectionDeg - bearingToTarget))
        val headwindKmh = weather.windSpeedKmh * cos(windAngleRad)
        val groundSpeedExpected = (profile.trimSpeedKmh - headwindKmh).coerceAtLeast(8.0)
        val sinkRateMs = (profile.trimSpeedKmh / 3.6) / profile.calibratedGlide
        val effectiveGlide = ((groundSpeedExpected / 3.6) / sinkRateMs).coerceIn(2.5, 18.0)

        val adaptiveMarginM = profile.safetyFloorAglM +
            (if (weather.windSpeedKmh > 20.0) 80.0 else 0.0) +
            (if (filteredVarioMs < -1.5) 70.0 else 0.0)

        val requiredAltM = targetElevM + (distM / effectiveGlide) + adaptiveMarginM
        val marginAltM = rawAlt - requiredAltM

        // 5. Térmica histórica próxima (até o raio do radar ou 4 km) + McCready Simplificado
        val bestThermal = knownThermals
            .filter { haversineMeters(lat, lon, it.lat, it.lon) in 120.0..4000.0 }
            .maxByOrNull { it.avgClimbMs * ln((it.occurrences + 1).toDouble()) }

        // Subida esperada da próxima térmica (histórico local ou estimativa conservadora do dia)
        val expectedNextThermalMs = bestThermal?.avgClimbMs
            ?: ((weather.temperatureC - weather.dewPointC) * 0.14).coerceIn(1.2, 3.0)

        // Regra McCready simplificada (Ficar ou Sair da térmica)
        val mcCreadyAdvice = when {
            isCircling && filteredVarioMs >= expectedNextThermalMs -> "FICAR (ACIMA DO MC)"
            isCircling && filteredVarioMs < expectedNextThermalMs && marginAltM > 120.0 -> "SAIR (MC FAVORÁVEL)"
            isCircling -> "GANHAR TETO"
            else -> "TRANSIÇÃO"
        }

        // 6. Motor local de sugestão (Seta Vermelha)
        var suggestedHeading: Double? = bearingToTarget
        var confidence = ConfidenceLevel.MODERATE
        var reason = if (mode == FlightMode.LOCAL) "Referência do pouso local" else "Corredor rumo ao destino"

        if (marginAltM < 0.0 && mode == FlightMode.LOCAL) {
            suggestedHeading = bearingToTarget
            confidence = ConfidenceLevel.HIGH
            reason = "Margem de alcance reduzida — direção do pouso"
        } else if (isCircling && mcCreadyAdvice.startsWith("SAIR") && mode == FlightMode.XC) {
            suggestedHeading = bestThermal?.let { bearingDegrees(lat, lon, it.lat, it.lon) } ?: bearingToTarget
            confidence = ConfidenceLevel.HIGH
            reason = "McCready: próxima térmica est. +${"%.1f".format(expectedNextThermalMs)} m/s"
        } else if (bestThermal != null && filteredVarioMs < expectedNextThermalMs * 0.6) {
            suggestedHeading = bearingDegrees(lat, lon, bestThermal.lat, bestThermal.lon)
            confidence = if (bestThermal.occurrences >= 3) ConfidenceLevel.HIGH else ConfidenceLevel.MODERATE
            reason = "Térmica histórica (+${"%.1f".format(bestThermal.avgClimbMs)} m/s)"
        }

        // Contabilidade do Modo Sombra
        if (suggestedHeading != null) {
            if (lastSuggestedBearing == null || abs(normalizeAngleSigned(suggestedHeading - lastSuggestedBearing!!)) > 15.0) {
                shadowSuggestions++
                lastSuggestedBearing = suggestedHeading
            }
            if (filteredVarioMs > 1.0) {
                shadowHits++
            }
        }

        // 7. Sistema de Alertas Consultivos (com gatilhos corrigidos + McCready)
        var alert: FlightAlert? = null

        // Vento forte estimado: só dispara se velocidade solo muito baixa SEM estar girando em lift
        if (groundSpeedKmh < 8.0 && !isCircling && filteredVarioMs < 0.5) {
            lowGroundSpeedSeconds += dtSec
        } else {
            lowGroundSpeedSeconds = 0.0
        }

        if (lowGroundSpeedSeconds >= 6.0) {
            alert = FlightAlert(
                id = "wind_trim",
                title = "VENTO FORTE ESTIMADO",
                guidance = "Velocidade de solo muito baixa fora de giro. Avalie acelerar ou avançar.",
                severity = AlertSeverity.URGENT
            )
        } else if (marginAltM < 0.0 && mode == FlightMode.LOCAL) {
            alert = FlightAlert(
                id = "glide_margin",
                title = "MARGEM DE ALCANCE REDUZIDA",
                guidance = "Abaixo do cone de segurança para o pouso (${marginAltM.toInt()} m). Proa sugerida: ${bearingToTarget.toInt()}°.",
                severity = AlertSeverity.URGENT
            )
        } else if (mode == FlightMode.XC && !isCircling && thermalAvgClimbMs >= expectedNextThermalMs && marginAltM < 80.0) {
            alert = FlightAlert(
                id = "mc_early_exit",
                title = "BAIXA MARGEM DE TRANSIÇÃO",
                guidance = "Subida anterior acima da próxima térmica esperada (+${"%.1f".format(expectedNextThermalMs)} m/s). Avalie ganhar mais teto.",
                severity = AlertSeverity.TACTICAL
            )
        }

        val degraded = (lat == 0.0 && lon == 0.0)
        return FlightTelemetry(
            flightMode = mode,
            lat = lat,
            lon = lon,
            gpsAltitudeM = gpsAltM,
            baroAltitudeM = baroAltM ?: gpsAltM,
            fusedAltitudeM = rawAlt,
            pressureHpa = pressureHpa,
            varioMs = filteredVarioMs,
            groundSpeedKmh = groundSpeedKmh,
            trackDeg = trackDeg,
            suggestedHeadingDeg = suggestedHeading,
            suggestionConfidence = if (degraded) ConfidenceLevel.INSUFFICIENT else confidence,
            suggestionReason = reason,
            targetDistanceKm = distM / 1000.0,
            requiredAltitudeM = requiredAltM,
            marginAltitudeM = marginAltM,
            expectedNextThermalMs = expectedNextThermalMs,
            mcCreadyAdvice = mcCreadyAdvice,
            radarRangeM = radarRangeM,
            isCircling = isCircling,
            sensorDegraded = degraded,
            degradedMessage = if (degraded) "SEM FIX GPS — MODO DEGRADADO" else "",
            activeAlert = alert,
            shadowMode = shadowMode
        )
    }

    companion object {
        fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val r = 6371000.0
            val dLat = Math.toRadians(lat2 - lat1)
            val dLon = Math.toRadians(lon2 - lon1)
            val a = sin(dLat / 2).pow(2) +
                cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
            return 2 * r * asin(sqrt(a))
        }

        fun bearingDegrees(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
            val phi1 = Math.toRadians(lat1)
            val phi2 = Math.toRadians(lat2)
            val dLon = Math.toRadians(lon2 - lon1)
            val y = sin(dLon) * cos(phi2)
            val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLon)
            return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
        }

        fun normalizeAngleSigned(deg: Double): Double {
            var a = (deg + 180.0) % 360.0
            if (a < 0) a += 360.0
            return a - 180.0
        }
    }
}
