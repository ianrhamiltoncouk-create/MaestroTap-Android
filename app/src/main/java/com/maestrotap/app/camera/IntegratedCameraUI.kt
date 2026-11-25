package com.maestrotap.app.camera

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// Global state to persist camera settings across tab switches
object CameraStateStore {
    val appModeFlow = kotlinx.coroutines.flow.MutableStateFlow<AppMode?>(null)
    var appMode: AppMode?
        get() = appModeFlow.value
        set(value) { appModeFlow.value = value }
    var scannedHost: String? = null
    var sessionToken: String? = null
    @Volatile var isStreaming: Boolean = false
    @Volatile var isStreamConnecting: Boolean = false
    var isDualCameraEnabled: Boolean = false
    var pipPosition: String = "Bottom Right"
    var pipFrame: Boolean = true
    var streamQuality: String = "Smooth (720p)"
    var isFrontCamera: Boolean = false
    var manualRotation: Int = 0 // 0, 90, 180, 270
    var cameraId: Int = 0 // 0 = Broadcast, 1-N = Specific

    private val _commandFlow = kotlinx.coroutines.flow.MutableStateFlow("")
    val commandFlow: kotlinx.coroutines.flow.StateFlow<String> = _commandFlow

    fun sendCommand(cmd: String) {
        _commandFlow.value = cmd
    }

    fun clearCommand() {
        _commandFlow.value = ""
    }

    fun init(context: android.content.Context) {
        val prefs = context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE)
        scannedHost = prefs.getString("camera_scanned_host", null)
        sessionToken = prefs.getString("camera_session_token", null)
        cameraId = prefs.getInt("camera_device_id", 0)
        manualRotation = prefs.getInt("camera_manual_rotation", 0)
    }
}

@Composable
fun IntegratedCameraUI(
    onAddCueTrack: (String, Int, String) -> Unit,
    onClose: () -> Unit
) {
    // Force dark color scheme so window insets padding shows as dark, not white
    val darkColors = androidx.compose.material3.darkColorScheme(
        background = androidx.compose.ui.graphics.Color(0xFF17161D),
        surface = androidx.compose.ui.graphics.Color(0xFF17161D)
    )
    
    MaterialTheme(colorScheme = darkColors) {
        Surface(modifier = Modifier.fillMaxSize(), color = androidx.compose.ui.graphics.Color.Transparent) {
            // Re-use the existing AppContent but with added functionality
            AppContent(onAddCueTrack = onAddCueTrack, onBack = onClose)
        }
    }
}
