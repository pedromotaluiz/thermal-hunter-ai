package com.thermalhunter.ai.network

import com.thermalhunter.ai.model.FlightSummary
import com.thermalhunter.ai.model.PilotProfile
import com.thermalhunter.ai.model.WeatherBriefing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

object GeminiClient {

    private const val MODEL = "gemini-2.5-flash"

    suspend fun calibrateProfile(profile: PilotProfile): Pair<Double, String> = withContext(Dispatchers.IO) {
        if (profile.geminiApiKey.isBlank()) {
            val conservativeGlide = defaultGlideForClass(profile.wingClass)
            return@withContext Pair(
                conservativeGlide,
                "Calibração local (sem chave API): planeio conservador ${conservativeGlide}:1 para ${profile.wingClass}."
            )
        }

        val prompt = "Você é um especialista em parapente XC. Analise este perfil (dados anonimizados) e responda APENAS em JSON válido com as chaves \"glide\" (número decimal conservador de planeio real) e \"notes\" (texto curto em português com 2 dicas de segurança).\n" +
            "Equipamento: ${profile.wingBrand} ${profile.wingModel} (${profile.wingClass})\n" +
            "Experiência: ${profile.experienceValue} ${profile.experienceUnit}, frequência: ${profile.frequency}\n" +
            "Peso total em voo: ${profile.totalWeightKg} kg"

        val text = callGemini(profile.geminiApiKey, prompt)
        parseCalibration(text, profile.wingClass)
    }

    suspend fun preFlightBriefing(
        profile: PilotProfile,
        weather: WeatherBriefing,
        mode: String
    ): String = withContext(Dispatchers.IO) {
        if (profile.geminiApiKey.isBlank()) {
            return@withContext "Briefing local ($mode): ${weather.summary}. Planeio base ${profile.calibratedGlide}:1."
        }
        val prompt = "Faça um briefing pré-voo ultra curto (máximo 4 linhas, em português) para parapente no modo $mode.\n" +
            "Vela: ${profile.wingClass}, planeio calibrado ${profile.calibratedGlide}:1.\n" +
            "Clima atual: ${weather.summary}.\n" +
            "Foque em janela de decolagem, atenção ao vento e margem de segurança."
        callGemini(profile.geminiApiKey, prompt)
    }

    suspend fun auditPostFlight(
        profile: PilotProfile,
        summary: FlightSummary
    ): String = withContext(Dispatchers.IO) {
        if (profile.geminiApiKey.isBlank()) {
            return@withContext "Auditoria local salva: ${"%.1f".format(summary.distanceKm)} km, subida média +${"%.1f".format(summary.avgClimbMs)} m/s, planeio ${"%.1f".format(summary.observedGlide)}:1."
        }
        val prompt = "Você é o auditor pós-voo do Thermal Hunter AI. Analise estas métricas ANONIMIZADAS de um voo de parapente (${summary.mode}) e dê um parecer curto (máximo 5 linhas em português) apontando 1 acerto, 1 ponto de melhoria e se o planeio calibrado (${profile.calibratedGlide}:1) deve subir ou descer.\n" +
            "Duração: ${summary.durationSec / 60} min\n" +
            "Altitude máxima: ${summary.maxAltitudeM.toInt()} m\n" +
            "Distância: ${"%.1f".format(summary.distanceKm)} km\n" +
            "Térmicas: ${summary.thermalsCount} (média +${"%.1f".format(summary.avgClimbMs)} m/s, pico +${"%.1f".format(summary.maxClimbMs)} m/s)\n" +
            "Planeio observado: ${"%.1f".format(summary.observedGlide)}:1\n" +
            "Modo Sombra: ${summary.shadowHitsCount}/${summary.shadowSuggestionsCount} sugestões confirmadas"
        callGemini(profile.geminiApiKey, prompt)
    }

    private fun callGemini(apiKey: String, prompt: String): String {
        val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL:generateContent?key=$apiKey"
        val conn = URL(endpoint).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000
        conn.readTimeout = 15000
        conn.requestMethod = "POST"
        conn.setRequestProperty("Content-Type", "application/json")
        conn.doOutput = true

        val body = JSONObject().apply {
            put("contents", JSONArray().apply {
                put(JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", prompt) })
                    })
                })
            })
        }

        return try {
            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val stream = if (conn.responseCode in 200..299) conn.inputStream else conn.errorStream
            val raw = stream.bufferedReader().use { it.readText() }
            val root = JSONObject(raw)
            root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        } catch (e: Exception) {
            "Offline ou erro na API Gemini: ${e.message}"
        } finally {
            conn.disconnect()
        }
    }

    private fun defaultGlideForClass(wingClass: String): Double = when {
        wingClass.contains("EN-A", true) -> 7.0
        wingClass.contains("B Low", true) -> 8.0
        wingClass.contains("B High", true) -> 8.8
        wingClass.contains("EN-C", true) -> 9.4
        wingClass.contains("EN-D", true) -> 10.0
        else -> 8.0
    }

    private fun parseCalibration(raw: String, wingClass: String): Pair<Double, String> {
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val obj = JSONObject(raw.substring(start, end + 1))
                val g = obj.optDouble("glide", defaultGlideForClass(wingClass)).coerceIn(5.5, 11.5)
                val n = obj.optString("notes", raw)
                Pair(g, n)
            } else {
                Pair(defaultGlideForClass(wingClass), raw)
            }
        } catch (_: Exception) {
            Pair(defaultGlideForClass(wingClass), raw)
        }
    }
}
