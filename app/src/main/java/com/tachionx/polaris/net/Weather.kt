package com.tachionx.polaris.net

import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.util.Locale

data class WeatherNow(
    val tempC: Double,
    val code: Int,
    val precipMm: Double,
    val windKmh: Double,
    val windDir: Double,
    val gustKmh: Double,
    val humidity: Double,
    val visibilityM: Double?,
    val isDay: Boolean,
    val hourly: List<HourForecast>,
    val daily: List<DayForecast>,
) {
    val description get() = Weather.describe(code)
    val emoji get() = Weather.emoji(code, isDay)

    /** Stima delle condizioni del manto stradale dai dati meteo. */
    val roadCondition: String
        get() = when {
            tempC <= 1.0 && (precipMm > 0 || humidity > 92) -> "⚠️ Rischio ghiaccio"
            tempC <= 3.0 && (precipMm > 0 || humidity > 90) -> "⚠️ Possibile gelo"
            code in 71..77 || code in 85..86 -> "❄️ Neve sulla strada"
            visibilityM != null && visibilityM < 300 -> "🌫️ Nebbia fitta"
            visibilityM != null && visibilityM < 1000 -> "🌫️ Visibilità ridotta"
            precipMm >= 4 -> "🌧️ Asfalto allagato, rischio aquaplaning"
            precipMm > 0.2 || code in 51..67 || code in 80..82 -> "💧 Asfalto bagnato"
            gustKmh >= 60 -> "💨 Raffiche forti"
            else -> "✅ Asfalto asciutto"
        }
}

data class HourForecast(val time: String, val tempC: Double, val precipProb: Int, val code: Int, val windKmh: Double)
data class DayForecast(val date: String, val min: Double, val max: Double, val precipMm: Double, val code: Int, val sunrise: String, val sunset: String)
data class MarineNow(val waveM: Double?, val waveDir: Double?, val wavePeriod: Double?, val swellM: Double?, val seaTempC: Double?)

/** Meteo gratuito Open-Meteo (nessuna chiave), quota terreno e mare. */
object Weather {
    suspend fun now(ll: LL): WeatherNow {
        val url = String.format(
            Locale.US,
            "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
                "&current=temperature_2m,relative_humidity_2m,precipitation,weather_code,wind_speed_10m,wind_direction_10m,wind_gusts_10m,is_day,visibility" +
                "&hourly=temperature_2m,precipitation_probability,weather_code,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum,sunrise,sunset" +
                "&timezone=auto&forecast_days=4",
            ll.lat, ll.lon
        )
        val o = JSONObject(Http.get(url))
        val c = o.getJSONObject("current")
        val hourly = ArrayList<HourForecast>()
        o.optJSONObject("hourly")?.let { h ->
            val t = h.getJSONArray("time")
            val nowIso = c.optString("time")
            var start = 0
            for (i in 0 until t.length()) if (t.getString(i) <= nowIso) start = i
            for (i in start until minOf(start + 24, t.length())) {
                hourly.add(
                    HourForecast(
                        t.getString(i).substringAfter('T'),
                        h.getJSONArray("temperature_2m").optDouble(i),
                        h.getJSONArray("precipitation_probability").optInt(i),
                        h.getJSONArray("weather_code").optInt(i),
                        h.getJSONArray("wind_speed_10m").optDouble(i),
                    )
                )
            }
        }
        val daily = ArrayList<DayForecast>()
        o.optJSONObject("daily")?.let { d ->
            val t = d.getJSONArray("time")
            for (i in 0 until t.length()) {
                daily.add(
                    DayForecast(
                        t.getString(i),
                        d.getJSONArray("temperature_2m_min").optDouble(i),
                        d.getJSONArray("temperature_2m_max").optDouble(i),
                        d.getJSONArray("precipitation_sum").optDouble(i),
                        d.getJSONArray("weather_code").optInt(i),
                        d.getJSONArray("sunrise").optString(i).substringAfter('T'),
                        d.getJSONArray("sunset").optString(i).substringAfter('T'),
                    )
                )
            }
        }
        return WeatherNow(
            tempC = c.optDouble("temperature_2m"),
            code = c.optInt("weather_code"),
            precipMm = c.optDouble("precipitation", 0.0),
            windKmh = c.optDouble("wind_speed_10m", 0.0),
            windDir = c.optDouble("wind_direction_10m", 0.0),
            gustKmh = c.optDouble("wind_gusts_10m", 0.0),
            humidity = c.optDouble("relative_humidity_2m", 50.0),
            visibilityM = c.optDouble("visibility").takeIf { !it.isNaN() },
            isDay = c.optInt("is_day", 1) == 1,
            hourly = hourly,
            daily = daily,
        )
    }

    suspend fun marine(ll: LL): MarineNow {
        val url = String.format(
            Locale.US,
            "https://marine-api.open-meteo.com/v1/marine?latitude=%.4f&longitude=%.4f&current=wave_height,wave_direction,wave_period,swell_wave_height,sea_surface_temperature",
            ll.lat, ll.lon
        )
        val c = JSONObject(Http.get(url)).getJSONObject("current")
        fun d(k: String) = c.optDouble(k).takeIf { !it.isNaN() }
        return MarineNow(d("wave_height"), d("wave_direction"), d("wave_period"), d("swell_wave_height"), d("sea_surface_temperature"))
    }

    /** Quota del terreno (DEM Copernicus 90 m) per fino a 100 punti per richiesta. */
    suspend fun elevations(points: List<LL>): List<Double> {
        val out = ArrayList<Double>()
        for (chunk in points.chunked(100)) {
            val lats = chunk.joinToString(",") { String.format(Locale.US, "%.5f", it.lat) }
            val lons = chunk.joinToString(",") { String.format(Locale.US, "%.5f", it.lon) }
            val a = JSONObject(Http.get("https://api.open-meteo.com/v1/elevation?latitude=$lats&longitude=$lons")).getJSONArray("elevation")
            for (i in 0 until a.length()) out.add(a.optDouble(i, 0.0))
        }
        return out
    }

    fun describe(code: Int): String = when (code) {
        0 -> "Sereno"
        1 -> "Poco nuvoloso"
        2 -> "Parzialmente nuvoloso"
        3 -> "Coperto"
        45, 48 -> "Nebbia"
        51, 53, 55 -> "Pioviggine"
        56, 57 -> "Pioviggine gelata"
        61 -> "Pioggia debole"
        63 -> "Pioggia"
        65 -> "Pioggia forte"
        66, 67 -> "Pioggia gelata"
        71, 73, 75, 77 -> "Neve"
        80, 81, 82 -> "Rovesci"
        85, 86 -> "Rovesci di neve"
        95 -> "Temporale"
        96, 99 -> "Temporale con grandine"
        else -> "—"
    }

    fun emoji(code: Int, day: Boolean = true): String = when (code) {
        0 -> if (day) "☀️" else "🌙"
        1, 2 -> if (day) "🌤️" else "☁️"
        3 -> "☁️"
        45, 48 -> "🌫️"
        in 51..67, in 80..82 -> "🌧️"
        in 71..77, 85, 86 -> "🌨️"
        in 95..99 -> "⛈️"
        else -> "🌡️"
    }
}
