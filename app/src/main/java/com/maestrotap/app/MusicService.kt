package com.maestrotap.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import android.view.animation.LinearInterpolator
import androidx.core.app.NotificationCompat
import androidx.media.session.MediaButtonReceiver
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.core.content.ContextCompat
import com.maestrotap.app.loadTracks
import com.maestrotap.app.getUriLabel

import kotlinx.coroutines.launch
import kotlinx.coroutines.Job

import androidx.lifecycle.LifecycleService
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import com.maestrotap.app.camera.StreamingClient
import com.maestrotap.app.camera.StreamingManager
import com.maestrotap.app.camera.CameraStateStore
import java.util.concurrent.Executors
import android.view.OrientationEventListener
import android.view.Surface

class MusicService : LifecycleService() {

    companion object {
        const val ACTION_INIT = "com.maestrotap.app.action.INIT"
        const val ACTION_PLAY_PAUSE = "com.maestrotap.app.action.PLAY_PAUSE"
        const val ACTION_PLAY = "com.maestrotap.app.action.PLAY"
        const val ACTION_PAUSE = "com.maestrotap.app.action.PAUSE"
        const val ACTION_PAUSE_ONLY = "com.maestrotap.app.action.PAUSE_ONLY"
        const val ACTION_STOP = "com.maestrotap.app.action.STOP"
        const val ACTION_NEXT = "com.maestrotap.app.action.NEXT"
        const val ACTION_PREV = "com.maestrotap.app.action.PREV"
        const val ACTION_SET_PLAYLIST = "com.maestrotap.app.action.SET_PLAYLIST"
        const val ACTION_SKIP_TO_INDEX = "com.maestrotap.app.action.SKIP_TO_INDEX"
        const val ACTION_PREPARE_INDEX = "com.maestrotap.app.action.PREPARE_INDEX"
        const val ACTION_SET_FADE_DURATION = "com.maestrotap.app.action.SET_FADE"
        const val ACTION_UPDATE_CURRENT_TRACK_PROPS = "com.maestrotap.app.action.UPDATE_PROPS"
        const val ACTION_ARM_SWITCH = "com.maestrotap.app.action.ARM_SWITCH"
        const val ACTION_DISARM_SWITCH = "com.maestrotap.app.action.DISARM_SWITCH"
        const val ACTION_PERFORM_ARMED_SWITCH = "com.maestrotap.app.action.PERFORM_ARMED_SWITCH"
        const val ACTION_SEEK_TO = "com.maestrotap.app.action.SEEK_TO"
        const val ACTION_VOLUME_UP = "com.maestrotap.app.action.VOLUME_UP"
        const val ACTION_VOLUME_DOWN = "com.maestrotap.app.action.VOLUME_DOWN"
        const val ACTION_FIRE_SFX = "com.maestrotap.app.action.FIRE_SFX"
        const val ACTION_UPDATE_DUCKING_VOL = "com.maestrotap.app.action.UPDATE_DUCKING_VOL"
        const val ACTION_REFRESH_CACHE = "com.maestrotap.app.action.REFRESH_CACHE"
        const val ACTION_START_CAMERA_STREAM = "com.maestrotap.app.action.START_CAMERA_STREAM"
        const val ACTION_STOP_CAMERA_STREAM = "com.maestrotap.app.action.STOP_CAMERA_STREAM"
        const val ACTION_UPDATE_CAMERA_SETTINGS = "com.maestrotap.app.action.UPDATE_CAMERA_SETTINGS"

        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val ACTION_TOGGLE_GLOBAL_RUN_THROUGH = "com.maestrotap.app.action.TOGGLE_GLOBAL_RUN_THROUGH"
        const val ACTION_GLOBAL_RUN_THROUGH_STATE_CHANGED = "com.maestrotap.app.action.GLOBAL_RUN_THROUGH_STATE_CHANGED"
        const val EXTRA_TRACK_IDS = "extra_track_ids"
        const val EXTRA_URI_STRING = "extra_uri_string"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_FADE_SECONDS = "extra_fade_seconds"
        const val EXTRA_START_MS = "EXTRA_START_MS"
        const val EXTRA_END_MS = "EXTRA_END_MS"
        const val EXTRA_IS_LOOPING = "EXTRA_IS_LOOPING"
        const val EXTRA_RUN_THROUGH = "EXTRA_RUN_THROUGH"
        const val EXTRA_PAUSE_AND_HOLD = "EXTRA_PAUSE_AND_HOLD"
        const val EXTRA_VOLUME = "EXTRA_VOLUME"
        const val EXTRA_PAIRED_SFX_URI = "EXTRA_PAIRED_SFX_URI"

        const val ACTION_PLAYBACK_STATE_CHANGED = "com.maestrotap.app.action.PLAYBACK_STATE_CHANGED"
        const val EXTRA_PLAYBACK_STATE = "extra_playback_state"

        private const val NOTIF_CHANNEL_ID = "maestrotap_playback"
        private const val NOTIF_ID = 1001
        private const val TAG = "MusicService"
    }

    private lateinit var audioMgr: AudioManager
    private lateinit var session: MediaSessionCompat
    private var player: MediaPlayer? = null
    private val playlistTrackIds = mutableListOf<String>()
    private var tracksCache = java.util.concurrent.ConcurrentHashMap<String, Track>()
    
