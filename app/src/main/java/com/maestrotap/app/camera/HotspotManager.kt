package com.maestrotap.app.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import androidx.core.app.ActivityCompat

class HotspotManager(private val context: Context) {
    private val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null

    fun startHotspot(onSuccess: (ssid: String, pass: String) -> Unit, onFailure: () -> Unit) {
        if (ActivityCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            Log.e("HotspotManager", "Location permission missing")
            onFailure()
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ActivityCompat.checkSelfPermission(context, Manifest.permission.NEARBY_WIFI_DEVICES) != PackageManager.PERMISSION_GRANTED) {
            Log.e("HotspotManager", "Nearby devices permission missing")
            onFailure()
            return
        }

        try {
            wifiManager.startLocalOnlyHotspot(object : WifiManager.LocalOnlyHotspotCallback() {
                override fun onStarted(reservation: WifiManager.LocalOnlyHotspotReservation) {
                    super.onStarted(reservation)
                    Log.d("HotspotManager", "Hotspot started successfully")
                    this@HotspotManager.reservation = reservation
                    
                    try {
                        @Suppress("DEPRECATION")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            val softApConfig = reservation.softApConfiguration
                            val rawSsid = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                softApConfig.wifiSsid?.toString()
                            } else {
                                softApConfig.ssid
                            }
                            val ssid = rawSsid?.removePrefix("\"")?.removeSuffix("\"") ?: "Unknown"
                            Log.d("HotspotManager", "SSID (R+): $ssid")
                            onSuccess(ssid, softApConfig.passphrase ?: "Unknown")
                        } else {
                            val config = reservation.wifiConfiguration
                            if (config != null) {
                                Log.d("HotspotManager", "SSID (Legacy): ${config.SSID}")
                                onSuccess(config.SSID ?: "Unknown", config.preSharedKey ?: "Unknown")
                            } else {
                                Log.e("HotspotManager", "wifiConfiguration is null")
                                onFailure()
                            }
                        }
                    } catch (e: Exception) {
                        Log.e("HotspotManager", "Error parsing hotspot config", e)
                        onFailure()
                    }
                }

                override fun onFailed(reason: Int) {
                    super.onFailed(reason)
                    val reasonStr = when(reason) {
                        ERROR_NO_CHANNEL -> "NO_CHANNEL"
                        ERROR_GENERIC -> "GENERIC"
                        ERROR_INCOMPATIBLE_MODE -> "INCOMPATIBLE_MODE"
                        ERROR_TETHERING_DISALLOWED -> "TETHERING_DISALLOWED"
                        else -> "UNKNOWN ($reason)"
                    }
                    Log.e("HotspotManager", "Hotspot failed to start, reason: $reasonStr")
                    onFailure()
                }

                override fun onStopped() {
                    super.onStopped()
                    Log.d("HotspotManager", "Hotspot stopped")
                }
            }, null)
        } catch (e: Exception) {
            Log.e("HotspotManager", "Exception starting hotspot", e)
            onFailure()
        }
    }

    fun stopHotspot() {
        try {
            reservation?.close()
        } catch (e: Exception) {
            Log.e("HotspotManager", "Exception closing hotspot", e)
        } finally {
            reservation = null
        }
    }
}
