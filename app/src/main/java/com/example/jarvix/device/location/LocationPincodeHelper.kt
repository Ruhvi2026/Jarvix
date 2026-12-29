package com.example.jarvix.device.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Address
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.jarvix.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.coroutines.resume

data class DetectedLocation(
    val city: String,
    val pincode: String,
    val addressLine: String
)

sealed interface LocationDetectResult {
    data class Success(val location: DetectedLocation) : LocationDetectResult
    data object PermissionMissing : LocationDetectResult
    data class Unavailable(val reason: String) : LocationDetectResult
}

/**
 * Lightweight coarse-location + Android Geocoder helper requiring zero Play Services dependencies.
 */
object LocationPincodeHelper {

    fun hasLocationPermission(context: Context): Boolean {
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val fine = if (BuildConfig.IS_POWER_EDITION) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
        return coarse || fine
    }

    @SuppressLint("MissingPermission")
    suspend fun detectCurrentLocation(context: Context): LocationDetectResult {
        if (!hasLocationPermission(context)) {
            return LocationDetectResult.PermissionMissing
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return LocationDetectResult.Unavailable("Location service unavailable.")

        var bestLocation: Location? = withContext(Dispatchers.IO) {
            val providers = if (BuildConfig.IS_POWER_EDITION) {
                listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            } else {
                listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            }
            providers
                .mapNotNull { provider ->
                    try {
                        lm.getLastKnownLocation(provider)
                    } catch (_: Exception) {
                        null
                    }
                }
                .maxByOrNull { it.time }
        }

        if (bestLocation == null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            bestLocation = withContext(Dispatchers.IO) {
                suspendCancellableCoroutine { cont ->
                    try {
                        val provider = when {
                            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
                            BuildConfig.IS_POWER_EDITION && lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
                            else -> LocationManager.PASSIVE_PROVIDER
                        }
                        lm.getCurrentLocation(
                            provider,
                            null,
                            context.mainExecutor
                        ) { location ->
                            if (cont.isActive) cont.resume(location)
                        }
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

        if (bestLocation == null) {
            return LocationDetectResult.Unavailable("Turn on Location Services and try again.")
        }

        return reverseGeocode(context, bestLocation.latitude, bestLocation.longitude)
    }

    private suspend fun reverseGeocode(
        context: Context,
        lat: Double,
        lon: Double
    ): LocationDetectResult = withContext(Dispatchers.IO) {
        if (!Geocoder.isPresent()) {
            return@withContext LocationDetectResult.Unavailable("Geocoder not available on this device.")
        }
        val geocoder = Geocoder(context, Locale.getDefault())
        try {
            val address: Address? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(lat, lon, 1) { list ->
                        if (cont.isActive) cont.resume(list.firstOrNull())
                    }
                }
            } else {
                @Suppress("DEPRECATION")
                geocoder.getFromLocation(lat, lon, 1)?.firstOrNull()
            }

            if (address == null) {
                LocationDetectResult.Unavailable("Could not resolve pincode from coordinates.")
            } else {
                val city = address.locality ?: address.subAdminArea ?: address.adminArea.orEmpty()
                val pin = address.postalCode.orEmpty()
                val line = listOfNotNull(address.subLocality, address.locality)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .joinToString(", ")
                    .ifBlank { address.getAddressLine(0).orEmpty().take(60) }
                LocationDetectResult.Success(DetectedLocation(city = city, pincode = pin, addressLine = line))
            }
        } catch (e: Exception) {
            LocationDetectResult.Unavailable(e.message ?: "Reverse geocoding failed.")
        }
    }
}
