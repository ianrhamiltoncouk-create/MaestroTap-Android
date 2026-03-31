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

    const val PC_RECEIVER_URL = "https://github.com/ianrhamiltoncouk-create/StageCastLive/tree/remote-control"

    /**
     * Checks if media features should be active.
     */
    fun isMediaEnabled(context: Context): Boolean {
        if (!MASTER_MEDIA_GATE) return false
        
        val prefs = context.getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        return prefs.getBoolean("runtime_media_enabled", false)
    }
}
