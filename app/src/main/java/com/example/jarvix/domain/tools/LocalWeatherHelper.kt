package com.example.jarvix.domain.tools

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.LocationManager
import androidx.core.content.ContextCompat
import com.example.jarvix.data.datastore.SearchEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class CoarseAreaContext(
    val areaName: String,
    val postalCode: String?,
    val latitude: Double,
    val longitude: Double
)

/**
 * Lightweight, Play-safe Coarse Location helper used for local/weather search context queries
 * (uses ACCESS_COARSE_LOCATION only — never FINE).
 */
object LocalWeatherHelper {

    private val WEATHER_KEYWORDS = listOf(
        "weather", "forecast", "temperature outside", "rain today", "will it rain",
        "আবহাওয়া", "আবহাওয়া", "বৃষ্টি হবে"
    )

    fun isLocalWeatherQuery(input: String): Boolean {
        val lower = input.lowercase(Locale.ROOT).trim()
        if (lower.isEmpty()) return false
        return WEATHER_KEYWORDS.any { lower.contains(it) }
    }

    fun hasCoarseLocationPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun getCoarseAreaContext(context: Context): CoarseAreaContext? = withContext(Dispatchers.IO) {
        if (!hasCoarseLocationPermission(context)) return@withContext null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return@withContext null
        val loc = try {
            lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
                ?: lm.getLastKnownLocation(LocationManager.PASSIVE_PROVIDER)
        } catch (_: SecurityException) {
            null
        } ?: return@withContext null

        val addr = try {
            @Suppress("DEPRECATION")
            Geocoder(context, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
        } catch (_: Exception) {
            null
        }
        val area = listOfNotNull(addr?.subLocality, addr?.locality, addr?.adminArea)
            .firstOrNull { it.isNotBlank() } ?: "%.2f, %.2f".format(Locale.US, loc.latitude, loc.longitude)

        CoarseAreaContext(
            areaName = area,
            postalCode = addr?.postalCode,
            latitude = loc.latitude,
            longitude = loc.longitude
        )
    }

    suspend fun searchLocalWeather(
        context: Context,
        engine: SearchEngine = SearchEngine.DUCKDUCKGO
    ): WebSearchResult {
        val area = getCoarseAreaContext(context)
        val query = if (area != null) "weather ${area.areaName}" else "weather today"
        return WebSearchTool.search(query, engine)
    }
}
