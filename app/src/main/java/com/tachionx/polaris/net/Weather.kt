package com.tachionx.polaris.net

import com.tachionx.polaris.data.tr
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
            tempC <= 1.0 && (precipMm > 0 || humidity > 92) -> tr("⚠️ Rischio ghiaccio", "⚠️ Ice risk")
            tempC <= 3.0 && (precipMm > 0 || humidity > 90) -> tr("⚠️ Possibile gelo", "⚠️ Possible frost")
            code in 71..77 || code in 85..86 -> tr("❄️ Neve sulla strada", "❄️ Snow on road")
            visibilityM != null && visibilityM < 300 -> tr("🌫️ Nebbia fitta", "🌫️ Dense fog")
            visibilityM != null && visibilityM < 1000 -> tr("🌫️ Visibilità ridotta", "🌫️ Low visibility")
            precipMm >= 4 -> tr("🌧️ Asfalto allagato, rischio aquaplaning", "🌧️ Flooded road, aquaplaning risk")
            precipMm > 0.2 || code in 51..67 || code in 80..82 -> tr("💧 Asfalto bagnato", "💧 Wet road")
            gustKmh >= 60 -> tr("💨 Raffiche forti", "💨 Strong gusts")
            else -> tr("✅ Asfalto asciutto", "✅ Dry road")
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
        0 -> tr("Sereno", "Clear")
        1 -> tr("Poco nuvoloso", "Mostly clear")
        2 -> tr("Parzialmente nuvoloso", "Partly cloudy")
        3 -> tr("Coperto", "Overcast")
        45, 48 -> tr("Nebbia", "Fog")
        51, 53, 55 -> tr("Pioviggine", "Drizzle")
        56, 57 -> tr("Pioviggine gelata", "Freezing drizzle")
        61 -> tr("Pioggia debole", "Light rain")
        63 -> tr("Pioggia", "Rain")
        65 -> tr("Pioggia forte", "Heavy rain")
        66, 67 -> tr("Pioggia gelata", "Freezing rain")
        71, 73, 75, 77 -> tr("Neve", "Snow")
        80, 81, 82 -> tr("Rovesci", "Showers")
        85, 86 -> tr("Rovesci di neve", "Snow showers")
        95 -> tr("Temporale", "Thunderstorm")
        96, 99 -> tr("Temporale con grandine", "Thunderstorm with hail")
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
