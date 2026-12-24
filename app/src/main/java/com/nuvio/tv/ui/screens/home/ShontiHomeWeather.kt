package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AcUnit
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.Thunderstorm
import androidx.compose.material.icons.filled.WaterDrop
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.livetv.data.ForkHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * ShontiNuvio: the temperature beside Home's clock (idea from NuvioTVLauncher). Off until a city is picked in the
 * Shonti settings: the city is only ever the one picked there, the TV's location is never looked up. The reading comes
 * from Open-Meteo, a free service with no account or key, every half hour while Home is on screen.
 */
internal object ShontiHomeWeather {
    data class City(val name: String, val lat: Double, val lon: Double)
    data class Reading(val degrees: Int, val kind: Kind)
    enum class Kind { SUN, NIGHT, CLOUD, RAIN, SNOW, STORM }

    private const val PREFS = "shonti_home"
    private const val KEY_CITY = "weather_city"
    private const val KEY_LAT = "weather_lat"
    private const val KEY_LON = "weather_lon"
    const val REFRESH_MS = 30 * 60_000L
    private const val RETRY_MS = 2 * 60_000L
    /** A reading older than this isn't shown any more (no internet for hours). */
    private const val STALE_MS = 3 * 60 * 60_000L

    private val cityState = MutableStateFlow<City?>(null)
    private val readingState = MutableStateFlow<Reading?>(null)
    val reading: StateFlow<Reading?> = readingState.asStateFlow()
    @Volatile private var loaded = false
    @Volatile private var fetchedAt = 0L

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun city(context: Context): StateFlow<City?> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val p = prefs(context)
                val name = p.getString(KEY_CITY, null)
                val lat = p.getString(KEY_LAT, null)?.toDoubleOrNull()
                val lon = p.getString(KEY_LON, null)?.toDoubleOrNull()
                cityState.value = if (name != null && lat != null && lon != null) City(name, lat, lon) else null
                loaded = true
            }
        }
        return cityState.asStateFlow()
    }

    /** The city to show the weather of; null turns it off. */
    fun setCity(context: Context, city: City?) {
        city(context)
        prefs(context).edit().apply {
            if (city == null) remove(KEY_CITY).remove(KEY_LAT).remove(KEY_LON)
            else putString(KEY_CITY, city.name).putString(KEY_LAT, city.lat.toString()).putString(KEY_LON, city.lon.toString())
        }.apply()
        fetchedAt = 0L
        readingState.value = null
        cityState.value = city
    }

    /** Reads the weather when the last reading is half an hour old. Returns how long until the next look. */
    suspend fun refresh(city: City): Long {
        val age = System.currentTimeMillis() - fetchedAt
        if (readingState.value != null && age in 0 until REFRESH_MS) return REFRESH_MS - age
        return try {
            val raw = withContext(Dispatchers.IO) {
                get("https://api.open-meteo.com/v1/forecast?latitude=${city.lat}&longitude=${city.lon}&current=temperature_2m,weather_code,is_day")
            }
            val new = parse(raw)
            // Another city was picked while this one was read.
            if (cityState.value == city && new != null) {
                readingState.value = new
                fetchedAt = System.currentTimeMillis()
            }
            if (new != null) REFRESH_MS else RETRY_MS
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (age > STALE_MS) readingState.value = null
            RETRY_MS
        }
    }

    fun parse(raw: String): Reading? {
        val now = JSONObject(raw).optJSONObject("current") ?: return null
        val degrees = now.optDouble("temperature_2m", Double.NaN).takeIf { !it.isNaN() } ?: return null
        return Reading(Math.round(degrees).toInt(), kindOf(now.optInt("weather_code"), now.optInt("is_day", 1) == 1))
    }

    /** The WMO weather codes Open-Meteo uses. */
    fun kindOf(code: Int, day: Boolean): Kind = when (code) {
        0, 1 -> if (day) Kind.SUN else Kind.NIGHT
        in 71..77, 85, 86 -> Kind.SNOW
        in 95..99 -> Kind.STORM
        in 51..67, in 80..82 -> Kind.RAIN
        else -> Kind.CLOUD
    }

    /** Cities called [name] anywhere in the world, with their country, in [language] ("he", "en"). */
    suspend fun search(name: String, language: String): List<City> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(name.trim(), "UTF-8")
        val found = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?count=6&language=$language&name=$q")).optJSONArray("results")
            ?: return@withContext emptyList()
        (0 until found.length()).mapNotNull { i ->
            val o = found.optJSONObject(i) ?: return@mapNotNull null
            val lat = o.optDouble("latitude", Double.NaN)
            val lon = o.optDouble("longitude", Double.NaN)
            if (lat.isNaN() || lon.isNaN()) return@mapNotNull null
            City(listOf(o.optString("name"), o.optString("country")).filter { it.isNotBlank() }.joinToString(", "), lat, lon)
        }
    }

    // With the app's encrypted DNS setting, like the add-ons.
    private val http by lazy {
        ForkHttp.builder().dns(IPv4FirstDns()).callTimeout(15, TimeUnit.SECONDS).build()
    }

    private fun get(url: String): String = http.newCall(Request.Builder().url(url).build()).execute().use { r ->
        if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
        r.body.string()
    }

    /** The cities offered in Settings without a search: Hebrew name, English name, place. */
    val ISRAEL: List<Triple<String, String, Pair<Double, Double>>> = listOf(
        Triple("תל אביב", "Tel Aviv", 32.08 to 34.78),
        Triple("ירושלים", "Jerusalem", 31.77 to 35.21),
        Triple("חיפה", "Haifa", 32.79 to 34.99),
        Triple("באר שבע", "Beersheba", 31.25 to 34.79),
        Triple("ראשון לציון", "Rishon LeZion", 31.97 to 34.80),
        Triple("פתח תקווה", "Petah Tikva", 32.09 to 34.89),
        Triple("נתניה", "Netanya", 32.33 to 34.86),
        Triple("אשדוד", "Ashdod", 31.80 to 34.65),
        Triple("אשקלון", "Ashkelon", 31.67 to 34.57),
        Triple("הרצליה", "Herzliya", 32.16 to 34.84),
        Triple("רחובות", "Rehovot", 31.89 to 34.81),
        Triple("מודיעין", "Modiin", 31.90 to 35.01),
        Triple("חדרה", "Hadera", 32.43 to 34.92),
        Triple("נצרת", "Nazareth", 32.70 to 35.30),
        Triple("טבריה", "Tiberias", 32.79 to 35.53),
        Triple("קריית שמונה", "Kiryat Shmona", 33.21 to 35.57),
        Triple("אילת", "Eilat", 29.56 to 34.95),
    )
}

