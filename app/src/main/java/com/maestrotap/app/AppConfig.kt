package com.maestrotap.app

import android.content.Context

/**
 * Global configuration for features.
 */
object AppConfig {
    /**
     * MASTER TOGGLE: Set to 'false' for Play Store builds.
     * When false, media features are hard-locked and cannot be enabled even with a password.
     */
    const val MASTER_MEDIA_GATE = true 

    const val ENABLE_STAGE_MEDIA = true

    const val PC_RECEIVER_URL = "https://www.maestrotap.com/#downloads"

    /**
     * Checks if media features should be active.
     */
    fun isMediaEnabled(context: Context): Boolean {
        if (!MASTER_MEDIA_GATE) return false
        
        val prefs = context.getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        
        // 1. Check if manually enabled via secret code (permanent)
        val runtimeEnabled = BuildConfig.DEBUG && prefs.getBoolean("runtime_media_enabled", false)
        
        // 2. Check if 3-Month Pro Promo is active
        val promoStartTime = prefs.getLong("promo_3m_start_time", 0L)
        val isPromoActive = if (promoStartTime > 0L) {
            val currentTime = System.currentTimeMillis()
            val ninetyDaysMs = 90L * 24 * 60 * 60 * 1000
            (currentTime - promoStartTime) < ninetyDaysMs
        } else false

        // 3. Check if standard Google Play Pro is active (using the same preference key ProVersionManager uses)
        val isGooglePlayPro = prefs.getBoolean("is_pro_version", false) ||
            (BuildConfig.DEBUG && prefs.getBoolean("is_pro_promo", false))

        return runtimeEnabled || isPromoActive || isGooglePlayPro
    }
}
