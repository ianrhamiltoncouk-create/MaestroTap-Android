package com.maestrotap.app.camera

import androidx.compose.ui.res.stringResource
import com.maestrotap.app.R

import android.Manifest
import android.app.Activity
import android.os.Bundle
import android.content.Intent
import android.util.Log
import android.util.Patterns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.core.ConcurrentCamera.SingleCameraConfig
import androidx.camera.core.UseCaseGroup
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.VideoCapture
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive

import androidx.camera.core.ImageAnalysis
import android.view.OrientationEventListener
import android.view.Surface
import android.util.Size
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import java.util.concurrent.Executors

import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.util.Consumer
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.border
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

class CameraActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        
        // Keep screen on
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppContent()
                }
            }
        }
    }
}

enum class AppMode { SENDER, RECEIVER }

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun AppContent(onAddCueTrack: (String, Int, String) -> Unit = {_,_,_->}, onBack: () -> Unit = {}) {
    val activity = LocalContext.current as? ComponentActivity
    var isPipMode by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }

    // This is the key change: We re-apply immersive mode on every recomposition.
    val view = LocalView.current
    SideEffect {
        val window = (view.context as Activity).window
        val insetsController = WindowCompat.getInsetsController(window, view)
        insetsController.apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    DisposableEffect(activity) {
        val observer = Consumer<androidx.core.app.PictureInPictureModeChangedInfo> { info ->
            isPipMode = info.isInPictureInPictureMode
        }
        activity?.addOnPictureInPictureModeChangedListener(observer)
        onDispose {
            activity?.removeOnPictureInPictureModeChangedListener(observer)
        }
    }

    val requiredPermissions = mutableListOf(
        Manifest.permission.CAMERA,
        Manifest.permission.RECORD_AUDIO,
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION
    )
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        requiredPermissions.add(Manifest.permission.NEARBY_WIFI_DEVICES)
    }

    val permissionState = rememberMultiplePermissionsState(permissions = requiredPermissions)

    if (permissionState.allPermissionsGranted) {
        val appModeState by CameraStateStore.appModeFlow.collectAsState()
        val commandState by CameraStateStore.commandFlow.collectAsState()

        LaunchedEffect(commandState) {
            if (commandState.startsWith("START_CAMERA") && appModeState == null) {
                CameraStateStore.appMode = AppMode.SENDER
            }
        }

        when (appModeState) {
            null -> MediaDashboardScreen(
                onSelectSender = { CameraStateStore.appMode = AppMode.SENDER },
                onSelectReceiver = { CameraStateStore.appMode = AppMode.RECEIVER },
                onAddCueTrack = onAddCueTrack,
                onBack = onBack
            )
            AppMode.SENDER -> MainScreen(onBack = { CameraStateStore.appMode = null })
            AppMode.RECEIVER -> ReceiverScreen(isPipMode = isPipMode, onBack = { CameraStateStore.appMode = null })
        }
    } else {
        PermissionsScreen(permissionState::launchMultiplePermissionRequest)
    }
}

@Composable
fun ToolButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(60.dp), onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = Color(0xFF1F1E24),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.2f))
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
            Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = color)
            Spacer(modifier = Modifier.width(16.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Spacer(modifier = Modifier.weight(1f))
            Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = color.copy(alpha = 0.5f))
        }
    }
}

@Composable
fun CueToolButton(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, modifier: Modifier = Modifier.fillMaxWidth().height(60.dp), onAddCue: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier = modifier) {
        Surface(
            onClick = { expanded = true },
            modifier = Modifier.fillMaxSize(),
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFF1F1E24),
            border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.2f))
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
                Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(22.dp), tint = color)
                Spacer(modifier = Modifier.width(16.dp))
                Text(text, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Spacer(modifier = Modifier.weight(1f))
                Icon(imageVector = Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp), tint = color.copy(alpha = 0.5f))
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.background(Color(0xFF17161D))
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_start_cue), color = Color.Green) },
                onClick = { 
                    expanded = false
                    onAddCue("start")
                }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.add_stop_cue), color = Color.Red) },
                onClick = { 
                    expanded = false
                    onAddCue("stop")
                }
            )
        }
    }
}