internal val ShontiHomeWeather.Kind.icon: ImageVector
    get() = when (this) {
        ShontiHomeWeather.Kind.SUN -> Icons.Default.WbSunny
        ShontiHomeWeather.Kind.NIGHT -> Icons.Default.Bedtime
        ShontiHomeWeather.Kind.CLOUD -> Icons.Default.Cloud
        ShontiHomeWeather.Kind.RAIN -> Icons.Default.WaterDrop
        ShontiHomeWeather.Kind.SNOW -> Icons.Default.AcUnit
        ShontiHomeWeather.Kind.STORM -> Icons.Default.Thunderstorm
    }

/** The weather to show now, kept up to date while on screen; null while no city is picked or nothing was read yet. */
@Composable
internal fun rememberShontiHomeWeather(): ShontiHomeWeather.Reading? {
    val context = LocalContext.current
    val city by remember { ShontiHomeWeather.city(context) }.collectAsStateWithLifecycle()
    val reading by ShontiHomeWeather.reading.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val chosen = city
    LaunchedEffect(chosen, owner) {
        if (chosen == null) return@LaunchedEffect
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            // Home's own start-up first.
            delay(2_000)
            while (true) delay(ShontiHomeWeather.refresh(chosen).coerceAtLeast(30_000L))
        }
    }
    return reading.takeIf { chosen != null }
}
