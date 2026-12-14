package com.thermalhunter.ai.network

import com.thermalhunter.ai.model.WeatherBriefing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object OpenMeteoClient {

    suspend fun fetchBriefing(lat: Double, lon: Double): WeatherBriefing = withContext(Dispatchers.IO) {
        val urlStr = "https://api.open-meteo.com/v1/forecast" +
            "?latitude=$lat&longitude=$lon" +
            "&current=temperature_2m,dew_point_2m,wind_speed_10m,wind_direction_10m,precipitation" +
            "&hourly=precipitation_probability" +
            "&forecast_days=1&timezone=auto"

        val conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 8000
        conn.readTimeout = 8000
        conn.requestMethod = "GET"

        try {
            val response = conn.inputStream.bufferedReader().use { it.readText() }
            val json = JSONObject(response)
            val current = json.getJSONObject("current")
            val temp = current.optDouble("temperature_2m", 24.0)
            val dew = current.optDouble("dew_point_2m", 14.0)
            val windSpd = current.optDouble("wind_speed_10m", 12.0)
            val windDir = current.optDouble("wind_direction_10m", 0.0)
            val precipProb = try {
                json.getJSONObject("hourly").getJSONArray("precipitation_probability").optInt(0, 0)
            } catch (_: Exception) { 0 }

            val cloudBase = ((temp - dew).coerceAtLeast(1.0)) * 125.0
            val summary = "Temp: ${"%.1f".format(temp)}°C | Orvalho: ${"%.1f".format(dew)}°C | " +
                "Teto est.: ${cloudBase.toInt()}m | Vento: ${windSpd.toInt()} km/h (${windDir.toInt()}°) | Chuva: $precipProb%"

            WeatherBriefing(
                temperatureC = temp,
                dewPointC = dew,
                windSpeedKmh = windSpd,
                windDirectionDeg = windDir,
                precipitationProb = precipProb,
                cloudBaseEstimateM = cloudBase,
                fetchedAtMillis = System.currentTimeMillis(),
                summary = summary
            )
        } finally {
            conn.disconnect()
        }
    }
}