    private var currentIndex = 0
    private var currentStartMs: Long = 0
    private var currentEndMs: Long? = null
    private var currentIsLooping: Boolean = false
    private var currentRunThrough: Boolean = false
    private var currentPauseAndHold: Boolean = false
    private var currentVolume: Float = 1.0f
    private var currentPairedSfxUri: String? = null
    private var hasFiredSfxForCurrentTrack: Boolean = false
    private var currentTrackTitle: String = "No track"
    private var currentTrackUri: Uri? = null

    private var fadeDurationMillis: Long = 3000L
    private var volumeAnimator: ValueAnimator? = null
    private var isPrepared = false
    private var lastLoadedTrackId: String? = null
    private var focusReq: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private val positionUpdateHandler = Handler(Looper.getMainLooper())
    private val activeSfxPlayers = mutableListOf<MediaPlayer>()
    private var duckingVolume: Float = 0.2f
    private var duckingSpeedMs: Long = 1200L

    private var isSwitchArmed = false
    private var isGlobalRunThroughEnabled = false
    private var lastCameraTargetId: Int = -1 // Track the last camera ID
    private var isFadingIn = false
    private var isFadingOut = false
    private var duckingRunnable: Runnable? = null
    private var currentFadedVolume: Float = -1f

    private enum class StreamState { IDLE, CONNECTING, STREAMING, STOPPING }
    @Volatile private var streamState = StreamState.IDLE

    private lateinit var localBroadcastManager: LocalBroadcastManager

    private val cameraExecutor = Executors.newSingleThreadExecutor()
    private var streamingManager: StreamingManager? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private val imageAnalysis = ImageAnalysis.Builder()
        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
        .build()

    private var orientationEventListener: OrientationEventListener? = null
    private var currentSensorRotation: Int = Surface.ROTATION_0

    private fun setupOrientationListener() {
        orientationEventListener = object : OrientationEventListener(this) {
            override fun onOrientationChanged(orientation: Int) {
                if (orientation == ORIENTATION_UNKNOWN) return
                val rotation = when (orientation) {
                    in 45..134 -> Surface.ROTATION_270
                    in 135..224 -> Surface.ROTATION_180
                    in 225..314 -> Surface.ROTATION_90
                    else -> Surface.ROTATION_0
                }
                if (rotation != currentSensorRotation) {
                    currentSensorRotation = rotation
                    imageAnalysis.targetRotation = rotation
                    Log.d(TAG, "Sensor rotation updated: $rotation")
                }
            }
        }
        orientationEventListener?.enable()
    }

