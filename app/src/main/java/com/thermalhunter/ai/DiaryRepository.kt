package com.thermalhunter.ai

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class DiaryRepository(private val context: Context) {

    private val profileFile = File(context.filesDir, "pilot_profile.json")
    private val spotsFile = File(context.filesDir, "thermal_spots.json")
    private val flightsFile = File(context.filesDir, "flight_records.json")
    private val weatherFile = File(context.filesDir, "weather_cache.json")
    private val targetFile = File(context.filesDir, "target_waypoint.json")

    @Synchronized
    fun saveTargetWaypoint(t: TargetWaypoint) {
        val o = JSONObject().apply {
            put("mode", t.mode)
            put("label", t.label)
            put("lat", t.lat)
            put("lon", t.lon)
            put("updatedAtMillis", t.updatedAtMillis)
        }
        targetFile.writeText(o.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun getTargetWaypoint(expectedMode: String? = null): TargetWaypoint? {
        if (!targetFile.exists()) return null
        return try {
            val o = JSONObject(targetFile.readText(Charsets.UTF_8))
            val m = o.optString("mode", "LOCAL")
            if (expectedMode != null && !m.equals(expectedMode, ignoreCase = true)) return null
            TargetWaypoint(
                mode = m,
                label = o.optString("label", if (m == "XC") "Destino XC" else "Pouso Oficial"),
                lat = o.getDouble("lat"),
                lon = o.getDouble("lon"),
                updatedAtMillis = o.optLong("updatedAtMillis", System.currentTimeMillis())
            )
        } catch (_: Exception) {
            null
        }
    }

    @Synchronized
    fun getPilotProfile(): PilotProfile {
        if (!profileFile.exists()) {
            val defaultProfile = PilotProfile()
            savePilotProfile(defaultProfile)
            return defaultProfile
        }
        return try {
            val obj = JSONObject(profileFile.readText(Charsets.UTF_8))
            PilotProfile(
                name = obj.optString("name", "Pedro"),
                age = obj.optInt("age", 40),
                experienceYears = obj.optInt("experienceYears", 8),
                frequency = obj.optString("frequency", "Semanal"),
                wingBrand = obj.optString("wingBrand", "U-TURN"),
                wingModel = obj.optString("wingModel", "VISION"),
                wingClass = obj.optString("wingClass", "EN-B High"),
                totalWeightKg = obj.optInt("totalWeightKg", 97),
                floorAltMeters = obj.optInt("floorAltMeters", 300),
                geminiApiKey = obj.optString("geminiApiKey", ""),
                calibratedGlide = obj.optDouble("calibratedGlide", 8.8),
                calibrationNote = obj.optString(
                    "calibrationNote",
                    "Calibração local (sem chave API): planeio conservador 8.8:1 para EN-B High."
                )
            )
        } catch (e: Exception) {
            PilotProfile()
        }
    }

    @Synchronized
    fun savePilotProfile(p: PilotProfile) {
        val obj = JSONObject().apply {
            put("name", p.name)
            put("age", p.age)
            put("experienceYears", p.experienceYears)
            put("frequency", p.frequency)
            put("wingBrand", p.wingBrand)
            put("wingModel", p.wingModel)
            put("wingClass", p.wingClass)
            put("totalWeightKg", p.totalWeightKg)
            put("floorAltMeters", p.floorAltMeters)
            put("geminiApiKey", p.geminiApiKey)
            put("calibratedGlide", p.calibratedGlide)
            put("calibrationNote", p.calibrationNote)
        }
        profileFile.writeText(obj.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun getThermalSpots(): List<ThermalSpot> {
        if (!spotsFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(spotsFile.readText(Charsets.UTF_8))
            val list = ArrayList<ThermalSpot>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val hoursArr = o.optJSONArray("peakHoursUtc")
                val hours = mutableListOf<Int>()
                if (hoursArr != null) {
                    for (j in 0 until hoursArr.length()) {
                        hours.add(hoursArr.getInt(j))
                    }
                }
                list.add(
                    ThermalSpot(
                        id = o.optString("id", "TH_${i + 1}"),
                        lat = o.getDouble("lat"),
                        lon = o.getDouble("lon"),
                        avgClimbMs = o.optDouble("avgClimbMs", 1.5),
                        maxClimbMs = o.optDouble("maxClimbMs", o.optDouble("avgClimbMs", 1.5)),
                        occurrences = o.optInt("occurrences", 1),
                        predominantWindDeg = o.optDouble("predominantWindDeg", 45.0),
                        peakHoursUtc = hours,
                        lastSeenMillis = o.optLong("lastSeenMillis", System.currentTimeMillis()),
                        sourceRegion = o.optString("sourceRegion", "Regional")
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    fun saveThermalSpots(spots: List<ThermalSpot>) {
        val arr = JSONArray()
        for (s in spots) {
            val hArr = JSONArray()
            s.peakHoursUtc.distinct().sorted().forEach { hArr.put(it) }
            val o = JSONObject().apply {
                put("id", s.id)
                put("lat", s.lat)
                put("lon", s.lon)
                put("avgClimbMs", s.avgClimbMs)
                put("maxClimbMs", s.maxClimbMs)
                put("occurrences", s.occurrences)
                put("predominantWindDeg", s.predominantWindDeg)
                put("peakHoursUtc", hArr)
                put("lastSeenMillis", s.lastSeenMillis)
                put("sourceRegion", s.sourceRegion)
            }
            arr.put(o)
        }
        spotsFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun getFlightRecords(): List<FlightRecord> {
        if (!flightsFile.exists()) return emptyList()
        return try {
            val arr = JSONArray(flightsFile.readText(Charsets.UTF_8))
            val list = ArrayList<FlightRecord>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    FlightRecord(
                        id = o.optString("id", "FL_${i + 1}"),
                        date = o.optString("date", ""),
                        glider = o.optString("glider", "Desconhecida"),
                        wingClass = o.optString("wingClass", "EN-B High"),
                        distanceKm = o.optDouble("distanceKm", 0.0),
                        maxAltM = o.optInt("maxAltM", 0),
                        thermalsDetected = o.optInt("thermalsDetected", 0),
                        observedGlide = if (o.has("observedGlide") && !o.isNull("observedGlide")) o.getDouble("observedGlide") else null,
                        source = o.optString("source", "IGC")
                    )
                )
            }
            list
        } catch (e: Exception) {
            emptyList()
        }
    }

    @Synchronized
    private fun saveFlightRecords(records: List<FlightRecord>) {
        val arr = JSONArray()
        for (r in records) {
            val o = JSONObject().apply {
                put("id", r.id)
                put("date", r.date)
                put("glider", r.glider)
                put("wingClass", r.wingClass)
                put("distanceKm", r.distanceKm)
                put("maxAltM", r.maxAltM)
                put("thermalsDetected", r.thermalsDetected)
                if (r.observedGlide != null) put("observedGlide", r.observedGlide) else put("observedGlide", JSONObject.NULL)
                put("source", r.source)
            }
            arr.put(o)
        }
        flightsFile.writeText(arr.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun saveWeather(w: WeatherSnapshot) {
        val o = JSONObject().apply {
            put("tempC", w.tempC)
            put("dewPointC", w.dewPointC)
            put("cloudBaseEstM", w.cloudBaseEstM)
            put("windSpeedKmh", w.windSpeedKmh)
            put("windDirDeg", w.windDirDeg)
            put("updatedAt", w.updatedAt)
            put("aiBriefing", w.aiBriefing)
        }
        weatherFile.writeText(o.toString(2), Charsets.UTF_8)
    }

    @Synchronized
    fun getWeather(): WeatherSnapshot? {
        if (!weatherFile.exists()) return null
        return try {
            val o = JSONObject(weatherFile.readText(Charsets.UTF_8))
            WeatherSnapshot(
                tempC = o.getDouble("tempC"),
                dewPointC = o.getDouble("dewPointC"),
                cloudBaseEstM = o.getInt("cloudBaseEstM"),
                windSpeedKmh = o.getDouble("windSpeedKmh"),
                windDirDeg = o.getDouble("windDirDeg"),
                updatedAt = o.optString("updatedAt", ""),
                aiBriefing = o.optString("aiBriefing", "")
            )
        } catch (e: Exception) {
            null
        }
    }

    @Synchronized
    fun importRegionalPackageJson(rawJson: String): RegionalImportResult {
        val root = JSONObject(rawJson)
        val regionName = root.optString("region", "Pacote Regional Importado")
        val flightsAnalyzed = root.optInt("flights_analyzed", 0)
        val spotsArr = root.optJSONArray("thermal_spots")
            ?: throw IllegalArgumentException("Arquivo JSON inválido: lista 'thermal_spots' não encontrada.")

        val currentSpots = getThermalSpots().toMutableList()
        var added = 0
        var updated = 0

        for (i in 0 until spotsArr.length()) {
            val item = spotsArr.getJSONObject(i)
            val lat = item.getDouble("lat")
            val lon = item.getDouble("lon")
            val avgClimb = item.optDouble("avgClimbMs", 1.5)
            val maxClimb = item.optDouble("maxClimbMs", avgClimb)
            val occ = item.optInt("occurrences", 1)
            val windDeg = item.optDouble("predominantWindDeg", 135.0)
            val seenMs = item.optLong("lastSeenMillis", System.currentTimeMillis())

            val peakHours = mutableListOf<Int>()
            val hArr = item.optJSONArray("peakHoursUtc")
            if (hArr != null) {
                for (h in 0 until hArr.length()) peakHours.add(hArr.getInt(h))
            }

            val existingIdx = currentSpots.indexOfFirst {
                GeoUtils.haversineMeters(lat, lon, it.lat, it.lon) <= 450.0
            }

            if (existingIdx >= 0) {
                val ex = currentSpots[existingIdx]
                val totalOcc = ex.occurrences + occ
                val mergedLat = ((ex.lat * ex.occurrences) + (lat * occ)) / totalOcc
                val mergedLon = ((ex.lon * ex.occurrences) + (lon * occ)) / totalOcc
                val mergedAvg = ((ex.avgClimbMs * ex.occurrences) + (avgClimb * occ)) / totalOcc
                val mergedWind = ((ex.predominantWindDeg * ex.occurrences) + (windDeg * occ)) / totalOcc
                currentSpots[existingIdx] = ex.copy(
                    lat = String.format(Locale.US, "%.5f", mergedLat).toDouble(),
                    lon = String.format(Locale.US, "%.5f", mergedLon).toDouble(),
                    avgClimbMs = String.format(Locale.US, "%.2f", mergedAvg).toDouble(),
                    maxClimbMs = maxOf(ex.maxClimbMs, maxClimb),
                    occurrences = totalOcc,
                    predominantWindDeg = String.format(Locale.US, "%.1f", mergedWind).toDouble(),
                    peakHoursUtc = (ex.peakHoursUtc + peakHours).distinct().sorted(),
                    lastSeenMillis = maxOf(ex.lastSeenMillis, seenMs),
                    sourceRegion = regionName
                )
                updated++
            } else {
                val newId = "TH_${String.format(Locale.US, "%03d", currentSpots.size + 1)}"
                currentSpots.add(
                    ThermalSpot(
                        id = item.optString("id", newId),
                        lat = lat,
                        lon = lon,
                        avgClimbMs = avgClimb,
                        maxClimbMs = maxClimb,
                        occurrences = occ,
                        predominantWindDeg = windDeg,
                        peakHoursUtc = peakHours.distinct().sorted(),
                        lastSeenMillis = seenMs,
                        sourceRegion = regionName
                    )
                )
                added++
            }
        }

        val sortedSpots = currentSpots.sortedWith(
            compareByDescending<ThermalSpot> { it.occurrences }.thenByDescending { it.avgClimbMs }
        )
        saveThermalSpots(sortedSpots)

        if (flightsAnalyzed > 0) {
            val records = getFlightRecords().toMutableList()
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            records.add(
                FlightRecord(
                    id = "REG_${System.currentTimeMillis()}",
                    date = today,
                    glider = "Pacote Regional ($flightsAnalyzed voos)",
                    wingClass = "Misto (XCBrasil)",
                    distanceKm = 0.0,
                    maxAltM = 0,
                    thermalsDetected = spotsArr.length(),
                    observedGlide = null,
                    source = regionName
                )
            )
            saveFlightRecords(records)
        }

        return RegionalImportResult(
            regionName = regionName,
            flightsAnalyzed = flightsAnalyzed,
            spotsAdded = added,
            spotsUpdated = updated,
            totalSpotsNow = sortedSpots.size
        )
    }

    /**
     * Analisa um rastreio .IGC (gravado pelo próprio app ao encerrar o voo ou importado),
     * extrai térmicas e planeio, atualiza a Base de Conhecimento e registra no Aprendizado.
     */
    @Synchronized
    fun importIgcTracklog(igcContent: String, fileName: String): FlightRecord? {
        data class TrackPt(val tSec: Int, val hourUtc: Int, val lat: Double, val lon: Double, val alt: Int)

        var flightDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        var gliderName = "Desconhecida"
        val points = ArrayList<TrackPt>()

        for (rawLine in igcContent.lineSequence()) {
            val line = rawLine.trim()
            if (line.startsWith("HFDTE") && line.length >= 11) {
                val digits = line.replace(Regex("[^0-9]"), "")
                if (digits.length >= 6) {
                    val dd = digits.substring(0, 2)
                    val mm = digits.substring(2, 4)
                    val yy = digits.substring(4, 6)
                    flightDate = "20$yy-$mm-$dd"
                }
            } else if (line.startsWith("HFGTYGLIDERTYPE:")) {
                gliderName = line.substringAfter(":").trim().ifEmpty { "Desconhecida" }
            } else if (line.startsWith("B") && line.length >= 35) {
                try {
                    val hh = line.substring(1, 3).toInt()
                    val mm = line.substring(3, 5).toInt()
                    val ss = line.substring(5, 7).toInt()
                    val lat = parseIgcLat(line.substring(7, 15))
                    val lon = parseIgcLon(line.substring(15, 24))
                    val baroAlt = line.substring(25, 30).toInt()
                    val gpsAlt = line.substring(30, 35).toInt()
                    val alt = if (baroAlt > 0) baroAlt else gpsAlt
                    points.add(TrackPt(hh * 3600 + mm * 60 + ss, hh, lat, lon, alt))
                } catch (_: Exception) {
                }
            }
        }

        // Aceita até rastreios curtos de teste (>= 3 pontos GPS) para nunca perder um voo encerrado
        if (points.size < 3) return null

        val extractedSpots = mutableListOf<ThermalSpot>()
        val glideSamples = mutableListOf<Double>()

        var inThermal = false
        var thStartIdx = 0
        var cumTurn = 0.0
        var lastTrk: Double? = null

        for (i in 1 until points.size) {
            val p0 = points[i - 1]
            val p1 = points[i]
            val dt = p1.tSec - p0.tSec
            if (dt <= 0 || dt > 30) continue

            val dz = p1.alt - p0.alt
            val vario = dz.toDouble() / dt
            val trk = GeoUtils.bearingDegrees(p0.lat, p0.lon, p1.lat, p1.lon)

            if (lastTrk != null) {
                cumTurn = cumTurn * 0.85 + GeoUtils.angleDiffDegrees(trk, lastTrk)
            }
            lastTrk = trk

            val circling = cumTurn > 55.0
            if (circling && vario > 0.6 && !inThermal) {
                inThermal = true
                thStartIdx = i - 1
            } else if (inThermal && (!circling || vario < -0.3 || i == points.size - 1)) {
                inThermal = false
                val sp = points[thStartIdx]
                val ep = p1
                val dur = ep.tSec - sp.tSec
                val gain = ep.alt - sp.alt
                if (dur >= 45 && gain >= 60) {
                    val avgClimb = String.format(Locale.US, "%.2f", gain.toDouble() / dur).toDouble()
                    val driftBearing = GeoUtils.bearingDegrees(sp.lat, sp.lon, ep.lat, ep.lon)
                    val windFrom = (driftBearing + 180.0) % 360.0
                    extractedSpots.add(
                        ThermalSpot(
                            id = "IGC_${extractedSpots.size + 1}",
                            lat = String.format(Locale.US, "%.5f", sp.lat).toDouble(),
                            lon = String.format(Locale.US, "%.5f", sp.lon).toDouble(),
                            avgClimbMs = avgClimb,
                            maxClimbMs = avgClimb,
                            occurrences = 1,
                            predominantWindDeg = String.format(Locale.US, "%.1f", windFrom).toDouble(),
                            peakHoursUtc = listOf(sp.hourUtc),
                            lastSeenMillis = System.currentTimeMillis(),
                            sourceRegion = "Voo Próprio: $fileName"
                        )
                    )
                }
            }
        }

        var winStart = 0
        for (i in 1 until points.size) {
            val dtWin = points[i].tSec - points[winStart].tSec
            if (dtWin >= 25) {
                val dzWin = points[i].alt - points[winStart].alt
                val distWin = GeoUtils.haversineMeters(
                    points[winStart].lat, points[winStart].lon,
                    points[i].lat, points[i].lon
                )
                if (dzWin <= -15 && distWin >= 220.0) {
                    val ratio = distWin / kotlin.math.abs(dzWin.toDouble())
                    if (ratio in 4.5..15.0) {
                        glideSamples.add(ratio)
                    }
                }
                winStart = i
            }
        }

        val currentSpots = getThermalSpots().toMutableList()
        for (th in extractedSpots) {
            val idx = currentSpots.indexOfFirst {
                GeoUtils.haversineMeters(th.lat, th.lon, it.lat, it.lon) <= 450.0
            }
            if (idx >= 0) {
                val ex = currentSpots[idx]
                val n = ex.occurrences
                currentSpots[idx] = ex.copy(
                    avgClimbMs = String.format(Locale.US, "%.2f", (ex.avgClimbMs * n + th.avgClimbMs) / (n + 1)).toDouble(),
                    maxClimbMs = maxOf(ex.maxClimbMs, th.maxClimbMs),
                    occurrences = n + 1,
                    peakHoursUtc = (ex.peakHoursUtc + th.peakHoursUtc).distinct().sorted(),
                    lastSeenMillis = System.currentTimeMillis()
                )
            } else {
                currentSpots.add(th.copy(id = "TH_${String.format(Locale.US, "%03d", currentSpots.size + 1)}"))
            }
        }
        saveThermalSpots(currentSpots.sortedWith(compareByDescending<ThermalSpot> { it.occurrences }.thenByDescending { it.avgClimbMs }))

        var totalTrackDistM = 0.0
        for (i in 1 until points.size) {
            totalTrackDistM += GeoUtils.haversineMeters(
                points[i - 1].lat, points[i - 1].lon,
                points[i].lat, points[i].lon
            )
        }
        val distKm = String.format(Locale.US, "%.2f", totalTrackDistM / 1000.0).toDouble()
        val maxAlt = points.maxOf { it.alt }
        val obsGlide = if (glideSamples.isNotEmpty()) {
            String.format(Locale.US, "%.2f", glideSamples.average()).toDouble()
        } else null

        val record = FlightRecord(
            id = "FL_${System.currentTimeMillis()}",
            date = flightDate,
            glider = gliderName,
            wingClass = GeoUtils.classifyWing(gliderName),
            distanceKm = distKm,
            maxAltM = maxAlt,
            thermalsDetected = extractedSpots.size,
            observedGlide = obsGlide,
            source = fileName
        )

        val records = getFlightRecords().toMutableList()
        records.add(record)
        saveFlightRecords(records)

        val profile = getPilotProfile()
        if (obsGlide != null && record.wingClass.equals(profile.wingClass, ignoreCase = true)) {
            val blended = String.format(Locale.US, "%.1f", profile.calibratedGlide * 0.7 + obsGlide * 0.3).toDouble()
            savePilotProfile(
                profile.copy(
                    calibratedGlide = blended,
                    calibrationNote = "Calibrado pelo seu rastreio (.IGC): planeio ajustado para ${blended}:1."
                )
            )
        }

        return record
    }

    @Synchronized
    fun exportDiaryToDownloads(): String {
        val profile = getPilotProfile()
        val spots = getThermalSpots()
        val flights = getFlightRecords()
        val weather = getWeather()

        val root = JSONObject().apply {
            put("app", "Thermal Hunter AI")
            put("version", "1.4")
            put("exported_at_utc", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date()))
            put("pilot_profile", JSONObject().apply {
                put("name", profile.name)
                put("age", profile.age)
                put("experience_years", profile.experienceYears)
                put("wing", "${profile.wingBrand} ${profile.wingModel}")
                put("wing_class", profile.wingClass)
                put("total_weight_kg", profile.totalWeightKg)
                put("floor_alt_m", profile.floorAltMeters)
                put("calibrated_glide", profile.calibratedGlide)
                put("calibration_note", profile.calibrationNote)
            })
            put("summary", JSONObject().apply {
                put("total_thermal_spots", spots.size)
                put("total_flights_studied", flights.size)
                put("strongest_thermal_ms", spots.maxOfOrNull { it.maxClimbMs } ?: 0.0)
                put("most_frequent_thermal_id", spots.firstOrNull()?.id ?: "N/A")
            })
            if (weather != null) {
                put("last_weather", JSONObject().apply {
                    put("temp_c", weather.tempC)
                    put("dew_point_c", weather.dewPointC)
                    put("cloud_base_est_m", weather.cloudBaseEstM)
                    put("wind_speed_kmh", weather.windSpeedKmh)
                    put("wind_dir_deg", weather.windDirDeg)
                    put("updated_at", weather.updatedAt)
                    put("ai_briefing", weather.aiBriefing)
                })
            }
            put("thermal_spots", if (spotsFile.exists()) JSONArray(spotsFile.readText(Charsets.UTF_8)) else JSONArray())
            put("flight_records", if (flightsFile.exists()) JSONArray(flightsFile.readText(Charsets.UTF_8)) else JSONArray())
        }

        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "ThermalHunterAI_Diario_$stamp.json"
        val jsonBytes = root.toString(2).toByteArray(Charsets.UTF_8)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Não foi possível criar arquivo na pasta Downloads.")
            resolver.openOutputStream(uri)?.use { it.write(jsonBytes) }
            return "Downloads/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!dir.exists()) dir.mkdirs()
            val outFile = File(dir, fileName)
            outFile.writeBytes(jsonBytes)
            return outFile.absolutePath
        }
    }

    private fun parseIgcLat(raw: String): Double {
        val deg = raw.substring(0, 2).toDouble()
        val mins = raw.substring(2, 4).toDouble() + raw.substring(4, 7).toDouble() / 1000.0
        val v = deg + mins / 60.0
        return if (raw[7] == 'S') -v else v
    }

    private fun parseIgcLon(raw: String): Double {
        val deg = raw.substring(0, 3).toDouble()
        val mins = raw.substring(3, 5).toDouble() + raw.substring(5, 8).toDouble() / 1000.0
        val v = deg + mins / 60.0
        return if (raw[8] == 'W') -v else v
    }
}
