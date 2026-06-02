package com.maestrotap.app

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.database.ContentObserver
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
import androidx.lifecycle.lifecycleScope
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

    inner class MusicBinder : android.os.Binder() {
        fun getSessionToken(): MediaSessionCompat.Token = session.sessionToken
    }

    override fun onBind(intent: Intent): IBinder? {
        super.onBind(intent)
        return MusicBinder()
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
    private var currentLinkNext = false
    private var currentLinkDelayMs = 0L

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
    private var lastCameraTargetId: Int = -1 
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

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            super.onChange(selfChange)
            syncMasterVolumeToReceiver()
        }
    }

    private fun syncMasterVolumeToReceiver() {
        val maxVol = audioMgr.getStreamMaxVolume(AudioManager.STREAM_MUSIC).toFloat()
        val curVol = audioMgr.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
        val ratio = curVol / maxVol
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) {
            sendCameraCommand("SET_MASTER_VOLUME::$ratio")
        }
    }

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
                }
            }
        }
        orientationEventListener?.enable()
    }

    private fun setupCameraProvider() {
        val future = ProcessCameraProvider.getInstance(this)
        future.addListener({
            try { cameraProvider = future.get() } catch (e: Exception) { Log.e(TAG, "Failed to get camera provider", e) }
        }, ContextCompat.getMainExecutor(this))
    }

    private fun startStreamInBackground(host: String): Job {
        return kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            synchronized(this@MusicService) {
                if (streamState != StreamState.IDLE) return@launch
                streamState = StreamState.CONNECTING
            }
            if (cameraProvider == null) {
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
                }
                updateForegroundType(true)
            } catch (e: Exception) {
                client.disconnect()
                synchronized(this@MusicService) { streamState = StreamState.IDLE }
            }
        }
    }

    private fun stopStreamInBackground(): Job {
        return kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
            synchronized(this@MusicService) {
                if (streamState == StreamState.IDLE || streamState == StreamState.STOPPING) return@launch
                streamState = StreamState.STOPPING
            }
            streamingManager?.stopRecording()
            imageAnalysis.clearAnalyzer()
            try { cameraProvider?.unbindAll(); cameraProvider = null } catch (_: Exception) {}
            streamingManager = null
            synchronized(this@MusicService) { streamState = StreamState.IDLE }
            updateForegroundType(false)
        }
    }

    private val duckingReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_UPDATE_DUCKING_VOL) loadDuckingSettings()
        }
    }

    private fun loadDuckingSettings() {
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        duckingVolume = prefs.getFloat("ducking_volume", 0.2f)
        duckingSpeedMs = prefs.getInt("ducking_speed_ms", 1200).toLong()
    }

    private fun refreshCache() {
        try {
            val all = applicationContext.loadTracks()
            val newCache = java.util.concurrent.ConcurrentHashMap<String, Track>()
            all.forEach { it?.let { newCache[it.id] = it } }
            tracksCache = newCache
        } catch (e: Exception) { Log.e(TAG, "Error refreshing cache", e) }
    }

    private val positionUpdater = object : Runnable {
        override fun run() {
            player?.let {
                if (it.isPlaying) {
                    try {
                        val currentPosition = it.currentPosition.toLong()
                        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putLong("current_playback_pos_ms", currentPosition).apply()
                        updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    } catch (_: Exception) {}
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
                        if (currentPos >= endMs) handleTrackCompletion()
                        else handler.postDelayed(this, (endMs - currentPos).coerceIn(50L, 500L))
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannelIfNeeded()
        
        // Basic initialization first
        audioMgr = getSystemService(AUDIO_SERVICE) as AudioManager
        setupMediaSession()
        
        // Now it's safe to start foreground
        updateForegroundType(false)
        
        com.maestrotap.app.camera.CameraStateStore.init(this)
        localBroadcastManager = LocalBroadcastManager.getInstance(this)
        
        contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, volumeObserver)
        
        refreshCache(); loadDuckingSettings()
        registerReceiver(duckingReceiver, android.content.IntentFilter(ACTION_UPDATE_DUCKING_VOL), RECEIVER_EXPORTED)
        
        updatePlaybackState(PlaybackStateCompat.STATE_NONE)
        setupCameraProvider(); setupOrientationListener(); startNetworkCommandListener()
    }

    private var networkListenerSocket: java.net.DatagramSocket? = null
    private fun startNetworkCommandListener(): Job {
        return lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                networkListenerSocket = java.net.DatagramSocket(9999)
                val buffer = ByteArray(1024)
                val packet = java.net.DatagramPacket(buffer, buffer.size)
                while (true) {
                    networkListenerSocket?.receive(packet)
                    val fullMessage = String(packet.data, 0, packet.length).trim()
                    val parts = fullMessage.split("::")
                    val command = parts[0]
                    val senderId = if (parts.size > 1) parts[1] else null
                    if (senderId != null && senderId == getAndroidId()) continue

                    // Process media commands directly in the Service for reliable state and foregrounding
                    processMediaCommand(command)

                    // Also update the UI flow for general monitoring
                    com.maestrotap.app.camera.CameraStateStore.sendCommand(command)

                    val cmdParts = command.split("_")
                    if (cmdParts.size >= 2 && cmdParts[0] == "START" && cmdParts[1] == "CAMERA") {
                        val myCamId = com.maestrotap.app.camera.CameraStateStore.cameraId
                        val targetId = if (cmdParts.size > 2) cmdParts[2].toIntOrNull() ?: 0 else 0

                        // Start stream if this command is for us (Target 0 = Broadcast, or exact ID match)
                        if (targetId == 0 || targetId == myCamId) {
                            if (streamState != StreamState.IDLE) continue
                            val host = com.maestrotap.app.camera.CameraStateStore.scannedHost
                            if (host != null) handler.post { startStreamInBackground(host) }
                        }
                    } else if (cmdParts.size >= 2 && cmdParts[0] == "STOP" && cmdParts[1] == "CAMERA") {
                        val myCamId = com.maestrotap.app.camera.CameraStateStore.cameraId
                        val targetId = if (cmdParts.size > 2) cmdParts[2].toIntOrNull() ?: 0 else 0
                        if (targetId == 0 || targetId == myCamId) {
                            handler.post { stopStreamInBackground() }
                        }
                    }
                }
            } catch (_: Exception) {}
        }
    }

    private fun processMediaCommand(command: String) {
        val parts = command.split("_")
        if (parts.size < 2) return

        val cmdAction = parts[0].uppercase()
        val cmdType = parts[1].uppercase()
        val subType = if (parts.size > 2) parts[2].split("::")[0].uppercase() else ""
        val slotId = subType.toIntOrNull() ?: 0

        // Determine if this is a PowerPoint launch
        var isPpt = false
        if (cmdAction == "START" && cmdType == "IMAGE") {
            val path = com.maestrotap.app.camera.CameraStateStore.imageSlotsFlow.value.getOrNull(slotId)
            isPpt = path?.let { p ->
                val lowP = p.lowercase()
                lowP.endsWith(".ppt") || lowP.endsWith(".pptx") || lowP.endsWith(".ppsx") ||
                try { contentResolver.getType(Uri.parse(p))?.contains("powerpoint") == true } catch(_: Exception) { false }
            } ?: false
        }

        // Pull to front for:
        // 1. All STOP commands (to reclaim screen from PPT)
        // 2. Non-PPT START commands
        val isStop = cmdAction == "STOP" || cmdAction == "STOP_ALL"
        val shouldPullToFront = isStop || !isPpt

        if (shouldPullToFront) {
            handler.post {
                try {
                    val takeoverIntent = Intent(this, MainActivity::class.java).apply {
                        setAction(Intent.ACTION_MAIN)
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                                 Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                 Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }

                    val pendingIntent = android.app.PendingIntent.getActivity(
                        this, 0, takeoverIntent,
                        android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
                    )

                    val builder = NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
                        .setSmallIcon(R.mipmap.ic_launcher)
                        .setContentTitle("Media Update")
                        .setContentText("Reclaiming screen...")
                        .setPriority(NotificationCompat.PRIORITY_MAX)
                        .setCategory(NotificationCompat.CATEGORY_ALARM)
                        .setFullScreenIntent(pendingIntent, true)
                        .setAutoCancel(true)
                        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

                    val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(2002, builder.build())
                    startActivity(takeoverIntent)
                    handler.postDelayed({ nm.cancel(2002) }, 1000)
                } catch (e: Exception) {
                    Log.e(TAG, "Aggressive foreground reclaim failed", e)
                }
            }
        }

        if (cmdAction == "START") {
            when (cmdType) {
                "CAMERA" -> {
                    if (subType == "FRONT") com.maestrotap.app.camera.CameraStateStore.isFrontCamera = true
                    else if (subType == "BACK") com.maestrotap.app.camera.CameraStateStore.isFrontCamera = false

                    com.maestrotap.app.camera.CameraStateStore.activeImageTypeFlow.value = "STREAM"
                    com.maestrotap.app.camera.CameraStateStore.activeImageUrlFlow.value = null
                    com.maestrotap.app.camera.CameraStateStore.activeVideoUrlFlow.value = null
                }
                "IMAGE" -> {
                    val path = com.maestrotap.app.camera.CameraStateStore.imageSlotsFlow.value.getOrNull(slotId)
                    if (path != null) {
                        com.maestrotap.app.camera.CameraStateStore.activeImageTypeFlow.value = "IMAGE"
                        com.maestrotap.app.camera.CameraStateStore.activeImageUrlFlow.value = Uri.parse(path)
                        com.maestrotap.app.camera.CameraStateStore.activeVideoUrlFlow.value = null
                    }
                }
                "VIDEO" -> {
                    val path = com.maestrotap.app.camera.CameraStateStore.videoSlotsFlow.value.getOrNull(slotId)
                    if (path != null) {
                        com.maestrotap.app.camera.CameraStateStore.activeImageTypeFlow.value = "VIDEO"
                        com.maestrotap.app.camera.CameraStateStore.activeVideoUrlFlow.value = Uri.parse(path)
                        com.maestrotap.app.camera.CameraStateStore.activeImageUrlFlow.value = null
                    }
                }
            }
        } else { // STOP or STOP_ALL
            com.maestrotap.app.camera.CameraStateStore.activeImageTypeFlow.value = null
            com.maestrotap.app.camera.CameraStateStore.activeImageUrlFlow.value = null
            com.maestrotap.app.camera.CameraStateStore.activeVideoUrlFlow.value = null
            
            // Reclaim screen from PowerPoint by pulling MainActivity to front
            handler.post {
                try {
                    val takeoverIntent = Intent(this, MainActivity::class.java).apply {
                        setAction(Intent.ACTION_MAIN)
                        addCategory(Intent.CATEGORY_LAUNCHER)
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or
                                 Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                 Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    }
                    startActivity(takeoverIntent)
                } catch (_: Exception) {}
            }
            
            if (cmdType == "CAMERA") stopStreamInBackground()
        }
    }

    private fun setupMediaSession() {
        session = MediaSessionCompat(this, "MaestroTapSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (isSwitchArmed) {
                        isSwitchArmed = false; updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_PERFORM_ARMED_SWITCH).setPackage(packageName))
                    } else playInternal(false)
                }
                override fun onPause() {
                    if (currentPairedSfxUri != null && !hasFiredSfxForCurrentTrack) {
                        hasFiredSfxForCurrentTrack = true; duckMusic()
                        fireSfx(currentPairedSfxUri, 1.0f) { unduckMusic() }
                        return
                    }
                    pauseInternal(withFade = true, autoQueue = true)
                    if (isSwitchArmed) { isSwitchArmed = false; updateSwitchArmedStateInPrefs(false); sendBroadcast(Intent(ACTION_DISARM_SWITCH).setPackage(packageName)) }
                }
                override fun onStop() = stopInternal()
                override fun onSkipToNext() = nextInternal(autoStart = true)
                override fun onSkipToPrevious() = prevInternal(autoStart = true)
                override fun onSeekTo(pos: Long) = seekInternal(pos)
                override fun onMediaButtonEvent(mediaButtonIntent: Intent?): Boolean {
                    val keyEvent = if (Build.VERSION.SDK_INT >= 33) mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                                   else @Suppress("DEPRECATION") mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    if (keyEvent != null && keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        when (keyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                                if (player?.isPlaying == true) { if (isSwitchArmed) onPlay() else onPause() } else onPlay()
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
            setPlaybackState(PlaybackStateCompat.Builder().setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f).build())
            isActive = true
        }
    }

    private fun updateSwitchArmedStateInPrefs(isArmed: Boolean) {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putBoolean("is_switch_armed", isArmed).apply()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
            ACTION_INIT -> { 
                loadInitialSettingsFromPrefs()
                isSwitchArmed = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_switch_armed", false)
                isGlobalRunThroughEnabled = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_global_run_through", false)
                syncMasterVolumeToReceiver()
            }
            ACTION_ARM_SWITCH -> { isSwitchArmed = true; updateSwitchArmedStateInPrefs(true) }
            ACTION_DISARM_SWITCH -> { isSwitchArmed = false; updateSwitchArmedStateInPrefs(false) }
            ACTION_SET_FADE_DURATION -> { fadeDurationMillis = (intent.getFloatExtra(EXTRA_FADE_SECONDS, 3.0f) * 1000).toLong().coerceAtLeast(100L) }
            ACTION_REFRESH_CACHE -> { refreshCache(); loadPropertiesForCurrentIndex() }
            ACTION_SET_PLAYLIST -> {
                isSwitchArmed = false; updateSwitchArmedStateInPrefs(false)
                intent.getStringExtra(EXTRA_TRACK_IDS)?.let { joined ->
                    refreshCache()
                    val ids = joined.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    val prevId = if (currentIndex in playlistTrackIds.indices) playlistTrackIds[currentIndex] else null
                    playlistTrackIds.clear(); playlistTrackIds.addAll(ids)
                    if (prevId != null) { val newIdx = playlistTrackIds.indexOf(prevId); if (newIdx != -1) currentIndex = newIdx else { currentIndex = 0; isPrepared = false } }
                    else { currentIndex = 0; isPrepared = false }
                    updateCurrentIndexInPrefs()
                    if (playlistTrackIds.isNotEmpty()) { loadPropertiesForCurrentIndex(); if (!isPrepared) { stopInternal(false); prepareIfNeeded() } }
                    else { currentIndex = -1; stopInternal() }
                    updatePlaybackState(if (playlistTrackIds.isEmpty()) PlaybackStateCompat.STATE_STOPPED else PlaybackStateCompat.STATE_PAUSED)
                }
            }
            ACTION_SKIP_TO_INDEX -> {
                isSwitchArmed = false; updateSwitchArmedStateInPrefs(false)
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistTrackIds.indices) {
                    stopInternal(false); currentIndex = index; isPrepared = false; updateCurrentIndexInPrefs(); loadPropertiesForCurrentIndex()
                    if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                    if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                    if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                    if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                    if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                    if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                    if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                    hasFiredSfxForCurrentTrack = false; playInternal(false)
                }
            }
            ACTION_PREPARE_INDEX -> {
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistTrackIds.indices) {
                    if (currentIndex != index || !isPrepared || lastLoadedTrackId != playlistTrackIds[index]) {
                        stopInternal(false); currentIndex = index; isPrepared = false; updateCurrentIndexInPrefs(); loadPropertiesForCurrentIndex()
                        if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                        if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                        if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                        if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                        if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                        if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                        if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                        hasFiredSfxForCurrentTrack = false; prepareIfNeeded(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    }
                }
            }
            ACTION_UPDATE_CURRENT_TRACK_PROPS -> {
                if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                if (intent.hasExtra(EXTRA_VOLUME)) {
                    currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                    val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                    if (prefs.getBoolean("network_play_enabled", false)) {
                        sendCameraCommand("SET_VOLUME::${currentVolume}")
                        syncMasterVolumeToReceiver()
                    }
                }
                player?.let {
                    try { it.isLooping = currentIsLooping && currentEndMs == null } catch (_: Exception) {}
                    val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                    if (prefs.getBoolean("mute_phone_audio", false)) it.setVolume(0f, 0f) else it.setVolume(currentVolume, currentVolume)
                }
            }
            ACTION_PLAY_PAUSE -> { if (isSwitchArmed) session.controller.transportControls.play() else if (session.controller.playbackState.state == PlaybackStateCompat.STATE_PLAYING) session.controller.transportControls.pause() else session.controller.transportControls.play() }
            ACTION_PLAY -> session.controller.transportControls.play()
            ACTION_PAUSE -> session.controller.transportControls.pause()
            ACTION_PAUSE_ONLY -> pauseInternal(withFade = true, autoQueue = false)
            ACTION_STOP -> session.controller.transportControls.stop()
            ACTION_NEXT -> session.controller.transportControls.skipToNext()
            ACTION_PREV -> session.controller.transportControls.skipToPrevious()
            ACTION_SEEK_TO -> { val pos = intent.getLongExtra(EXTRA_POSITION_MS, -1L); if (pos != -1L) seekInternal(pos) }
            ACTION_VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            ACTION_VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
            ACTION_FIRE_SFX -> { val uri = intent.getStringExtra(EXTRA_URI_STRING); val vol = intent.getFloatExtra(EXTRA_VOLUME, 1.0f); duckMusic(); fireSfx(uri, vol) { unduckMusic() } }
            ACTION_START_CAMERA_STREAM -> intent.getStringExtra("extra_host")?.let { startStreamInBackground(it) }
            ACTION_STOP_CAMERA_STREAM -> stopStreamInBackground()
            ACTION_UPDATE_CAMERA_SETTINGS -> streamingManager?.let { it.manualRotation = CameraStateStore.manualRotation }
        }
        
        // Ensure startForeground is ALWAYS called to satisfy ForegroundServiceDidNotStartInTimeException,
        // especially since MainActivity uses startForegroundService for almost everything.
        updateForegroundType(streamState == StreamState.STREAMING)
        
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        contentResolver.unregisterContentObserver(volumeObserver)
        orientationEventListener?.disable(); unregisterReceiver(duckingReceiver)
        positionUpdateHandler.removeCallbacks(positionUpdater); handler.removeCallbacksAndMessages(null)
        volumeAnimator?.cancel(); releasePlayer()
        activeSfxPlayers.forEach { try { it.release() } catch(_: Exception) {} }; activeSfxPlayers.clear()
        session.isActive = false; session.release(); stopStreamInBackground(); cameraExecutor.shutdown()
    }

    private fun resetVolumeState(resetPlayerVolume: Boolean = true) {
        duckingRunnable?.let { handler.removeCallbacks(it) }; duckingRunnable = null; currentFadedVolume = -1f; volumeAnimator?.cancel()
        if (resetPlayerVolume) {
            val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (p.getBoolean("mute_phone_audio", false)) player?.setVolume(0f,0f) else player?.setVolume(currentVolume, currentVolume)
        }
    }

    private fun startVolumeFade(targetVol: Float, durationMs: Long, onComplete: (() -> Unit)? = null) {
        volumeAnimator?.cancel(); duckingRunnable?.let { handler.removeCallbacks(it) }
        val startVol = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
        if (durationMs <= 0L) { currentFadedVolume = targetVol; try { player?.setVolume(targetVol, targetVol) } catch (_: Exception) {}; onComplete?.invoke(); return }
        val startTime = android.os.SystemClock.elapsedRealtime()
        duckingRunnable = object : Runnable {
            override fun run() {
                val elapsed = android.os.SystemClock.elapsedRealtime() - startTime
                val fraction = (elapsed.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                currentFadedVolume = startVol + (targetVol - startVol) * fraction
                val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                if (!p.getBoolean("mute_phone_audio", false)) { try { player?.setVolume(currentFadedVolume, currentFadedVolume) } catch (_: Exception) {} }
                if (fraction < 1f) handler.postDelayed(this, 16L) else onComplete?.invoke()
            }
        }
        handler.post(duckingRunnable!!)
    }

    private fun duckMusic() {
        if (player?.isPlaying == true) {
            val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            startVolumeFade(currentVolume * p.getFloat("ducking_volume", 0.2f), p.getInt("ducking_speed_ms", 1200).toLong())
        }
    }

    private fun unduckMusic(onComplete: (() -> Unit)? = null) {
        if (player?.isPlaying == true) startVolumeFade(currentVolume, 3000L) { currentFadedVolume = -1f; onComplete?.invoke() }
        else { currentFadedVolume = -1f; onComplete?.invoke() }
    }

    private fun ensurePlayer(): Boolean {
        if (player == null) {
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setOnCompletionListener { handleTrackCompletion() }
                setOnErrorListener { _, _, _ -> updatePlaybackState(PlaybackStateCompat.STATE_ERROR); true }
            }
        }
        return true
    }

    private fun handleTrackCompletion() {
        handler.removeCallbacks(endTrimChecker); hasFiredSfxForCurrentTrack = false
        if (currentIsLooping) { player?.seekTo(currentStartMs.toInt()); player?.start(); scheduleEndTrimCheck() }
        else nextInternal(currentRunThrough || isGlobalRunThroughEnabled)
    }

    private fun prepareIfNeeded(): Boolean {
        if (playlistTrackIds.isEmpty()) return false
        val trackId = playlistTrackIds[currentIndex.coerceIn(playlistTrackIds.indices)]
        val uri = currentTrackUri ?: return false
        if (uri.scheme == "maestrotap") { isPrepared = true; lastLoadedTrackId = trackId; updateMetadataFor(trackId); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED); return true }
        ensurePlayer(); val p = player ?: return false
        if (isPrepared && lastLoadedTrackId == trackId) {
            val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (pr.getBoolean("mute_phone_audio", false)) p.setVolume(0f,0f) else p.setVolume(currentVolume, currentVolume)
            return true
        }
        return try {
            p.reset(); p.setDataSource(applicationContext, uri); p.prepare()
            isPrepared = true; lastLoadedTrackId = trackId; updateMetadataFor(trackId); p.seekTo(currentStartMs.toInt())
            val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (pr.getBoolean("mute_phone_audio", false)) p.setVolume(0f,0f) else p.setVolume(currentVolume, currentVolume)
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED); true
        } catch (_: Exception) { isPrepared = false; updatePlaybackState(PlaybackStateCompat.STATE_ERROR); false }
    }

    private fun scheduleEndTrimCheck() {
        if (currentTrackUri?.scheme == "maestrotap") return
        handler.removeCallbacks(endTrimChecker)
        currentEndMs?.let { endMs ->
            player?.let { if (it.isPlaying) { val cur = try { it.currentPosition.toLong() } catch (_: Exception) { -1L }; if (cur >= 0 && cur < endMs) handler.postDelayed(endTrimChecker, (endMs - cur).coerceIn(50L, 1000L)) } }
        }
    }

    private fun updateMetadataFor(trackId: String) { session.setMetadata(MediaMetadataCompat.Builder().putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTrackTitle).build()) }
    private fun requestFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) { val afr = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {}.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build(); focusReq = afr; audioMgr.requestAudioFocus(afr) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
        else { @Suppress("DEPRECATION") (audioMgr.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) }
    }
    private fun getAndroidId(): String = android.provider.Settings.Secure.getString(applicationContext.contentResolver, android.provider.Settings.Secure.ANDROID_ID)

    private fun sendCameraCommand(command: String, targetId: Int = 0) {
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val finalCommand = if (targetId > 0) "${command}_$targetId" else command
            val message = "$finalCommand::${getAndroidId()}"
            com.maestrotap.app.camera.CameraStateStore.sendCommand(finalCommand)
            var socket: java.net.DatagramSocket? = null
            try {
                socket = java.net.DatagramSocket(); socket.broadcast = true; val data = message.toByteArray()
                socket.send(java.net.DatagramPacket(data, data.size, java.net.InetAddress.getByName("255.255.255.255"), 9999))
                val host = com.maestrotap.app.camera.CameraStateStore.scannedHost
                if (host != null && host != "127.0.0.1") {
                    try { val tcp = java.net.Socket(); tcp.connect(java.net.InetSocketAddress(host, 10000), 500); tcp.getOutputStream().write(data); tcp.close() }
                    catch (_: Exception) { socket.send(java.net.DatagramPacket(data, data.size, java.net.InetAddress.getByName(host), 9999)) }
                }
            } catch (_: Exception) {} finally { socket?.close() }
        }
    }

    private fun executeMediaCue(uri: Uri) {
        val host = uri.host ?: return; val paths = uri.pathSegments; if (paths.size < 2) return
        val cueAction = paths[0].uppercase(); val tid = paths[1].toIntOrNull() ?: 0
        if (host == "camera") {
            if (cueAction == "START") {
                // CRITICAL: Clear any active images/videos on the receiver first
                sendCameraCommand("STOP_ALL", 0)
                // Also stop local stream to force a clean reconnect
                stopStreamInBackground()

                // Wait 500ms for receiver to clear and network to settle before firing camera
                handler.postDelayed({
                    sendCameraCommand("START_CAMERA", tid)
                    lastCameraTargetId = tid
                }, 500)
            } else {
                sendCameraCommand("STOP_CAMERA", tid)
                stopStreamInBackground()
                if (tid == 0 || tid == lastCameraTargetId) lastCameraTargetId = -1
            }
        }
        else {
            // For Image/Video, stop other types first to ensure clean handover
            if (cueAction == "START") {
                sendCameraCommand("STOP_ALL", 0)
                // Wait 300ms before starting new media to ensure clean handover
                handler.postDelayed({
                    sendCameraCommand("${cueAction}_${host.uppercase()}", tid)
                }, 300)
            } else {
                sendCameraCommand("${cueAction}_${host.uppercase()}", tid)
            }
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
                currentLinkNext = trackData.linkNext
                currentLinkDelayMs = trackData.linkDelayMs
                hasFiredSfxForCurrentTrack = false
            } else {
                currentTrackUri = null; currentTrackTitle = "Missing Track"; currentStartMs = 0L; currentEndMs = null; currentLinkNext = false; currentLinkDelayMs = 0L; isPrepared = false
            }
        }
    }

    private fun updateCurrentIndexInPrefs() { getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_track_index", currentIndex).apply() }

    private fun playInternal(withFade: Boolean) {
        if (!prepareIfNeeded() || !requestFocus()) return
        volumeAnimator?.cancel(); isFadingOut = false
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false) && currentTrackUri?.scheme != "maestrotap") {
            syncMasterVolumeToReceiver()
            sendCameraCommand("SET_VOLUME::${currentVolume}")
            sendCameraCommand("PLAY_AUDIO::$currentTrackTitle")
        }
        if (currentTrackUri?.scheme == "maestrotap") { executeMediaCue(currentTrackUri!!); if (currentLinkNext) { if (currentLinkDelayMs > 0) handler.postDelayed({ nextInternal(true) }, currentLinkDelayMs) else nextInternal(true) } else if (currentRunThrough || isGlobalRunThroughEnabled) nextInternal(true) else nextInternal(false); return }
        player?.let { if (prefs.getBoolean("mute_phone_audio", false)) it.setVolume(0f, 0f) else if (currentFadedVolume < 0f) it.setVolume(currentVolume, currentVolume); it.start(); updatePlaybackState(PlaybackStateCompat.STATE_PLAYING); scheduleEndTrimCheck(); positionUpdateHandler.removeCallbacks(positionUpdater); positionUpdateHandler.post(positionUpdater) }
    }

    private fun pauseInternal(withFade: Boolean, autoQueue: Boolean) {
        handler.removeCallbacks(endTrimChecker); positionUpdateHandler.removeCallbacks(positionUpdater)
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        
        val fading = withFade && fadeDurationMillis > 100
        
        if (prefs.getBoolean("network_play_enabled", false)) {
            if (!fading) {
                sendCameraCommand("PAUSE_AUDIO")
            }
            // If fading, startFadeOut will send FADE_OUT_AUDIO
        }
        
        val shouldAutoQueue = autoQueue && !currentPauseAndHold
        player?.let { p ->
            if (p.isPlaying) {
                if (fading) {
                    startFadeOut {
                        try { p.pause() } catch (_: Exception) {}
                        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                        currentFadedVolume = -1f
                        if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) {
                            nextInternal(false)
                        }
                    }
                } else {
                    try { p.pause() } catch (_: Exception) {}
                    updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    currentFadedVolume = -1f
                    if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) {
                        nextInternal(false)
                    }
                }
            }
        }
    }

    private fun stopInternal(stopCamera: Boolean = true) {
        handler.removeCallbacks(endTrimChecker); positionUpdateHandler.removeCallbacks(positionUpdater)
        if (getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("network_play_enabled", false)) sendCameraCommand("STOP_AUDIO")
        if (stopCamera) { stopStreamInBackground(); sendCameraCommand("STOP_CAMERA", 0); lastCameraTargetId = -1 }
        try { player?.let { if (it.isPlaying || isPrepared) it.stop() } } catch (_: Exception) {}
        activeSfxPlayers.forEach { try { it.stop(); it.release() } catch(_: Exception) {} }; activeSfxPlayers.clear()
        isPrepared = false; updatePlaybackState(PlaybackStateCompat.STATE_STOPPED); if (stopCamera) stopStreamInBackground()
    }

    private fun seekInternal(pos: Long) {
        player?.let {
            it.seekTo(pos.toInt())
            if (it.isPlaying) scheduleEndTrimCheck()
        }
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) {
            sendCameraCommand("SEEK_AUDIO::${pos / 1000.0f}")
            if (player?.isPlaying == false) {
                sendCameraCommand("PAUSE_AUDIO::INSTANT")
            }
        }
    }

    private fun startFadeOut(onFadeComplete: () -> Unit) {
        volumeAnimator?.cancel(); isFadingOut = true
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) sendCameraCommand("FADE_OUT_AUDIO::${fadeDurationMillis/1000.0f}")
        player?.let {
            val start = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
            volumeAnimator = ValueAnimator.ofFloat(start, 0f).apply { duration = fadeDurationMillis; interpolator = LinearInterpolator(); addUpdateListener { try { val v = it.animatedValue as Float; currentFadedVolume = v; if (!prefs.getBoolean("mute_phone_audio", false)) player?.setVolume(v, v) } catch (_: Exception) {} }; addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(a: android.animation.Animator) { isFadingOut = false; onFadeComplete() } }) }
            volumeAnimator?.start()
        }
    }

    private fun nextInternal(autoStart: Boolean) { if (playlistTrackIds.isEmpty()) return; if (!advanceIndex(1)) { stopInternal(true); return }; releasePlayer(); loadPropertiesForCurrentIndex(); resetVolumeState(); if (autoStart) playInternal(false) else { prepareIfNeeded(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED) } }
    private fun prevInternal(autoStart: Boolean) { if (playlistTrackIds.isEmpty()) return; if (!advanceIndex(-1)) { stopInternal(true); return }; releasePlayer(); loadPropertiesForCurrentIndex(); resetVolumeState(); if (autoStart) playInternal(false) else { prepareIfNeeded(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED) } }
    private fun loadInitialSettingsFromPrefs() { val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE); fadeDurationMillis = (p.getFloat("fade_duration_s", 3.0f) * 1000).toLong().coerceAtLeast(100L); loadPropertiesForCurrentIndex() }
    private fun advanceIndex(delta: Int): Boolean { val n = currentIndex + delta; return if (n in playlistTrackIds.indices) { currentIndex = n; updateCurrentIndexInPrefs(); true } else false }
    private fun releasePlayer() { try { player?.let { if (it.isPlaying) it.stop(); it.release() } } catch (_: Exception) {}; player = null; isPrepared = false; lastLoadedTrackId = null }
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        // If not playing and not streaming, stop the service and remove notification
        val isPlaying = session.controller.playbackState.state == PlaybackStateCompat.STATE_PLAYING
        val isStreaming = streamState == StreamState.STREAMING
        if (!isPlaying && !isStreaming) {
            stopSelf()
        }
    }

    private fun updatePlaybackState(state: Int) {
        val actions = PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO
        session.setPlaybackState(PlaybackStateCompat.Builder().setActions(actions).setState(state, player?.currentPosition?.toLong() ?: 0L, 1.0f).build())
        localBroadcastManager.sendBroadcast(Intent(ACTION_PLAYBACK_STATE_CHANGED).putExtra(EXTRA_PLAYBACK_STATE, state).putExtra("extra_track_title", currentTrackTitle).putExtra("extra_track_id", lastLoadedTrackId))
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_playback_state", state).apply()
        
        updateForegroundType(streamState == StreamState.STREAMING)
    }

    private fun updateForegroundType(active: Boolean) {
        val notification = buildNotification()
        val isPlaying = session.controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING
        val hasCam = ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
        
        var type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        if (active && hasCam && Build.VERSION.SDK_INT >= 34) {
            type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        }

        // ALWAYS call startForeground to satisfy the OS requirement for ForegroundServiceDidNotStartInTimeException
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                try {
                    startForeground(NOTIF_ID, notification, type)
                } catch (e: Exception) {
                    // Fallback to media playback only if combined type fails
                    try { startForeground(NOTIF_ID, notification, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) } catch (_: Throwable) {}
                }
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Failed to start foreground", e)
        }

        // Only detach if NOT playing AND NOT streaming
        if (!isPlaying && !active) {
            // If paused and not streaming, we "detach" it so it's swipeable, but only after we've satisfied the OS
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_DETACH)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(false)
            }
            // Re-notify to ensure the notification remains as a non-foreground one
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val isP = session.controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING
        val ppA = NotificationCompat.Action(if (isP) R.drawable.ic_pause_notif else R.drawable.ic_play_notif, if (isP) "Pause" else "Play", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY_PAUSE))
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID).setContentTitle("Maestro Tap").setContentText(currentTrackTitle).setSmallIcon(R.mipmap.ic_launcher).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).addAction(ppA).setStyle(androidx.media.app.NotificationCompat.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0)).setOngoing(isP).build()
    }

    private fun createNotificationChannelIfNeeded() { 
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) nm.createNotificationChannel(NotificationChannel(NOTIF_CHANNEL_ID, "MaestroTap Playback", NotificationManager.IMPORTANCE_LOW))
    }

    private fun fireSfx(uri: String?, vol: Float, onC: (() -> Unit)? = null) {
        if (uri == null) { onC?.invoke(); return }
        val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (pr.getBoolean("network_play_enabled", false)) sendCameraCommand("PLAY_SFX::${getUriLabel(Uri.parse(uri))}")
        try {
            val sfx = MediaPlayer().apply { setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()); setDataSource(applicationContext, Uri.parse(uri)); val fv = if (pr.getBoolean("mute_phone_audio", false)) 0f else vol; setVolume(fv, fv); setLooping(false); setOnPreparedListener { it.start() }; setOnCompletionListener { activeSfxPlayers.remove(it); it.release(); onC?.invoke() }; setOnErrorListener { mp, _, _ -> activeSfxPlayers.remove(mp); mp.release(); onC?.invoke(); true } }
            activeSfxPlayers.add(sfx); sfx.prepareAsync()
        } catch (_: Exception) { onC?.invoke() }
    }

    private fun adjustVolume(dir: Int) { 
        audioMgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        syncMasterVolumeToReceiver()
    }
}