@Composable
fun MediaDashboardScreen(
    onSelectSender: () -> Unit,
    onSelectReceiver: () -> Unit,
    onAddCueTrack: (String, Int, String) -> Unit = {_,_,_->},
    onBack: () -> Unit = {}
) {
    val maestroPurple = Color(0xFF9C27B0)
    val maestroDark = Color(0xFF17161D)
    val maestroGray = Color(0xFFAAAAAA)
    val maestroWhite = Color(0xFFEAEAEA)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(maestroDark)
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.stagecast_live_title), style = MaterialTheme.typography.headlineLarge, color = maestroPurple, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Text(stringResource(R.string.pro_show_control), style = MaterialTheme.typography.labelSmall, color = maestroGray, letterSpacing = 2.sp)
        
        Spacer(modifier = Modifier.height(40.dp))
        
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            DashboardCard(
                title = stringResource(R.string.live_camera),
                subtitle = stringResource(R.string.stream_to_pc_desc),
                icon = Icons.Default.Refresh,
                color = maestroPurple,
                onClick = onSelectSender,
                modifier = Modifier.weight(1f)
            )
            DashboardCard(
                title = stringResource(R.string.projector),
                subtitle = stringResource(R.string.receive_from_camera_desc),
                icon = Icons.Default.Settings,
                color = maestroGray,
                onClick = onSelectReceiver,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(modifier = Modifier.height(48.dp))
        Text(stringResource(R.string.stage_toolbox), style = MaterialTheme.typography.labelLarge, color = maestroGray, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Spacer(modifier = Modifier.height(20.dp))

        // Tool Buttons
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            var lastClick by remember { mutableStateOf(0L) }
            val debounce = 500L

            CueToolButton(text = stringResource(R.string.add_camera_cue), icon = Icons.Default.Refresh, color = Color(0xFF4CAF50)) { action ->
                val now = System.currentTimeMillis()
                if (now - lastClick > debounce) {
                    onAddCueTrack("camera", 1, action)
                    lastClick = now
                }
            }
            CueToolButton(text = stringResource(R.string.add_image_cue), icon = Icons.Default.Settings, color = Color(0xFF2196F3)) { action ->
                val now = System.currentTimeMillis()
                if (now - lastClick > debounce) {
                    onAddCueTrack("image", 1, action)
                    lastClick = now
                }
            }
            CueToolButton(text = stringResource(R.string.add_video_cue), icon = Icons.Default.Settings, color = Color(0xFFFF9800)) { action ->
                val now = System.currentTimeMillis()
                if (now - lastClick > debounce) {
                    onAddCueTrack("video", 1, action)
                    lastClick = now
                }
            }
        }

        // Connection Status
        val context = LocalContext.current
        if (CameraStateStore.scannedHost != null) {
            val host = CameraStateStore.scannedHost!!
            var warningMsg: String? = null
            
            val warningDifferentNetworks = stringResource(R.string.warning_different_networks)
            val warningNoNetwork = stringResource(R.string.warning_no_network)
            
            try {
                val en = java.net.NetworkInterface.getNetworkInterfaces()
                val localIps = mutableListOf<String>()
                while (en.hasMoreElements()) {
                    val intf = en.nextElement()
                    if (!intf.isUp || intf.isLoopback) continue
                    val enumIpAddr = intf.inetAddresses
                    while (enumIpAddr.hasMoreElements()) {
                        val inetAddress = enumIpAddr.nextElement()
                        if (!inetAddress.isLoopbackAddress && inetAddress is java.net.Inet4Address) {
                            val ip = inetAddress.hostAddress
                            if (ip != null) localIps.add(ip)
                        }
                    }
                }
                
                if (localIps.isNotEmpty() && host != "127.0.0.1") {
                    val hostSubnet = host.substringBeforeLast(".")
                    val hasMatchingSubnet = localIps.any { it.substringBeforeLast(".") == hostSubnet }
                    if (!hasMatchingSubnet) {
                        warningMsg = warningDifferentNetworks
                    }
                } else if (localIps.isEmpty() && host != "127.0.0.1") {
                    warningMsg = warningNoNetwork
                }
            } catch (e: Exception) {}

            Spacer(modifier = Modifier.height(24.dp))
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = if (warningMsg != null) Color(0xFF3A1010) else Color(0xFF1F1E24),
                border = androidx.compose.foundation.BorderStroke(1.dp, if (warningMsg != null) Color.Red.copy(alpha = 0.5f) else maestroPurple.copy(alpha = 0.2f))
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.connected_projector), style = MaterialTheme.typography.labelSmall, color = if (warningMsg != null) Color(0xFFFF5555) else maestroPurple)
                        Text(host, style = MaterialTheme.typography.bodyMedium, color = Color.White)
                        if (warningMsg != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(warningMsg, style = MaterialTheme.typography.labelSmall, color = Color(0xFFFF8888))
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.weight(1f))
        
        androidx.compose.material3.TextButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp), tint = maestroPurple)
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.back_to_music_player), color = maestroWhite)
        }
    }
}

