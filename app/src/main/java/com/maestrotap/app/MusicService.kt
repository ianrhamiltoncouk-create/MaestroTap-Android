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
// FIX: Import LocalBroadcastManager
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.maestrotap.app.loadTracks
import com.maestrotap.app.getUriLabel

class MusicService : Service() {

    companion object {
        const val ACTION_INIT = "com.maestrotap.app.action.INIT"
        const val ACTION_PLAY_PAUSE = "com.maestrotap.app.action.PLAY_PAUSE"
        const val ACTION_PLAY = "com.maestrotap.app.action.PLAY"
        const val ACTION_PAUSE = "com.maestrotap.app.action.PAUSE" // This will be "pause and queue"
        // FIX: Add new action for "pause only"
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
        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val ACTION_TOGGLE_GLOBAL_RUN_THROUGH = "com.maestrotap.app.action.TOGGLE_GLOBAL_RUN_THROUGH"
        const val ACTION_GLOBAL_RUN_THROUGH_STATE_CHANGED = "com.maestrotap.app.action.GLOBAL_RUN_THROUGH_STATE_CHANGED"
        const val EXTRA_URIS = "extra_uris"
        const val EXTRA_INDEX = "extra_index"
        const val EXTRA_FADE_SECONDS = "extra_fade_seconds"
        const val EXTRA_START_MS = "EXTRA_START_MS"
        const val EXTRA_END_MS = "EXTRA_END_MS"
        const val EXTRA_IS_LOOPING = "EXTRA_IS_LOOPING"
        const val EXTRA_RUN_THROUGH = "EXTRA_RUN_THROUGH"
        const val EXTRA_PAUSE_AND_HOLD = "EXTRA_PAUSE_AND_HOLD"
        const val EXTRA_VOLUME = "EXTRA_VOLUME" // <-- 1. ADD THIS

        // FIX: Add state broadcast constants
        const val ACTION_PLAYBACK_STATE_CHANGED = "com.maestrotap.app.action.PLAYBACK_STATE_CHANGED"
        const val EXTRA_PLAYBACK_STATE = "extra_playback_state"


        private const val NOTIF_CHANNEL_ID = "maestrotap_playback"
        private const val NOTIF_ID = 1001
        private const val TAG = "MusicService"
    }

    private lateinit var audioMgr: AudioManager
    private lateinit var session: MediaSessionCompat
    private var player: MediaPlayer? = null
    private val playlistUris = mutableListOf<Uri>()
    private var currentIndex = 0
    private var currentStartMs: Long = 0
    private var currentEndMs: Long? = null
    private var currentIsLooping: Boolean = false
    private var currentRunThrough: Boolean = false
    private var currentPauseAndHold: Boolean = false
    private var currentVolume: Float = 1.0f // <-- 2. ADD THIS
    private var fadeDurationMillis: Long = 3000L
    private var volumeAnimator: ValueAnimator? = null
    private var isPrepared = false
    private var lastLoadedUri: Uri? = null
    private var focusReq: AudioFocusRequest? = null
    private val handler = Handler(Looper.getMainLooper())
    private val positionUpdateHandler = Handler(Looper.getMainLooper())

    private var isSwitchArmed = false // Flag for Flic integration
    private var isGlobalRunThroughEnabled = false // Flag for global run-through
    private var isFadingIn = false // Flag for fade-in logic
    private var isFadingOut = false // Flag for fade-out logic