    private fun setupCameraProvider() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try {
                cameraProvider = future.get()
            } catch (e: Exception) {
                Log.e(TAG, "Failed to get camera provider", e)
            }
        }, ContextCompat.getMainExecutor(this))
    }

    private var isOnAir = false

    private fun goLive() {
        if (streamingManager != null && !isOnAir) {
            Log.d(TAG, "Camera GOING LIVE")
            isOnAir = true
            streamingManager?.startRecording()
        }
    }

    private fun goIdle() {
        if (streamingManager != null && isOnAir) {
            Log.d(TAG, "Camera GOING IDLE (Blackout)")
            isOnAir = false
            streamingManager?.stopRecording() // This sends the fade-to-black frames
        }
    }

    private fun startStreamInBackground(host: String): Job {
        return kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            synchronized(this@MusicService) {
                if (streamState != StreamState.IDLE) {
                    Log.w(TAG, "startStreamInBackground called while not in IDLE state ($streamState). Ignoring.")
                    return@launch // Return from this coroutine, not the function
                }
                streamState = StreamState.CONNECTING
                Log.d(TAG, "Stream state -> CONNECTING")
            }

            if (androidx.core.content.ContextCompat.checkSelfPermission(this@MusicService, android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Log.e(TAG, "Cannot start stream: Camera permission not granted yet.")
                synchronized(this@MusicService) { streamState = StreamState.IDLE }
                return@launch
            }

            if (cameraProvider == null) {
                Log.d(TAG, "cameraProvider is null, setting up and retrying...")
                setupCameraProvider()
                handler.postDelayed({ startStreamInBackground(host) }, 500)
                return@launch
            }

            val client = StreamingClient()
            try {
                client.connect(host, 8888)
                val manager = StreamingManager(this@MusicService, client)
                manager.manualRotation = CameraStateStore.manualRotation
                
                synchronized(this@MusicService) {
                    streamingManager = manager
                    cameraProvider?.unbindAll()
                    imageAnalysis.setAnalyzer(cameraExecutor, manager.imageAnalyzer)
                    imageAnalysis.targetRotation = currentSensorRotation
                    val cameraSelector = if (CameraStateStore.isFrontCamera) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                    cameraProvider?.bindToLifecycle(this@MusicService, cameraSelector, imageAnalysis)
                    manager.startRecording()
                    streamState = StreamState.STREAMING
                    Log.d(TAG, "Stream state -> STREAMING. Connected to $host")
                }
                // Call updateForegroundType outside the synchronized block to avoid potential deadlocks
                updateForegroundType(true)

            } catch (e: Exception) {
                Log.e(TAG, "Background Stream FAILED: Connection or recording start failed", e)
                client.disconnect()
                synchronized(this@MusicService) {
                    streamState = StreamState.IDLE
                    Log.d(TAG, "Stream state -> IDLE (due to failure)")
                }
            }
        }
    }

    private fun stopStreamInBackground(): Job {
        return kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            synchronized(this@MusicService) {
                if (streamState == StreamState.IDLE || streamState == StreamState.STOPPING) {
                    return@launch
                }
                Log.d(TAG, "stopStreamInBackground called, state -> STOPPING")
                streamState = StreamState.STOPPING
            }

            streamingManager?.stopRecording()
            imageAnalysis.clearAnalyzer()
            
            try {
                cameraProvider?.unbindAll()
                cameraProvider = null // Explicitly nullify for fresh start
            } catch (e: Exception) {
                Log.e(TAG, "Ignoring error during unbindAll in stopStream", e)
            }

            streamingManager = null
            
            synchronized(this@MusicService) {
                streamState = StreamState.IDLE
                Log.d(TAG, "Stream state -> IDLE")
            }
            
            // Call updateForegroundType outside the synchronized block to avoid potential deadlocks
            updateForegroundType(false)
        }
    }

    private val duckingReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_UPDATE_DUCKING_VOL) {
                loadDuckingSettings()
            }
        }
    }

    private fun loadDuckingSettings() {
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        duckingVolume = prefs.getFloat("ducking_volume", 0.2f)
        duckingSpeedMs = prefs.getInt("ducking_speed_ms", 1200).toLong()
        Log.d(TAG, "Loaded ducking volume: $duckingVolume, speed: $duckingSpeedMs")
    }

    private fun refreshCache() {
        try {
            val all = applicationContext.loadTracks()
            val newCache = java.util.concurrent.ConcurrentHashMap<String, Track>()
            all.forEach { track ->
                track?.let { newCache[it.id] = it }
            }
            tracksCache = newCache
            Log.d(TAG, "Refreshed cache: ${tracksCache.size} tracks")
        } catch (e: Exception) {
            Log.e(TAG, "Error refreshing cache", e)
        }
    }

    private val positionUpdater = object : Runnable {
        override fun run() {
            player?.let {
                if (it.isPlaying) {
                    try {
                        val currentPosition = it.currentPosition.toLong()
                        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
                            .putLong("current_playback_pos_ms", currentPosition).apply()
                        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    } catch (e: IllegalStateException) { Log.w(TAG, "Error getting position", e) }
                }
                positionUpdateHandler.postDelayed(this, 500)
            }
        }
    }

    private val endTrimChecker = object : Runnable {
        override fun run() {
            player?.let {
                currentEndMs?.let { endMs ->
                    if (it.isPlaying && !isFadingOut) {
                        val currentPos = try { it.currentPosition.toLong() } catch (_: Exception) { -1L }
                        if (currentPos == -1L) return
                        if (currentPos >= endMs) {
                            Log.d(TAG, "End trim reached at ${currentPos}ms")
                            handleTrackCompletion()
                        } else {
                            handler.postDelayed(this, (endMs - currentPos).coerceIn(50L, 500L))
                        }
                    }
                }
            }
        }
    }

    private fun updateCurrentIndexInPrefs() {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_track_index", currentIndex).apply()
    }

    override fun onCreate() {
        super.onCreate()
        Log.d(TAG, "onCreate")
        com.maestrotap.app.camera.CameraStateStore.init(this)
        localBroadcastManager = LocalBroadcastManager.getInstance(this)
        audioMgr = getSystemService(AUDIO_SERVICE) as AudioManager
        refreshCache()
        loadDuckingSettings()
        registerReceiver(duckingReceiver, android.content.IntentFilter(ACTION_UPDATE_DUCKING_VOL), RECEIVER_EXPORTED)
        setupMediaSession()
        createNotificationChannelIfNeeded()
        
        // Start as media-only to prevent SecurityException on Android 14
        updateForegroundType(false)
        
        updatePlaybackState(PlaybackStateCompat.STATE_NONE)
        setupCameraProvider()
        setupOrientationListener()
        startNetworkCommandListener()
    }

    private var networkListenerSocket: java.net.DatagramSocket? = null
    private fun startNetworkCommandListener(): Job {
        return kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            try {
                networkListenerSocket = java.net.DatagramSocket(9999)
                val buffer = ByteArray(1024)
                val packet = java.net.DatagramPacket(buffer, buffer.size)
                Log.d(TAG, "Network command listener started on port 9999")
                while (true) {
                    networkListenerSocket?.receive(packet)
                    val fullMessage = String(packet.data, 0, packet.length).trim()
                    
                    val parts = fullMessage.split("::")
                    val command = parts[0]
                    val senderId = if (parts.size > 1) parts[1] else null
                    
                    val myAndroidId = getAndroidId()

                    // --- IGNORE SELF ---
                    // If the command was sent from this device, ignore it to prevent loops.
                    if (senderId != null && senderId == myAndroidId) {
                        continue
                    }

                    Log.d(TAG, "Received network command: $command from $senderId")
                    
                    // Update local state so UI reacts if open
                    com.maestrotap.app.camera.CameraStateStore.sendCommand(command)
                    
                    val myCamId = com.maestrotap.app.camera.CameraStateStore.cameraId
                    val targetIdSuffix = if (myCamId > 0) "_$myCamId" else ""
                    val expectedStart = "START_CAMERA$targetIdSuffix"
                    val expectedStop = "STOP_CAMERA$targetIdSuffix"
                    
                    if (command == expectedStart || command == "START_CAMERA") {
                        // Check state machine before acting
                        if (streamState != StreamState.IDLE) continue
                        val host = com.maestrotap.app.camera.CameraStateStore.scannedHost
                        if (host != null) {
                            handler.post { startStreamInBackground(host) }
                        }
                    } else if (command == expectedStop || command == "STOP_CAMERA") {
                        handler.post { stopStreamInBackground() }
                    }
                }
            } catch (e: Exception) {
                Log.e(TAG, "Network listener error", e)
            }
        }
    }

    private fun setupMediaSession() {
        session = MediaSessionCompat(this, "MaestroTapSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (isSwitchArmed) {
                        Log.d(TAG, "Play received while armed. Firing switch broadcast.")
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_PERFORM_ARMED_SWITCH).setPackage(packageName))
                    } else {
                        playInternal(false)
                    }
                }
                override fun onPause() {
                    if (currentPairedSfxUri != null && !hasFiredSfxForCurrentTrack) {
                        Log.d(TAG, "Intercepted Pause: Firing SFX with ducking.")
                        hasFiredSfxForCurrentTrack = true
                        duckMusic()
                        fireSfx(currentPairedSfxUri, 1.0f) {
                            // After SFX finishes, just unduck. DON'T pause.
                            unduckMusic()
                        }
                        return // DON'T pause yet
                    }
                    pauseInternal(withFade = true, autoQueue = true)
                    if (isSwitchArmed) {
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_DISARM_SWITCH).setPackage(packageName))
                    }
                }

                override fun onStop() = stopInternal()
                override fun onSkipToNext() = nextInternal(autoStart = true)
                override fun onSkipToPrevious() = prevInternal(autoStart = true)
                override fun onSeekTo(pos: Long) = seekInternal(pos)
                override fun onMediaButtonEvent(mediaButtonIntent: Intent?): Boolean {
                    val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    }
                    if (keyEvent != null && keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        when (keyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                                if (player?.isPlaying == true) {
                                    if (isSwitchArmed) onPlay() else onPause()
                                } else {
                                    onPlay()
                                }
                                return true
                            }
                            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { onPause(); return true }
                            android.view.KeyEvent.KEYCODE_MEDIA_STOP -> { onStop(); return true }
                            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { onSkipToNext(); return true }
                            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { onSkipToPrevious(); return true }
                        }
                    }
                    return super.onMediaButtonEvent(mediaButtonIntent)
                }
            })
            // Initialize playback state to avoid NPE in buildNotification
            val initialPlaybackState = PlaybackStateCompat.Builder()
                .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
                .build()
            setPlaybackState(initialPlaybackState)
            isActive = true
        }
    }

    private fun updateSwitchArmedStateInPrefs(isArmed: Boolean) {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putBoolean("is_switch_armed", isArmed).apply()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        Log.d(TAG, "onStartCommand: ${intent?.action}")
        when (intent?.action) {
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
            ACTION_INIT -> {
                loadInitialSettingsFromPrefs()
                isSwitchArmed = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_switch_armed", false)
                isGlobalRunThroughEnabled = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_global_run_through", false)
            }
            ACTION_ARM_SWITCH -> {
                isSwitchArmed = true
                updateSwitchArmedStateInPrefs(true)
            }
            ACTION_DISARM_SWITCH -> {
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
            }
            ACTION_SET_FADE_DURATION -> {
                val newFadeS = intent.getFloatExtra(EXTRA_FADE_SECONDS, 3.0f)
                fadeDurationMillis = (newFadeS * 1000).toLong().coerceAtLeast(100L)
                Log.d(TAG, "Fade duration updated to $fadeDurationMillis ms")
            }
            ACTION_REFRESH_CACHE -> {
                refreshCache()
                loadPropertiesForCurrentIndex()
            }
            ACTION_SET_PLAYLIST -> {
                isSwitchArmed = false; updateSwitchArmedStateInPrefs(false)
                intent.getStringExtra(EXTRA_TRACK_IDS)?.let { joined ->
                    refreshCache()
                    val ids = joined.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    val prevId = if (currentIndex in playlistTrackIds.indices) playlistTrackIds[currentIndex] else null
                    playlistTrackIds.clear(); playlistTrackIds.addAll(ids)
                    if (prevId != null) {
                        val newIdx = playlistTrackIds.indexOf(prevId)
                        if (newIdx != -1) currentIndex = newIdx else { currentIndex = 0; isPrepared = false }
                    } else { currentIndex = 0; isPrepared = false }
                    
                    if (playlistTrackIds.isNotEmpty()) {
                        loadPropertiesForCurrentIndex()
                        if (!isPrepared) { stopInternal(false); prepareIfNeeded() }
                    } else { currentIndex = -1; stopInternal() }
                    updateCurrentIndexInPrefs()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                        } else {
                            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                        }
                        startForeground(NOTIF_ID, buildNotification(), type)
                    } else {
                        startForeground(NOTIF_ID, buildNotification())
                    }
                    updatePlaybackState(if (playlistTrackIds.isEmpty()) PlaybackStateCompat.STATE_STOPPED else PlaybackStateCompat.STATE_PAUSED)
                }
            }
            ACTION_SKIP_TO_INDEX -> {
                isSwitchArmed = false; updateSwitchArmedStateInPrefs(false)
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistTrackIds.indices) {
                    stopInternal(false); currentIndex = index; isPrepared = false
                    loadPropertiesForCurrentIndex()
                    if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                    if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                    if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                    if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                    if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                    if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                    if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                    hasFiredSfxForCurrentTrack = false
                    playInternal(false); updateCurrentIndexInPrefs()
                }
            }
            ACTION_PREPARE_INDEX -> {
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistTrackIds.indices) {
                    if (currentIndex != index || !isPrepared || lastLoadedTrackId != playlistTrackIds[index]) {
                        stopInternal(false); currentIndex = index; isPrepared = false
                        loadPropertiesForCurrentIndex()
                        if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                        if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                        if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                        if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                        if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                        if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                        if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                        hasFiredSfxForCurrentTrack = false
                        prepareIfNeeded(); updateCurrentIndexInPrefs()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                            } else {
                                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                            }
                            startForeground(NOTIF_ID, buildNotification(), type)
                        } else {
                            startForeground(NOTIF_ID, buildNotification())
                        }
                        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    }
                }
            }
            ACTION_UPDATE_CURRENT_TRACK_PROPS -> {
                if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                player?.let {
                    try { it.isLooping = currentIsLooping && currentEndMs == null } catch (_: Exception) {}
                    it.setVolume(currentVolume, currentVolume)
                }
            }
            ACTION_PLAY_PAUSE -> {
                if (isSwitchArmed) {
                    session.controller.transportControls.play()
                } else if (session.controller.playbackState.state == PlaybackStateCompat.STATE_PLAYING) {
                    session.controller.transportControls.pause()
                } else {
                    session.controller.transportControls.play()
                }
            }
            ACTION_PLAY -> session.controller.transportControls.play()
            ACTION_PAUSE -> session.controller.transportControls.pause()
            ACTION_PAUSE_ONLY -> pauseInternal(withFade = true, autoQueue = false)
            ACTION_STOP -> session.controller.transportControls.stop()
            ACTION_NEXT -> session.controller.transportControls.skipToNext()
            ACTION_PREV -> session.controller.transportControls.skipToPrevious()
            ACTION_SEEK_TO -> {
                val pos = intent.getLongExtra(EXTRA_POSITION_MS, -1L)
                if (pos != -1L) seekInternal(pos)
            }
            ACTION_VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            ACTION_VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
            ACTION_FIRE_SFX -> {
                val uri = intent.getStringExtra(EXTRA_URI_STRING)
                val vol = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                duckMusic()
                fireSfx(uri, vol) { unduckMusic() }
            }
            ACTION_START_CAMERA_STREAM -> {
                intent.getStringExtra("extra_host")?.let { host ->
                    startStreamInBackground(host)
                }
            }
            ACTION_STOP_CAMERA_STREAM -> {
                stopStreamInBackground()
            }
            ACTION_UPDATE_CAMERA_SETTINGS -> {
                streamingManager?.let {
                    it.manualRotation = CameraStateStore.manualRotation
                }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        orientationEventListener?.disable()
        unregisterReceiver(duckingReceiver)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        handler.removeCallbacksAndMessages(null)
        volumeAnimator?.cancel()
        releasePlayer()
        activeSfxPlayers.forEach { try { it.release() } catch(_: Exception) {} }
        activeSfxPlayers.clear()
        session.isActive = false
        session.release()
        stopStreamInBackground() // Ensure cleanup on destroy
        cameraExecutor.shutdown()
    }

    private fun resetVolumeState(resetPlayerVolume: Boolean = true) {
        duckingRunnable?.let { handler.removeCallbacks(it) }
        duckingRunnable = null
        currentFadedVolume = -1f
        volumeAnimator?.cancel()
        if (resetPlayerVolume) {
            player?.setVolume(currentVolume, currentVolume)
        }
    }

    private fun startVolumeFade(targetVol: Float, durationMs: Long, onComplete: (() -> Unit)? = null) {
        volumeAnimator?.cancel() // Cancel any value animators if any
        duckingRunnable?.let { handler.removeCallbacks(it) }

        val startVol = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
        if (durationMs <= 0L) {
            currentFadedVolume = targetVol
            try { player?.setVolume(targetVol, targetVol) } catch (_: Exception) {}
            onComplete?.invoke()
            return
        }

        val startTime = android.os.SystemClock.elapsedRealtime()
        
        duckingRunnable = object : Runnable {
            override fun run() {
                val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                val fraction = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                
                currentFadedVolume = startVol + (targetVol - startVol) * fraction
                try { player?.setVolume(currentFadedVolume, currentFadedVolume) } catch (_: Exception) {}
                
                if (fraction < 1f) {
                    handler.postDelayed(this, 16L) // ~60fps update rate
                } else {
                    onComplete?.invoke()
                }
            }
        }
        handler.post(duckingRunnable!!)
    }

    private fun duckMusic() {
        if (player?.isPlaying == true) {
            val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            val currentDuckingVol = prefs.getFloat("ducking_volume", 0.2f)
            val currentDuckingSpeedMs = prefs.getInt("ducking_speed_ms", 1200).toLong()

            val targetVol = currentVolume * currentDuckingVol
            Log.d(TAG, "Ducking music to $targetVol over ${currentDuckingSpeedMs}ms")
            
            startVolumeFade(targetVol, currentDuckingSpeedMs)
        }
    }

    private fun unduckMusic(onComplete: (() -> Unit)? = null) {
        if (player?.isPlaying == true) {
            Log.d(TAG, "Unducking music back to $currentVolume")
            startVolumeFade(currentVolume, 3000L) {
                currentFadedVolume = -1f
                onComplete?.invoke()
            }
        } else {
            currentFadedVolume = -1f
            onComplete?.invoke()
        }
    }

    private fun ensurePlayer(): Boolean {
        if (player == null) {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                setOnCompletionListener { handleTrackCompletion() }
                setOnErrorListener { _, _, _ -> updatePlaybackState(PlaybackStateCompat.STATE_ERROR); true }
            }
        }
        return true
    }

    private fun handleTrackCompletion() {
        handler.removeCallbacks(endTrimChecker)
        hasFiredSfxForCurrentTrack = false // Reset for next loop/track
        if (currentIsLooping && currentEndMs == null) {
            if(currentRunThrough || isGlobalRunThroughEnabled) nextInternal(true) else { player?.seekTo(currentStartMs.toInt()); player?.start(); scheduleEndTrimCheck() }
        } else if (currentIsLooping && currentEndMs != null) {
            if(currentRunThrough || isGlobalRunThroughEnabled) nextInternal(true) else { player?.seekTo(currentStartMs.toInt()); player?.start(); scheduleEndTrimCheck() }
        } else nextInternal(currentRunThrough || isGlobalRunThroughEnabled)
    }

    private fun prepareIfNeeded(): Boolean {
        if (playlistTrackIds.isEmpty()) return false
        currentIndex = currentIndex.coerceIn(playlistTrackIds.indices)
        val trackId = playlistTrackIds[currentIndex]
        val uri = currentTrackUri ?: return false
        
        // --- MEDIA CUE HANDLING ---
        if (uri.scheme == "maestrotap") {
            Log.d(TAG, "prepareIfNeeded: Skip MediaPlayer for media cue track")
            isPrepared = true
            lastLoadedTrackId = trackId
            updateMetadataFor(trackId)
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            return true
        }

        ensurePlayer(); val p = player ?: return false
        if (isPrepared && lastLoadedTrackId == trackId) {
            p.setVolume(currentVolume, currentVolume)
            return true
        }
        return try {
            p.reset(); p.setDataSource(applicationContext, uri); p.prepare()
            isPrepared = true; lastLoadedTrackId = trackId; updateMetadataFor(trackId)
            p.seekTo(currentStartMs.toInt())
            p.setVolume(currentVolume, currentVolume)
            
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED); true
        } catch (e: Exception) {
            Log.e(TAG, "prepareIfNeeded: Failed to load real track", e)
            isPrepared = false; updatePlaybackState(PlaybackStateCompat.STATE_ERROR); false
        }
    }

    private fun scheduleEndTrimCheck() {
        if (currentTrackUri?.scheme == "maestrotap") return
        handler.removeCallbacks(endTrimChecker)
        currentEndMs?.let { endMs ->
            player?.let {
                if (it.isPlaying) {
                    val cur = try { it.currentPosition.toLong() } catch (_: Exception) { -1L }
                    if (cur == -1L || cur >= endMs) return
                    handler.postDelayed(endTrimChecker, (endMs - cur).coerceIn(50L, 1000L))
                }
            }
        }
    }

    private fun updateMetadataFor(trackId: String) {
        session.setMetadata(MediaMetadataCompat.Builder().putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTrackTitle).build())
    }

    private fun requestFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            val afr = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {}.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
            focusReq = afr; audioMgr.requestAudioFocus(afr) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else { @Suppress("DEPRECATION") (audioMgr.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) }
    }

    private fun getAndroidId(): String {
        return android.provider.Settings.Secure.getString(applicationContext.contentResolver, android.provider.Settings.Secure.ANDROID_ID)
    }

    private fun sendCameraCommand(command: String, targetId: Int = 0) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val finalCommand = if (targetId > 0) "${command}_$targetId" else command
            val androidId = getAndroidId()
            val message = "$finalCommand::$androidId"

            // 1. Notify the local app UI directly (instant)
            com.maestrotap.app.camera.CameraStateStore.sendCommand(finalCommand)

            var socket: java.net.DatagramSocket? = null
            try {
                socket = java.net.DatagramSocket()
                socket.broadcast = true
                val data = message.toByteArray()

                // 2. Send broadcast to the local network on port 9999
                val address = java.net.InetAddress.getByName("255.255.255.255")
                val packet = java.net.DatagramPacket(data, data.size, address, 9999)
                socket.send(packet)
                
                // 3. Send targeted packet directly to the PC Receiver
                val targetHost = com.maestrotap.app.camera.CameraStateStore.scannedHost
                if (targetHost != null && targetHost != "127.0.0.1") {
                    try {
                        val tcpSocket = java.net.Socket()
                        tcpSocket.connect(java.net.InetSocketAddress(targetHost, 9999), 500)
                        tcpSocket.getOutputStream().write(data)
                        tcpSocket.close()
                    } catch (e: Exception) {
                        // Fallback to UDP
                        val targetedPacket = java.net.DatagramPacket(data, data.size, java.net.InetAddress.getByName(targetHost), 9999)
                        socket.send(targetedPacket)
                    }
                }
                Log.d(TAG, "Sent camera command: $finalCommand")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to send camera command", e)
            } finally {
                socket?.close()
            }
        }
    }

    private fun executeMediaCue(uri: Uri) {
        Log.d(TAG, "Executing media cue: $uri")
        val host = uri.host ?: return 
        val pathSegments = uri.pathSegments 
        if (pathSegments.size < 2) return

        val action = pathSegments[0].uppercase() 
        val targetId = pathSegments[1].toIntOrNull() ?: 0
        val commandBase = "${action}_${host.uppercase()}" 
        
        if (host == "camera") {
            if (action == "START") {
                // Always send a general stop command first to ensure any active camera is stopped.
                sendCameraCommand("STOP_CAMERA", 0) // TargetId 0 means stop all
                // Then, send the start command for the specific camera.
                // A short delay is necessary to allow the stop command to propagate and previous stream to terminate.
                handler.postDelayed({ sendCameraCommand("START_CAMERA", targetId) }, 1000) 
                lastCameraTargetId = targetId // Keep track of which camera is now intended to be active
            } else { // action == "STOP"
                sendCameraCommand("STOP_CAMERA", targetId)
                if (targetId == 0 || targetId == lastCameraTargetId) lastCameraTargetId = -1
            }
        } else {
            sendCameraCommand(commandBase, targetId)
        }
    }

    private fun playInternal(withFade: Boolean) {
        if (!prepareIfNeeded() || !requestFocus()) return
        
        val uri = currentTrackUri
        if (uri?.scheme == "maestrotap") {
            // Execute the cue immediately
            executeMediaCue(uri)
            
            // Auto advance or pause
            if (currentRunThrough || isGlobalRunThroughEnabled) {
                nextInternal(true)
            } else {
                nextInternal(false)
            }
            return
        }
        
        player?.let {
            if (currentFadedVolume < 0f) {
                it.setVolume(currentVolume, currentVolume)
            }
            it.start()
            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
            startForeground(NOTIF_ID, buildNotification())
            scheduleEndTrimCheck()
            positionUpdateHandler.removeCallbacks(positionUpdater); positionUpdateHandler.post(positionUpdater)
        }
    }

    private fun pauseInternal(withFade: Boolean, autoQueue: Boolean) {
        handler.removeCallbacks(endTrimChecker); positionUpdateHandler.removeCallbacks(positionUpdater)
        
        val shouldAutoQueue = autoQueue && !currentPauseAndHold
        player?.let {
            if (it.isPlaying) {
                if (withFade && fadeDurationMillis > 100) {
                    startFadeOut {
                        it.pause(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                        currentFadedVolume = -1f // Reset state for NEXT play, but do NOT set player volume here to avoid pops
                        if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) nextInternal(false)
                    }
                } else {
                    it.pause(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    currentFadedVolume = -1f // Reset state for NEXT play, but do NOT set player volume here to avoid pops
                    if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) nextInternal(false)
                }
            }
        }
    }

    private fun stopInternal(stopCamera: Boolean = true) {
        handler.removeCallbacks(endTrimChecker); positionUpdateHandler.removeCallbacks(positionUpdater)
        
        if (stopCamera) {
            // --- AUTO-STOP CAMERA ON STOP ---
            stopStreamInBackground()
            sendCameraCommand("STOP_CAMERA", 0)
            lastCameraTargetId = -1
        }

        try { player?.let { if (it.isPlaying || isPrepared) it.stop() } } catch (_: Exception) {}
        activeSfxPlayers.forEach { try { it.stop(); it.release() } catch(_: Exception) {} }
        activeSfxPlayers.clear()
        
        // Remove resetVolumeState() here as it can cause pops/crackles
        // The volume will be set correctly when the next track's properties are loaded
        
        isPrepared = false; updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
        if (stopCamera) {
            stopStreamInBackground()
        }
    }

    private fun seekInternal(pos: Long) {
        player?.let {
            it.seekTo(pos.toInt())
            if (it.isPlaying) scheduleEndTrimCheck()
        }
    }

    private fun startFadeOut(onFadeComplete: () -> Unit) {
        volumeAnimator?.cancel()
        isFadingOut = true
        player?.let {
            val startVolForFadeOut = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
            volumeAnimator = ValueAnimator.ofFloat(startVolForFadeOut, 0.0f).apply {
                duration = fadeDurationMillis; interpolator = LinearInterpolator()
                addUpdateListener { anim -> 
                    try { 
                        val v = anim.animatedValue as Float
                        currentFadedVolume = v
                        it.setVolume(v, v) 
                    } catch (_: Exception) {} 
                }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(a: android.animation.Animator) { isFadingOut = false; onFadeComplete() }
                })
            }
            volumeAnimator?.start()
        }
    }

    private fun nextInternal(autoStart: Boolean) {
        if (playlistTrackIds.isEmpty()) return
        if (!advanceIndex(1)) { stopInternal(true); return }
        releasePlayer(); loadPropertiesForCurrentIndex()
        resetVolumeState()
        if (autoStart) {
            playInternal(false)
        } else {
            prepareIfNeeded()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        }
    }

    private fun prevInternal(autoStart: Boolean) {
        if (playlistTrackIds.isEmpty()) return
        if (!advanceIndex(-1)) { stopInternal(true); return }
        releasePlayer(); loadPropertiesForCurrentIndex()
        resetVolumeState()
        if (autoStart) {
            playInternal(false)
        } else {
            prepareIfNeeded()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        }
    }

    private fun loadPropertiesForCurrentIndex() {
        if (currentIndex in playlistTrackIds.indices) {
            val trackId = playlistTrackIds[currentIndex]
            val trackData = tracksCache[trackId] ?: applicationContext.loadTracks().find { it.id == trackId }
            if (trackData != null) {
                tracksCache[trackData.id] = trackData
                currentTrackUri = trackData.uri; currentTrackTitle = trackData.title; currentStartMs = trackData.startMs
                currentEndMs = trackData.endMs; currentIsLooping = trackData.isLooping; currentRunThrough = trackData.runThrough
                currentPauseAndHold = trackData.pauseAndHold; currentVolume = trackData.volume; currentPairedSfxUri = trackData.pairedSfxUri
                hasFiredSfxForCurrentTrack = false
            } else {
                Log.w(TAG, "loadPropertiesForCurrentIndex: No data found for track $trackId. Resetting state.")
                currentTrackUri = null
                currentTrackTitle = "Missing Track"
                currentStartMs = 0L
                currentEndMs = null
                isPrepared = false
            }
        }
    }

    private fun loadInitialSettingsFromPrefs() {
        val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        fadeDurationMillis = (p.getFloat("fade_duration_s", 3.0f) * 1000).toLong().coerceAtLeast(100L)
        loadPropertiesForCurrentIndex()
    }

    private fun advanceIndex(delta: Int): Boolean {
        val next = currentIndex + delta
        return if (next in playlistTrackIds.indices) { currentIndex = next; updateCurrentIndexInPrefs(); true } else false
    }

    private fun releasePlayer() {
        try {
            player?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {}
        player = null; isPrepared = false; lastLoadedTrackId = null
    }

    private fun updatePlaybackState(state: Int) {
        val stateName = when(state) {
            PlaybackStateCompat.STATE_PLAYING -> "PLAYING"
            PlaybackStateCompat.STATE_PAUSED -> "PAUSED"
            PlaybackStateCompat.STATE_STOPPED -> "STOPPED"
            PlaybackStateCompat.STATE_ERROR -> "ERROR"
            else -> "STATE_$state"
        }
        Log.d(TAG, "updatePlaybackState: $stateName")

        val actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO
        session.setPlaybackState(PlaybackStateCompat.Builder().setActions(actions).setState(state, player?.currentPosition?.toLong() ?: 0L, 1.0f).build())
        val intent = Intent(ACTION_PLAYBACK_STATE_CHANGED)
            .putExtra(EXTRA_PLAYBACK_STATE, state)
            .putExtra("extra_track_title", currentTrackTitle)
            .putExtra("extra_track_id", lastLoadedTrackId)
        localBroadcastManager.sendBroadcast(intent)
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_playback_state", state).apply()
        
        // Ensure notification is up to date and service stays in foreground if not stopped
        if (state != PlaybackStateCompat.STATE_STOPPED && state != PlaybackStateCompat.STATE_NONE) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                } else {
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                }
                startForeground(NOTIF_ID, buildNotification(), type)
            } else {
                startForeground(NOTIF_ID, buildNotification())
            }
        }
    }

    private fun updateForegroundType(isCameraActive: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val hasCameraPerm = ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
            
            val type = if (isCameraActive && hasCameraPerm && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            }
            try {
                startForeground(NOTIF_ID, buildNotification(), type)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to update foreground type", e)
                // Fallback
                startForeground(NOTIF_ID, buildNotification(), android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            }
        } else {
            startForeground(NOTIF_ID, buildNotification())
        }
    }

    private fun buildNotification(): Notification {
        val state = session.controller.playbackState
        val isPlaying = state != null && state.state == PlaybackStateCompat.STATE_PLAYING
        val playI = R.drawable.ic_play_notif; val pauseI = R.drawable.ic_pause_notif
        val ppA = NotificationCompat.Action(if (isPlaying) pauseI else playI, if (isPlaying) "Pause" else "Play", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY_PAUSE))
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID).setContentTitle("Maestro Tap").setContentText(currentTrackTitle).setSmallIcon(R.mipmap.ic_launcher).setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(ppA).setStyle(androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0)).setOngoing(isPlaying).build()
    }

    private fun createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) nm.createNotificationChannel(NotificationChannel(NOTIF_CHANNEL_ID, "MaestroTap Playback", NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun fireSfx(uriStr: String?, vol: Float, onComplete: (() -> Unit)? = null) {
        if (uriStr == null) {
            onComplete?.invoke()
            return
        }
        Log.d(TAG, "fireSfx: $uriStr")
        try {
            val sfxPlayer = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build())
                setDataSource(applicationContext, Uri.parse(uriStr))
                setVolume(vol, vol)
                setLooping(false)
                setOnPreparedListener { 
                    Log.d(TAG, "SFX Prepared, starting")
                    it.start() 
                }
                setOnCompletionListener { 
                    Log.d(TAG, "SFX Completed")
                    activeSfxPlayers.remove(it)
                    it.release()
                    onComplete?.invoke()
                }
                setOnErrorListener { mp, what, extra ->
                    Log.e(TAG, "SFX Error: what=$what, extra=$extra")
                    activeSfxPlayers.remove(mp)
                    mp.release()
                    onComplete?.invoke()
                    true
                }
            }
            activeSfxPlayers.add(sfxPlayer)
            sfxPlayer.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "Error firing SFX", e)
            onComplete?.invoke()
        }
    }

    private fun adjustVolume(direction: Int) { audioMgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI) }
    private fun flagImmutable(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
}