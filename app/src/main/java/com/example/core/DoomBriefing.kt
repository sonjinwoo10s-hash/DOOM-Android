package com.example.core

import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Port of core/doom_briefing.py:
 * time-of-day greeting, today's upcoming routines, and live Open-Meteo weather summary.
 */
object DoomBriefing {

    fun greeting(userName: String = ""): String {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val period = when {
            hour < 12 -> "morning"
            hour < 18 -> "afternoon"
            else -> "evening"
        }
        val address = userName.trim().ifEmpty { "sir" }
        return "Good $period, $address. Doom has your briefing."
    }

    suspend fun fetchCityWeather(city: String): String = withContext(Dispatchers.IO) {
        val trimmed = city.trim()
        if (trimmed.isEmpty()) return@withContext ""
        try {
            val encoded = URLEncoder.encode(trimmed, "UTF-8")
            val geoJson = httpGetJson("https://geocoding-api.open-meteo.com/v1/search?name=$encoded&count=1&language=en")
            val results = geoJson.optJSONArray("results") ?: return@withContext ""
            if (results.length() == 0) return@withContext ""
            val place = results.getJSONObject(0)
            val lat = place.getDouble("latitude")
            val lon = place.getDouble("longitude")
            val name = place.optString("name", trimmed)
            val country = place.optString("country", "")

            val forecastUrl = "https://api.open-meteo.com/v1/forecast" +
                "?latitude=$lat&longitude=$lon" +
                "&current=temperature_2m,weather_code,wind_speed_10m" +
                "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max" +
                "&timezone=auto&forecast_days=1"
            val forecast = httpGetJson(forecastUrl)
            val current = forecast.optJSONObject("current")
            val daily = forecast.getJSONObject("daily")
            val low = Math.round(daily.getJSONArray("temperature_2m_min").getDouble(0))
            val high = Math.round(daily.getJSONArray("temperature_2m_max").getDouble(0))
            val currentTemp = current?.optDouble("temperature_2m")?.let { Math.round(it) }
            val rain = daily.optJSONArray("precipitation_probability_max")
                ?.optDouble(0, Double.NaN)
                ?.takeIf { !it.isNaN() }
                ?.let { Math.round(it) }
            val wind = current?.optDouble("wind_speed_10m")?.let { Math.round(it) }

            val location = listOf(name, country).filter { it.isNotBlank() }.joinToString(", ")
            buildString {
                append("$location — ")
                if (currentTemp != null) append("now ${currentTemp}°C, ")
                append("low ${low}°C, high ${high}°C")
                if (rain != null) append(", ${rain}% precipitation chance")
                if (wind != null) append(", wind ${wind} km/h")
                append(".")
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun httpGetJson(urlString: String): JSONObject {
        val conn = (URL(urlString).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 4000
            readTimeout = 5000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("HTTP $code")
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }
}
