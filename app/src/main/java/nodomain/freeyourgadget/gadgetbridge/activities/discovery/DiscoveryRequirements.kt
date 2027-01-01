package nodomain.freeyourgadget.gadgetbridge.activities.discovery

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.core.location.LocationManagerCompat

object DiscoveryRequirements {
    enum class Requirement {
        BLUETOOTH_ADAPTER_EXISTS,
        PERMISSIONS_GRANTED,
        LOCATION_ENABLED,
        BLUETOOTH_ENABLED,
    }

    // LocalWatch downstream: on Android 12+ (API 31+) BLE scanning only needs
    // BLUETOOTH_SCAN / BLUETOOTH_CONNECT (declared with neverForLocation in the manifest),
    // so the location permission and the location toggle are required only on older Android.
    val permissions: List<String> = buildList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            add(Manifest.permission.BLUETOOTH_SCAN)
            add(Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }

    fun missingPermissions(context: Context): List<String> = permissions.filter {
        ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
    }

    /**
     * Returns the first requirement that is not met, or null if discovery can start.
     */
    @JvmStatic
    fun firstUnmet(context: Context): Requirement? {
        val adapter = context.getSystemService<BluetoothManager>()?.adapter
            ?: return Requirement.BLUETOOTH_ADAPTER_EXISTS
        if (missingPermissions(context).isNotEmpty()) {
            return Requirement.PERMISSIONS_GRANTED
        }
        // LocalWatch downstream: location services are not needed to scan on Android 12+.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            val locationManager = context.getSystemService<LocationManager>()
            if (locationManager == null || !LocationManagerCompat.isLocationEnabled(locationManager)) {
                return Requirement.LOCATION_ENABLED
            }
        }
        if (!adapter.isEnabled) {
            return Requirement.BLUETOOTH_ENABLED
        }
        return null
    }
}