@Composable
fun DashboardCard(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, color: Color, onClick: () -> Unit, modifier: Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(110.dp),
        shape = RoundedCornerShape(16.dp),
        color = Color(0xFF1F1E24),
        border = androidx.compose.foundation.BorderStroke(1.dp, color.copy(alpha = 0.3f))
    ) {
        Column(modifier = Modifier.padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(imageVector = icon, contentDescription = null, tint = color, modifier = Modifier.size(24.dp))
            Spacer(modifier = Modifier.height(8.dp))
            Text(title, style = MaterialTheme.typography.labelLarge, color = Color.White, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Color.Gray, fontSize = 9.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
    }
}

@Composable
fun MainScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    var showScanner by remember { mutableStateOf(false) }
    var scannedHost by remember {
        mutableStateOf(CameraStateStore.scannedHost ?: context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE).getString("camera_scanned_host", null))
    }
    var isStreaming by remember { mutableStateOf(CameraStateStore.isStreaming) }
    var isConnecting by remember { mutableStateOf(false) }

    // Dual Camera Settings
    var isDualCameraEnabled by remember { mutableStateOf(CameraStateStore.isDualCameraEnabled) }
    var deviceSupportsConcurrentCameras by remember { mutableStateOf(true) } // Force enable for testing
    
    // Zoom & Torch state
    var zoomRatio by remember { mutableStateOf(1f) }
    var isTorchOn by remember { mutableStateOf(false) }
    var cameraControl by remember { mutableStateOf<androidx.camera.core.CameraControl?>(null) }
    
    // Recording state
    var isRecordingLocally by remember { mutableStateOf(false) }
    var activeRecording: androidx.camera.video.Recording? by remember { mutableStateOf(null) }
    val videoCapture = remember {
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.HD))
            .build()
        VideoCapture.withOutput(recorder)
    }

    val pipPositionOptions = listOf("Top Left", "Top Right", "Bottom Left", "Bottom Right")
    var pipPosition by remember { mutableStateOf(CameraStateStore.pipPosition) }
    var pipFrame by remember { mutableStateOf(CameraStateStore.pipFrame) }

    val streamQualityOptions = listOf("Smooth (720p)", "High (1080p)")
    var streamQuality by remember { mutableStateOf(CameraStateStore.streamQuality) }

    var manualRotation by remember { mutableStateOf(CameraStateStore.manualRotation) }
    var cameraId by remember { 
        mutableStateOf(CameraStateStore.cameraId) 
    }

    // Load initial cameraId from prefs if available
    LaunchedEffect(Unit) {
        val prefs = context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE)
        if (CameraStateStore.scannedHost == null) {
            CameraStateStore.scannedHost = prefs.getString("camera_scanned_host", null)
        }
        // If we want to persist the phone's own ID
        // cameraId = prefs.getInt("camera_device_id", 0)
    }

    var streamingManager: StreamingManager? by remember { mutableStateOf(null) }
    
    val hotspotManager = remember { HotspotManager(context) }
    var hotspotSsid by remember { mutableStateOf<String?>(null) }
    var hotspotPass by remember { mutableStateOf<String?>(null) }
    var isStartingHotspot by remember { mutableStateOf(false) }

    // --- CameraX objects ---
    val cameraProviderFuture = remember { ProcessCameraProvider.getInstance(context) }
    var cameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    
    LaunchedEffect(cameraProviderFuture) {
        cameraProviderFuture.addListener({
            cameraProvider = cameraProviderFuture.get()
        }, androidx.core.content.ContextCompat.getMainExecutor(context))
    }
    
    val preview = remember { Preview.Builder().build() }
    val secondaryPreview = remember { Preview.Builder().build() }
    
    var surfaceProvider: Preview.SurfaceProvider? by remember { mutableStateOf(null) }
    var secondarySurfaceProvider: Preview.SurfaceProvider? by remember { mutableStateOf(null) }
    
    var isFrontCamera by remember { mutableStateOf(CameraStateStore.isFrontCamera) }
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(scannedHost, isStreaming, isDualCameraEnabled, pipPosition, pipFrame, streamQuality, isFrontCamera, manualRotation, cameraId) {
        CameraStateStore.scannedHost = scannedHost
        CameraStateStore.isStreaming = isStreaming
        CameraStateStore.isDualCameraEnabled = isDualCameraEnabled
        CameraStateStore.pipPosition = pipPosition
        CameraStateStore.pipFrame = pipFrame
        CameraStateStore.streamQuality = streamQuality
        CameraStateStore.isFrontCamera = isFrontCamera
        CameraStateStore.manualRotation = manualRotation
        CameraStateStore.cameraId = cameraId

        // Notify service of setting changes
        context.startService(Intent(context, com.maestrotap.app.MusicService::class.java).apply {
            action = "com.maestrotap.app.action.UPDATE_CAMERA_SETTINGS"
        })
    }

    // Auto-Discovery Listener
    val autoConnectedMsg = stringResource(R.string.auto_connected_pc)
    LaunchedEffect(scannedHost) {
        if (scannedHost == null) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                var socket: java.net.DatagramSocket? = null
                try {
                    socket = java.net.DatagramSocket(9998)
                    socket.soTimeout = 3000
                    val buffer = ByteArray(256)
                    val packet = java.net.DatagramPacket(buffer, buffer.size)
                    while (isActive && scannedHost == null) {
                        try {
                            socket.receive(packet)
                            val fullMessage = String(packet.data, 0, packet.length).trim()
                            if (fullMessage.startsWith("STAGECAST_RECEIVER_")) {
                                val ip = fullMessage.removePrefix("STAGECAST_RECEIVER_")
                                val ipv4Pattern = Regex("^((25[0-5]|(2[0-4]|1\\d|[1-9]|)\\d)\\.?\\b){4}$")
                                                                 if (ipv4Pattern.matches(ip)) {                                    coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                        scannedHost = ip
                                        context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE)
                                            .edit().putString("camera_scanned_host", ip).apply()
                                        android.widget.Toast.makeText(context, String.format(autoConnectedMsg, ip), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                        } catch (e: java.net.SocketTimeoutException) {
                            // ignore timeout and loop
                        }
                    }
                } catch (e: Exception) {
                    Log.e("MainScreen", "Discovery Listener error", e)
                } finally {
                    socket?.close()
                }
            }
        }
    }

    val imageAnalysis = remember(streamQuality) { 
        val size = if (streamQuality == "High (1080p)") Size(1920, 1080) else Size(1280, 720)
        ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
            .build()
    }
    
    val secondaryImageAnalysis = remember(streamQuality) { 
        val size = if (streamQuality == "High (1080p)") Size(1280, 720) else Size(640, 480)
        ImageAnalysis.Builder()
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setResolutionStrategy(ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER))
                    .build()
            )
            .build()
    }
    
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    
    LaunchedEffect(cameraProvider) {
        val concurrentInfos = cameraProvider?.availableConcurrentCameraInfos ?: emptyList()
        deviceSupportsConcurrentCameras = concurrentInfos.isNotEmpty() || true
    }
    
    DisposableEffect(Unit) {
        val orientationEventListener = object : OrientationEventListener(context) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                imageAnalysis.targetRotation = rotation
                secondaryImageAnalysis.targetRotation = rotation
                preview.targetRotation = rotation
                secondaryPreview.targetRotation = rotation
            }
        }
        orientationEventListener.enable()
        onDispose { orientationEventListener.disable() }
    }

    val pipNotSupportedMsg = stringResource(R.string.pip_not_supported)
    fun bindCamera(forStreaming: Boolean) {
        val provider = cameraProvider ?: return
        provider.unbindAll()
        
        try {
            val primarySelector = if (isFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
            val useCases = mutableListOf<androidx.camera.core.UseCase>(preview, videoCapture)
            if (forStreaming) useCases.add(imageAnalysis)

            if (isDualCameraEnabled && deviceSupportsConcurrentCameras) {
                val secondarySelector = if (isFrontCamera) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
                
                val primaryGroup = UseCaseGroup.Builder().addUseCase(preview).addUseCase(videoCapture)
                if (forStreaming) primaryGroup.addUseCase(imageAnalysis)
                
                val secondaryGroup = UseCaseGroup.Builder().addUseCase(secondaryPreview)
                if (forStreaming) secondaryGroup.addUseCase(secondaryImageAnalysis)
                
                val primaryConfig = SingleCameraConfig(primarySelector, primaryGroup.build(), lifecycleOwner)
                val secondaryConfig = SingleCameraConfig(secondarySelector, secondaryGroup.build(), lifecycleOwner)
                
                val concurrentCamera = provider.bindToLifecycle(listOf(primaryConfig, secondaryConfig))
                val cam = concurrentCamera.cameras.firstOrNull()
                cameraControl = cam?.cameraControl
                
                // Re-apply zoom if it was set
                if (zoomRatio > 1f) {
                    cameraControl?.setZoomRatio(zoomRatio)
                }
                // Re-apply torch if it was on
                cameraControl?.enableTorch(isTorchOn)

                preview.setSurfaceProvider(surfaceProvider)
                secondaryPreview.setSurfaceProvider(secondarySurfaceProvider)
                Log.d("MainScreen", "Dual Camera bound with streaming: $forStreaming")
            } else {
                val camera = provider.bindToLifecycle(lifecycleOwner, primarySelector, *useCases.toTypedArray())
                cameraControl = camera.cameraControl
                
                // Re-apply zoom if it was set
                if (zoomRatio > 1f) {
                    cameraControl?.setZoomRatio(zoomRatio)
                }
                // Re-apply torch if it was on
                cameraControl?.enableTorch(isTorchOn)

                preview.setSurfaceProvider(surfaceProvider)
                Log.d("MainScreen", "Single Camera bound with streaming: $forStreaming")
            }
        } catch(e: Exception) {
            Log.e("MainScreen", "Use case binding failed", e)
            // Fallback to single camera if concurrent binding fails
            if (isDualCameraEnabled) {
                isDualCameraEnabled = false
                android.widget.Toast.makeText(context, pipNotSupportedMsg, android.widget.Toast.LENGTH_LONG).show()
                bindCamera(forStreaming)
            }
        }
    }

    val videoSavedMsg = stringResource(R.string.video_saved_gallery)
    fun startLocalRecording() {
        val name = "MaestroRecord_${System.currentTimeMillis()}.mp4"
        val contentValues = android.content.ContentValues().apply {
            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (android.os.Build.VERSION.SDK_INT > android.os.Build.VERSION_CODES.P) {
                put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, "Movies/MaestroTap")
            }
        }

        val mediaStoreOutputOptions = androidx.camera.video.MediaStoreOutputOptions
            .Builder(context.contentResolver, android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
            .setContentValues(contentValues)
            .build()

        activeRecording = videoCapture.output
            .prepareRecording(context, mediaStoreOutputOptions)
            .withAudioEnabled()
            .start(androidx.core.content.ContextCompat.getMainExecutor(context)) { recordEvent ->
                when(recordEvent) {
                    is androidx.camera.video.VideoRecordEvent.Start -> {
                        isRecordingLocally = true
                    }
                    is androidx.camera.video.VideoRecordEvent.Finalize -> {
                        isRecordingLocally = false
                        if (recordEvent.hasError()) {
                            activeRecording?.stop()
                            activeRecording = null
                            Log.e("MainScreen", "Recording error: ${recordEvent.error}")
                        } else {
                            android.widget.Toast.makeText(context, videoSavedMsg, android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }
    }

    fun stopLocalRecording() {
        activeRecording?.stop()
        activeRecording = null
        isRecordingLocally = false
    }

    val connFailedMsg = stringResource(R.string.connection_failed)
    fun toggleStream() {
        if (scannedHost == null) {
            menuExpanded = true
            return
        }
        
        if (isStreaming) {
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                isStreaming = false
                streamingManager?.stopRecording {
                    coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        imageAnalysis.clearAnalyzer()
                        secondaryImageAnalysis.clearAnalyzer()
                        bindCamera(forStreaming = false)
                        streamingManager = null
                    }
                }
            }
        } else {
            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                isConnecting = true
                val client = StreamingClient()
                client.onError = {
                    coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                        streamingManager?.stopRecording()
                        imageAnalysis.clearAnalyzer()
                        secondaryImageAnalysis.clearAnalyzer()
                        bindCamera(forStreaming = false)
                        isStreaming = false
                        isConnecting = false
                    }
                }
                try {
                    client.connect(scannedHost!!, 8888)
                    val manager = StreamingManager(context, client)
                    manager.manualRotation = manualRotation
                    manager.zoomRatio = zoomRatio
                    streamingManager = manager
                    
                    bindCamera(forStreaming = true)
                    imageAnalysis.setAnalyzer(cameraExecutor, manager.imageAnalyzer)
                    if (isDualCameraEnabled) {
                        secondaryImageAnalysis.setAnalyzer(cameraExecutor, manager.secondaryAnalyzer)
                    }
                    manager.startRecording()
                    isStreaming = true
                    isConnecting = false
                } catch (e: Exception) {
                    Log.e("MainScreen", "Remote connection or recording start failed", e)
                    client.disconnect()
                    isConnecting = false
                    android.widget.Toast.makeText(context, connFailedMsg, android.widget.Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    // Initial camera binding for preview only
    LaunchedEffect(surfaceProvider, secondarySurfaceProvider, isDualCameraEnabled, streamQuality) {
        if (surfaceProvider != null) {
            bindCamera(forStreaming = isStreaming)
        }
    }

    LaunchedEffect(scannedHost) {
        CameraStateStore.commandFlow.collect { fullMessage ->
            if (scannedHost == null || fullMessage.isEmpty()) return@collect
            
            val targetIdSuffix = if (cameraId > 0) "_$cameraId" else ""
            val expectedStart = "START_CAMERA$targetIdSuffix"
            val expectedStop = "STOP_CAMERA$targetIdSuffix"
            val isGeneralStart = if (cameraId == 0) fullMessage.startsWith("START_CAMERA") else fullMessage == "START_CAMERA"
            val isGeneralStop = if (cameraId == 0) fullMessage.startsWith("STOP_CAMERA") else fullMessage == "STOP_CAMERA"
            
            if (fullMessage == expectedStart || isGeneralStart) {
                CameraStateStore.clearCommand()
                coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    if (!isStreaming && !isConnecting) {
                        isConnecting = true
                        val client = StreamingClient()
                        client.onError = {
                            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                streamingManager?.stopRecording()
                                imageAnalysis.clearAnalyzer()
                                secondaryImageAnalysis.clearAnalyzer()
                                bindCamera(forStreaming = false)
                                isStreaming = false
                                isConnecting = false
                            }
                        }
                        try {
                            client.connect(scannedHost!!, 8888)
                            val manager = StreamingManager(context, client)
                            manager.manualRotation = manualRotation
                            streamingManager = manager
                            
                            bindCamera(forStreaming = true)
                            imageAnalysis.setAnalyzer(cameraExecutor, manager.imageAnalyzer)
                            if (isDualCameraEnabled) {
                                secondaryImageAnalysis.setAnalyzer(cameraExecutor, manager.secondaryAnalyzer)
                            }
                            manager.startRecording()
                            isStreaming = true
                            isConnecting = false
                            menuExpanded = false
                        } catch (e: Exception) {
                            Log.e("MainScreen", "Remote connection or recording start failed", e)
                            client.disconnect()
                            isConnecting = false
                        }
                    } else if (isStreaming) {
                        // Already connected, just go live
                        streamingManager?.startRecording()
                    }
                }
            } else if (fullMessage == expectedStop || isGeneralStop) {
                CameraStateStore.clearCommand()
                coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                    if (isStreaming) {
                        isStreaming = false
                        streamingManager?.stopRecording {
                            coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                imageAnalysis.clearAnalyzer()
                                secondaryImageAnalysis.clearAnalyzer()
                                bindCamera(forStreaming = false)
                                streamingManager = null
                            }
                        }
                    }
                }
            }
        }
    }

    if (showScanner) {
        QrCodeScanner(
            onQrCodeScanned = { result ->
                try {
                    val parts = result.split(":")
                    val ipv4Pattern = Regex("^((25[0-5]|(2[0-4]|1\\d|[1-9]|)\\d)\\.?\\b){4}$")
                    if (parts.size == 2 && ipv4Pattern.matches(parts[0])) {
                        scannedHost = parts[0]
                        // Persist host to shared prefs immediately
                        context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE)
                            .edit().putString("camera_scanned_host", parts[0]).apply()
                    }
                } catch (e: Exception) { Log.e("AppContent", "Invalid QR code", e) }
                showScanner = false
            },
            onClose = {
                showScanner = false
            }
        )
    } else {

        LaunchedEffect(pipPosition, pipFrame, streamQuality, manualRotation) {
            streamingManager?.pipPosition = pipPosition
            streamingManager?.pipFrame = pipFrame
            streamingManager?.manualRotation = manualRotation
            streamingManager?.jpegQuality = if (streamQuality == "High (1080p)") 90 else 70
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, _, zoom, _ ->
                        zoomRatio = (zoomRatio * zoom).coerceIn(1f, 5f)
                        cameraControl?.setZoomRatio(zoomRatio)
                        streamingManager?.zoomRatio = zoomRatio
                    }
                }
        ) {
            CameraPreview(modifier = Modifier.fillMaxSize()) { provider ->
                surfaceProvider = provider
            }
            
            if (isDualCameraEnabled) {
                val pipAlignment = when (pipPosition) {
                    "Top Left" -> Alignment.TopStart
                    "Top Right" -> Alignment.TopEnd
                    "Bottom Left" -> Alignment.BottomStart
                    "Bottom Right" -> Alignment.BottomEnd
                    else -> Alignment.BottomEnd
                }
                
                // Add safeDrawing padding to PiP if it's at the top or bottom
                val topPadding = if (pipPosition.startsWith("Top")) 100.dp else 16.dp
                val bottomPadding = if (pipPosition.startsWith("Bottom")) 100.dp else 16.dp
                
                Box(
                    modifier = Modifier
                        .align(pipAlignment)
                        .windowInsetsPadding(WindowInsets.safeDrawing)
                        .padding(start = 16.dp, end = 16.dp, top = topPadding, bottom = bottomPadding)
                        .size(120.dp, 160.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .then(if (pipFrame) Modifier.border(3.dp, Color.White, RoundedCornerShape(12.dp)) else Modifier)
                ) {
                    CameraPreview(modifier = Modifier.fillMaxSize()) { provider ->
                        secondarySurfaceProvider = provider
                    }
                }
            }
            
            // --- SIDE CONTROLS (Left) ---
            Column(
                modifier = Modifier
                    .align(Alignment.CenterStart)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(start = 16.dp)
                    .background(Color.Black.copy(alpha = 0.4f), RoundedCornerShape(24.dp))
                    .padding(vertical = 12.dp, horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                // Torch Button
                IconButton(
                    onClick = { 
                        isTorchOn = !isTorchOn
                        cameraControl?.enableTorch(isTorchOn)
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.FlashlightOn, 
                        contentDescription = null,
                        tint = if (isTorchOn) Color.Yellow else Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Stream Button
                Surface(
                    onClick = { toggleStream() },
                    shape = RoundedCornerShape(20.dp),
                    color = if (isStreaming) Color.Red else Color.DarkGray,
                    modifier = Modifier.width(80.dp).height(36.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically, 
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (isConnecting) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                        } else {
                            Box(modifier = Modifier.size(6.dp).background(if (isStreaming) Color.White else Color.Gray, RoundedCornerShape(3.dp)))
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (isStreaming) stringResource(R.string.live) else stringResource(R.string.stream), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }

                // Record Button
                IconButton(
                    onClick = { 
                        if (isRecordingLocally) stopLocalRecording() else startLocalRecording()
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = null,
                        tint = if (isRecordingLocally) Color.Red else Color.White,
                        modifier = Modifier.size(28.dp)
                    )
                }

                // Menu (Cog) Button
                IconButton(
                    onClick = { menuExpanded = !menuExpanded },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }

                // Switch Camera Button
                IconButton(
                    onClick = {
                        coroutineScope.launch {
                            val wasRecording = isRecordingLocally
                            val wasStreaming = isStreaming
                            
                            if (wasRecording) {
                                stopLocalRecording()
                                kotlinx.coroutines.delay(300)
                            }
                            
                            isFrontCamera = !isFrontCamera
                            bindCamera(forStreaming = wasStreaming)
                            
                            if (wasRecording) {
                                kotlinx.coroutines.delay(500)
                                startLocalRecording()
                            }
                            
                            if (wasStreaming && streamingManager != null) {
                                imageAnalysis.setAnalyzer(cameraExecutor, streamingManager!!.imageAnalyzer)
                                if (isDualCameraEnabled) {
                                    secondaryImageAnalysis.setAnalyzer(cameraExecutor, streamingManager!!.secondaryAnalyzer)
                                }
                            }
                        }
                    },
                    modifier = Modifier.size(40.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            
            // Back Button
            IconButton(
                onClick = onBack,
                modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = null,
                    tint = Color.White
                )
            }
            
            if (menuExpanded) {
                val menuBg = Color(0xFF17161D).copy(alpha = 0.95f)
                val primary = Color(0xFF9C27B0)
                val textCol = Color(0xFFEAEAEA)

                Surface(
                    modifier = Modifier.align(Alignment.Center).padding(16.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = menuBg,
                    border = androidx.compose.foundation.BorderStroke(1.dp, primary.copy(alpha = 0.3f))
                ) {
                    val scrollState = rememberScrollState()
                    Column(
                        modifier = Modifier
                            .padding(16.dp)
                            .width(300.dp)
                            .verticalScroll(scrollState),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(stringResource(R.string.stage_camera_settings), style = MaterialTheme.typography.titleMedium, color = primary, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                        Spacer(modifier = Modifier.height(16.dp))
                        
                        val btnColors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = Color(0xFF1F1E24), contentColor = textCol)

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.camera_id_label), style = MaterialTheme.typography.bodyLarge, color = textCol)
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = { 
                                cameraId = (cameraId + 1) % 5 
                                // Save phone's own ID to prefs
                                context.getSharedPreferences("maestro_prefs", android.content.Context.MODE_PRIVATE)
                                    .edit().putInt("camera_device_id", cameraId).apply()
                            }, colors = btnColors) {
                                Text(if (cameraId == 0) stringResource(R.string.cam_all) else stringResource(R.string.cam_label, cameraId), color = textCol)
                            }
                        }
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.image_rotation_label), style = MaterialTheme.typography.bodyLarge, color = textCol)
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = { manualRotation = (manualRotation + 90) % 360 }, colors = btnColors) {
                                Text("$manualRotation°", color = textCol)
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))

                        if (deviceSupportsConcurrentCameras) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.dual_camera_pip), style = MaterialTheme.typography.bodyLarge, color = textCol)
                                Spacer(modifier = Modifier.width(8.dp))
                                Switch(
                                    checked = isDualCameraEnabled,
                                    onCheckedChange = { 
                                        isDualCameraEnabled = it
                                        if (!it) {
                                            secondaryImageAnalysis.clearAnalyzer()
                                        }
                                    },
                                    colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = primary, checkedTrackColor = primary.copy(alpha=0.5f))
                                )
                            }
                            
                            if (isDualCameraEnabled) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.position_label), style = MaterialTheme.typography.bodyMedium, color = textCol)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Button(onClick = {
                                        val nextIndex = (pipPositionOptions.indexOf(pipPosition) + 1) % pipPositionOptions.size
                                        pipPosition = pipPositionOptions[nextIndex]
                                    }, colors = btnColors) {
                                        Text(pipPosition, color = textCol)
                                    }
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(stringResource(R.string.show_frame), style = MaterialTheme.typography.bodyMedium, color = textCol)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Switch(
                                        checked = pipFrame,
                                        onCheckedChange = { pipFrame = it },
                                        colors = androidx.compose.material3.SwitchDefaults.colors(checkedThumbColor = primary, checkedTrackColor = primary.copy(alpha=0.5f))
                                    )
                                }
                            }
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.stream_quality_label), style = MaterialTheme.typography.bodyLarge, color = textCol)
                            Spacer(modifier = Modifier.width(8.dp))
                            Button(onClick = {
                                val nextIndex = (streamQualityOptions.indexOf(streamQuality) + 1) % streamQualityOptions.size
                                streamQuality = streamQualityOptions[nextIndex]
                            }, colors = btnColors) {
                                Text(streamQuality, color = textCol)
                            }
                        }
                        Spacer(modifier = Modifier.height(16.dp))

                        if (hotspotSsid != null) {
                            Text(stringResource(R.string.hotspot_active), color = textCol)
                            Text(stringResource(R.string.network_label, hotspotSsid!!), style = MaterialTheme.typography.bodyLarge, color = primary)
                            Text(stringResource(R.string.password_label, hotspotPass!!), style = MaterialTheme.typography.bodyLarge, color = primary)
                            Spacer(modifier = Modifier.height(8.dp))
                            
                            val qrBmp = remember(hotspotSsid, hotspotPass) {
                                generateQrCode("WIFI:S:$hotspotSsid;T:WPA;P:$hotspotPass;;", 400)
                            }
                            if (qrBmp != null) {
                                androidx.compose.foundation.Image(
                                    bitmap = qrBmp.asImageBitmap(),
                                    contentDescription = null,
                                    modifier = Modifier.size(150.dp).clip(RoundedCornerShape(8.dp))
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(stringResource(R.string.scan_to_connect_wifi), style = MaterialTheme.typography.labelSmall, color = Color.Gray)
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            
                            Button(onClick = { 
                                hotspotManager.stopHotspot()
                                hotspotSsid = null
                                hotspotPass = null
                            }, colors = btnColors) { Text(stringResource(R.string.stop_offline_wifi), color = textCol) }
                            Spacer(modifier = Modifier.height(16.dp))
                        }

                        if (scannedHost == null) {
                            if (hotspotSsid == null) {
                                val hotspotFailedMsg = stringResource(R.string.hotspot_failed)
                                Button(onClick = {
                                    isStartingHotspot = true
                                    hotspotManager.startHotspot(
                                        onSuccess = { ssid, pass ->
                                            hotspotSsid = ssid
                                            hotspotPass = pass
                                            isStartingHotspot = false
                                        },
                                        onFailure = {
                                            Log.e("MainScreen", "Failed to start hotspot")
                                            isStartingHotspot = false
                                            android.widget.Toast.makeText(context, hotspotFailedMsg, android.widget.Toast.LENGTH_LONG).show()
                                        }                                    )
                                }, enabled = !isStartingHotspot, colors = btnColors) {
                                    if (isStartingHotspot) CircularProgressIndicator(modifier = Modifier.size(20.dp), color = primary)
                                    else Text(stringResource(R.string.create_phone_wifi_server), color = textCol)
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                            }
                            Button(onClick = { showScanner = true; menuExpanded = false }, colors = btnColors) { Text(stringResource(R.string.scan_to_connect), color = textCol) }
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = { scannedHost = "127.0.0.1" }, colors = btnColors) { Text(stringResource(R.string.connect_via_usb), color = textCol) }
                        } else {
                            Text(if(isStreaming) stringResource(R.string.streaming_to, scannedHost!!) else stringResource(R.string.ready_to_stream_to, scannedHost!!), color = textCol)
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(
                                onClick = {
                                    if (isStreaming) {
                                        coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                            isStreaming = false
                                            streamingManager?.stopRecording {
                                                coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                                    imageAnalysis.clearAnalyzer()
                                                    secondaryImageAnalysis.clearAnalyzer()
                                                    bindCamera(forStreaming = false)
                                                    streamingManager = null
                                                }
                                            }
                                        }
                                    } else {
                                        coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                            val client = StreamingClient()
                                            client.onError = {
                                                coroutineScope.launch(kotlinx.coroutines.Dispatchers.Main) {
                                                    streamingManager?.stopRecording()
                                                    imageAnalysis.clearAnalyzer()
                                                    secondaryImageAnalysis.clearAnalyzer()
                                                    bindCamera(forStreaming = false)
                                                    isStreaming = false
                                                }
                                            }
                                            try {
                                                client.connect(scannedHost!!, 8888)
                                                val manager = StreamingManager(context, client)
                                                manager.manualRotation = manualRotation
                                                streamingManager = manager
                                                
                                                bindCamera(forStreaming = true)
                                                imageAnalysis.setAnalyzer(cameraExecutor, manager.imageAnalyzer)
                                                if (isDualCameraEnabled) {
                                                    secondaryImageAnalysis.setAnalyzer(cameraExecutor, manager.secondaryAnalyzer)
                                                }
                                                manager.startRecording()
                                                isStreaming = true
                                                menuExpanded = false
                                            } catch (e: Exception) {
                                                Log.e("MainScreen", "Remote connection or recording start failed", e)
                                                client.disconnect()
                                            }
                                        }
                                    }
                                },
                                enabled = surfaceProvider != null,
                                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = primary, contentColor = Color.White)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isStreaming) CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Color.White)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(if (isStreaming) stringResource(R.string.stop_stream) else stringResource(R.string.start_stream))
                                }
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Button(onClick = { 
                                if (!isStreaming) scannedHost = null 
                            }, enabled = !isStreaming, colors = btnColors) { Text(stringResource(R.string.disconnect), color = textCol) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun PermissionsScreen(onRequestPermissions: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(stringResource(R.string.permissions_required), style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
        Text(stringResource(R.string.permissions_desc), modifier = Modifier.padding(16.dp), textAlign = TextAlign.Center)
        Button(onClick = onRequestPermissions) { Text(stringResource(R.string.grant_permissions)) }
    }
}
