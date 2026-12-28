package com.maestrotap.app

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
import android.media.SoundPool
import android.net.wifi.WifiManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.media.session.MediaButtonReceiver
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.core.content.ContextCompat
import com.maestrotap.app.loadTracks
import com.maestrotap.app.getUriLabel

import kotlinx.coroutines.*
import androidx.lifecycle.lifecycleScope

import androidx.lifecycle.LifecycleService
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.lifecycle.ProcessCameraProvider
import com.maestrotap.app.camera.StreamingClient
import com.maestrotap.app.camera.StreamingManager
import com.maestrotap.app.camera.CameraStateStore
import java.util.concurrent.Executors
import java.io.File
import java.io.FileInputStream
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
        const val EXTRA_PAIRED_SFX_URIS = "EXTRA_PAIRED_SFX_URIS"
        const val EXTRA_PAIRED_SFX_VOLUMES = "EXTRA_PAIRED_SFX_VOLUMES"
        const val EXTRA_LINK_NEXT = "EXTRA_LINK_NEXT"
        const val EXTRA_LINK_DELAY_MS = "EXTRA_LINK_DELAY_MS"

        const val ACTION_PLAYBACK_STATE_CHANGED = "com.maestrotap.app.action.PLAYBACK_STATE_CHANGED"
        const val ACTION_PLAYBACK_POSITION_CHANGED = "com.maestrotap.app.action.PLAYBACK_POSITION_CHANGED"
        const val ACTION_REQUEST_PLAYBACK_STATE = "com.maestrotap.app.action.REQUEST_PLAYBACK_STATE"
        const val EXTRA_PLAYBACK_STATE = "extra_playback_state"
        const val EXTRA_PLAYBACK_POSITION = "extra_playback_position"
        const val EXTRA_TRACK_INDEX = "extra_track_index"

        private const val NOTIF_CHANNEL_ID = "maestrotap_playback"
        private const val NOTIF_ID = 1001
        private const val TAG = "MusicService"
    }

    private lateinit var audioMgr: AudioManager
    private lateinit var session: MediaSessionCompat
    private var player: MediaPlayer? = null
    private var playerNext: MediaPlayer? = null
    private var isNextPrepared = false
    private var nextTrackId: String? = null
    private var nextStartMs: Long = 0
    private var nextVolume: Float = 1.0f
    private val playlistTrackIds = mutableListOf<String>()
    private var tracksCache = java.util.concurrent.ConcurrentHashMap<String, Track>()
    
    private var currentIndex = 0
    private var currentStartMs: Long = 0
    private var currentEndMs: Long? = null
    private var currentIsLooping: Boolean = false
    private var currentRunThrough: Boolean = false
    private var currentPauseAndHold: Boolean = false
    private var currentVolume: Float = 1.0f
    private var previousVolume: Float = 1.0f
    private var currentPairedSfxUri: String? = null
    private var currentPairedSfxUris = mutableListOf<String>()
    private var currentPairedSfxVolumes = mutableListOf<Float>()
    private var currentTrackTitle: String = "No track"
    private var currentTrackUri: Uri? = null
    private var currentLinkNext = false
    private var currentLinkDelayMs = 0L
    private var nextPairedSfxIndex = 0

    private var talkOverBedPlayer: MediaPlayer? = null
    private var talkOverBedVolume: Float = 1.0f
    private var talkOverBedIndex: Int = -1
    private var lastTransitionTime: Long = 0
    private var lastVoiceOverIndex: Int = -1
    private var lastPlayedVoIndex: Int = -1
    private var lastPlayTime: Long = 0

    private var soundPool: SoundPool? = null
    private val activeSoundPoolStreams = java.util.Collections.synchronizedSet(mutableSetOf<Int>())
    private val sfxMap = java.util.concurrent.ConcurrentHashMap<String, Int>() 
    private val sfxDurationMap = java.util.concurrent.ConcurrentHashMap<String, Long>() 
    private val sfxLabelMap = java.util.concurrent.ConcurrentHashMap<String, String>() 
    private val activeSfxPlayers = java.util.Collections.synchronizedList(mutableListOf<MediaPlayer>())
    private val preArmedPlayers = java.util.concurrent.ConcurrentHashMap<String, MediaPlayer>()
    
    private var fadeDurationMillis: Long = 3000L
    private var isPrepared = false
    private var lastLoadedTrackId: String? = null
    private var focusReq: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private val positionUpdateHandler = Handler(Looper.getMainLooper())
    private var duckingVolume: Float = 0.2f
    private var duckingSpeedMs: Long = 400L 

    private var isSwitchArmed = false
    private var isGlobalRunThroughEnabled = false
    private var lastCameraTargetId: Int = -1 
    private var isFadingOut = false
    private var currentFadedVolume: Float = -1f
    @Volatile private var playbackEpoch = 0L
    @Volatile private var isStopPending = false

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

    private val loadedSfxIds = java.util.concurrent.ConcurrentHashMap<Int, Boolean>()
    private var volumeRampJob: Job? = null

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
        return lifecycleScope.launch {
            synchronized(this@MusicService) {
                if (streamState != StreamState.IDLE) return@launch
                streamState = StreamState.CONNECTING
                CameraStateStore.isStreamConnecting = true
            }
            if (cameraProvider == null) {
                setupCameraProvider()
                // Let the scheduled attempt pass the state gate. Leaving the
                // service in CONNECTING here made the first cue stall forever.
                synchronized(this@MusicService) { streamState = StreamState.IDLE }
                CameraStateStore.isStreamConnecting = false
                handler.postDelayed({ startStreamInBackground(host) }, 500L)
                return@launch
            }
            val client = StreamingClient(applicationContext)
            try {
                val token = com.maestrotap.app.camera.CameraStateStore.sessionToken
                    ?: throw SecurityException("Receiver has not been paired by QR code")
                client.connect(host, 8888, token)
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
                    CameraStateStore.isStreamConnecting = false
                    CameraStateStore.isStreaming = true
                }
                updateForegroundType(true)
            } catch (e: Exception) {
                client.disconnect()
                synchronized(this@MusicService) { streamState = StreamState.IDLE }
                CameraStateStore.isStreamConnecting = false
                CameraStateStore.isStreaming = false
                Log.e(TAG, "Automated camera stream failed", e)
            }
        }
    }

    private fun stopStream(updateForeground: Boolean = true) {
        synchronized(this) {
            if (streamState == StreamState.IDLE || streamState == StreamState.STOPPING) return
            streamState = StreamState.STOPPING
        }
        streamingManager?.stopRecording()
        imageAnalysis.clearAnalyzer()
        try { cameraProvider?.unbindAll(); cameraProvider = null } catch (_: Exception) {}
        streamingManager = null
        synchronized(this) { streamState = StreamState.IDLE }
        CameraStateStore.isStreamConnecting = false
        CameraStateStore.isStreaming = false
        if (updateForeground) {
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
        duckingSpeedMs = prefs.getInt("ducking_speed_ms", 400).toLong()
    }

    private fun refreshCache() {
        try {
            val all = applicationContext.loadTracks()
            val newCache = java.util.concurrent.ConcurrentHashMap<String, Track>()
            all.forEach { it?.let { newCache[it.id] = it } }
            tracksCache = newCache
        } catch (e: Exception) { Log.e(TAG, "Error refreshing cache", e) }
    }

    private var lastPlaybackPositionSaveMs = 0L

    private val positionUpdater = object : Runnable {
        override fun run() {
            player?.let {
                if (it.isPlaying) {
                    try {
                        val currentPosition = it.currentPosition.toLong()
                        val now = android.os.SystemClock.elapsedRealtime()
                        // MediaSession extrapolates position from this timestamp and
                        // playback speed, so there is no need to recreate the service
                        // notification and write preferences twice every second.
                        session.setPlaybackState(
                            PlaybackStateCompat.Builder()
                                .setActions(playbackActions())
                                .setState(PlaybackStateCompat.STATE_PLAYING, currentPosition, 1.0f)
                                .build()
                        )
                        broadcastPlaybackPosition(currentPosition)
                        if (now - lastPlaybackPositionSaveMs >= 5_000L) {
                            getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                                .edit().putLong("current_playback_pos_ms", currentPosition).apply()
                            lastPlaybackPositionSaveMs = now
                        }
                    } catch (_: Exception) {}
                }
                positionUpdateHandler.postDelayed(this, 1_000)
            }
        }
    }

    private val endTrimChecker = object : Runnable {
        override fun run() {
            player?.let {
                currentEndMs?.let { endMs ->
                    if (it.isPlaying && !isFadingOut) {
                        val currentPos = try { it.currentPosition.toLong() } catch (_: Exception) { -1L }
                        if (currentPos >= endMs) {
                            Log.d(TAG, "endTrimChecker: End trim reached at $currentPos (target $endMs). Calling completion.")
                            handleTrackCompletion()
                        }
                        else handler.postDelayed(this, (endMs - currentPos).coerceIn(10L, 500L))
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        com.maestrotap.app.camera.CameraStateStore.init(this)
        localBroadcastManager = LocalBroadcastManager.getInstance(this)
        audioMgr = getSystemService(AUDIO_SERVICE) as AudioManager
        
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        soundPool = SoundPool.Builder()
            .setMaxStreams(10)
            .setAudioAttributes(audioAttributes)
            .build()
        soundPool?.setOnLoadCompleteListener { _, sampleId, status ->
            if (status == 0) loadedSfxIds[sampleId] = true
        }

        contentResolver.registerContentObserver(android.provider.Settings.System.CONTENT_URI, true, volumeObserver)
        
        refreshCache(); loadDuckingSettings()
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            duckingReceiver,
            android.content.IntentFilter(ACTION_UPDATE_DUCKING_VOL),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
        )
        setupMediaSession(); createNotificationChannelIfNeeded()
        updateForegroundType(false); updatePlaybackState(PlaybackStateCompat.STATE_NONE)
        setupCameraProvider(); setupOrientationListener(); startNetworkCommandListener()
    }

    private fun preloadSfx(uriStr: String?) {
        if (uriStr == null) return
        
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!sfxLabelMap.containsKey(uriStr)) {
                    val uri = Uri.parse(uriStr)
                    sfxLabelMap[uriStr] = getUriLabel(uri)
                    sfxDurationMap[uriStr] = getTrackDuration(uriStr)
                    
                    val duration = sfxDurationMap[uriStr] ?: 0L
                    if (duration in 1..8000L && !sfxMap.containsKey(uriStr)) {
                        try {
                            val afd = contentResolver.openAssetFileDescriptor(uri, "r")
                            if (afd != null) {
                                val pool = soundPool
                                if (pool != null) {
                                    if (Build.VERSION.SDK_INT >= 29) {
                                        afd.use {
                                            val sampleId = pool.load(it, 1)
                                            if (sampleId != -1) sfxMap[uriStr] = sampleId
                                        }
                                    } else {
                                        // On Android 9 and lower, let SoundPool close the AssetFileDescriptor
                                        val sampleId = pool.load(afd, 1)
                                        if (sampleId != -1) sfxMap[uriStr] = sampleId
                                    }
                                } else {
                                    afd.close()
                                }
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "SoundPool load failed for $uriStr: ${e.message}")
                        }
                    }
                }
            } catch (_: Exception) {}
        }

        // Use the map to synchronize pre-arming to prevent race conditions and leaks
        if (!preArmedPlayers.containsKey(uriStr)) {
            lifecycleScope.launch(Dispatchers.Main) {
                // Double check inside the main thread coroutine
                if (preArmedPlayers.containsKey(uriStr)) return@launch
                
                try {
                    val mp = MediaPlayer()
                    // Store immediately to prevent GC
                    preArmedPlayers[uriStr] = mp
                    
                    Log.d(TAG, "Pre-arming MediaPlayer for SFX: $uriStr")
                    mp.setDataSourceSafe(applicationContext, Uri.parse(uriStr))
                    val attrs = AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                    mp.setAudioAttributes(attrs)
                    
                    mp.setOnPreparedListener { 
                        Log.d(TAG, "SFX Pre-armed and READY: $uriStr")
                    }
                    mp.setOnErrorListener { player, what, extra ->
                        Log.e(TAG, "Pre-arm Error for $uriStr: what=$what, extra=$extra")
                        preArmedPlayers.remove(uriStr)
                        try { player.release() } catch (_: Exception) {}
                        true
                    }
                    mp.prepareAsync()
                } catch (e: Exception) {
                    Log.e(TAG, "Failed to initiate pre-arm for $uriStr", e)
                    preArmedPlayers.remove(uriStr)
                }
            }
        }
    }


    private var networkListenerSocket: java.net.DatagramSocket? = null
    private var commandMulticastLock: WifiManager.MulticastLock? = null
    private fun startNetworkCommandListener(): Job {
        return lifecycleScope.launch(Dispatchers.IO) {
            try {
                val wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
                commandMulticastLock = wifiManager.createMulticastLock("maestrotap-command-listener").apply {
                    setReferenceCounted(false)
                    acquire()
                }
                networkListenerSocket = java.net.DatagramSocket(null).apply {
                    reuseAddress = true
                    bind(java.net.InetSocketAddress(9999))
                }
                val buffer = ByteArray(1024)
                val packet = java.net.DatagramPacket(buffer, buffer.size)
                while (isActive) {
                    networkListenerSocket?.receive(packet)
                    val envelope = String(packet.data, 0, packet.length).trim()
                    val token = com.maestrotap.app.camera.CameraStateStore.sessionToken ?: continue
                    val fullMessage = com.maestrotap.app.camera.StagecastSecurity.verify(token, envelope) ?: continue
                    val parts = fullMessage.split("::")
                    val command = parts[0]
                    val senderId = if (parts.size > 1) parts[1] else null
                    if (senderId != null && senderId == getSenderId()) continue
                    com.maestrotap.app.camera.CameraStateStore.sendCommand(command)
                    val myCamId = com.maestrotap.app.camera.CameraStateStore.cameraId
                    val targetIdSuffix = if (myCamId > 0) "_$myCamId" else ""
                    if (command == "START_CAMERA$targetIdSuffix" || command == "START_CAMERA") {
                        val host = com.maestrotap.app.camera.CameraStateStore.scannedHost
                        if (host != null) {
                            // Give the active camera screen first refusal. It already owns
                            // CameraX and can start without rebinding the camera. The service
                            // is only the fallback when no foreground camera UI responds.
                            handler.postDelayed({
                                if (streamState == StreamState.IDLE &&
                                    !CameraStateStore.isStreaming &&
                                    !CameraStateStore.isStreamConnecting) {
                                    startStreamInBackground(host)
                                }
                            }, 750L)
                        }
                    } else if (command == "STOP_CAMERA$targetIdSuffix" || command == "STOP_CAMERA") {
                        handler.post { stopStream(updateForeground = true) }
                    }
                }
            } catch (e: Exception) {
                if (isActive) Log.e(TAG, "Camera command listener stopped", e)
            } finally {
                try { commandMulticastLock?.release() } catch (_: Exception) {}
                commandMulticastLock = null
            }
        }
    }

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> Log.d(TAG, "AudioFocus LOSS (-1).")
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Log.d(TAG, "AudioFocus LOSS_TRANSIENT.")
            AudioManager.AUDIOFOCUS_GAIN -> Log.d(TAG, "AudioFocus regained.")
        }
    }

    private fun setupMediaSession() {
        session = MediaSessionCompat(this, "MaestroTapSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    val now = System.currentTimeMillis()
                    if (now - lastPlayTime < 400L) return
                    lastPlayTime = now

                    beginPlaybackRequest()

                    Log.d(TAG, "onPlay: currentTrackTitle=$currentTrackTitle")
                    
                    // Reset SFX firing state when resuming playback
                    if (isFiringSfx) {
                        Log.d(TAG, "onPlay: SFX was firing, resetting state for next pause.")
                        isFiringSfx = false
                    }

                    if (isSwitchArmed) {
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_PERFORM_ARMED_SWITCH).setPackage(packageName))
                    } else if (player?.isPlaying == true && currentLinkNext) {
                        val hasNext = (currentIndex + 1) in playlistTrackIds.indices
                        if (hasNext) {
                            if (currentPairedSfxUris.isNotEmpty()) moveCurrentTrackToTalkOver()
                            else moveCurrentTrackToBackgroundAndPlayNext()
                        } else {
                            if (currentFadedVolume >= 0f) unduckMusicThreaded()
                            updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                        }
                    } else playInternal(false)
                }
                override fun onPause() {
                    if (currentPairedSfxUris.isNotEmpty() && nextPairedSfxIndex < currentPairedSfxUris.size) {
                        // We are in SFX/VO mode. Pause button acts as a trigger.
                        // We remove the isFiringSfx lock here to allow the user to trigger the NEXT sound
                        // even if the previous one is still finishing (e.g. for overlapping sounds).
                        
                        duckMusicThreaded()
                        if (currentLinkNext) {
                            // AUTO-TRIGGER ALL REMAINING
                            val startIndex = nextPairedSfxIndex
                            nextPairedSfxIndex = currentPairedSfxUris.size
                            
                            fun playSfxAtIndex(idx: Int) {
                                if (idx >= currentPairedSfxUris.size) {
                                    unduckMusicThreaded()
                                    return
                                }
                                val vol = currentPairedSfxVolumes.getOrNull(idx) ?: 1.0f
                                fireSfx(currentPairedSfxUris[idx], vol) {
                                    playSfxAtIndex(idx + 1)
                                }
                            }
                            playSfxAtIndex(startIndex)
                        } else {
                            // MANUAL TRIGGER ONE BY ONE
                            val idx = nextPairedSfxIndex
                            nextPairedSfxIndex++
                            val vol = currentPairedSfxVolumes.getOrNull(idx) ?: 1.0f
                            
                            // We don't want the underlying track to unduck until the sound finishes
                            fireSfx(currentPairedSfxUris[idx], vol) {
                                unduckMusicThreaded()
                            }
                        }
                    } else {
                        // All SFX triggered, or no SFX for this track. 
                        // NOW the pause button will actually pause the background track.
                        if (isFiringSfx) {
                            Log.d(TAG, "onPause: Last SFX still firing. Ignoring pause request for background track safety.")
                            return
                        }
                        nextPairedSfxIndex = 0 // Reset for next time if we actually pause
                        pauseInternal(withFade = true, autoQueue = true)
                    }
                    if (isSwitchArmed) {
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_DISARM_SWITCH).setPackage(packageName))
                    }
                }
                override fun onStop() {
                    // Stop detached/background audio immediately. Only the primary
                    // player is allowed to finish the configured fade.
                    invalidatePendingPlayback()
                    stopAuxiliaryPlayback()
                    if (isStopPending) {
                        // A second press means "stop now"; do not restart the fade.
                        stopInternal()
                    } else if (player?.isPlaying == true) {
                        isStopPending = true
                        // Ensure at least a 1s fade for stop unless the global fade is longer
                        val duration = if (fadeDurationMillis > 1000) fadeDurationMillis else 1000L
                        startFadeOut(duration) { stopInternal() }
                    } else {
                        isStopPending = true
                        stopInternal()
                    }
                }
                override fun onSkipToNext() {
                    cueAdjacentTrack(1)
                }
                override fun onSkipToPrevious() {
                    cueAdjacentTrack(-1)
                }
                override fun onSeekTo(pos: Long) = seekInternal(pos)
                override fun onMediaButtonEvent(mediaButtonIntent: Intent?): Boolean {
                    val keyEvent = if (Build.VERSION.SDK_INT >= 33) mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                                   else @Suppress("DEPRECATION") mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    if (keyEvent != null && keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        when (keyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY, 
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, 
                            android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                                if (player?.isPlaying == true) {
                                    if (isSwitchArmed) onPlay() else onPause()
                                } else onPlay()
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
        if (intent == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        updateForegroundType(streamState == StreamState.STREAMING)
        super.onStartCommand(intent, flags, startId)
        when (intent?.action) {
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
            ACTION_INIT -> { 
                loadInitialSettingsFromPrefs()
                isSwitchArmed = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_switch_armed", false)
                isGlobalRunThroughEnabled = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("is_global_run_through", false)
                syncMasterVolumeToReceiver()
            }
            ACTION_REQUEST_PLAYBACK_STATE -> broadcastPlaybackState(
                session.controller.playbackState?.state ?: PlaybackStateCompat.STATE_NONE
            )
            ACTION_ARM_SWITCH -> {
                isSwitchArmed = true
                updateSwitchArmedStateInPrefs(true)
            }
            ACTION_DISARM_SWITCH -> {
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
            }
            ACTION_SET_FADE_DURATION -> {
                fadeDurationMillis = (intent.getFloatExtra(EXTRA_FADE_SECONDS, 3.0f) * 1000).toLong().coerceAtLeast(100L)
            }
            ACTION_REFRESH_CACHE -> {
                refreshCache()
                loadPropertiesForCurrentIndex()
            }
            ACTION_SET_PLAYLIST -> {
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
                intent.getStringExtra(EXTRA_TRACK_IDS)?.let { joined ->
                    refreshCache()
                    val ids = joined.split(';').map { it.trim() }.filter { it.isNotEmpty() }
                    val prevId = if (currentIndex in playlistTrackIds.indices) playlistTrackIds[currentIndex] else null
                    playlistTrackIds.clear()
                    playlistTrackIds.addAll(ids)
                    if (prevId != null) {
                        val newIdx = playlistTrackIds.indexOf(prevId)
                        if (newIdx != -1) {
                            currentIndex = newIdx
                        } else {
                            currentIndex = 0
                            isPrepared = false
                        }
                    } else {
                        currentIndex = 0
                        isPrepared = false
                    }
                    updateCurrentIndexInPrefs()
                    if (playlistTrackIds.isNotEmpty()) {
                        loadPropertiesForCurrentIndex()
                        if (!isPrepared) {
                            stopInternal(false)
                            prepareIfNeeded()
                        }
                    } else {
                        currentIndex = -1
                        stopInternal()
                    }
                    updatePlaybackState(if (playlistTrackIds.isEmpty()) PlaybackStateCompat.STATE_STOPPED else PlaybackStateCompat.STATE_PAUSED)
                }
            }
            ACTION_SKIP_TO_INDEX -> {
                beginPlaybackRequest()
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistTrackIds.indices) {
                    player?.let { p ->
                        try {
                            if (p.isPlaying) {
                                p.stop()
                            }
                        } catch (e: Exception) {
                            Log.e(TAG, "Error stopping player on ACTION_SKIP_TO_INDEX: ${e.message}")
                        }
                        try {
                            p.release()
                        } catch (e: Exception) {
                            Log.e(TAG, "Error releasing player on ACTION_SKIP_TO_INDEX: ${e.message}")
                        }
                    }
                    player = null

                    try {
                        talkOverBedPlayer?.let {
                            if (it.isPlaying) it.stop()
                            it.release()
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error releasing talkOverBedPlayer on ACTION_SKIP_TO_INDEX: ${e.message}")
                    }
                    talkOverBedPlayer = null

                    try {
                        playerNext?.let {
                            if (it.isPlaying) it.stop()
                            it.release()
                        }
                    } catch (e: Exception) {
                        Log.e(TAG, "Error releasing playerNext on ACTION_SKIP_TO_INDEX: ${e.message}")
                    }
                    playerNext = null
                    isNextPrepared = false
                    nextTrackId = null

                    synchronized(activeSfxPlayers) {
                        activeSfxPlayers.forEach { try { if (it.isPlaying) it.stop(); it.release() } catch (_: Exception) {} }
                        activeSfxPlayers.clear()
                    }
                    isFiringSfx = false

                    currentIndex = index
                    isPrepared = false
                    updateCurrentIndexInPrefs()
                    loadPropertiesForCurrentIndex()
                    if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                    if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                    if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                    if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                    if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                    if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                    if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                    if (intent.hasExtra(EXTRA_PAIRED_SFX_URIS)) {
                        intent.getStringArrayListExtra(EXTRA_PAIRED_SFX_URIS)?.let {
                            currentPairedSfxUris.clear()
                            currentPairedSfxUris.addAll(it)
                        }
                    }
                    nextPairedSfxIndex = 0
                    playInternal(false)
                }
            }
            ACTION_PREPARE_INDEX -> {
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (player?.isPlaying == true) {
                    Log.d(TAG, "Ignoring single-tap prepare while playback is active.")
                } else if (index in playlistTrackIds.indices) {
                    if (currentIndex != index || !isPrepared || lastLoadedTrackId != playlistTrackIds[index]) {
                        stopInternal(false)
                        beginPlaybackRequest()
                        currentIndex = index
                        isPrepared = false
                        updateCurrentIndexInPrefs()
                        loadPropertiesForCurrentIndex()
                        if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                        if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                        if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                        if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                        if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                        if (intent.hasExtra(EXTRA_VOLUME)) currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                        if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                        if (intent.hasExtra(EXTRA_PAIRED_SFX_URIS)) {
                            intent.getStringArrayListExtra(EXTRA_PAIRED_SFX_URIS)?.let {
                                currentPairedSfxUris.clear()
                                currentPairedSfxUris.addAll(it)
                            }
                        }
                        nextPairedSfxIndex = 0
                        prepareIfNeeded()
                        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    }
                }
            }
            ACTION_UPDATE_CURRENT_TRACK_PROPS -> {
                val trackId = if (currentIndex in playlistTrackIds.indices) playlistTrackIds[currentIndex] else null
                
                if (intent.hasExtra(EXTRA_START_MS)) currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                if (intent.hasExtra(EXTRA_END_MS)) currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                if (intent.hasExtra(EXTRA_IS_LOOPING)) currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                if (intent.hasExtra(EXTRA_RUN_THROUGH)) currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                if (intent.hasExtra(EXTRA_PAUSE_AND_HOLD)) currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                if (intent.hasExtra(EXTRA_LINK_NEXT)) currentLinkNext = intent.getBooleanExtra(EXTRA_LINK_NEXT, false)
                if (intent.hasExtra(EXTRA_LINK_DELAY_MS)) currentLinkDelayMs = intent.getLongExtra(EXTRA_LINK_DELAY_MS, 0L)
                if (intent.hasExtra(EXTRA_VOLUME)) {
                    currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                    if (getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("network_play_enabled", false)) {
                        sendCameraCommand("SET_VOLUME::${currentVolume}")
                        syncMasterVolumeToReceiver()
                    }
                }
                
                // ABSOLUTE SFX CLEANUP: Clear EVERYTHING related to SFX if URIs change
                if (intent.hasExtra(EXTRA_PAIRED_SFX_URI) || intent.hasExtra(EXTRA_PAIRED_SFX_URIS)) {
                    Log.d(TAG, "ACTION_UPDATE_CURRENT_TRACK_PROPS: SFX state clearing.")
                    preArmedPlayers.forEach { (_, mp) -> try { mp.release() } catch (_: Exception) {} }
                    preArmedPlayers.clear()
                    
                    // Unload from SoundPool to prevent sample leaks
                    sfxMap.forEach { (_, id) -> soundPool?.unload(id) }
                    sfxMap.clear()
                    sfxDurationMap.clear()
                    loadedSfxIds.clear()
                    
                    isFiringSfx = false
                    nextPairedSfxIndex = 0 
                }

                if (intent.hasExtra(EXTRA_PAIRED_SFX_URI)) currentPairedSfxUri = intent.getStringExtra(EXTRA_PAIRED_SFX_URI)
                if (intent.hasExtra(EXTRA_PAIRED_SFX_URIS)) {
                    intent.getStringArrayListExtra(EXTRA_PAIRED_SFX_URIS)?.let {
                        Log.d(TAG, "ACTION_UPDATE_CURRENT_TRACK_PROPS: Setting new SFX list, size=${it.size}")
                        currentPairedSfxUris.clear()
                        currentPairedSfxUris.addAll(it)
                        it.forEach { u -> preloadSfx(u) }
                    }
                }
                
                // Update the cache so subsequent reloads (like looping) use the new data
                if (trackId != null) {
                    tracksCache[trackId]?.let { t ->
                        val updated = t.copy(
                            startMs = currentStartMs,
                            endMs = currentEndMs,
                            isLooping = currentIsLooping,
                            runThrough = currentRunThrough,
                            pauseAndHold = currentPauseAndHold,
                            volume = currentVolume,
                            linkNext = currentLinkNext,
                            linkDelayMs = currentLinkDelayMs,
                            pairedSfxUri = currentPairedSfxUri,
                            pairedSfxUris = ArrayList(currentPairedSfxUris)
                        )
                        tracksCache[trackId] = updated
                        Log.d(TAG, "ACTION_UPDATE_CURRENT_TRACK_PROPS: tracksCache updated for $trackId")
                    }
                }

                player?.let {
                    try {
                        it.isLooping = currentIsLooping && currentEndMs == null
                    } catch (_: Exception) {}
                    if (getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getBoolean("mute_phone_audio", false)) {
                        it.setVolume(0f, 0f)
                    } else {
                        val v = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
                        it.setVolume(v, v)
                    }
                }
            }
            ACTION_PLAY_PAUSE -> {
                val state = session.controller.playbackState.state
                if (isSwitchArmed) {
                    session.controller.transportControls.play()
                } else if (state == PlaybackStateCompat.STATE_PLAYING) {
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
                beginPlaybackRequest()
                val uri = intent.getStringExtra(EXTRA_URI_STRING)
                val vol = intent.getFloatExtra(EXTRA_VOLUME, 1.0f)
                fireSfx(uri, vol)
            }
            ACTION_START_CAMERA_STREAM -> intent.getStringExtra("extra_host")?.let { startStreamInBackground(it) }
            ACTION_STOP_CAMERA_STREAM -> stopStream(updateForeground = true)
            ACTION_UPDATE_CAMERA_SETTINGS -> streamingManager?.let { it.manualRotation = CameraStateStore.manualRotation }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(volumeObserver)
        orientationEventListener?.disable()
        unregisterReceiver(duckingReceiver)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        handler.removeCallbacksAndMessages(null)
        releasePlayer()
        session.isActive = false
        session.release()
        stopStream(updateForeground = false)
        cameraExecutor.shutdown()
        try { networkListenerSocket?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    private fun resetVolumeState(resetPlayerVolume: Boolean = true) {
        currentFadedVolume = -1f
        if (resetPlayerVolume) {
            val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (p.getBoolean("mute_phone_audio", false)) player?.setVolume(0f,0f) 
            else player?.setVolume(currentVolume, currentVolume)
        }
    }

    private fun duckMusicThreaded(onComplete: (() -> Unit)? = null) {
        val p = player ?: return onComplete?.invoke() ?: Unit
        if (!p.isPlaying) return onComplete?.invoke() ?: Unit
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        val target = currentVolume * prefs.getFloat("ducking_volume", 0.2f)
        val start = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
        startVolumeRamp(start, target, duckingSpeedMs, onComplete)
    }

    private fun unduckMusicThreaded(onComplete: (() -> Unit)? = null) {
        synchronized(sfxCountLock) {
            activeSfxCount = (activeSfxCount - 1).coerceAtLeast(0)
            if (activeSfxCount > 0) {
                Log.d(TAG, "unduckMusicThreaded: $activeSfxCount SFX still active. Skipping unduck.")
                onComplete?.invoke()
                return
            }
            isFiringSfx = false
        }
        
        Log.d(TAG, "unduckMusicThreaded: All SFX finished. Restoring volume.")
        val p = player ?: return onComplete?.invoke() ?: Unit
        if (!p.isPlaying) return onComplete?.invoke() ?: Unit
        
        val start = if (currentFadedVolume >= 0f) currentFadedVolume else (currentVolume * duckingVolume)
        startVolumeRamp(start, currentVolume, duckingSpeedMs, onComplete = {
            currentFadedVolume = -1f
            onComplete?.invoke()
        })
    }

    private fun startVolumeRamp(
        from: Float,
        to: Float,
        duration: Long,
        onComplete: (() -> Unit)? = null,
        targetPlayer: MediaPlayer? = player
    ) {
        volumeRampJob?.cancel()
        volumeRampJob = lifecycleScope.launch(Dispatchers.Default) {
            val steps = (duration / 25).toInt().coerceAtLeast(1)
            val delta = (to - from) / steps
            var current = from
            for (i in 0..steps) {
                if (!isActive) return@launch
                current += delta
                val v = if (i == steps) to else current
                currentFadedVolume = v
                handler.post { 
                   try { 
                       val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                       if (!p.getBoolean("mute_phone_audio", false)) targetPlayer?.setVolume(v, v)
                   } catch (_: Exception) {}
                }
                delay(25)
            }
            handler.post { 
                volumeRampJob = null
                onComplete?.invoke() 
            }
        }
    }

    private fun createPlayer(): MediaPlayer {
        return MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build())
            setOnCompletionListener { handleTrackCompletion() }
            setOnErrorListener { _, what, extra -> 
                Log.e(TAG, "MediaPlayer Error: $what, $extra")
                updatePlaybackState(PlaybackStateCompat.STATE_ERROR)
                true 
            }
        }
    }

    private fun ensurePlayer(): Boolean {
        if (player == null) player = createPlayer()
        return true
    }

    private fun preloadNextTrack() {
        if (playlistTrackIds.isEmpty() || currentIndex + 1 >= playlistTrackIds.size) return
        val nextId = playlistTrackIds[currentIndex + 1]
        val trackData = tracksCache[nextId] ?: applicationContext.loadTracks().find { it.id == nextId }
        if (trackData != null) preloadSfx(trackData.pairedSfxUri)
        if (nextTrackId == nextId && isNextPrepared) return
        if (trackData == null || trackData.uri == null || trackData.uri!!.scheme == "maestrotap") return
        val preloadEpoch = playbackEpoch
        try {
            if (playerNext == null) playerNext = createPlayer()
            playerNext?.reset()
            playerNext?.let { it.setDataSourceSafe(applicationContext, trackData.uri!!) }
            playerNext?.setOnPreparedListener {
                if (isStopPending || preloadEpoch != playbackEpoch || playerNext !== it) {
                    try { it.release() } catch (_: Exception) {}
                    if (playerNext === it) playerNext = null
                    isNextPrepared = false
                    return@setOnPreparedListener
                }
                isNextPrepared = true
                nextTrackId = nextId
                nextStartMs = trackData.startMs
                nextVolume = trackData.volume
                it.setVolume(0f, 0f)
                it.seekTo(trackData.startMs.toInt())
            }
            isNextPrepared = false
            playerNext?.prepareAsync()
        } catch (_: Exception) {
            isNextPrepared = false
        }
    }

    private fun handleTrackCompletion() {
        handler.removeCallbacks(endTrimChecker)
        nextPairedSfxIndex = 0
        player = null
        isPrepared = false
        val bed = talkOverBedPlayer
        if (bed != null) {
            talkOverBedPlayer = null
            if (bed.isPlaying) {
                if (talkOverBedIndex != -1) {
                    lastPlayedVoIndex = currentIndex
                    currentIndex = talkOverBedIndex
                    talkOverBedIndex = -1
                    loadPropertiesForCurrentIndex()
                }
                player = bed
                isPrepared = true
                player?.setOnCompletionListener { handleTrackCompletion() }
                unduckMusicThreaded()
                scheduleEndTrimCheck()
                return
            } else {
                try { bed.release() } catch (_: Exception) {}
            }
        }
        if (currentIsLooping) {
            nextPairedSfxIndex = 0 // Reset SFX sequence on loop
            prepareIfNeeded()
            player?.let {
                it.setVolume(0f, 0f)
                it.seekTo(currentStartMs.toInt())
                it.start()
                currentFadedVolume = 0f
                startVolumeRamp(0f, currentVolume, 50L)
            }
            scheduleEndTrimCheck()
        } else {
            nextInternal(currentRunThrough || isGlobalRunThroughEnabled)
        }
    }

    private var onPreparedCallback: (() -> Unit)? = null
    private var isPreparing = false

    private fun prepareIfNeeded(onReady: (() -> Unit)? = null): Boolean {
        if (isStopPending) return false
        if (playlistTrackIds.isEmpty()) return false
        val idx = currentIndex.coerceIn(playlistTrackIds.indices)
        val trackId = playlistTrackIds[idx]
        val uri = currentTrackUri ?: return false
        
        if (uri.scheme == "maestrotap") {
            isPrepared = true
            isPreparing = false
            lastLoadedTrackId = trackId
            updateMetadataFor(trackId)
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            // No callback here, playInternal will continue because we return true
            return true
        }

        if (isNextPrepared && nextTrackId == trackId) {
            player?.let { p ->
                if (p.isPlaying) {
                    p.setOnCompletionListener {
                        synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                        it.release()
                    }
                    synchronized(activeSfxPlayers) { activeSfxPlayers.add(p) }
                } else {
                    try { p.release() } catch (_: Exception) {}
                }
            }
            player = playerNext
            playerNext = null
            isNextPrepared = false
            nextTrackId = null
            isPrepared = true
            isPreparing = false
            lastLoadedTrackId = trackId
            updateMetadataFor(trackId)
            val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (pr.getBoolean("mute_phone_audio", false)) player?.setVolume(0f,0f) 
            else player?.setVolume(currentVolume, currentVolume)
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            preloadNextTrack()
            // No callback here
            return true
        }

        if (isPrepared && lastLoadedTrackId == trackId && player != null) {
            val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (pr.getBoolean("mute_phone_audio", false)) player?.setVolume(0f,0f) 
            else player?.setVolume(currentVolume, currentVolume)
            // No callback here
            return true
        }

        onPreparedCallback = onReady
        if (isPreparing) return false
        
        isPreparing = true
        isPrepared = false 
        ensurePlayer()
        val p = player ?: return false
        val prepareEpoch = playbackEpoch
        
        return try {
            p.reset()
            p.setDataSourceSafe(applicationContext, uri)
            p.setOnPreparedListener {
                if (isStopPending || prepareEpoch != playbackEpoch) {
                    try { it.release() } catch (_: Exception) {}
                    if (player === it) player = null
                    isPrepared = false
                    isPreparing = false
                    onPreparedCallback = null
                    return@setOnPreparedListener
                }
                isPrepared = true
                isPreparing = false
                lastLoadedTrackId = trackId
                updateMetadataFor(trackId)
                it.seekTo(currentStartMs.toInt())
                val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                if (pr.getBoolean("mute_phone_audio", false)) it.setVolume(0f,0f) 
                else it.setVolume(currentVolume, currentVolume)
                updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                preloadNextTrack()
                
                val cb = onPreparedCallback
                onPreparedCallback = null
                cb?.invoke()
            }
            p.setOnErrorListener { _, what, extra ->
                Log.e(TAG, "prepareIfNeeded Error: $what, $extra")
                isPrepared = false
                isPreparing = false
                onPreparedCallback = null
                updatePlaybackState(PlaybackStateCompat.STATE_ERROR)
                true
            }
            p.prepareAsync()
            false 
        } catch (e: Exception) {
            Log.e(TAG, "prepareIfNeeded Exception", e)
            isPrepared = false
            isPreparing = false
            onPreparedCallback = null
            updatePlaybackState(PlaybackStateCompat.STATE_ERROR)
            false
        }
    }

    private fun scheduleEndTrimCheck() {
        if (currentTrackUri?.scheme == "maestrotap") return
        handler.removeCallbacks(endTrimChecker)
        currentEndMs?.let { endMs ->
            player?.let { if (it.isPlaying) {
                val cur = try { it.currentPosition.toLong() } catch (_: Exception) { -1L }
                if (cur >= 0 && cur < endMs) handler.postDelayed(endTrimChecker, (endMs - cur).coerceIn(10L, 500L))
            } }
        }
    }

    private fun updateMetadataFor(trackId: String) {
        session.setMetadata(MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTrackTitle)
            .build())
    }

    private fun requestFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            val afr = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setOnAudioFocusChangeListener(focusChangeListener)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .build()
            focusReq = afr
            audioMgr.requestAudioFocus(afr) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION") 
            (audioMgr.requestAudioFocus(focusChangeListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        }
    }

    private fun getSenderId(): String {
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        prefs.getString("stagecast_sender_id", null)?.let { return it }
        return java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("stagecast_sender_id", it).apply()
        }
    }

    private fun commandBroadcastAddresses(): Set<java.net.InetAddress> {
        val addresses = linkedSetOf<java.net.InetAddress>()
        try { addresses.add(java.net.InetAddress.getByName("255.255.255.255")) } catch (_: Exception) {}
        try {
            val interfaces = java.net.NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val networkInterface = interfaces.nextElement()
                if (!networkInterface.isUp || networkInterface.isLoopback) continue
                networkInterface.interfaceAddresses.forEach { address ->
                    address.broadcast?.let { addresses.add(it) }
                }
            }
        } catch (_: Exception) {}
        return addresses
    }

    private fun sendCameraCommand(command: String, targetId: Int = 0) {
        CoroutineScope(Dispatchers.IO).launch {
            val finalCommand = if (targetId > 0) "${command}_$targetId" else command
            val token = com.maestrotap.app.camera.CameraStateStore.sessionToken ?: return@launch
            val message = com.maestrotap.app.camera.StagecastSecurity.sign(token, "$finalCommand::${getSenderId()}")
            com.maestrotap.app.camera.CameraStateStore.sendCommand(finalCommand)
            var socket: java.net.DatagramSocket? = null
            try {
                socket = java.net.DatagramSocket()
                socket.broadcast = true
                val data = message.toByteArray()
                // Some routers drop the limited broadcast address while accepting
                // the Wi-Fi interface's directed broadcast (for example
                // 192.168.1.255), so send to both.
                commandBroadcastAddresses().forEach { address ->
                    socket.send(java.net.DatagramPacket(data, data.size, address, 9999))
                }
                val host = com.maestrotap.app.camera.CameraStateStore.scannedHost
                if (host != null && host != "127.0.0.1") {
                    try {
                        val tcp = java.net.Socket()
                        tcp.connect(java.net.InetSocketAddress(host, 10000), 500)
                        tcp.getOutputStream().write(data)
                        tcp.close()
                    } catch (_: Exception) {
                        socket.send(java.net.DatagramPacket(data, data.size, java.net.InetAddress.getByName(host), 9999))
                    }
                }
            } catch (_: Exception) {} finally { socket?.close() }
        }
    }

    private fun executeMediaCue(uri: Uri) {
        val host = uri.host ?: return
        val paths = uri.pathSegments
        if (paths.size < 2) return
        val action = paths[0].uppercase()
        val tid = paths[1].toIntOrNull() ?: 0
        if (host == "camera") {
            if (action == "START") {
                sendCameraCommand("STOP_CAMERA", 0)
                handler.postDelayed({ sendCameraCommand("START_CAMERA", tid) }, 1000)
                lastCameraTargetId = tid
            } else {
                sendCameraCommand("STOP_CAMERA", tid)
                if (tid == 0 || tid == lastCameraTargetId) lastCameraTargetId = -1
            }
        } else {
            sendCameraCommand("${action}_${host.uppercase()}", tid)
        }
    }

    private fun loadPropertiesForCurrentIndex() {
        if (currentIndex in playlistTrackIds.indices) {
            val trackId = playlistTrackIds[currentIndex]
            val trackData = tracksCache[trackId] ?: applicationContext.loadTracks().find { it.id == trackId }
            if (trackData != null) {
                Log.d(TAG, "loadPropertiesForCurrentIndex: Loading track ${trackData.title}. Clearing pre-armed state.")
                
                // Clear old pre-armed players to prevent stale SFX
                preArmedPlayers.forEach { (_, mp) -> try { mp.release() } catch (_: Exception) {} }
                preArmedPlayers.clear()
                nextPairedSfxIndex = 0

                tracksCache[trackData.id] = trackData
                currentTrackUri = trackData.uri
                currentTrackTitle = trackData.title
                currentStartMs = trackData.startMs
                currentEndMs = trackData.endMs
                currentIsLooping = trackData.isLooping
                currentRunThrough = trackData.runThrough
                currentPauseAndHold = trackData.pauseAndHold
                currentVolume = trackData.volume
                currentPairedSfxUri = trackData.pairedSfxUri
                currentPairedSfxUris.clear()
                currentPairedSfxUris.addAll(trackData.pairedSfxUris)
                currentPairedSfxVolumes.clear()
                currentPairedSfxVolumes.addAll(trackData.pairedSfxVolumes)

                currentLinkNext = trackData.linkNext
                currentLinkDelayMs = trackData.linkDelayMs
                
                val urisCopy = ArrayList(trackData.pairedSfxUris)
                urisCopy.forEach { preloadSfx(it) }
            } else {
                currentTrackUri = null
                currentTrackTitle = "Missing Track"
                currentStartMs = 0L
                currentEndMs = null
                currentLinkNext = false
                currentLinkDelayMs = 0L
                isPrepared = false
                preArmedPlayers.forEach { (_, mp) -> try { mp.release() } catch (_: Exception) {} }
                preArmedPlayers.clear()
            }
        }
    }

    private fun updateCurrentIndexInPrefs() {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_track_index", currentIndex).apply()
    }

    private fun playInternal(withFade: Boolean) {
        if (isStopPending) return
        if (!prepareIfNeeded { playInternal(withFade) }) {
            Log.d(TAG, "playInternal: Player not ready, preparation started.")
            return
        }
        
        requestFocus()
        isFadingOut = false
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        
        if (prefs.getBoolean("network_play_enabled", false) && currentTrackUri?.scheme != "maestrotap") {
            syncMasterVolumeToReceiver()
            sendCameraCommand("SET_VOLUME::${currentVolume}")
            sendCameraCommand("PLAY_AUDIO::$currentTrackTitle")
        }

        if (currentTrackUri?.scheme == "maestrotap") {
            executeMediaCue(currentTrackUri!!)
            if (currentLinkNext) {
                if (currentLinkDelayMs > 0) {
                    val linkEpoch = playbackEpoch
                    handler.postDelayed({
                        if (!isStopPending && linkEpoch == playbackEpoch) nextInternal(true)
                    }, currentLinkDelayMs)
                }
                else nextInternal(true)
            } else if (currentRunThrough || isGlobalRunThroughEnabled) nextInternal(true) 
            else nextInternal(false)
            return
        }

        player?.let {
            if (it.isPlaying) {
                if (currentFadedVolume >= 0f) unduckMusicThreaded()
                updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                return
            }

            // Reset SFX sequence if starting from the beginning
            val pos = try { it.currentPosition.toLong() } catch (_: Exception) { 0L }
            if (pos <= currentStartMs + 500L) {
                Log.d(TAG, "playInternal: Starting from beginning. Resetting SFX index.")
                nextPairedSfxIndex = 0
            }

            if (prefs.getBoolean("mute_phone_audio", false)) it.setVolume(0f, 0f) 
            else {
                val vol = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
                it.setVolume(vol, vol)
            }
            
            try {
                it.start()
                updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                if (currentFadedVolume >= 0f) unduckMusicThreaded()
                scheduleEndTrimCheck()
                positionUpdateHandler.removeCallbacks(positionUpdater)
                positionUpdateHandler.post(positionUpdater)
            } catch (e: Exception) {
                Log.e(TAG, "playInternal: Failed to start player", e)
                isPrepared = false
                prepareIfNeeded()
            }
        }
    }

    private fun pauseInternal(withFade: Boolean, autoQueue: Boolean) {
        handler.removeCallbacks(endTrimChecker)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        val fading = withFade && fadeDurationMillis > 100
        if (prefs.getBoolean("network_play_enabled", false) && !fading) sendCameraCommand("PAUSE_AUDIO")
        val shouldAutoQueue = autoQueue && !currentPauseAndHold
        player?.let { p ->
            if (p.isPlaying) {
                if (fading) {
                    // A track can naturally complete while its manual pause fade is
                    // running. Let the fade own the transition so completion and the
                    // fade callback cannot both advance the playlist.
                    p.setOnCompletionListener(null)
                    startVolumeRamp(currentVolume, 0f, fadeDurationMillis, onComplete = {
                        try { p.pause() } catch (_: Exception) {}
                        try { p.setOnCompletionListener { handleTrackCompletion() } } catch (_: Exception) {}
                        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                        currentFadedVolume = -1f
                        if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) nextInternal(false)
                    }, targetPlayer = p)
                } else {
                    try { p.pause() } catch (_: Exception) {}
                    updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    if (shouldAutoQueue) currentFadedVolume = -1f
                    if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistTrackIds.size > 1) nextInternal(false)
                }
            }
        }
    }

    private fun stopInternal(stopCamera: Boolean = true) {
        isStopPending = true
        invalidatePendingPlayback()
        volumeRampJob?.cancel()
        volumeRampJob = null
        handler.removeCallbacks(endTrimChecker)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) {
            sendCameraCommand("STOP_AUDIO")
        }
        
        // ALWAYS send a STOP_CAMERA command during global stop to ensure PC receiver clears video stage
        sendCameraCommand("STOP_CAMERA", 0)
        
        if (stopCamera) {
            stopStream(updateForeground = false)
            lastCameraTargetId = -1
        }
        player?.let { stopAndRelease(it) }
        player = null
        stopAuxiliaryPlayback()
        isPrepared = false
        isNextPrepared = false
        currentFadedVolume = -1f
        try {
            if (Build.VERSION.SDK_INT >= 26) focusReq?.let { audioMgr.abandonAudioFocusRequest(it) }
            else @Suppress("DEPRECATION") audioMgr.abandonAudioFocus(focusChangeListener)
        } catch (_: Exception) {}
        stopForeground(STOP_FOREGROUND_REMOVE)
        updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
    }

    private fun invalidatePendingPlayback() {
        playbackEpoch++
        onPreparedCallback = null
        isPreparing = false
    }

    private fun beginPlaybackRequest() {
        // A deliberate user playback command can cancel an in-progress stop fade.
        // Do not advance playbackEpoch here: normal Play/SFX commands must not
        // invalidate completion callbacks that handle ducking and SFX sequences.
        if (isStopPending) {
            volumeRampJob?.cancel()
            volumeRampJob = null
            isFadingOut = false
            currentFadedVolume = -1f
            val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
            if (prefs.getBoolean("mute_phone_audio", false)) player?.setVolume(0f, 0f)
            else player?.setVolume(currentVolume, currentVolume)
        }
        isStopPending = false
    }

    private fun stopAndRelease(mediaPlayer: MediaPlayer) {
        try { mediaPlayer.setVolume(0f, 0f) } catch (_: Exception) {}
        try { if (mediaPlayer.isPlaying) mediaPlayer.stop() } catch (_: Exception) {}
        try { mediaPlayer.release() } catch (_: Exception) {}
    }

    private fun stopAuxiliaryPlayback() {
        playerNext?.let { stopAndRelease(it) }
        playerNext = null
        isNextPrepared = false
        nextTrackId = null

        talkOverBedPlayer?.let { stopAndRelease(it) }
        talkOverBedPlayer = null
        talkOverBedIndex = -1

        synchronized(activeSfxPlayers) {
            activeSfxPlayers.forEach { stopAndRelease(it) }
            activeSfxPlayers.clear()
        }
        synchronized(activeSoundPoolStreams) {
            activeSoundPoolStreams.forEach { streamId ->
                try { soundPool?.stop(streamId) } catch (_: Exception) {}
            }
            activeSoundPoolStreams.clear()
        }
        synchronized(sfxCountLock) { activeSfxCount = 0 }
        isFiringSfx = false
    }

    private fun seekInternal(pos: Long) {
        player?.let {
            it.seekTo(pos.toInt())
            if (it.isPlaying) scheduleEndTrimCheck()
        }
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) {
            sendCameraCommand("SEEK_AUDIO::${pos / 1000.0f}")
            if (player?.isPlaying == false) sendCameraCommand("PAUSE_AUDIO::INSTANT")
        }
    }

    private fun startFadeOut(duration: Long = fadeDurationMillis, onFadeComplete: () -> Unit) {
        isFadingOut = true
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (prefs.getBoolean("network_play_enabled", false)) sendCameraCommand("FADE_OUT_AUDIO::${duration/1000.0f}")
        val start = if (currentFadedVolume >= 0f) currentFadedVolume else currentVolume
        startVolumeRamp(start, 0f, duration, onComplete = {
            isFadingOut = false
            onFadeComplete()
        })
    }

    private fun moveCurrentTrackToBackgroundAndPlayNext() {
        val now = System.currentTimeMillis()
        if (now - lastTransitionTime < 600L) return
        lastTransitionTime = now
        val p = player ?: return
        if (!p.isPlaying) return
        handler.removeCallbacks(endTrimChecker)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        val bgPlayer = p
        player = null
        isPrepared = false
        bgPlayer.setOnCompletionListener {
            synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
            it.release()
        }
        synchronized(activeSfxPlayers) { activeSfxPlayers.add(bgPlayer) }
        nextInternal(autoStart = true)
    }

    private fun moveCurrentTrackToTalkOver() {
        val now = System.currentTimeMillis()
        if (now - lastTransitionTime < 600L) return
        val targetVoIndex = currentIndex + 1
        if (targetVoIndex == lastVoiceOverIndex && now - lastTransitionTime < 2500L) return
        val p = player ?: return
        if (!p.isPlaying) return
        lastTransitionTime = now
        lastVoiceOverIndex = targetVoIndex
        handler.removeCallbacks(endTrimChecker)
        positionUpdateHandler.removeCallbacks(positionUpdater)
        // Never silently orphan an existing bed. If another linked transition
        // replaces it, keep the old player in the tracked background collection
        // so global Stop still owns and releases it.
        talkOverBedPlayer?.takeIf { it !== p }?.let { previousBed ->
            previousBed.setOnCompletionListener {
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                try { it.release() } catch (_: Exception) {}
            }
            synchronized(activeSfxPlayers) {
                if (!activeSfxPlayers.contains(previousBed)) activeSfxPlayers.add(previousBed)
            }
        }
        talkOverBedPlayer = p
        talkOverBedVolume = currentVolume
        talkOverBedIndex = currentIndex
        talkOverBedPlayer?.setOnCompletionListener {
            if (talkOverBedPlayer === it) talkOverBedPlayer = null
            it.release()
        }
        player = null
        isPrepared = false
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        val targetVol = talkOverBedVolume * prefs.getFloat("ducking_volume", 0.2f)
        startVolumeRamp(
            currentVolume,
            targetVol,
            duckingSpeedMs,
            targetPlayer = talkOverBedPlayer
        )
        nextInternal(autoStart = true)
    }

    private fun nextInternal(autoStart: Boolean) {
        if (playlistTrackIds.isEmpty()) return
        var nextIdx = currentIndex + 1
        if (lastPlayedVoIndex != -1 && nextIdx == lastPlayedVoIndex) {
            nextIdx++
            lastPlayedVoIndex = -1
        }
        if (nextIdx !in playlistTrackIds.indices) {
            player?.let { if (it.isPlaying) { it.stop(); it.reset() } }
            player = null
            isPrepared = false
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
            return
        }
        previousVolume = currentVolume
        player?.let { p ->
            if (p.isPlaying) {
                p.setOnCompletionListener {
                    synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                    it.release()
                }
                synchronized(activeSfxPlayers) { activeSfxPlayers.add(p) }
            } else {
                try { p.release() } catch (_: Exception) {}
            }
        }
        player = null
        isPrepared = false
        currentIndex = nextIdx
        updateCurrentIndexInPrefs()
        loadPropertiesForCurrentIndex()
        resetVolumeState(resetPlayerVolume = !autoStart)
        if (autoStart) playInternal(false) 
        else { prepareIfNeeded(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED) }
    }

    /** User navigation cues an adjacent track and waits for an explicit Play command. */
    private fun cueAdjacentTrack(offset: Int) {
        if (playlistTrackIds.isEmpty()) return

        var targetIndex = currentIndex + offset
        if (offset > 0 && lastPlayedVoIndex != -1 && targetIndex == lastPlayedVoIndex) {
            targetIndex++
            lastPlayedVoIndex = -1
        }
        if (targetIndex !in playlistTrackIds.indices) return

        stopInternal(false)
        beginPlaybackRequest()
        currentIndex = targetIndex
        isPrepared = false
        updateCurrentIndexInPrefs()
        loadPropertiesForCurrentIndex()
        resetVolumeState(resetPlayerVolume = true)
        prepareIfNeeded()
        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
    }

    private fun prevInternal(autoStart: Boolean) {
        if (playlistTrackIds.isEmpty()) return
        val prevIdx = currentIndex - 1
        if (prevIdx !in playlistTrackIds.indices) {
            player?.let { if (it.isPlaying) { it.stop(); it.reset() } }
            player = null
            isPrepared = false
            updatePlaybackState(PlaybackStateCompat.STATE_STOPPED)
            return
        }
        previousVolume = currentVolume
        player?.let { p ->
            if (p.isPlaying) {
                p.setOnCompletionListener {
                    synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                    it.release()
                }
                synchronized(activeSfxPlayers) { activeSfxPlayers.add(p) }
            } else {
                try { p.release() } catch (_: Exception) {}
            }
        }
        player = null
        isPrepared = false
        currentIndex = prevIdx
        updateCurrentIndexInPrefs()
        loadPropertiesForCurrentIndex()
        resetVolumeState(resetPlayerVolume = !autoStart)
        if (autoStart) playInternal(false) 
        else { prepareIfNeeded(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED) }
    }

    private fun getTrackDuration(uriStr: String): Long {
        return try {
            val retriever = android.media.MediaMetadataRetriever()
            val uri = Uri.parse(uriStr)
            val time = if (uri.scheme == "content" || uri.scheme == "file") {
                contentResolver.openFileDescriptor(uri, "r")?.use { fd ->
                    retriever.setDataSource(fd.fileDescriptor)
                    retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                }
            } else {
                retriever.setDataSource(uriStr, HashMap<String, String>())
                retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
            }
            retriever.release()
            time?.toLong() ?: 0L
        } catch (_: Exception) { 0L }
    }

    private var activeSfxCount = 0
    private val sfxCountLock = Any()
    private var isFiringSfx = false

    private fun fireSfx(uriStr: String?, vol: Float, onComplete: (() -> Unit)? = null) {
        if (isStopPending) {
            onComplete?.invoke()
            return
        }
        if (uriStr == null) { 
            Log.d(TAG, "fireSfx: uriStr is null. Calling onComplete.")
            onComplete?.invoke()
            return 
        }
        
        synchronized(sfxCountLock) {
            activeSfxCount++
            isFiringSfx = true
        }

        Log.d(TAG, "fireSfx: Triggered for $uriStr. Active SFX count: $activeSfxCount")
        Log.d(TAG, "fireSfx: Full currentPairedSfxUris: $currentPairedSfxUris")

        val label = sfxLabelMap[uriStr] ?: "unknown_sfx"
        val pr = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        if (pr.getBoolean("network_play_enabled", false)) sendCameraCommand("PLAY_SFX::$label")
        val fv = if (pr.getBoolean("mute_phone_audio", false)) 0f else vol

        // 1. Check Pre-armed Players
        val preArmed = preArmedPlayers.remove(uriStr)
        if (preArmed != null) {
            val sfxEpoch = playbackEpoch
            Log.d(TAG, "fireSfx: Using pre-armed player for $uriStr")
            preArmed.setVolume(fv, fv)
            synchronized(activeSfxPlayers) { activeSfxPlayers.add(preArmed) }
            preArmed.setOnCompletionListener {
                Log.d(TAG, "fireSfx (pre-armed) Finished: $uriStr")
                it.release()
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                preloadSfx(uriStr) // Re-pre-arm for next time
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
            }
            preArmed.setOnErrorListener { it, what, extra ->
                Log.e(TAG, "fireSfx (pre-armed) Error for $uriStr: what=$what, extra=$extra")
                it.release()
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
                true
            }
            try {
                preArmed.start()
                return
            } catch (e: Exception) {
                Log.e(TAG, "fireSfx: Failed to start pre-armed player for $uriStr", e)
                preArmed.release()
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(preArmed) }
                // Fall through to other methods
            }
        }

        // 2. Check SoundPool
        val soundId = sfxMap[uriStr] ?: -1
        val duration = sfxDurationMap[uriStr] ?: 0L
        if (soundId != -1 && loadedSfxIds[soundId] == true) {
            Log.d(TAG, "fireSfx: Using SoundPool for $uriStr")
            val sfxEpoch = playbackEpoch
            val streamId = soundPool?.play(soundId, fv, fv, 1, 0, 1.0f) ?: 0
            if (streamId != 0) activeSoundPoolStreams.add(streamId)
            handler.postDelayed({
                if (streamId != 0) activeSoundPoolStreams.remove(streamId)
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
            }, duration.coerceAtLeast(100L) + 50L)
            return
        }

        // 3. Fallback: Manual MediaPlayer
        Log.d(TAG, "fireSfx: Manual MediaPlayer fallback for $uriStr")
        try {
            val sfxEpoch = playbackEpoch
            val mp = MediaPlayer()
            mp.setDataSourceSafe(applicationContext, Uri.parse(uriStr))
            mp.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build())
            mp.setVolume(fv, fv)
            synchronized(activeSfxPlayers) { activeSfxPlayers.add(mp) }
            
            val timeoutRunnable = Runnable {
                Log.w(TAG, "fireSfx: Timeout during manual preparation for $uriStr")
                synchronized(activeSfxPlayers) { if (activeSfxPlayers.remove(mp)) { try { mp.release() } catch (_: Exception) {} } }
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
            }
            handler.postDelayed(timeoutRunnable, 5000L)

            mp.setOnCompletionListener {
                Log.d(TAG, "fireSfx (manual) Finished: $uriStr")
                handler.removeCallbacks(timeoutRunnable)
                it.release()
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
            }
            mp.setOnErrorListener { it, what, extra ->
                Log.e(TAG, "fireSfx (manual) Error for $uriStr: what=$what, extra=$extra")
                handler.removeCallbacks(timeoutRunnable)
                it.release()
                synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                if (!isStopPending && sfxEpoch == playbackEpoch) onComplete?.invoke()
                true
            }
            mp.setOnPreparedListener {
                Log.d(TAG, "fireSfx (manual) Prepared and Starting: $uriStr")
                handler.removeCallbacks(timeoutRunnable)
                if (isStopPending || sfxEpoch != playbackEpoch) {
                    synchronized(activeSfxPlayers) { activeSfxPlayers.remove(it) }
                    stopAndRelease(it)
                } else {
                    it.start()
                }
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.e(TAG, "fireSfx: Manual fallback failed for $uriStr", e)
            onComplete?.invoke()
        }
    }

    private fun loadInitialSettingsFromPrefs() {
        val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        fadeDurationMillis = (p.getFloat("fade_duration_s", 3.0f) * 1000).toLong().coerceAtLeast(100L)
        loadPropertiesForCurrentIndex()
    }

    private fun releasePlayer() {
        try { player?.let { it.setVolume(0f, 0f); if (it.isPlaying) it.stop(); it.release() } } catch (_: Exception) {}
        try { playerNext?.let { it.setVolume(0f, 0f); if (it.isPlaying) it.stop(); it.release() } } catch (_: Exception) {}
        try { talkOverBedPlayer?.let { it.setVolume(0f, 0f); if (it.isPlaying) it.stop(); it.release() } } catch (_: Exception) {}
        talkOverBedPlayer = null
        
        synchronized(activeSfxPlayers) {
            activeSfxPlayers.forEach { try { it.setVolume(0f, 0f); if (it.isPlaying) it.stop(); it.release() } catch (_: Exception) {} }
            activeSfxPlayers.clear()
        }
        preArmedPlayers.forEach { (_, mp) -> try { mp.release() } catch (_: Exception) {} }
        preArmedPlayers.clear()
        
        soundPool?.release()
        soundPool = null
        sfxMap.clear()
        sfxDurationMap.clear()
        loadedSfxIds.clear()

        player = null
        playerNext = null
        isPrepared = false
        isNextPrepared = false
        lastLoadedTrackId = null
        nextTrackId = null
    }


    private fun currentPlaybackPosition(): Long =
        try { player?.currentPosition?.toLong() ?: 0L } catch (_: Exception) { 0L }

    private fun broadcastPlaybackState(state: Int, position: Long = currentPlaybackPosition()) {
        localBroadcastManager.sendBroadcast(
            Intent(ACTION_PLAYBACK_STATE_CHANGED)
                .putExtra(EXTRA_PLAYBACK_STATE, state)
                .putExtra(EXTRA_PLAYBACK_POSITION, position)
                .putExtra(EXTRA_TRACK_INDEX, currentIndex)
                .putExtra("extra_track_title", currentTrackTitle)
                .putExtra("extra_track_id", lastLoadedTrackId)
        )
    }

    private fun broadcastPlaybackPosition(position: Long) {
        localBroadcastManager.sendBroadcast(
            Intent(ACTION_PLAYBACK_POSITION_CHANGED)
                .putExtra(EXTRA_PLAYBACK_POSITION, position)
                .putExtra(EXTRA_TRACK_INDEX, currentIndex)
        )
    }

    private fun updatePlaybackState(state: Int) {
        val position = currentPlaybackPosition()
        session.setPlaybackState(PlaybackStateCompat.Builder().setActions(playbackActions()).setState(state, position, 1.0f).build())
        broadcastPlaybackState(state, position)
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putInt("current_playback_state", state).apply()
        if (state != PlaybackStateCompat.STATE_STOPPED && state != PlaybackStateCompat.STATE_NONE) {
            session.isActive = true
            updateForegroundType(streamState == StreamState.STREAMING)
        } else {
            session.isActive = false
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
    }

    private fun playbackActions(): Long =
        PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        stopInternal()
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(NOTIF_ID)
        stopSelf()
    }

    private fun updateForegroundType(active: Boolean) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= 29) {
            val hasCam = ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED
            var type = android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if (active && hasCam && Build.VERSION.SDK_INT >= 34) {
                type = type or android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            startForeground(NOTIF_ID, notification, type)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun buildNotification(): Notification {
        val isP = session.controller.playbackState?.state == PlaybackStateCompat.STATE_PLAYING
        val ppA = NotificationCompat.Action(if (isP) R.drawable.ic_pause_notif else R.drawable.ic_play_notif, if (isP) "Pause" else "Play", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY_PAUSE))
        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle("Maestro Tap")
            .setContentText(currentTrackTitle)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(ppA)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0))
            .setOngoing(isP)
            .build()
    }

    private fun createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) {
                nm.createNotificationChannel(NotificationChannel(NOTIF_CHANNEL_ID, "MaestroTap Playback", NotificationManager.IMPORTANCE_LOW))
            }
        }
    }

    private fun adjustVolume(dir: Int) {
        audioMgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI)
        syncMasterVolumeToReceiver()
    }

    private fun MediaPlayer.setDataSourceSafe(context: Context, uri: Uri) {
        if (uri.scheme == "content" || uri.scheme == "file") {
            // Huawei's Android 9 document provider can return a descriptor for a
            // persisted document and later make that descriptor unusable. This
            // app has READ_EXTERNAL_STORAGE on Android 9, so prefer the verified
            // physical path for external-storage document URIs.
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                uri.authority == "com.android.externalstorage.documents") {
                val documentId = try { DocumentsContract.getDocumentId(uri) } catch (_: Exception) { null }
                val parts = documentId?.split(':', limit = 2)
                if (parts != null && parts.size == 2) {
                    val root = File(if (parts[0].equals("primary", ignoreCase = true)) {
                        "/storage/emulated/0"
                    } else {
                        "/storage/${parts[0]}"
                    }).canonicalFile
                    val file = File(root, parts[1]).canonicalFile
                    if (file.path.startsWith(root.path + File.separator)) {
                        try {
                            FileInputStream(file).use { input -> this.setDataSource(input.fd) }
                            Log.i(TAG, "Using Android 9 external-storage source for ${file.absolutePath}")
                            return
                        } catch (e: Exception) {
                            Log.w(TAG, "Direct SD source failed for ${file.absolutePath}; trying provider", e)
                        }
                    }
                }
            }

            val pfd = try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (e: Exception) {
                Log.e(TAG, "setDataSourceSafe openFileDescriptor failed for $uri: ${e.message}")
                null
            }
            if (pfd != null) {
                pfd.use {
                    this.setDataSource(it.fileDescriptor)
                }
                return
            }

        }
        this.setDataSource(context, uri)
    }
}