    // FIX: Add LocalBroadcastManager
    private lateinit var localBroadcastManager: LocalBroadcastManager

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
                } else if (!it.isPlaying) {
                    // FIX: Let updatePlaybackState handle this logic
                    // updatePlaybackState(session.controller?.playbackState?.state ?: PlaybackStateCompat.STATE_PAUSED)
                }
                positionUpdateHandler.postDelayed(this, 500)
            }
        }
    }

    private val endTrimChecker = object : Runnable {
        override fun run() {
            player?.let { p ->
                currentEndMs?.let { endMs ->
                    if (p.isPlaying && !isFadingOut) {
                        val currentPos = try { p.currentPosition.toLong() } catch (_: Exception) { -1L }
                        if (currentPos == -1L) return
                        if (currentPos >= endMs) {
                            Log.d(TAG, "End trim reached at ${currentPos}ms (target: ${endMs}ms)")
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
        localBroadcastManager = LocalBroadcastManager.getInstance(this) // FIX: Init broadcast manager
        audioMgr = getSystemService(AUDIO_SERVICE) as AudioManager
        setupMediaSession()
        createNotificationChannelIfNeeded()
        startForeground(NOTIF_ID, buildNotification())
        updatePlaybackState(PlaybackStateCompat.STATE_NONE)
    }

    private fun setupMediaSession() {
        session = MediaSessionCompat(this, "MaestroTapSession").apply {

            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    if (isSwitchArmed) {
                        Log.d(TAG, "Play received while armed. Firing broadcast to switch.")
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_PERFORM_ARMED_SWITCH).setPackage(packageName))
                    } else {
                        playInternal(false)
                    }
                }
                override fun onPause() {
                    // FIX: This is a "pause and queue" command
                    pauseInternal(withFade = true, autoQueue = true)
                    if (isSwitchArmed) {
                        Log.d(TAG, "Disarming switch due to pause.")
                        isSwitchArmed = false
                        updateSwitchArmedStateInPrefs(false)
                        sendBroadcast(Intent(ACTION_DISARM_SWITCH).setPackage(packageName))
                    }
                }

                override fun onStop() = stopInternal()
                override fun onSkipToNext() = nextInternal(autoStart = false)
                override fun onSkipToPrevious() = prevInternal(autoStart = false)

                override fun onSeekTo(pos: Long) {
                    seekInternal(pos)
                }

                override fun onMediaButtonEvent(mediaButtonIntent: Intent?): Boolean {
                    val keyEvent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT, android.view.KeyEvent::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        mediaButtonIntent?.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                    }
                    if (keyEvent != null && keyEvent.action == android.view.KeyEvent.ACTION_DOWN && keyEvent.repeatCount == 0) {
                        Log.d(TAG, "Media Button Event: ${keyEvent.keyCode}, Armed: $isSwitchArmed")
                        when (keyEvent.keyCode) {
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY,
                            android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                            android.view.KeyEvent.KEYCODE_HEADSETHOOK -> {
                                if (player?.isPlaying == true) {
                                    if (isSwitchArmed) {
                                        onPlay()
                                    } else {
                                        onPause() // This is "pause and queue"
                                    }
                                } else {
                                    onPlay()
                                }
                                return true
                            }
                            android.view.KeyEvent.KEYCODE_MEDIA_PAUSE -> { onPause(); return true } // This is "pause and queue"
                            android.view.KeyEvent.KEYCODE_MEDIA_STOP -> { onStop(); return true }
                            android.view.KeyEvent.KEYCODE_MEDIA_NEXT -> { onSkipToNext(); return true }
                            android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { onSkipToPrevious(); return true }
                        }
                    }
                    return super.onMediaButtonEvent(mediaButtonIntent)
                }
            })
            isActive = true
        }
    }

    private fun updateSwitchArmedStateInPrefs(isArmed: Boolean) {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("is_switch_armed", isArmed)
            .apply()
    }

    private fun updateGlobalRunThroughInPrefs(isEnabled: Boolean) {
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
            .putBoolean("is_global_run_through", isEnabled)
            .apply()
    }


    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d(TAG, "onStartCommand: ${intent?.action}")
        when (intent?.action) {
            Intent.ACTION_MEDIA_BUTTON -> MediaButtonReceiver.handleIntent(session, intent)
            ACTION_INIT -> {
                loadInitialSettingsFromPrefs()
                isSwitchArmed = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                    .getBoolean("is_switch_armed", false)
                isGlobalRunThroughEnabled = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
                    .getBoolean("is_global_run_through", false)
            }
            ACTION_SET_PLAYLIST -> {
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
                intent.getStringExtra(EXTRA_URIS)?.let { joined ->
                    val uris = joined.split(';').mapNotNull { try { Uri.parse(it.trim()) } catch (e: Exception) { null } }
                    playlistUris.clear(); playlistUris.addAll(uris); currentIndex = 0; isPrepared = false
                    stopInternal();
                    if (playlistUris.isNotEmpty()) {
                        prepareIfNeeded()
                        loadPropertiesForCurrentIndex()
                    } else {
                        currentIndex = -1
                    }
                    updateCurrentIndexInPrefs()
                    startForeground(NOTIF_ID, buildNotification())
                    updatePlaybackState(if (playlistUris.isEmpty()) PlaybackStateCompat.STATE_STOPPED else PlaybackStateCompat.STATE_PAUSED)
                }
            }
            ACTION_SKIP_TO_INDEX -> {
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                if (index in playlistUris.indices) {
                    stopInternal(); currentIndex = index; isPrepared = false
                    currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                    currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                    currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                    currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                    currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                    currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f) // <-- 3. READ VOLUME
                    playInternal(false);
                    updateCurrentIndexInPrefs()
                } else {
                    Log.w(TAG, "Skip to invalid index $index")
                }
            }
            ACTION_PREPARE_INDEX -> {
                // --- THIS IS THE FIXED LINE ---
                val index = intent.getIntExtra(EXTRA_INDEX, -1)
                // ------------------------------
                if (index in playlistUris.indices) {
                    if (currentIndex != index || !isPrepared || lastLoadedUri != playlistUris[index]) {
                        Log.d(TAG, "Preparing index $index")
                        stopInternal(); currentIndex = index; isPrepared = false
                        currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                        currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                        currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                        currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                        currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                        currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f) // <-- 4. READ VOLUME
                        prepareIfNeeded(); updateCurrentIndexInPrefs()
                        startForeground(NOTIF_ID, buildNotification()); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                    } else {
                        Log.d(TAG, "Index $index already prepared. Updating properties.")
                        currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                        currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                        currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                        currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                        currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                        currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f) // <-- 5. READ VOLUME
                        player?.let {
                            try { it.isLooping = currentIsLooping && currentEndMs == null } catch (e: Exception) {}
                            if (!it.isPlaying && currentStartMs > 0 && it.currentPosition < currentStartMs) {
                                try { it.seekTo(currentStartMs.toInt()) } catch (e: Exception) { Log.e(TAG, "Seek failed", e)}
                            }
                            if (it.isPlaying) scheduleEndTrimCheck()
                            else handler.removeCallbacks(endTrimChecker)
                            it.setVolume(currentVolume, currentVolume) // <-- 6. APPLY VOLUME
                        }
                        startForeground(NOTIF_ID, buildNotification())
                    }
                } else {
                    Log.w(TAG, "Prepare invalid index $index")
                }
            }

            ACTION_SET_FADE_DURATION -> {
                fadeDurationMillis = (intent.getFloatExtra(EXTRA_FADE_SECONDS, 3.0f) * 1000).toLong().coerceAtLeast(100L)
                Log.d(TAG, "Fade set to $fadeDurationMillis ms")
            }
            ACTION_UPDATE_CURRENT_TRACK_PROPS -> {
                currentStartMs = intent.getLongExtra(EXTRA_START_MS, 0)
                currentEndMs = intent.getLongExtra(EXTRA_END_MS, -1L).takeIf { it != -1L }
                currentIsLooping = intent.getBooleanExtra(EXTRA_IS_LOOPING, false)
                currentRunThrough = intent.getBooleanExtra(EXTRA_RUN_THROUGH, false)
                currentPauseAndHold = intent.getBooleanExtra(EXTRA_PAUSE_AND_HOLD, false)
                currentVolume = intent.getFloatExtra(EXTRA_VOLUME, 1.0f) // <-- 7. READ VOLUME
                Log.d(TAG, "Updated props for track $currentIndex, Vol: $currentVolume")
                player?.let {
                    try { it.isLooping = currentIsLooping && currentEndMs == null } catch (e: Exception) {}
                    if (!it.isPlaying && currentStartMs > 0 && it.currentPosition < currentStartMs) {
                        try { it.seekTo(currentStartMs.toInt()) } catch (e: Exception) { Log.e(TAG, "Seek failed", e)}
                    }
                    if (it.isPlaying) scheduleEndTrimCheck()
                    else handler.removeCallbacks(endTrimChecker)
                    it.setVolume(currentVolume, currentVolume) // <-- 8. APPLY VOLUME
                }
            }
            ACTION_ARM_SWITCH -> {
                Log.d(TAG, "Switch ARMED")
                isSwitchArmed = true
                updateSwitchArmedStateInPrefs(true)
            }
            ACTION_DISARM_SWITCH -> {
                Log.d(TAG, "Switch DISARMED")
                isSwitchArmed = false
                updateSwitchArmedStateInPrefs(false)
            }
            ACTION_TOGGLE_GLOBAL_RUN_THROUGH -> {
                isGlobalRunThroughEnabled = !isGlobalRunThroughEnabled
                updateGlobalRunThroughInPrefs(isGlobalRunThroughEnabled)
                Log.d(TAG, "Global Run Through toggled to: $isGlobalRunThroughEnabled")
                sendBroadcast(Intent(ACTION_GLOBAL_RUN_THROUGH_STATE_CHANGED).setPackage(packageName).putExtra("is_enabled", isGlobalRunThroughEnabled))
            }
            ACTION_PLAY_PAUSE -> {
                if (isSwitchArmed) {
                    session.controller.transportControls.play()
                } else if (player?.isPlaying == true) {
                    session.controller.transportControls.pause() // This is "pause and queue"
                } else {
                    session.controller.transportControls.play()
                }
            }
            ACTION_PLAY -> session.controller.transportControls.play()
            // FIX: Differentiate pause types
            ACTION_PAUSE -> session.controller.transportControls.pause() // This is "pause and queue"
            ACTION_PAUSE_ONLY -> pauseInternal(withFade = true, autoQueue = false) // This is "pause only"

            ACTION_STOP -> session.controller.transportControls.stop()
            ACTION_NEXT -> session.controller.transportControls.skipToNext()
            ACTION_PREV -> session.controller.transportControls.skipToPrevious()
            ACTION_SEEK_TO -> {
                val pos = intent.getLongExtra(EXTRA_POSITION_MS, -1L)
                if (pos != -1L) {
                    seekInternal(pos)
                }
            }
            ACTION_VOLUME_UP -> adjustVolume(AudioManager.ADJUST_RAISE)
            ACTION_VOLUME_DOWN -> adjustVolume(AudioManager.ADJUST_LOWER)
        }
        return START_STICKY
    }


    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        Log.d(TAG, "onTaskRemoved")
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        Log.d(TAG, "onDestroy")
        positionUpdateHandler.removeCallbacks(positionUpdater)
        handler.removeCallbacksAndMessages(null)
        volumeAnimator?.cancel()
        releasePlayer()
        session.isActive = false
        session.release()
    }

    private fun ensurePlayer(): Boolean {
        if (player == null) {
            Log.d(TAG, "New Player")
            player = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setOnCompletionListener { Log.d(TAG, "Complete"); handleTrackCompletion() }
                setOnErrorListener { _, w, e -> Log.e(TAG, "Player Error w=$w e=$e"); updatePlaybackState(PlaybackStateCompat.STATE_ERROR); true }
            }
        }
        return true
    }

    private fun handleTrackCompletion() {
        handler.removeCallbacks(endTrimChecker)
        if (currentIsLooping && currentEndMs == null) {
            Log.d(TAG, "Native loop");
            if(currentRunThrough || isGlobalRunThroughEnabled) {
                Log.d(TAG, "Loop overridden by Run Through");
                nextInternal(true)
            } else {
                player?.seekTo(currentStartMs.toInt())
                player?.start()
                updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
                scheduleEndTrimCheck()
            }
        }
        else if (currentIsLooping && currentEndMs != null) {
            Log.d(TAG, "Manual loop");
            if(currentRunThrough || isGlobalRunThroughEnabled) {
                Log.d(TAG, "Loop overridden by Run Through");
                nextInternal(true)
            } else {
                player?.seekTo(currentStartMs.toInt()); player?.start(); updatePlaybackState(PlaybackStateCompat.STATE_PLAYING); scheduleEndTrimCheck()
            }
        }
        else {
            Log.d(TAG, "Track end, advance.");
            val autoStart = currentRunThrough || isGlobalRunThroughEnabled
            nextInternal(autoStart) // autoStart based on runThrough
        }
    }


    private fun prepareIfNeeded(): Boolean {
        if (playlistUris.isEmpty()) { Log.w(TAG, "Prepare failed: Playlist empty."); return false }
        currentIndex = currentIndex.coerceIn(playlistUris.indices)
        val uri = playlistUris[currentIndex]
        ensurePlayer(); val p = player ?: return false
        if (isPrepared && lastLoadedUri == uri) {
            Log.d(TAG, "Already prepared for $uri")
            if (currentStartMs > 0 && p.currentPosition < currentStartMs) {
                try { p.seekTo(currentStartMs.toInt()) } catch (e: Exception) { Log.e(TAG, "Seek failed", e)}
            }
            try { p.isLooping = currentIsLooping && currentEndMs == null } catch (e: Exception) { Log.e(TAG, "Set looping failed", e)}
            p.setVolume(currentVolume, currentVolume) // <-- 9. APPLY VOLUME
            return true
        }
        Log.d(TAG, "Prep track $currentIndex: $uri")
        return try {
            p.reset(); p.setDataSource(this, uri); p.prepare()
            isPrepared = true; lastLoadedUri = uri; updateMetadataFor(uri)
            if (currentStartMs > 0) {
                try { p.seekTo(currentStartMs.toInt()) } catch (e: Exception) { Log.e(TAG, "Seek failed after prepare", e)}
            }
            try { p.isLooping = currentIsLooping && currentEndMs == null } catch (e: Exception) { Log.e(TAG, "Set looping failed after prepare", e)}
            p.setVolume(currentVolume, currentVolume) // <-- 10. APPLY VOLUME
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Prep err $currentIndex: ${e.message}", e); isPrepared = false
            updatePlaybackState(PlaybackStateCompat.STATE_ERROR); startForeground(NOTIF_ID, buildNotification()); false
        }
    }


    private fun scheduleEndTrimCheck() {
        handler.removeCallbacks(endTrimChecker)
        currentEndMs?.let { endMs ->
            player?.let { p ->
                if (p.isPlaying) {
                    val cur = try { p.currentPosition.toLong() } catch (_: Exception) { -1L }
                    if (cur == -1L || cur >= endMs) return
                    val delay = (endMs - cur).coerceIn(50L, 1000L)
                    Log.d(TAG, "Sched end check $endMs in ${delay}ms (cur:$cur)")
                    handler.postDelayed(endTrimChecker, delay)
                }
            }
        }
    }

    private fun updateMetadataFor(uri: Uri) {
        val title = try { applicationContext.getUriLabel(uri) } catch (e: Exception) { "Unknown Track"}
        session.setMetadata(MediaMetadataCompat.Builder().putString(MediaMetadataCompat.METADATA_KEY_TITLE, title).build())
    }

    private fun requestFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= 26) {
            val afr = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN).setOnAudioFocusChangeListener {}.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build()).build()
            focusReq = afr; audioMgr.requestAudioFocus(afr) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else { @Suppress("DEPRECATION") (audioMgr.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) }
    }

    private fun abandonFocus() {
        if (Build.VERSION.SDK_INT >= 26) { focusReq?.let { audioMgr.abandonAudioFocusRequest(it) }; focusReq = null }
        else { @Suppress("DEPRECATION") audioMgr.abandonAudioFocus(null) }
    }

    private fun playInternal(withFade: Boolean = false) {
        Log.d(TAG, "playInternal");
        cancelFade()
        if (!prepareIfNeeded() || !requestFocus()) {
            Log.w(TAG, "Play failed: Prepare=${prepareIfNeeded()} Focus=${requestFocus()}")
            return
        }
        if (isSwitchArmed) {
            Log.w(TAG, "playInternal called but switch is armed. Firing broadcast.")
            isSwitchArmed = false
            updateSwitchArmedStateInPrefs(false)
            sendBroadcast(Intent(ACTION_PERFORM_ARMED_SWITCH).setPackage(packageName))
            return
        }
        player?.let {
            try {
                it.setVolume(currentVolume, currentVolume); it.start(); // <-- 11. USE CURRENT VOLUME
                updatePlaybackState(PlaybackStateCompat.STATE_PLAYING);
                startForeground(NOTIF_ID, buildNotification());
                scheduleEndTrimCheck();
                positionUpdateHandler.removeCallbacks(positionUpdater);
                positionUpdateHandler.post(positionUpdater)
            } catch (e: IllegalStateException) {
                Log.e(TAG, "Player start failed", e)
                updatePlaybackState(PlaybackStateCompat.STATE_ERROR)
            }
        }
    }


    // FIX: Modified signature to accept autoQueue flag
    private fun pauseInternal(withFade: Boolean = false, autoQueue: Boolean = true) {
        Log.d(TAG, "pauseInternal f=$withFade autoQueue=$autoQueue");
        handler.removeCallbacks(endTrimChecker);
        positionUpdateHandler.removeCallbacks(positionUpdater)

        if (player?.isPlaying == true) {
            val lastPos = try { player!!.currentPosition.toLong() } catch (_: Exception) { 0L };
            getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putLong("current_playback_pos_ms", lastPos).apply()
        }

        // --- THIS IS THE NEW LOGIC ---
        // Check if the autoQueue behavior should be suppressed by the track's flag
        val shouldAutoQueue = autoQueue && !currentPauseAndHold
        if (currentPauseAndHold) {
            Log.d(TAG, "Pause and Hold is active. Suppressing auto-queue.")
        }
        // --- END OF NEW LOGIC ---

        cancelFade()
        isFadingIn = false
        player?.let { mp ->
            if (mp.isPlaying) {
                if (withFade && fadeDurationMillis > 100) {
                    Log.d(TAG, "Starting fade out...")
                    startFadeOut {
                        Log.d(TAG, "Fade complete.")
                        if (mp.isPlaying) {
                            try { mp.pause() } catch (e: IllegalStateException){ Log.e(TAG, "Pause after fade failed", e)}
                        }
                        updatePlaybackState(PlaybackStateCompat.STATE_PAUSED);
                        startForeground(NOTIF_ID, buildNotification());
                        abandonFocus();

                        // FIX: Check shouldAutoQueue flag before queueing next
                        if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistUris.size > 1) { // <-- USE shouldAutoQueue
                            Log.d(TAG, "Fade done, cue next.");
                            nextInternal(false) // Prepare next track
                        } else {
                            Log.d(TAG, "Fade done, autoQueue is false or hold is active, not cueing next.")
                        }
                    }
                } else {
                    try { mp.pause() } catch (e: IllegalStateException){ Log.e(TAG, "Pause without fade failed", e)}
                    updatePlaybackState(PlaybackStateCompat.STATE_PAUSED);
                    startForeground(NOTIF_ID, buildNotification());
                    abandonFocus();

                    // FIX: Check shouldAutoQueue flag before queueing next
                    if (shouldAutoQueue && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistUris.size > 1) { // <-- USE shouldAutoQueue
                        Log.d(TAG, "Paused, cue next.");
                        nextInternal(false) // Prepare next track
                    }
                }
            } else {
                Log.d(TAG, "pauseInternal: not playing.")
                updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)

                // FIX: Check shouldAutoQueue flag before queueing next
                if (shouldAutoQueue && !isSwitchArmed && !(currentRunThrough || isGlobalRunThroughEnabled) && playlistUris.size > 1) { // <-- USE shouldAutoQueue
                    val nextIdx = (currentIndex + 1).mod(playlistUris.size)
                    if (!isPrepared || lastLoadedUri != playlistUris[nextIdx]) {
                        Log.d(TAG, "Was paused, ensure next cued.")
                        nextInternal(false) // Prepare next track
                    }
                }
            }
        } ?: run { Log.w(TAG, "pauseInternal: player null."); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED); abandonFocus() }
    }



    private fun stopInternal() {
        Log.d(TAG, "stopInternal"); handler.removeCallbacks(endTrimChecker); positionUpdateHandler.removeCallbacks(positionUpdater)
        getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit().putLong("current_playback_pos_ms", 0L).apply()
        cancelFade();
        try {
            player?.let { if (it.isPlaying || isPrepared) it.stop() }
        } catch (e: IllegalStateException) {
            Log.e(TAG, "Error stopping player: ${e.message}")
            try { player?.reset() } catch (re: Exception) { Log.e(TAG, "Error resetting player after stop failed: ${re.message}")}
        }
        isPrepared = false
        isSwitchArmed = false
        updateSwitchArmedStateInPrefs(false)
        session.isActive = false // Release control of media buttons
        abandonFocus(); updatePlaybackState(PlaybackStateCompat.STATE_STOPPED); startForeground(NOTIF_ID, buildNotification())
    }

    private fun seekInternal(pos: Long) {
        if (player == null) return
        val seekPosition = pos.coerceAtLeast(currentStartMs)
        val finalPosition = currentEndMs?.let { endMs ->
            seekPosition.coerceAtMost(endMs)
        } ?: seekPosition

        Log.d(TAG, "seekInternal: req=$pos, start=$currentStartMs, end=$currentEndMs, final=$finalPosition")

        try {
            player?.seekTo(finalPosition.toInt())
            getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
                .putLong("current_playback_pos_ms", finalPosition).apply()
            player?.let {
                if (it.isPlaying) {
                    updatePlaybackState(PlaybackStateCompat.STATE_PLAYING)
                    scheduleEndTrimCheck()
                } else {
                    updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Seek failed", e)
        }
    }


    private fun startFadeOut(onFadeComplete: () -> Unit) {
        volumeAnimator?.cancel()
        isFadingOut = true
        player?.let { mp ->
            if (!mp.isPlaying) { Log.d(TAG,"FadeOut: Not playing"); isFadingOut = false; onFadeComplete(); return }
            Log.d(TAG, "FadeOut: Starting fade over ${fadeDurationMillis}ms from $currentVolume")
            volumeAnimator = ValueAnimator.ofFloat(currentVolume, 0.0f).apply { // <-- 12. USE CURRENT VOLUME
                duration = fadeDurationMillis; interpolator = LinearInterpolator()
                addUpdateListener { anim -> val vol = anim.animatedValue as Float; try { mp.setVolume(vol, vol) } catch (e: Exception) { Log.w(TAG, "FadeOut: setVolume failed", e); cancel() } }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(anim: android.animation.Animator) { Log.d(TAG, "FadeOut: Animation End."); isFadingOut = false; onFadeComplete(); volumeAnimator = null }
                    override fun onAnimationCancel(anim: android.animation.Animator) { Log.d(TAG, "FadeOut: Animation Cancel."); isFadingOut = false; volumeAnimator = null }
                })
            }
            volumeAnimator?.start(); updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
        } ?: run { Log.w(TAG, "FadeOut: Player null."); isFadingOut = false; onFadeComplete() }
    }

    private fun startFadeIn() {
        volumeAnimator?.cancel()
        isFadingIn = true
        player?.let { mp ->
            Log.d(TAG, "FadeIn: Starting fade over ${fadeDurationMillis}ms to $currentVolume")
            mp.setVolume(0.0f, 0.0f)
            try { mp.start() } catch (e: Exception) { Log.e(TAG, "FadeIn: Player start failed", e); isFadingIn = false; return }

            volumeAnimator = ValueAnimator.ofFloat(0.0f, currentVolume).apply { // <-- 13. USE CURRENT VOLUME
                duration = fadeDurationMillis; interpolator = LinearInterpolator()
                addUpdateListener { anim -> val vol = anim.animatedValue as Float; try { mp.setVolume(vol, vol) } catch (e: Exception) { Log.w(TAG, "FadeIn: setVolume failed", e); cancel() } }
                addListener(object : android.animation.AnimatorListenerAdapter() {
                    override fun onAnimationEnd(anim: android.animation.Animator) { Log.d(TAG, "FadeIn: Animation End."); isFadingIn = false; volumeAnimator = null; }
                    override fun onAnimationCancel(anim: android.animation.Animator) { Log.d(TAG, "FadeIn: Animation Cancel."); isFadingIn = false; volumeAnimator = null }
                })
            }
            volumeAnimator?.start()
        } ?: run { Log.w(TAG, "FadeIn: Player null."); isFadingIn = false }
    }



    private fun cancelFade() {
        if (volumeAnimator?.isRunning == true) { Log.d(TAG, "Cancel fade."); volumeAnimator?.cancel() }
        volumeAnimator = null
        isFadingIn = false
        isFadingOut = false
        try {
            if (player?.isPlaying == false) {
                player?.setVolume(currentVolume, currentVolume) // <-- 14. USE CURRENT VOLUME
            }
        } catch (e: Exception) {}
    }

    private fun nextInternal(autoStart: Boolean) {
        Log.d(TAG, "next auto=$autoStart");
        if (playlistUris.isEmpty()) return;
        isSwitchArmed = false
        updateSwitchArmedStateInPrefs(false)

        player?.pause()
        releasePlayer() // Release player to re-create it fresh for next track if needed

        if (!advanceIndex(+1)) {
            stopInternal() // No next track, stop playback.
            return
        }

        isPrepared = false;
        updateCurrentIndexInPrefs();
        loadPropertiesForCurrentIndex();

        if (autoStart) {
            playInternal(false)
        } else {
            prepareIfNeeded()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            startForeground(NOTIF_ID, buildNotification())
        }
    }
    private fun prevInternal(autoStart: Boolean) {
        Log.d(TAG, "prev auto=$autoStart");
        if (playlistUris.isEmpty()) return;
        isSwitchArmed = false
        updateSwitchArmedStateInPrefs(false)

        player?.pause()
        releasePlayer() // Release player to re-create it fresh for previous track if needed

        if (!advanceIndex(-1)) {
            stopInternal(); // No previous track, stop playback.
            return
        }

        isPrepared = false;
        updateCurrentIndexInPrefs();
        loadPropertiesForCurrentIndex();

        if (autoStart) {
            playInternal(false)
        } else {
            prepareIfNeeded()
            updatePlaybackState(PlaybackStateCompat.STATE_PAUSED)
            startForeground(NOTIF_ID, buildNotification())
        }
    }

    // 15. UPDATE loadPropertiesForCurrentIndex
    private fun loadPropertiesForCurrentIndex() {
        Log.d(TAG, "Load props idx $currentIndex");
        val tracks = applicationContext.loadTracks();
        if (currentIndex in playlistUris.indices) {
            val currentUri = playlistUris[currentIndex]
            val trackData = tracks.find { it.uri == currentUri }
            if (trackData != null) {
                currentStartMs = trackData.startMs;
                currentEndMs = trackData.endMs;
                currentIsLooping = trackData.isLooping;
                currentRunThrough = trackData.runThrough;
                currentPauseAndHold = trackData.pauseAndHold;
                currentVolume = trackData.volume; // <-- ADD THIS
                Log.d(TAG, "Loaded: L=${trackData.isLooping} R=${trackData.runThrough} S=${trackData.startMs} E=${trackData.endMs} H=${trackData.pauseAndHold} V=${trackData.volume}") // <-- MODIFIED LOG
            } else {
                Log.w(TAG, "Track data not found for URI ${currentUri}, reset props");
                currentStartMs = 0; currentEndMs = null; currentIsLooping = false; currentRunThrough = false; currentPauseAndHold = false; currentVolume = 1.0f // <-- MODIFIED
            }
        } else {
            Log.w(TAG, "Idx $currentIndex OOB ${playlistUris.size}, reset props");
            currentStartMs = 0; currentEndMs = null; currentIsLooping = false; currentRunThrough = false; currentPauseAndHold = false; currentVolume = 1.0f // <-- MODIFIED
        }
    }


    private fun loadInitialSettingsFromPrefs() {
        val p = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        fadeDurationMillis = (p.getFloat("fade_duration_s", 3.0f) * 1000).toLong().coerceAtLeast(100L)
        isSwitchArmed = p.getBoolean("is_switch_armed", false)
        isGlobalRunThroughEnabled = p.getBoolean("is_global_run_through", false)
        loadPropertiesForCurrentIndex()
    }
    private fun advanceIndex(delta: Int): Boolean {
        if (playlistUris.isEmpty()) {
            Log.d(TAG, "Advance failed: Playlist empty."); return false
        }

        val newIndex = currentIndex + delta
        return if (newIndex >= 0 && newIndex < playlistUris.size) {
            currentIndex = newIndex
            Log.d(TAG, "Index advanced $delta to $currentIndex")
            true
        } else {
            Log.d(TAG, "Index advance $delta failed (OOB: $newIndex for size ${playlistUris.size}). Current: $currentIndex")
            false // Could not advance within bounds
        }
    }
    private fun toggle() {
        Log.d(TAG, "toggle");
        cancelFade();
        player?.let {
            if (it.isPlaying) {
                pauseInternal(true) // This is "pause and queue"
            } else {
                playInternal(false)
            }
        } ?: playInternal(false)
    }

    private fun releasePlayer() { Log.d(TAG, "Release Player"); handler.removeCallbacks(endTrimChecker); cancelFade();
        try { player?.release() } catch (e: Exception) { Log.e(TAG, "Error releasing player", e) }
        player = null; isPrepared = false; lastLoadedUri = null }

    private fun updatePlaybackState(state: Int) {
        val actions = (PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE
                or PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_STOP
                or PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
                or PlaybackStateCompat.ACTION_SEEK_TO)
        val pos = try { player?.currentPosition?.toLong() ?: PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN } catch (_: Exception) { PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN }
        val sb = PlaybackStateCompat.Builder().setActions(actions)
        val validPos = if (pos >= 0) pos else PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN

        if (state == PlaybackStateCompat.STATE_PLAYING || state == PlaybackStateCompat.STATE_PAUSED) {
            sb.setState(state, validPos, 1.0f)
        } else {
            sb.setState(state, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
        }
        try {
            session.setPlaybackState(sb.build())

            // FIX: Broadcast the state change locally
            val intent = Intent(ACTION_PLAYBACK_STATE_CHANGED)
            intent.putExtra(EXTRA_PLAYBACK_STATE, state)
            localBroadcastManager.sendBroadcast(intent)

            // FIX: Also save to prefs for the runnable
            getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
                .putInt("current_playback_state", state).apply()

        } catch (e: Exception) {
            Log.e(TAG, "Set state fail", e)
        }
    }


    private fun buildNotification(): Notification {
        val title = if (playlistUris.isNotEmpty() && currentIndex in playlistUris.indices) {
            try { applicationContext.getUriLabel(playlistUris[currentIndex]) } catch (e: Exception) { "Unknown Track"}
        } else "No track"
        val state = try { session.controller?.playbackState?.state ?: PlaybackStateCompat.STATE_NONE } catch (_: Exception) { PlaybackStateCompat.STATE_NONE }
        val isPlaying = state == PlaybackStateCompat.STATE_PLAYING
        val intent = Intent(this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or flagImmutable())

        val playI = R.drawable.ic_play_notif; val pauseI = R.drawable.ic_pause_notif; val nextI = R.drawable.ic_next_notif; val prevI = R.drawable.ic_prev_notif; val stopI = R.drawable.ic_stop_notif
        val ppA = NotificationCompat.Action(if (isPlaying) pauseI else playI, if (isPlaying) "Pause" else "Play", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_PLAY_PAUSE))
        val nextA = NotificationCompat.Action(nextI, "Next", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_SKIP_TO_NEXT))
        val prevA = NotificationCompat.Action(prevI, "Prev", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS))
        val stopA = NotificationCompat.Action(stopI, "Stop", MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_STOP))

        return NotificationCompat.Builder(this, NOTIF_CHANNEL_ID)
            .setContentTitle("Maestro Tap")
            .setContentText(title)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentIntent(pi)
            .setDeleteIntent(MediaButtonReceiver.buildMediaButtonPendingIntent(this, PlaybackStateCompat.ACTION_STOP))
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(prevA)
            .addAction(ppA)
            .addAction(nextA)
            .addAction(stopA)
            .setStyle(androidx.media.app.NotificationCompat.MediaStyle()
                .setMediaSession(session.sessionToken)
                .setShowActionsInCompactView(0, 1, 2))
            .setOngoing(isPlaying)
            .build()
    }

    private fun createNotificationChannelIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(NOTIF_CHANNEL_ID) == null) {
                val c = NotificationChannel(NOTIF_CHANNEL_ID, "MaestroTap Playback", NotificationManager.IMPORTANCE_LOW).apply { description = "Playback controls" }
                nm.createNotificationChannel(c); Log.d(TAG, "Notif chan created.")
            }
        }
    }
    private fun adjustVolume(direction: Int) {
        audioMgr.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
    }
    private fun flagImmutable(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
}