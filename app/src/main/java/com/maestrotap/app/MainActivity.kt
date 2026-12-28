package com.maestrotap.app

import android.Manifest
import android.content.pm.PackageManager
import androidx.core.app.ActivityCompat
import io.flic.flic2libandroid.Flic2Button
import io.flic.flic2libandroid.Flic2Manager
import io.flic.flic2libandroid.Flic2ScanCallback
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch 
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.appcompat.app.AlertDialog
import android.app.Dialog
import android.text.TextWatcher // Import TextWatcher
import android.content.Context
import android.content.Intent
import android.content.IntentFilter // Import IntentFilter
import android.graphics.Color // <-- Added missing import
import android.graphics.PorterDuff // Import PorterDuff
import android.graphics.drawable.Drawable
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.DocumentsContract
import android.support.v4.media.session.PlaybackStateCompat // FIX: Import
import androidx.localbroadcastmanager.content.LocalBroadcastManager // FIX: Import
import android.util.Log
import android.view.LayoutInflater // Added import
import android.view.View
import android.view.MotionEvent
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton // Import ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.maestrotap.app.MusicService
// FIX: Import the broadcast actions from MusicService
import com.maestrotap.app.MusicService.Companion.ACTION_PERFORM_ARMED_SWITCH
import com.maestrotap.app.MusicService.Companion.ACTION_DISARM_SWITCH
// Import seek actions
import com.maestrotap.app.MusicService.Companion.ACTION_SEEK_TO
import com.maestrotap.app.MusicService.Companion.EXTRA_POSITION_MS

import java.util.Collections // Import Collections
import java.util.Locale
import android.os.Handler
import android.os.Looper
import android.content.BroadcastReceiver // Import BroadcastReceiver
import android.view.WindowManager
import com.maestrotap.app.databinding.ActivityMainBinding
import com.maestrotap.app.databinding.DialogFullscreenNowPlayingBinding
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.compose.runtime.*

class MainActivity : AppCompatActivity(), TrackActionListener, PlaylistActionListener, TrackMoveListener {

    private lateinit var binding: ActivityMainBinding
    private var fullscreenNowPlayingDialog: Dialog? = null
    private var fullscreenNowPlayingBinding: DialogFullscreenNowPlayingBinding? = null
    private var latestPlaybackState = PlaybackStateCompat.STATE_NONE

    private val PERMISSION_REQUEST_CODE = 1
    private val STORAGE_PERMISSION_REQUEST_CODE = 2

    companion object {
        const val RESULT_SUCCESS = 0
        const val RESULT_FAILED_ALREADY_RUNNING = 1
        const val RESULT_FAILED_BLUETOOTH_OFF = 2
        const val RESULT_FAILED_SCAN_ERROR = 3
        const val RESULT_FAILED_NO_NEW_BUTTONS_FOUND = 4
        const val RESULT_FAILED_BUTTON_ALREADY_CONNECTED_TO_OTHER_DEVICE = 5
        const val RESULT_FAILED_CONNECT_TIMED_OUT = 6
        const val RESULT_FAILED_VERIFY_TIMED_OUT = 7
        const val RESULT_SYSTEM_PAIRING_DIALOG_NOT_ACCEPTED = 8
    }

    fun getCurrentPlaybackPos(): Long {
        return getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).getLong("current_playback_pos_ms", 0L)
    }

    private fun hasPermissions(): Boolean {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions.add(Manifest.permission.CAMERA)
        permissions.add(Manifest.permission.RECORD_AUDIO)
        
        if (Build.VERSION.SDK_INT < 33) {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        
        if (Build.VERSION.SDK_INT < 31) {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
        }
        
        return permissions.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }

    private fun requestPermissions() {
        val permissions = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 33) permissions.add(Manifest.permission.POST_NOTIFICATIONS)
        permissions.add(Manifest.permission.CAMERA)
        permissions.add(Manifest.permission.RECORD_AUDIO)

        if (Build.VERSION.SDK_INT < 33) {
            permissions.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }

        if (Build.VERSION.SDK_INT < 31) {
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        } else {
            permissions.add(Manifest.permission.BLUETOOTH_SCAN)
            permissions.add(Manifest.permission.BLUETOOTH_CONNECT)
            permissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            permissions.add(Manifest.permission.ACCESS_COARSE_LOCATION)
        }
        ActivityCompat.requestPermissions(this, permissions.toTypedArray(), PERMISSION_REQUEST_CODE)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == PERMISSION_REQUEST_CODE) {
            if (grantResults.isNotEmpty() && grantResults.all { it == PackageManager.PERMISSION_GRANTED }) {
                performFlicScan()
            } else {
                Toast.makeText(this, "Permissions required to scan for Flic buttons", Toast.LENGTH_SHORT).show()
            }
        } else if (requestCode == STORAGE_PERMISSION_REQUEST_CODE &&
            (grantResults.isEmpty() || grantResults[0] != PackageManager.PERMISSION_GRANTED)) {
            Toast.makeText(
                this,
                "Storage permission is required to play restored SD-card tracks.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun ensureLegacyStoragePermission() {
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) !=
            PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE),
                STORAGE_PERMISSION_REQUEST_CODE
            )
        }
    }

    private fun startFlicScan() {
        if (hasPermissions()) {
            performFlicScan()
        } else {
            requestPermissions()
        }
    }

    private fun performFlicScan() {
        binding.txtStatus.text = "Preparing Bluetooth for Flic pairing..."
        Log.d("Flic2", "Starting Flic scan...")
        val manager = Flic2Manager.getInstance()
        val existingButtons = manager.buttons.toList()
        existingButtons.forEach { it.disconnectOrAbortPendingConnection() }
        FlicDiagnostics.record(this, "main pairing scan requested; paused ${existingButtons.size} existing button(s)")

        Handler(Looper.getMainLooper()).postDelayed({
        binding.txtStatus.text = "Scanning for Flic..."
        manager.startScan(object : Flic2ScanCallback {
            override fun onDiscoveredAlreadyPairedButton(button: Flic2Button) {
                Log.d("Flic2", "onDiscoveredAlreadyPairedButton: ${button.name}")
                binding.txtStatus.text = "Found paired button: ${button.name}; still looking for the new Flic..."
            }

            override fun onDiscovered(bdAddr: String) {
                Log.d("Flic2", "onDiscovered: $bdAddr")
                binding.txtStatus.text = "Found Flic, connecting..."
            }

            override fun onConnected() {
                Log.d("Flic2", "onConnected")
                binding.txtStatus.text = "Connected, pairing..."
            }

            override fun onAskToAcceptPairRequest() {
                binding.txtStatus.text = "Accept Pair & Connect in Android Bluetooth settings."
                FlicDiagnostics.record(this@MainActivity, "main system pairing confirmation requested; opening Bluetooth settings")
                Toast.makeText(this@MainActivity, "Tap Pair or Pair & Connect in Bluetooth settings", Toast.LENGTH_LONG).show()
                try {
                    startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
                } catch (e: Exception) {
                    Log.e("Flic2", "Could not open Bluetooth settings for pairing confirmation", e)
                }
            }



            override fun onComplete(result: Int, subCode: Int, button: Flic2Button?) {
                existingButtons.forEach { it.connect() }
                FlicDiagnostics.record(this@MainActivity, "main pairing scan complete result=$result subCode=$subCode; reconnecting ${existingButtons.size} button(s)")
                Log.d("Flic2", "Scan complete: result=$result, subCode=$subCode, button=${button?.name}")
                if (result == RESULT_SUCCESS) {
                    if (button != null) {
                        binding.txtStatus.text = "Paired button: ${button.name}"
                        connectFlicButton(button)
                    } else {
                        binding.txtStatus.text = "Scan complete, but no button object returned."
                        Log.w("Flic2", "Scan successful but no button returned.")
                    }
                } else {
                    val errorMsg = when (result) {
                        RESULT_FAILED_ALREADY_RUNNING -> "A Flic scan is already running. Please wait."
                        RESULT_FAILED_BLUETOOTH_OFF -> "Bluetooth is turned off. Please turn it on and try again."
                        RESULT_FAILED_SCAN_ERROR -> "Android could not start the Bluetooth scan. Wait 30 seconds and try once."
                        RESULT_FAILED_NO_NEW_BUTTONS_FOUND -> "No new Flic found. Hold it for 7 seconds until it blinks."
                        RESULT_FAILED_BUTTON_ALREADY_CONNECTED_TO_OTHER_DEVICE -> "This Flic is connected to another phone, tablet, or computer. Turn Bluetooth off on that device, then hold the Flic for 7 seconds and scan again."
                        RESULT_FAILED_CONNECT_TIMED_OUT -> "The Flic was found, but connecting timed out. Put it closer and try again."
                        RESULT_FAILED_VERIFY_TIMED_OUT -> "The Flic was found, but verification timed out. Try again."
                        RESULT_SYSTEM_PAIRING_DIALOG_NOT_ACCEPTED -> "Pairing was not accepted. Scan again and accept Android's pairing dialog."
                        io.flic.flic2libandroid.Flic2ButtonListener.FAILURE_BUTTON_NOT_IN_PAIRABLE_MODE ->
                            "Flic found, but it is not in pairing mode. Hold it for 7 seconds until it flashes, release it, then scan immediately."
                        else -> "Flic scan failed (code $result/$subCode)."
                    }
                    Log.e("Flic2", "Scan failed: $errorMsg")
                    binding.txtStatus.text = "Scan failed. See message."
                    Toast.makeText(this@MainActivity, errorMsg, Toast.LENGTH_LONG).show()
                }
            }
        })
        }, 1500L)
    }

    fun connectFlicButton(button: Flic2Button) {
        Log.d("Flic2", "Connecting to Flic button: ${button.name}")
        button.connect()

        // Restart the service to make sure the listener is attached
        val intent = Intent(this, Flic2SampleService::class.java)
        stopService(intent)
        ContextCompat.startForegroundService(this, intent)
    }

    // --- Pro Version Manager ---
    private lateinit var proVersionManager: ProVersionManager
    private var isProUser: Boolean = false // State to hold pro user status
    // ---------------------------

    // --- UI Components ---
    // All UI component declarations are now handled by ViewBinding
    // and can be removed from here.
    // ---------------------

    // --- State ---
    private lateinit var trackListAdapter: TrackListAdapter
    private lateinit var playlistAdapter: PlaylistAdapter
    private var activeLists: MutableList<LoadedListInfo> = mutableListOf()
    private var currentActiveListIndex = 0
    private var allSavedTracks: MutableList<Track> = mutableListOf()
    private var stagingTracks: MutableList<Track> = mutableListOf()
    private var allPlaylists: MutableList<Playlist> = mutableListOf()
    private var currentTrackIndex = -1
    private var fadeDurationSeconds: Float = 3.0f
    private var activeTab: TextView? = null
    private var viewingPlaylist: Playlist? = null
    private var isViewingRoutines = false
    private var isSwitchArmed = false
    private var isUserInteracting = false
    private var isPlaybackUiActive = false
    private var sessionTimeSeconds: Long = 0
    private var isSessionTimerRunning: Boolean = false
    // ---------------------

    // --- System & Helpers ---
    private val prefs by lazy { getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE) }
    private val handler = Handler(Looper.getMainLooper())
    private var itemTouchHelper: ItemTouchHelper? = null

    private fun hasBluetoothLE(): Boolean {
        return packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
    }

    private val sessionTimerHandler = Handler(Looper.getMainLooper())
    private val sessionTimerRunnable = object : Runnable {
        override fun run() {
            sessionTimeSeconds++
            val hours = sessionTimeSeconds / 3600
            val minutes = (sessionTimeSeconds % 3600) / 60
            val seconds = sessionTimeSeconds % 60
            binding.sessionTimer.text = String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
            sessionTimerHandler.postDelayed(this, 1000)
        }
    }

    private fun startSessionTimer() {
        if (!isProUser) {
            return
        }
        if (!isSessionTimerRunning) {
            binding.sessionTimer.visibility = View.VISIBLE
            binding.btnResetTimer.visibility = View.VISIBLE
            isSessionTimerRunning = true
            sessionTimerHandler.post(sessionTimerRunnable)
        }
    }

    private fun stopSessionTimer() {
        isSessionTimerRunning = false
        sessionTimerHandler.removeCallbacks(sessionTimerRunnable)
    }

    fun redirectToPlayStore() {
        val appPackageName = packageName
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$appPackageName")))
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$appPackageName")))
        }
    }

    private fun resetSessionTimer() {
        if (!isProUser) {
            return
        }
        stopSessionTimer()
        sessionTimeSeconds = 0
        binding.sessionTimer.text = "00:00:00"
        binding.sessionTimer.visibility = View.GONE
        binding.btnResetTimer.visibility = View.GONE
    }

    private fun manualResetWithPrompt() {
        if (!isProUser) {
            return
        }

        // Only prompt if they had a significant session (e.g. > 10 mins)
        if (sessionTimeSeconds > 600) {
            val hasReviewed = prefs.getBoolean("has_prompted_review", false)
            if (!hasReviewed) {
                showReviewPrompt()
            }
        }
        resetSessionTimer()
    }

    private fun showTrialExpiredPrompt() {
        AlertDialog.Builder(this)
            .setTitle("Trial Period Ended")
            .setMessage("Your 3-month Pro trial has finished. We hope you enjoyed the advanced features! Would you mind leaving a review? You can also upgrade to permanent Pro to keep your features.")
            .setPositiveButton("Rate & Review") { _, _ ->
                prefs.edit().putBoolean("has_prompted_expiry", true).apply()
                redirectToPlayStore()
            }
            .setNeutralButton("Upgrade to Pro") { _, _ ->
                prefs.edit().putBoolean("has_prompted_expiry", true).apply()
                showUpgradeOptionsDialog()
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun showReviewPrompt() {
        AlertDialog.Builder(this)
            .setTitle("Enjoying MaestroTap?")
            .setMessage("We hope you had a great session! Would you mind leaving a quick review? It really helps us grow.")
            .setPositiveButton("Rate Now") { _, _ ->
                prefs.edit().putBoolean("has_prompted_review", true).apply()
                redirectToPlayStore()
            }
            .setNegativeButton("Later", null)
            .setNeutralButton("Don't ask again") { _, _ ->
                prefs.edit().putBoolean("has_prompted_review", true).apply()
            }
            .show()
    }
    // -----------------------

    override fun onTrackLongPressed(position: Int) {
        // Long press no longer needed as checkboxes are always visible
    }

    private fun clearSelection() {
        if (::trackListAdapter.isInitialized) {
            trackListAdapter.playlist.forEach { it.isSelected = false }
            binding.selectAllCheckbox.isChecked = false
            trackListAdapter.notifyDataSetChanged()
        }
        updateMultiSelectHeader()
    }

    private fun updateMultiSelectHeader() {
        val selectedCount = if (::trackListAdapter.isInitialized) trackListAdapter.getSelectedTracks().size else 0
        if (selectedCount > 0) {
            binding.txtHeader.text = "$selectedCount selected (Tap to cancel)"
            binding.btnNowSelected.isEnabled = selectedCount == 1
            binding.btnNowSelected.alpha = if (selectedCount == 1) 1.0f else 0.5f
        } else {
            updateHeaderText()
            binding.btnNowSelected.isEnabled = true
            binding.btnNowSelected.alpha = 1.0f
        }
    }


    private val switchReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            Log.d("MainActivity", "Broadcast received: ${intent?.action}")
            when (intent?.action) {
                ACTION_PERFORM_ARMED_SWITCH -> {
                    Log.d("MainActivity", "Received ACTION_PERFORM_ARMED_SWITCH from service.")
                    setSwitchArmed(false)
                    if (activeLists.size > 1) {
                        switchPlayingList(1)
                    } else {
                        Log.w("MainActivity", "Armed switch triggered but no list to switch to.")
                    }
                }
                ACTION_DISARM_SWITCH -> {
                    Log.d("MainActivity", "Received ACTION_DISARM_SWITCH from service (e.g., pause).")
                    setSwitchArmed(false)
                }
            }
        }
    }

    private val playbackStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!isPlaybackUiActive) return

            when (intent?.action) {
                MusicService.ACTION_PLAYBACK_POSITION_CHANGED -> {
                    applyPlaybackProgress(
                        intent.getIntExtra(MusicService.EXTRA_TRACK_INDEX, currentTrackIndex),
                        intent.getLongExtra(MusicService.EXTRA_PLAYBACK_POSITION, 0L)
                    )
                    updateFullscreenNowPlaying()
                }
                MusicService.ACTION_PLAYBACK_STATE_CHANGED -> {
                    val newState = intent.getIntExtra(MusicService.EXTRA_PLAYBACK_STATE, PlaybackStateCompat.STATE_NONE)
                    latestPlaybackState = newState
                    val trackTitle = intent.getStringExtra("extra_track_title")?.uppercase() ?: ""
                    applyPlaybackProgress(
                        intent.getIntExtra(MusicService.EXTRA_TRACK_INDEX, currentTrackIndex),
                        intent.getLongExtra(MusicService.EXTRA_PLAYBACK_POSITION, 0L)
                    )

                    if (::trackListAdapter.isInitialized && activeTab == binding.tabControls) {
                        trackListAdapter.updatePlaybackState(newState)
                    }

                    if (newState == PlaybackStateCompat.STATE_PLAYING) {
                        binding.btnToggle.text = getString(R.string.pause)
                        startSessionTimer()

                        // Auto-switch to Camera tab if a video track starts
                        if (trackTitle.contains("[CAMERA_ON]") || trackTitle.contains("START_CAMERA") || trackTitle.contains("VIDEO TRACK")) {
                            if (activeTab != binding.tabMedia) {
                                setActiveTab(binding.tabMedia)
                            }
                        }
                    } else {
                        binding.btnToggle.text = getString(R.string.play)

                        // Auto-switch back to Controls if a video track stops/pauses
                        if (trackTitle.contains("[CAMERA_ON]") || trackTitle.contains("START_CAMERA") || trackTitle.contains("VIDEO TRACK")) {
                            if (activeTab == binding.tabMedia && newState != PlaybackStateCompat.STATE_PLAYING) {
                                setActiveTab(binding.tabControls)
                            }
                        }
                    }

                    if (newState == PlaybackStateCompat.STATE_STOPPED) {
                        stopSessionTimer()
                    }
                    updateFullscreenNowPlaying()
                }
            }
        }
    }

    private fun applyPlaybackProgress(trackIndex: Int, position: Long) {
        if (activeLists.isEmpty()) return
        val currentList = activeLists[0].tracks
        if (trackIndex !in currentList.indices) return

        if (trackIndex != currentTrackIndex) {
            currentTrackIndex = trackIndex
            if (activeTab == binding.tabControls && ::trackListAdapter.isInitialized &&
                currentActiveListIndex == 0 && !activeLists[0].isMinimized) {
                trackListAdapter.updateCurrentIndex(trackIndex)
                (binding.trackListRecyclerView.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(trackIndex, 0)
            }
        }

        if (activeTab == binding.tabControls && ::trackListAdapter.isInitialized &&
            currentActiveListIndex == 0 && !activeLists[0].isMinimized) {
            trackListAdapter.updatePlaybackPosition(position)
        }
    }


    private val pickAudioPlaylist =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            if (uris.isEmpty()) {
                Toast.makeText(this, getString(R.string.no_audio_selected), Toast.LENGTH_SHORT).show()
                return@registerForActivityResult
            }

            uris.forEach { uri: Uri -> persistReadPermission(uri) }
            val newTracks: List<Track> = toAudioTracks(uris)

            val tracksToAdd = newTracks

            if (tracksToAdd.isEmpty()) {
                return@registerForActivityResult
            }

            val startIndex = stagingTracks.size
            stagingTracks.addAll(tracksToAdd)

            if (activeTab == binding.varBtnAdd) {
                val needsAdapterUpdate = !::trackListAdapter.isInitialized || binding.trackListRecyclerView.adapter != trackListAdapter || trackListAdapter.mode != AdapterMode.STAGING
                if (needsAdapterUpdate) {
                    showAddTracksView()
                }
                try {
                    if (::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
                        trackListAdapter.notifyItemRangeInserted(startIndex, tracksToAdd.size)
                    } else {
                        if(::trackListAdapter.isInitialized) trackListAdapter.notifyDataSetChanged()
                    }
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error notifying adapter: ${e.message}")
                    if(::trackListAdapter.isInitialized) trackListAdapter.notifyDataSetChanged()
                }
            }
            Toast.makeText(this, getString(R.string.added_tracks_to_staging, tracksToAdd.size), Toast.LENGTH_SHORT).show()
            if (::binding.isInitialized && activeTab == binding.varBtnAdd) binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
        }

    private var sfxTargetTrack: Track? = null
    private val pickSfxLauncher =
        registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
            val track = sfxTargetTrack ?: return@registerForActivityResult
            if (uris.isEmpty()) return@registerForActivityResult

            val existingUris = track.pairedSfxUris.toSet()
            uris.forEach { uri ->
                persistReadPermission(uri)
                val name = getUriLabel(uri).replace(".mp3", "", ignoreCase = true)
                if (!existingUris.contains(uri.toString())) {
                    track.pairedSfxUris.add(uri.toString())
                    track.pairedSfxNames.add(name)
                }
            }

            saveTracks(allSavedTracks)
            savePlaylists(allPlaylists)
            trackListAdapter.notifyDataSetChanged()
            Toast.makeText(this, "Linked ${uris.size} SFX to ${track.title}", Toast.LENGTH_SHORT).show()

            // Notify service if this is the current track
            val playingTracks = activeLists.getOrNull(0)?.tracks ?: emptyList()
            if (playingTracks.isNotEmpty() && currentTrackIndex in playingTracks.indices && playingTracks[currentTrackIndex].id == track.id) {
                notifyServiceCurrentTrackUpdate()
            }
        }

    private var playlistsToExportJson: String? = null
    private val exportPlaylistsLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
            if (uri != null && playlistsToExportJson != null) {
                try {
                    contentResolver.openOutputStream(uri)?.use { outputStream ->
                        outputStream.write(playlistsToExportJson!!.toByteArray())
                    }
                    Toast.makeText(this, "Playlists exported successfully", Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error exporting playlists", e)
                    Toast.makeText(this, "Error exporting playlists", Toast.LENGTH_SHORT).show()
                } finally {
                    playlistsToExportJson = null
                }
            }
        }

    private val importPlaylistsLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
            if (uri != null) {
                try {
                    contentResolver.openInputStream(uri)?.use { inputStream ->
                        val jsonString = inputStream.bufferedReader().use { it.readText() }
                        val (importedPlaylists, importedTracks) = Playlist.fromJsonList(jsonString, this@MainActivity)
                        mergePlaylists(importedPlaylists, importedTracks)
                    }
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error importing playlists", e)
                    Toast.makeText(this, "Error importing playlists", Toast.LENGTH_SHORT).show()
                }
            }
        }

    private var initialPaddingLeft = 0
    private var initialPaddingTop = 0
    private var initialPaddingRight = 0
    private var initialPaddingBottom = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        com.maestrotap.app.camera.CameraStateStore.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        ensureLegacyStoragePermission()

        if (Build.VERSION.SDK_INT == 28) {
            binding.titleBadgeContainer.orientation = LinearLayout.VERTICAL
            binding.titleBadgeContainer.gravity = android.view.Gravity.START

            val proParams = binding.proLabel.layoutParams as LinearLayout.LayoutParams
            proParams.marginStart = 0
            proParams.topMargin = (4 * resources.displayMetrics.density).toInt()
            binding.proLabel.layoutParams = proParams

            binding.sessionTimer.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
        }

        initialPaddingLeft = binding.rootLayout.paddingLeft
        initialPaddingTop = binding.rootLayout.paddingTop
        initialPaddingRight = binding.rootLayout.paddingRight
        initialPaddingBottom = binding.rootLayout.paddingBottom

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { view, insets ->
            if (activeTab == binding.tabMedia) {
                view.setPadding(0, 0, 0, 0)
            } else {
                val systemBars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                view.setPadding(
                    initialPaddingLeft + systemBars.left,
                    initialPaddingTop + systemBars.top,
                    initialPaddingRight + systemBars.right,
                    initialPaddingBottom + systemBars.bottom
                )
            }
            insets
        }

        if (hasBluetoothLE()) {
            try {
                Flic2Manager.initAndGetInstance(applicationContext, Handler(Looper.getMainLooper()))
                if (Flic2Manager.getInstance().buttons.isNotEmpty()) {
                    ContextCompat.startForegroundService(this, Intent(this, Flic2SampleService::class.java))
                }
            } catch (e: Exception) {
                Log.e("MainActivity", "Failed to initialize Flic2Manager", e)
                Toast.makeText(this, "Flic2 hardware support failed to initialize.", Toast.LENGTH_LONG).show()
            }
        } else {
            Log.w("MainActivity", "Device does not support Bluetooth LE. Flic2Manager will not be initialized.")
            Toast.makeText(this, "This device does not support Bluetooth Low Energy. Flic buttons will not work.", Toast.LENGTH_LONG).show()
        }

        val isFirstRun = prefs.getBoolean("isFirstRun", true)
        if (isFirstRun) {
            AlertDialog.Builder(this)
                .setTitle("Flic Controls Setup")
                .setMessage("Play media once to enable Flic media controls.\nReproduce contenido multimedia una vez para activar los controles multimedia de Flic.")
                .setPositiveButton(android.R.string.ok) { dialog, _ ->
                    dialog.dismiss()
                }
                .show()
            prefs.edit().putBoolean("isFirstRun", false).apply()
        }

        try {
            resetSessionTimer()
            fadeDurationSeconds = prefs.getFloat("fade_duration_s", 3.0f)
            binding.seekBarFadeDuration.progress = (fadeDurationSeconds * 10).toInt()
            binding.textViewFadeDuration.text = String.format(Locale.US, "%.1fs", fadeDurationSeconds)

            binding.trackListRecyclerView.layoutManager = LinearLayoutManager(this)

            binding.trackListRecyclerView.addOnItemTouchListener(object : RecyclerView.OnItemTouchListener {
                override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> isUserInteracting = true
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isUserInteracting = false
                    }
                    return false
                }
                override fun onTouchEvent(rv: RecyclerView, e: MotionEvent) {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> isUserInteracting = false
                    }
                }
                override fun onRequestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {}
            })
            loadInitialData()

            trackListAdapter = TrackListAdapter(mutableListOf(), -1, this).apply {
                onSelectionChanged = { updateMultiSelectHeader() }
            }
            playlistAdapter = PlaylistAdapter(allPlaylists, this)

            initializeActiveLists()
            setupAlphabetScroller()

            binding.tabControls.setOnClickListener { view: View -> setActiveTab(view as TextView) }
            binding.tabTracks.setOnClickListener { view: View -> setActiveTab(view as TextView) }
            binding.varBtnAdd.setOnClickListener { view: View -> setActiveTab(view as TextView) }
            binding.tabPlaylists.setOnClickListener {  view: View -> viewingPlaylist = null; setActiveTab(view as TextView) }
            binding.btnSavePlaylist.setOnClickListener { saveViewingPlaylist() }
            binding.btnSavePlaylistBottom.setOnClickListener { saveViewingPlaylist() }
            
            binding.subTabPlaylistsOnly.setOnClickListener {
                isViewingRoutines = false
                updateSubTabSelection()
                showPlaylistsView()
            }
            binding.subTabRoutinesOnly.setOnClickListener {
                isViewingRoutines = true
                updateSubTabSelection()
                showRoutinesView()
            }

            binding.tabMedia.setOnClickListener {    view: View ->
                if (!isProUser) {
                    showTrialChoiceDialog(view as TextView)
                } else {
                    setActiveTab(view as TextView) 
                }
            }
            if (!AppConfig.MASTER_MEDIA_GATE) {
                binding.tabMedia.visibility = View.GONE
            }
            binding.txtHeader.setOnClickListener { handleHeaderClick() }
            binding.btnFullscreenNowPlaying.setOnClickListener { showFullscreenNowPlaying() }
            binding.appTitle.setOnLongClickListener {
                showPromoCodeDialog()
                true
            }

            binding.btnAddFilesStaging.setOnClickListener { pickAudioPlaylist.launch(arrayOf("audio/*")) }

            binding.btnAddPlaylist.setOnClickListener {
                if (isProUser || allPlaylists.size < 1) {
                    showAddPlaylistDialog(isRoutine = isViewingRoutines)
                } else {
                    val msg = if (isViewingRoutines) "Upgrade to Pro for unlimited routines." else getString(R.string.buy_pro_for_unlimited_playlists)
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    showUpgradeOptionsDialog()
                }
            }

            binding.btnExportPlaylists.setOnClickListener {
                if (isProUser) {
                    exportPlaylists()
                } else {
                    Toast.makeText(this, "Upgrade to Pro to export playlists.", Toast.LENGTH_SHORT).show()
                    showUpgradeOptionsDialog()
                }
            }

            binding.btnImportPlaylists.setOnClickListener {
                if (isProUser) {
                    importPlaylistsLauncher.launch(arrayOf("application/json"))
                } else {
                    Toast.makeText(this, "Upgrade to Pro to import playlists.", Toast.LENGTH_SHORT).show()
                    showUpgradeOptionsDialog()
                }
            }

            binding.btnGoPro.setOnClickListener {
                showUpgradeOptionsDialog()
            }

            binding.btnPrivacyPolicy.setOnClickListener {
                showPrivacyPolicyDialog()
            }

            binding.btnResetTimer.setOnClickListener { 
                if (isProUser) {
                    resetSessionTimer()
                } else {
                    Toast.makeText(this, getString(R.string.pro_feature_timer), Toast.LENGTH_SHORT).show()
                }
            }

            binding.btnToggle.setOnClickListener {
                Log.d("MainActivity", "btnToggle clicked: Sending PLAY_PAUSE.")
                startMusicService(MusicService.ACTION_PLAY_PAUSE)
            }

            binding.btnStop.setOnClickListener { startMusicService(MusicService.ACTION_STOP) }
            binding.btnClearList.setOnClickListener{ showClearListConfirmation() }
            binding.btnSaveNowPlaying.setOnClickListener { handleSaveNowPlaying() }
            binding.btnGlobalRunThrough.setOnClickListener { toggleGlobalRunThrough() }
            binding.btnMoveStagingToMain.setOnClickListener { moveAllStagingToMain() }
            binding.btnMoveStagingToPlaylist.setOnClickListener { moveAllStagingToPlaylist() }
            binding.btnMoveStagingToAllTracks.setOnClickListener { moveStagingToAllTracks() }
            binding.btnLinkPlaylist.setOnClickListener { showLinkPlaylistDialog() }

            binding.btnNowSelected.setOnClickListener {
                val selectedTracks = trackListAdapter.getSelectedTracks()
                if (selectedTracks.isNotEmpty()) {
                    // Play the first selected track now, and add others to queue
                    val first = selectedTracks[0]
                    onPlayTrackNowClicked(first)
                    if (selectedTracks.size > 1) {
                        addTracksToSpecificActiveList(selectedTracks.drop(1), 0, currentTrackIndex + 1)
                    }
                    // Clear selection after action
                    allSavedTracks.forEach { it.isSelected = false }
                    trackListAdapter.notifyDataSetChanged()
                    updateMultiSelectHeader()
                } else if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
                    onLoadPlaylistClicked(viewingPlaylist!!)
                }
            }

            binding.selectAllCheckbox.setOnCheckedChangeListener { _, isChecked ->
                val tracks = trackListAdapter.playlist
                tracks.forEach { it.isSelected = isChecked }
                trackListAdapter.notifyDataSetChanged()
                updateMultiSelectHeader()
            }

            binding.btnQueueSelected.setOnClickListener {
                val selectedTracks = trackListAdapter.getSelectedTracks()
                if (selectedTracks.isNotEmpty()) {
                    addTracksToSpecificActiveList(selectedTracks, 0, if (currentActiveListIndex == 0) currentTrackIndex else -1)
                    clearSelection()
                } else if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
                    viewingPlaylist?.let { pl ->
                        val tracksToQueue = pl.resolveTracks(allSavedTracks) { savePlaylists(allPlaylists) }
                        if (tracksToQueue.isNotEmpty()) {
                            addTracksToSpecificActiveList(tracksToQueue, 0, if (currentActiveListIndex == 0) currentTrackIndex else -1)
                        } else {
                            Toast.makeText(this, "Playlist is empty", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            }

            binding.btnPlaylistSelected.setOnClickListener {
                val selectedTracks = trackListAdapter.getSelectedTracks()
                if (selectedTracks.isNotEmpty()) {
                    showAddSelectedToPlaylistDialog(selectedTracks)
                }
            }

            binding.btnDeleteSelected.setOnClickListener {
                val selectedTracks = trackListAdapter.getSelectedTracks()
                if (selectedTracks.isNotEmpty()) {
                    val count = selectedTracks.size
                    showDeleteSelectedConfirmationDialog(selectedTracks)
                } else if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
                    viewingPlaylist?.let { pl ->
                        val pos = allPlaylists.indexOf(pl)
                        if (pos != -1) {
                            onDeletePlaylistClicked(pl, pos)
                        }
                    }
                }
            }

            binding.btnSettings.setOnClickListener {
                SettingsDialog().show(supportFragmentManager, "SettingsDialog")
            }

            if (AppConfig.isMediaEnabled(this)) {
                setupCameraComposeView()
            }

            binding.seekBarFadeDuration.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) { if (fromUser) { fadeDurationSeconds = progress.toFloat() / 10.0f; binding.textViewFadeDuration.text = String.format(Locale.US, "%.1fs", fadeDurationSeconds) } }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { prefs.edit().putFloat("fade_duration_s", fadeDurationSeconds).apply(); notifyServiceFadeDuration() }
            })

            val filter = IntentFilter()
            filter.addAction(ACTION_PERFORM_ARMED_SWITCH)
            filter.addAction(ACTION_DISARM_SWITCH)
            ContextCompat.registerReceiver(this, switchReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)

            val playbackFilter = IntentFilter().apply {
                addAction(MusicService.ACTION_PLAYBACK_STATE_CHANGED)
                addAction(MusicService.ACTION_PLAYBACK_POSITION_CHANGED)
            }
            LocalBroadcastManager.getInstance(this).registerReceiver(playbackStateReceiver, playbackFilter)

            proVersionManager = ProVersionManager(applicationContext, lifecycleScope)
            proVersionManager.startConnection()

            lifecycleScope.launch {
                proVersionManager.isProVersion.collect {
                    isProUser = it
                    Log.d("MainActivity", "Pro Status Updated: $isProUser")
                    binding.proLabel.isVisible = isProUser
                    binding.sessionTimer.isVisible = isProUser
                    binding.btnResetTimer.isVisible = isProUser

                    // Auto-show/hide Media Tab based on Master Gate
                    if (AppConfig.MASTER_MEDIA_GATE) {
                        binding.tabMedia.visibility = View.VISIBLE
                        if (it) { // If Pro (includes trial)
                            setupCameraComposeView()
                        } else {
                            // If trial expired while viewing media, kick to controls
                            if (activeTab == binding.tabMedia) {
                                setActiveTab(binding.tabControls)
                            }
                        }
                    } else {
                        binding.tabMedia.visibility = View.GONE
                        if (activeTab == binding.tabMedia) {
                            setActiveTab(binding.tabControls)
                        }
                    }

                    if (!it) {
                        // Check if 3-month trial JUST expired to prompt for review/purchase
                        val promoStartTime = prefs.getLong("promo_3m_start_time", 0L)
                        if (promoStartTime > 0L) {
                            val ninetyDaysMs = 90L * 24 * 60 * 60 * 1000
                            val expired = (System.currentTimeMillis() - promoStartTime) >= ninetyDaysMs
                            val alreadyPromptedExpiry = prefs.getBoolean("has_prompted_expiry", false)
                            
                            if (expired && !alreadyPromptedExpiry) {
                                showTrialExpiredPrompt()
                            }
                        }
                    }

                    // Force a refresh of the current tab's UI to show/hide pro features
                    activeTab?.let { currentTab ->
                        setActiveTab(currentTab)
                    }
                }
            }

            setActiveTab(binding.tabControls)



            if (savedInstanceState == null) {
                if (activeLists.isNotEmpty() && activeLists[0].tracks.isNotEmpty()){
                    loadListAtIndexToService(0, true) // Prepare the first track
                    startMusicService(MusicService.ACTION_INIT)
                } else {
                    startMusicService(MusicService.ACTION_INIT)
                }
            } else {
                Log.d("MainActivity", "Activity recreated - NOT sending playlist to service.")
                startMusicService(MusicService.ACTION_INIT)
            }

        } catch (e: Exception) { handleInitializationError(e) }
    }

    private fun exportPlaylists() {
        val playlists = loadPlaylists()
        if (playlists.isEmpty()) {
            Toast.makeText(this, "No playlists to export", Toast.LENGTH_SHORT).show()
            return
        }

        val jsonString = playlists.joinToString(separator = ",\n", prefix = "[\n", postfix = "\n]") { it.toJson(allSavedTracks).toString() }
        playlistsToExportJson = jsonString

        exportPlaylistsLauncher.launch("maestrotap_playlists.json")
    }

    private fun importPlaylists() {
        importPlaylistsLauncher.launch(arrayOf("application/json"))
    }

    private fun mergePlaylists(importedPlaylists: List<Playlist>, importedTracks: List<Track>) {
        var newTracksAdded = 0
        var tracksUpdated = 0
        val missingAudioFiles = mutableSetOf<String>()
        val importedUriToLocalUri = mutableMapOf<Uri, Uri>()

        // Tracks already added through MaestroTap have already been granted by
        // the document picker. Some older document providers return null from a
        // metadata query even though MediaPlayer can open the URI, so do not
        // reject a saved local track using that unreliable probe. Index once to
        // avoid the previous O(imported * local) provider-query loop.
        val localTracksByUri = allSavedTracks.associateBy { it.uri }.toMutableMap()
        val localTracksByFileName = allSavedTracks.mapNotNull { track ->
            getUriFileName(track.uri)?.let { fileName -> fileName to track }
        }.toMap().toMutableMap()
        
        importedTracks.forEach { importedTrack ->
            // A content:// URI belongs to the Android installation that granted it.
            // On another phone the same URI is normally unreadable, so prefer an
            // already-added, readable local track with the same URI or filename.
            val importedFileName = getUriFileName(importedTrack.uri)
            val existingTrack = localTracksByUri[importedTrack.uri]
                ?: importedFileName?.let { localTracksByFileName[it] }
            if (existingTrack != null) {
                importedUriToLocalUri[importedTrack.uri] = existingTrack.uri
                existingTrack.startMs = importedTrack.startMs
                existingTrack.endMs = importedTrack.endMs
                existingTrack.isLooping = importedTrack.isLooping
                existingTrack.runThrough = importedTrack.runThrough
                existingTrack.pauseAndHold = importedTrack.pauseAndHold
                existingTrack.volume = importedTrack.volume
                existingTrack.pairedSfxUri = importedTrack.pairedSfxUri
                existingTrack.pairedSfxName = importedTrack.pairedSfxName
                tracksUpdated++
            } else if (importedTrack.uri.scheme == "maestrotap" || canReadUri(importedTrack.uri)) {
                importedUriToLocalUri[importedTrack.uri] = importedTrack.uri
                allSavedTracks.add(importedTrack)
                localTracksByUri[importedTrack.uri] = importedTrack
                importedFileName?.let { localTracksByFileName.putIfAbsent(it, importedTrack) }
                newTracksAdded++
            } else {
                // Keep its URI in the playlist as a placeholder. Once the user
                // adds the copied audio file, resolveTracks() heals it by filename.
                missingAudioFiles.add(importedFileName ?: importedTrack.uri.toString())
            }
        }

        importedPlaylists.forEach { playlist ->
            for (index in playlist.trackUris.indices) {
                importedUriToLocalUri[playlist.trackUris[index]]?.let { localUri ->
                    playlist.trackUris[index] = localUri
                }
            }
        }
        
        if (newTracksAdded > 0 || tracksUpdated > 0) {
            saveTracks(allSavedTracks)
            notifyServiceCacheRefresh()
        }

        var newPlaylists = 0
        var mergedPlaylists = 0
        var newTracksInPlaylists = 0

        importedPlaylists.forEach { importedPlaylist ->
            val existingPlaylist = allPlaylists.find { it.name.equals(importedPlaylist.name, ignoreCase = true) }
            if (existingPlaylist != null) {
                val tracksToAdd = importedPlaylist.trackUris.filter { !existingPlaylist.trackUris.contains(it) }
                if (tracksToAdd.isNotEmpty()) {
                    existingPlaylist.trackUris.addAll(tracksToAdd)
                    newTracksInPlaylists += tracksToAdd.size
                    mergedPlaylists++
                }
            } else {
                allPlaylists.add(importedPlaylist)
                newPlaylists++
                newTracksInPlaylists += importedPlaylist.trackUris.size
            }
        }

        savePlaylists(allPlaylists)
        if (::playlistAdapter.isInitialized && binding.trackListRecyclerView.adapter == playlistAdapter) {
            playlistAdapter.notifyDataSetChanged()
        }
        if (activeTab == binding.tabPlaylists) {
            binding.txtHeader.text = getString(R.string.playlists_count, allPlaylists.size)
        }

        val message = if (missingAudioFiles.isNotEmpty()) {
            "Playlists imported. ${missingAudioFiles.size} unique audio file(s) could not be matched. Copy them here, then add them in MaestroTap; playlists will relink by filename."
        } else {
            "Import complete: $newPlaylists new playlists, $mergedPlaylists merged. Settings updated for $tracksUpdated tracks."
        }
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
    }


    private fun handleHeaderClick() {
        val selectedTracks = if (::trackListAdapter.isInitialized) trackListAdapter.getSelectedTracks() else emptyList()
        if (selectedTracks.isNotEmpty()) {
            clearSelection()
            return
        }

        if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
            viewingPlaylist = null
            setActiveTab(binding.tabPlaylists)
        } else if (activeTab == binding.tabControls && currentActiveListIndex in activeLists.indices) {
            val currentListInfo = activeLists[currentActiveListIndex]
            currentListInfo.isMinimized = !currentListInfo.isMinimized
            Log.d("MainActivity", "Toggled minimize for '${currentListInfo.name}' to ${currentListInfo.isMinimized}")

            if (!currentListInfo.isMinimized && currentActiveListIndex == 0) {
                setSwitchArmed(false)
            }

            updateControlsView()
        }
    }


    override fun onResume() {
        super.onResume()
        isPlaybackUiActive = true
        if (::proVersionManager.isInitialized) {
            proVersionManager.checkProStatus()
        }
        startMusicService(MusicService.ACTION_REQUEST_PLAYBACK_STATE)
    }
    override fun onPause() {
        isPlaybackUiActive = false
        super.onPause()
        saveTracks(allSavedTracks)
        savePlaylists(allPlaylists)
        saveActiveListsState(activeLists, currentActiveListIndex)
        prefs.edit().putFloat("fade_duration_s", fadeDurationSeconds).apply()
    }

    override fun onDestroy() {
        try {
            fullscreenNowPlayingDialog?.dismiss()
            fullscreenNowPlayingDialog = null
            fullscreenNowPlayingBinding = null
            stopSessionTimer()
            sessionTimerHandler.removeCallbacksAndMessages(null)
            handler.removeCallbacksAndMessages(null)
            
            unregisterReceiver(switchReceiver)
            LocalBroadcastManager.getInstance(this).unregisterReceiver(playbackStateReceiver)
        } catch (e: Exception) {
            Log.w("MainActivity", "Error in onDestroy cleanup: ${e.message}")
        }
        super.onDestroy()
    }


    // --- TrackMoveListener Implementation ---
    override fun onTracksReordered() {
        if (activeTab == binding.tabControls && currentActiveListIndex in activeLists.indices) {
            val listInfo = activeLists[currentActiveListIndex]
            Log.d("MainActivity", "Controls list '${listInfo.name}' reordered")
            if (currentActiveListIndex == 0) {
                val currentList = listInfo.tracks
                val currentUri = if (currentTrackIndex in currentList.indices) currentList[currentTrackIndex].uri else null
                if (currentUri != null) {
                    currentTrackIndex = currentList.indexOfFirst { it.uri == currentUri }
                    prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
                }

                val joinedUris = currentList.joinToString(";") { it.id }
                startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)
                if(::trackListAdapter.isInitialized && !listInfo.isMinimized) trackListAdapter.updateCurrentIndex(currentTrackIndex)
            } else {
                if (listInfo.associatedPlaylistId != null) {
                    val originalPlaylist = allPlaylists.find { it.id == listInfo.associatedPlaylistId }
                    if (originalPlaylist != null) {
                        Log.d("MainActivity", "Saving reordered state for linked playlist '${listInfo.name}'")
                        originalPlaylist.trackUris.clear()
                        originalPlaylist.trackUris.addAll(listInfo.tracks.map { it.uri })
                        savePlaylists(allPlaylists)
                    }
                }
                Log.d("MainActivity", "Reordered non-playing list, no service update needed yet.")
            }

        } else if (activeTab == binding.tabTracks) {
            Log.d("MainActivity", "All Tracks reordered")
            saveTracks(allSavedTracks)
        } else if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
            Log.d("MainActivity", "Playlist ${viewingPlaylist?.name} reordered")
            viewingPlaylist?.trackUris?.clear()
            if (::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
                viewingPlaylist?.trackUris?.addAll(trackListAdapter.playlist.map { it.uri })
            }
            savePlaylists(allPlaylists)
        }
    }


    // --- TrackActionListener Implementation ---

    override fun onAddTrackToSpecificPlaylistClicked(track: Track) {
        if (allPlaylists.isEmpty()) {
            Toast.makeText(this, getString(R.string.create_a_playlist_first), Toast.LENGTH_SHORT).show()
            return
        }

        if (allSavedTracks.none { it.uri == track.uri }) {
            allSavedTracks.add(track)
            saveTracks(allSavedTracks)
        }

        val playlistNames = allPlaylists.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.add_to_playlist_title, track.title.take(50)))
            .setItems(playlistNames) { dialog, which ->
                val selectedPlaylist = allPlaylists[which]

                if (!canAddTracks(selectedPlaylist.trackUris.size, 1)) return@setItems

                if (!selectedPlaylist.trackUris.contains(track.uri)) {
                    selectedPlaylist.trackUris.add(track.uri)
                    savePlaylists(allPlaylists)
                    Toast.makeText(this, getString(R.string.added_to_playlist, selectedPlaylist.name), Toast.LENGTH_SHORT).show()

                    if (activeTab == binding.tabPlaylists && viewingPlaylist?.id == selectedPlaylist.id) {
                        trackListAdapter.playlist.add(track)
                        trackListAdapter.notifyItemInserted(trackListAdapter.playlist.size - 1)
                        binding.txtHeader.text = "${selectedPlaylist.name} (${selectedPlaylist.trackUris.size} tracks) (<- Back)"
                        binding.txtStatus.text = "(${selectedPlaylist.trackUris.size} tracks)"
                    }

                } else {
                    Toast.makeText(this, getString(R.string.track_already_in_playlist, selectedPlaylist.name), Toast.LENGTH_SHORT).show()
                }
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    inner class SfxBlockAdapter(
        private val uris: MutableList<String>,
        private val names: MutableList<String>,
        private val volumes: MutableList<Float>,
        private val onUpdated: () -> Unit
    ) : RecyclerView.Adapter<SfxBlockAdapter.SfxViewHolder>() {
        inner class SfxViewHolder(v: View) : RecyclerView.ViewHolder(v) {
            val tvName: TextView = v.findViewById(R.id.tvSfxName)
            val btnRemove: ImageView = v.findViewById(R.id.btnRemoveSfx)
            val sbVolume: SeekBar = v.findViewById(R.id.sbSfxVolume)
            val tvVolLabel: TextView = v.findViewById(R.id.tvSfxVolLabel)
        }
        override fun onCreateViewHolder(p: ViewGroup, t: Int) = SfxViewHolder(LayoutInflater.from(p.context).inflate(R.layout.item_sfx_block, p, false))
        override fun onBindViewHolder(h: SfxViewHolder, p: Int) {
            h.tvName.text = names.getOrNull(p) ?: "Unknown SFX"
            val vol = volumes.getOrNull(p) ?: 1.0f
            h.sbVolume.progress = (vol * 100).toInt()
            h.tvVolLabel.text = "Vol: ${(vol * 100).toInt()}%"

            h.sbVolume.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val pos = h.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION) {
                            volumes[pos] = progress / 100f
                            h.tvVolLabel.text = "Vol: $progress%"
                            onUpdated()
                        }
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })

            h.btnRemove.setOnClickListener {
                val pos = h.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    uris.removeAt(pos); names.removeAt(pos); volumes.removeAt(pos)
                    notifyItemRemoved(pos); onUpdated()
                }
            }
        }
        override fun getItemCount() = uris.size
        fun moveItem(from: Int, to: Int): Boolean {
            // RecyclerView can briefly report an old adapter position while an
            // item animation/removal is completing. Never let a drag gesture
            // crash the playback process because one of those positions is stale.
            val safeCount = minOf(uris.size, names.size, volumes.size)
            if (from !in 0 until safeCount || to !in 0 until safeCount) return false
            if (from == to) return true
            val u = uris.removeAt(from); uris.add(to, u)
            val n = names.removeAt(from); names.add(to, n)
            val v = volumes.removeAt(from); volumes.add(to, v)
            notifyItemMoved(from, to); onUpdated()
            return true
        }
    }

    override fun onLinkSfxClicked(track: Track, position: Int) {
        Log.d("MainActivity", "onLinkSfxClicked: track=${track.title}, pos=$position")

        val dialogView = layoutInflater.inflate(R.layout.dialog_link_settings, null)
        val tvTitle = dialogView.findViewById<TextView>(R.id.tvLinkSettingsTitle)
        val rvPairedSfx = dialogView.findViewById<RecyclerView>(R.id.rvPairedSfx)
        val btnPickStorage = dialogView.findViewById<Button>(R.id.btnPickSfxStorage)
        val btnPickSaved = dialogView.findViewById<Button>(R.id.btnPickSfxSaved)
        val sbDuckingVol = dialogView.findViewById<SeekBar>(R.id.sbDuckingVol)
        val tvDuckingVolLabel = dialogView.findViewById<TextView>(R.id.tvDuckingVolLabel)
        val sbDuckingSpeed = dialogView.findViewById<SeekBar>(R.id.sbDuckingSpeed)
        val tvDuckingSpeedLabel = dialogView.findViewById<TextView>(R.id.tvDuckingSpeedLabel)
        val switchLinkNext = dialogView.findViewById<com.google.android.material.switchmaterial.SwitchMaterial>(R.id.switchLinkNext)
        val sbDelay = dialogView.findViewById<SeekBar>(R.id.sbDelay)
        val tvDelayLabel = dialogView.findViewById<TextView>(R.id.tvDelayLabel)
        val btnSave = dialogView.findViewById<Button>(R.id.btnSaveLinkSettings)
        val btnUnlink = dialogView.findViewById<Button>(R.id.btnUnlinkAll)

        tvTitle.text = "SFX: ${track.title.take(25)}..."

        // Setup SFX Adapter and RecyclerView
        val sfxUris = track.pairedSfxUris.toMutableList()
        val sfxNames = track.pairedSfxNames.toMutableList()
        val sfxVolumes = track.pairedSfxVolumes.toMutableList()
        // Ensure volumes list matches URIs
        while (sfxVolumes.size < sfxUris.size) sfxVolumes.add(1.0f)

        val sfxAdapter = SfxBlockAdapter(sfxUris, sfxNames, sfxVolumes) {
            // Updated locally
        }
        rvPairedSfx.layoutManager = LinearLayoutManager(this)
        rvPairedSfx.adapter = sfxAdapter

        // Load current values
        val prefs = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE)
        val globalDuckingVol = (prefs.getFloat("ducking_volume", 0.2f) * 100).toInt()
        val globalDuckingSpeed = prefs.getInt("ducking_speed_ms", 400) // Updated default

        sbDuckingVol.progress = globalDuckingVol
        tvDuckingVolLabel.text = "Ducking Volume: $globalDuckingVol%"
        sbDuckingVol.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                tvDuckingVolLabel.text = "Ducking Volume: $prg%"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        sbDuckingSpeed.progress = globalDuckingSpeed
        tvDuckingSpeedLabel.text = "Ducking Speed: ${globalDuckingSpeed}ms"
        sbDuckingSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                tvDuckingSpeedLabel.text = "Ducking Speed: ${prg}ms"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val itemTouchHelper = androidx.recyclerview.widget.ItemTouchHelper(object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(
            androidx.recyclerview.widget.ItemTouchHelper.UP or androidx.recyclerview.widget.ItemTouchHelper.DOWN, 0
        ) {
            override fun onMove(rv: RecyclerView, vh: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
                return sfxAdapter.moveItem(vh.bindingAdapterPosition, target.bindingAdapterPosition)
            }
            override fun onSwiped(vh: RecyclerView.ViewHolder, dir: Int) {}
        })
        itemTouchHelper.attachToRecyclerView(rvPairedSfx)

        switchLinkNext.isChecked = track.linkNext
        val delaySteps = (track.linkDelayMs / 100).toInt()
        sbDelay.progress = delaySteps
        tvDelayLabel.text = "Link Delay: ${String.format("%.1f", track.linkDelayMs / 1000f)}s"
        sbDelay.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                tvDelayLabel.text = "Link Delay: ${String.format("%.1f", prg * 0.1f)}s"
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        val dialog = com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setView(dialogView)
            .create()

        btnPickStorage.setOnClickListener {
            sfxTargetTrack = track
            pickSfxLauncher.launch(arrayOf("audio/*"))
            dialog.dismiss()
        }

        btnPickSaved.setOnClickListener {
            showMultiTrackSfxPicker(track, position) {
                // Refresh our local lists from the track
                sfxUris.clear(); sfxUris.addAll(track.pairedSfxUris)
                sfxNames.clear(); sfxNames.addAll(track.pairedSfxNames)
                sfxAdapter.notifyDataSetChanged()
            }
        }

        btnUnlink.setOnClickListener {
            sfxUris.clear(); sfxNames.clear()
            sfxAdapter.notifyDataSetChanged()
            Toast.makeText(this, "Cleared list. Save to apply.", Toast.LENGTH_SHORT).show()
        }

        btnSave.setOnClickListener {
            // Save global ducking
            prefs.edit().apply {
                putFloat("ducking_volume", sbDuckingVol.progress / 100f)
                putInt("ducking_speed_ms", sbDuckingSpeed.progress)
                apply()
            }
            // Send update to service for ducking
            sendBroadcast(Intent("com.maestrotap.app.action.UPDATE_DUCKING_VOL").setPackage(packageName))

            // Save track specific linking and REORDERED SFX
            track.pairedSfxUris.clear(); track.pairedSfxUris.addAll(sfxUris)
            track.pairedSfxNames.clear(); track.pairedSfxNames.addAll(sfxNames)
            track.pairedSfxVolumes.clear(); track.pairedSfxVolumes.addAll(sfxVolumes)

            if (track.pairedSfxUris.isNotEmpty()) {
                track.pairedSfxUri = track.pairedSfxUris[0]
                track.pairedSfxName = track.pairedSfxNames[0]
            } else {
                track.pairedSfxUri = null
                track.pairedSfxName = null
            }

            track.linkNext = switchLinkNext.isChecked
            track.linkDelayMs = sbDelay.progress * 100L

            saveTracks(allSavedTracks, sync = true)
            savePlaylists(allPlaylists)
            notifyServiceCacheRefresh()
            trackListAdapter.notifyItemChanged(position)

            val playingTracks = activeLists.getOrNull(0)?.tracks ?: emptyList()
            if (playingTracks.isNotEmpty() && currentTrackIndex in playingTracks.indices && playingTracks[currentTrackIndex].id == track.id) {
                notifyServiceCurrentTrackUpdate()
            }
            dialog.dismiss()
        }

        dialog.show()
    }

    private fun showMultiTrackSfxPicker(track: Track, position: Int, onUpdated: () -> Unit) {
        if (allSavedTracks.isEmpty()) {
            Toast.makeText(this, "No saved tracks to link.", Toast.LENGTH_SHORT).show()
            return
        }

        val trackTitles = Array(allSavedTracks.size) { i -> allSavedTracks[i].title }
        val pairedUrisSet = track.pairedSfxUris.toSet()
        val checkedItems = BooleanArray(allSavedTracks.size) { i ->
            pairedUrisSet.contains(allSavedTracks[i].uri.toString())
        }

        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("Select SFX Tracks")
            .setMultiChoiceItems(trackTitles, checkedItems) { _, index, isChecked ->
                checkedItems[index] = isChecked
            }
            .setPositiveButton("Link Selected") { _, _ ->
                track.pairedSfxUris.clear()
                track.pairedSfxNames.clear()
                for (i in checkedItems.indices) {
                    if (checkedItems[i]) {
                        val sfx = allSavedTracks[i]
                        track.pairedSfxUris.add(sfx.uri.toString())
                        track.pairedSfxNames.add(sfx.title.replace(".mp3", "", ignoreCase = true))
                    }
                }
                
                if (track.pairedSfxUris.isNotEmpty()) {
                    track.pairedSfxUri = track.pairedSfxUris[0]
                    track.pairedSfxName = track.pairedSfxNames[0]
                } else {
                    track.pairedSfxUri = null
                    track.pairedSfxName = null
                }

                saveTracks(allSavedTracks)
                savePlaylists(allPlaylists)
                trackListAdapter.notifyItemChanged(position)
                onUpdated()
                
                val playingTracks = activeLists.getOrNull(0)?.tracks ?: emptyList()
                if (playingTracks.isNotEmpty() && currentTrackIndex in playingTracks.indices && playingTracks[currentTrackIndex].id == track.id) {
                    notifyServiceCurrentTrackUpdate()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    override fun onTrackDeleteMasterClicked(track: Track, position: Int) {
        Log.d("MainActivity", "Request to delete track permanently: ${track.title}")
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_track))
            .setMessage(getString(R.string.delete_track_confirmation, track.title))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                deleteTrackFromApp(track, position)
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun deleteTrackFromApp(track: Track, position: Int) {
        val trackId = track.id
        val trackUri = track.uri
        Log.d("MainActivity", "Deleting track ${track.title} from all lists.")

        allSavedTracks.removeAll { it.id == trackId }
        allPlaylists.forEach { it.trackUris.removeAll { uri -> uri == trackUri } }
        activeLists.forEach { it.tracks.removeAll { tr -> tr.id == trackId } }

        saveTracks(allSavedTracks)
        savePlaylists(allPlaylists)
        saveActiveListsState(activeLists, currentActiveListIndex)
        notifyServiceCacheRefresh()

        if (::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
            try {
                val adapterPosition = trackListAdapter.playlist.indexOfFirst { it.id == trackId }
                if (adapterPosition != -1) {
                    trackListAdapter.playlist.removeAt(adapterPosition)
                    trackListAdapter.notifyItemRemoved(adapterPosition)
                    trackListAdapter.notifyItemRangeChanged(adapterPosition, trackListAdapter.playlist.size - adapterPosition)
                } else {
                    trackListAdapter.notifyDataSetChanged()
                }
            } catch (e: Exception) {
                Log.e("MainActivity", "Error updating adapter after delete", e)
                trackListAdapter.notifyDataSetChanged() // Fallback
            }
        }

        updateHeaderText()

        if (activeLists.isNotEmpty()) {
            val joinedUris = activeLists[0].tracks.joinToString(";") { it.id }
            startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)

            if (trackId == (if(currentTrackIndex in activeLists[0].tracks.indices) activeLists[0].tracks[currentTrackIndex].id else null)) {
                currentTrackIndex = if (activeLists[0].tracks.isEmpty()) -1 else 0
                prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
                if(currentTrackIndex == -1) {
                    startMusicService(MusicService.ACTION_STOP)
                } else {
                    onTrackSingleTapped(currentTrackIndex) // Prepare new track 0
                }
            }
        } else {
            startMusicService(MusicService.ACTION_STOP)
        }

        Toast.makeText(this, getString(R.string.deleted_track, track.title), Toast.LENGTH_SHORT).show()
    }


    override fun onTrackUpdated(index: Int, updatedTrack: Track) {
        val listToUpdate: MutableList<Track>? = when(activeTab) {
           binding.tabTracks -> allSavedTracks
            binding.varBtnAdd -> stagingTracks
            binding.tabPlaylists -> if (viewingPlaylist != null && ::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) trackListAdapter.playlist else null
            binding.tabControls -> if (currentActiveListIndex in activeLists.indices) activeLists[currentActiveListIndex].tracks else null
            else -> null
        }
        
        if (listToUpdate != null && index >= 0 && index < listToUpdate.size) {
            listToUpdate[index] = updatedTrack
            
            // Move expensive I/O and JSON work to background
            lifecycleScope.launch(Dispatchers.IO) {
                // Update master list
                val allIdx = allSavedTracks.indexOfFirst { it.id == updatedTrack.id }
                if (allIdx != -1) {
                    allSavedTracks[allIdx] = updatedTrack
                } else {
                    // Fallback search by URI for special tracks
                    val uriIdx = allSavedTracks.indexOfFirst { it.uri == updatedTrack.uri }
                    if (uriIdx != -1) {
                        allSavedTracks[uriIdx] = updatedTrack
                    }
                }
                
                // Save everything
                saveTracks(allSavedTracks)
                if (activeTab == binding.tabControls) {
                    saveActiveListsState(activeLists, currentActiveListIndex)
                }
                savePlaylists(allPlaylists)
                
                notifyServiceCacheRefresh()
            }

            if (activeTab == binding.tabControls && currentActiveListIndex == 0 && index == currentTrackIndex) {
                notifyServiceCurrentTrackUpdate()
            }
        }
    }


    // --- [START] MODIFIED SINGLE TAP LOGIC ---
    override fun onTrackSingleTapped(index: Int) {
        if (activeTab == binding.tabControls && currentActiveListIndex == 0 && index >= 0 && index < activeLists.getOrNull(0)?.tracks?.size ?: 0) {

            val currentState = prefs.getInt("current_playback_state", PlaybackStateCompat.STATE_PAUSED)
            if (currentState == PlaybackStateCompat.STATE_PLAYING) {
                if (index != currentTrackIndex) {
                    Toast.makeText(this, getString(R.string.double_tap_to_play), Toast.LENGTH_SHORT).show()
                }
                return
            }

            Log.d("MainActivity", "Single tap (Prepare) Now Playing $index")
            currentTrackIndex = index
            if (::trackListAdapter.isInitialized && !activeLists[0].isMinimized) {
                trackListAdapter.updateCurrentIndex(currentTrackIndex)
            }
            prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
            val t: Track = activeLists[0].tracks[index]
            val i = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_PREPARE_INDEX
                putExtra(MusicService.EXTRA_INDEX, index)
                putExtra(MusicService.EXTRA_START_MS, t.startMs)
                putExtra(MusicService.EXTRA_END_MS, t.endMs ?: -1L)
                putExtra(MusicService.EXTRA_IS_LOOPING, t.isLooping)
                putExtra(MusicService.EXTRA_RUN_THROUGH, t.runThrough)
                putExtra(MusicService.EXTRA_PAUSE_AND_HOLD, t.pauseAndHold)
                putExtra(MusicService.EXTRA_VOLUME, t.volume)
            }
            ContextCompat.startForegroundService(this, i)
        } else {
            Log.d("MainActivity", "Single tap ignored (not on active playing list or wrong tab/state)")
        }
    }
    // --- [END] MODIFIED SINGLE TAP LOGIC ---

    override fun onTrackDoubleTapped(index: Int) {
        if (activeTab == binding.tabControls && currentActiveListIndex == 0 && index >= 0 && index < activeLists.getOrNull(0)?.tracks?.size ?: 0) {
            Log.d("MainActivity", "Double tap (Play) Now Playing $index")
            playTrackAtIndex(index)
        } else {
            Log.d("MainActivity", "Double tap ignored (not on active playing list or wrong tab/state)")
        }
    }

    override fun onTrackSeek(positionMs: Long) {
        if (activeTab == binding.tabControls && currentActiveListIndex == 0) {
            Log.d("MainActivity", "Seek request to $positionMs")
            val i = Intent(this, MusicService::class.java).apply {
                action = ACTION_SEEK_TO
                putExtra(EXTRA_POSITION_MS, positionMs)
            }
            ContextCompat.startForegroundService(this, i)
        }
    }

    override fun onTrackDeleteClicked(index: Int) {
        if (activeTab == binding.tabControls && currentActiveListIndex == 0 && index >= 0 && index < activeLists.getOrNull(0)?.tracks?.size ?: 0) {
            val currentList = activeLists[0].tracks
            if (index < 0 || index >= currentList.size) return
            
            val trackToDelete = currentList[index]
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Remove Track?")
                .setMessage("Delete '${trackToDelete.title}' from the queue?")
                .setPositiveButton("Delete") { _, _ ->
                    val removedTrack: Track = currentList.removeAt(index)
                    Log.d("MainActivity", "Removed from Now Playing: ${removedTrack.title}")
                    if(::trackListAdapter.isInitialized && !activeLists[0].isMinimized) {
                        trackListAdapter.notifyItemRemoved(index); trackListAdapter.notifyItemRangeChanged(index, currentList.size - index)
                    }

                    val joinedUris: String = currentList.joinToString(";") { it.id }
                    startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)

                    if (index == currentTrackIndex) {
                        currentTrackIndex = if (currentList.isEmpty()) -1 else index.coerceAtMost(currentList.size - 1)
                        prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
                        if (currentTrackIndex != -1) onTrackSingleTapped(currentTrackIndex) // Prepare new track 0
                        else {
                            binding.txtStatus.text = "(0)\ntracks"
                            startMusicService(MusicService.ACTION_STOP)
                            val listInfo = activeLists[0]
                            listInfo.name = getString(R.string.now_playing)
                            listInfo.associatedPlaylistId = null
                            updateHeaderText()
                        }
                    } else if (index < currentTrackIndex) {
                        currentTrackIndex--; prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
                    }

                    if (::trackListAdapter.isInitialized && !activeLists[0].isMinimized) trackListAdapter.updateCurrentIndex(currentTrackIndex)
                    if(activeTab == binding.tabControls) binding.txtStatus.text = "(${currentList.size} tracks)"
                    updateMinimizeHeaderState(0)
                    if (activeTab == binding.tabControls && currentActiveListIndex == 0 && !activeLists[0].isMinimized) {
                        updateGlobalRunThroughButtonState(activeLists[0].tracks.all { it.runThrough })
                    }
                    saveActiveListsState(activeLists, currentActiveListIndex)
                }
                .setNegativeButton("Cancel", null)
                .show()
        } else if (activeTab == binding.varBtnAdd && index >= 0 && index < stagingTracks.size) {
            val removedTrack = stagingTracks.removeAt(index)
            Log.d("MainActivity", "Removed from Staging: ${removedTrack.title}")
            if(::trackListAdapter.isInitialized) {
                trackListAdapter.notifyItemRemoved(index)
                trackListAdapter.notifyItemRangeChanged(index, stagingTracks.size - index)
            }
            binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
        } else {
            Log.d("MainActivity", "Delete click ignored (not on active playing list or wrong tab)")
        }
    }

    override fun onPlayTrackNowClicked(track: Track) {
        Log.d("MainActivity", "Play Now (Add and Play): ${track.title}")

        if (activeLists.isNotEmpty() && !canAddTracks(activeLists[0].tracks.size, 1)) return

        setSwitchArmed(false)

        if (activeLists.isEmpty()) {
            val newList = LoadedListInfo(name = track.title, tracks = mutableListOf(track))
            activeLists.add(newList)
            currentActiveListIndex = 0
            currentTrackIndex = 0
            loadListAtIndexToService(0, false)
        } else {
            val playingList = activeLists[0].tracks
            val newIndex = playingList.size
            playingList.add(track)
            currentTrackIndex = newIndex
            if (::trackListAdapter.isInitialized && currentActiveListIndex == 0 && !activeLists[0].isMinimized) {
                try {
                    trackListAdapter.notifyItemInserted(newIndex)
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error notifying insert in Play Now: ${e.message}")
                    trackListAdapter.notifyDataSetChanged()
                }
            }
            updateMinimizeHeaderState(0)
            val joinedUris: String = playingList.joinToString(";") { it.id }
            startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)
        }

        playTrackAtIndex(currentTrackIndex)
        setActiveTab(binding.tabControls)
    }

    override fun onAddTrackToQueueClicked(track: Track) {
        Log.d("MainActivity", "Add to Queue: ${track.title}")

        if (activeLists.isEmpty()) {
            onPlayTrackNowClicked(track)
            return
        }
        addTrackToSpecificActiveList(track, 0, if (currentActiveListIndex == 0) currentTrackIndex else -1)
    }

    private fun addTracksToSpecificActiveList(tracks: List<Track>, listIndex: Int, atPosition: Int = -1) {
        if (listIndex !in activeLists.indices) return
        val targetListInfo = activeLists[listIndex]

        if (!canAddTracks(targetListInfo.tracks.size, tracks.size)) return

        // IMPORTANT: Copy tracks to prevent shared references when adding multiple times
        val clonedTracks = tracks.map { it.copy() }

        val actualInsertIdx = if (atPosition in 0..targetListInfo.tracks.size) atPosition else targetListInfo.tracks.size
        
        if (actualInsertIdx < targetListInfo.tracks.size) {
            targetListInfo.tracks.addAll(actualInsertIdx, clonedTracks)
        } else {
            targetListInfo.tracks.addAll(clonedTracks)
        }

        if (listIndex == 0) {
            // If we're adding to the PLAY NOW list, and we inserted at or before current track, 
            // shift the current track index to maintain highlight on the same song
            if (actualInsertIdx <= currentTrackIndex && currentTrackIndex != -1) {
                currentTrackIndex += tracks.size
                prefs.edit().putInt("current_track_index", currentTrackIndex).apply()
                if (::trackListAdapter.isInitialized && currentActiveListIndex == 0) {
                    trackListAdapter.updateCurrentIndex(currentTrackIndex)
                }
            }

            if (::trackListAdapter.isInitialized && activeTab == binding.tabControls && currentActiveListIndex == 0 && !targetListInfo.isMinimized) {
                try {
                    trackListAdapter.notifyItemRangeInserted(actualInsertIdx, tracks.size)
                } catch (e: Exception) {
                    Log.e("MainActivity", "Error notifying adapter insert: ${e.message}")
                    trackListAdapter.notifyDataSetChanged()
                }
            }
            val joinedUris = targetListInfo.tracks.joinToString(";") { it.id }
            startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)
            // --- FIX 3 ---
            if (activeTab == binding.tabControls && !targetListInfo.isMinimized) binding.txtStatus.text = "(${targetListInfo.tracks.size} tracks)"
            updateMinimizeHeaderState(0)

            if (activeTab == binding.tabControls && currentActiveListIndex == 0 && !targetListInfo.isMinimized) {
                updateGlobalRunThroughButtonState(targetListInfo.tracks.all { it.runThrough })
            }
        } else {
            updateMinimizeHeaderState(listIndex)
        }
        Toast.makeText(this, getString(R.string.added_tracks_to, tracks.size, targetListInfo.name), Toast.LENGTH_SHORT).show()
    }


    private fun addTrackToSpecificActiveList(track: Track, listIndex: Int, atPosition: Int = -1) {
        addTracksToSpecificActiveList(listOf(track), listIndex, atPosition)
    }

    override fun onRemoveTrackFromPlaylist(playlist: Playlist, position: Int) {
        if (viewingPlaylist == null || viewingPlaylist?.id != playlist.id) return
        try {
            if (::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter && position >= 0 && position < trackListAdapter.playlist.size) {
                val trackToRemove = trackListAdapter.playlist[position]
                val removed = playlist.trackUris.remove(trackToRemove.uri)

                if (removed) {
                    savePlaylists(allPlaylists)
                    trackListAdapter.playlist.removeAt(position)
                    trackListAdapter.notifyItemRemoved(position)
                    trackListAdapter.notifyItemRangeChanged(position, playlist.trackUris.size - position)
                    Toast.makeText(this, "Removed track from '${playlist.name}'", Toast.LENGTH_SHORT).show()
                    binding.txtHeader.text = "${playlist.name} (${playlist.trackUris.size} tracks) (<- Back)"
                    binding.txtStatus.text = "(${playlist.trackUris.size} tracks)"
                } else {
                    Log.w("MainActivity", "Track URI not found in playlist's URI list.")
                    Toast.makeText(this, "Error removing track", Toast.LENGTH_SHORT).show()
                }
            } else {
                Log.e("MainActivity", "Invalid position $position or adapter mismatch when removing from playlist view")
            }
        } catch (e: Exception) {
            Log.e("MainActivity", "Error removing track from playlist", e)
        }
    }



    // --- PlaylistActionListener Implementation ---
    override fun onLoadPlaylistClicked(playlist: Playlist) {
        resetSessionTimer()
        Log.d("MainActivity", "Load playlist: ${playlist.name}")
        val tracksToPlay = playlist.resolveTracks(allSavedTracks) { savePlaylists(allPlaylists) }.toMutableList()

        if (tracksToPlay.isEmpty()) {
            Toast.makeText(this, getString(R.string.playlist_empty_or_missing_tracks, playlist.name), Toast.LENGTH_SHORT).show()
            return
        }

        setSwitchArmed(false)
        activeLists.clear()
        val newList = LoadedListInfo(name = playlist.name, tracks = tracksToPlay, associatedPlaylistId = playlist.id)
        activeLists.add(newList)
        currentActiveListIndex = 0
        currentTrackIndex = 0

        val joinedUris: String = newList.tracks.joinToString(";") { it.id }
        startMusicService(MusicService.ACTION_SET_PLAYLIST, joinedUris)
        setActiveTab(binding.tabControls)
        if (newList.tracks.isNotEmpty()) {
            handler.postDelayed({ onTrackSingleTapped(0) }, 100)
        }
    }


    override fun onDeletePlaylistClicked(playlist: Playlist, position: Int) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_playlist))
            .setMessage(getString(R.string.delete_playlist_confirmation, playlist.name))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                val wasPlaying = activeLists.isNotEmpty() && activeLists[0].associatedPlaylistId == playlist.id
                val wasViewing = viewingPlaylist?.id == playlist.id

                // 1. Remove from the master data list
                allPlaylists.remove(playlist)

                // 2. Directly notify the adapter for an immediate visual update
                if (::playlistAdapter.isInitialized && binding.trackListRecyclerView.adapter == playlistAdapter) {
                    playlistAdapter.notifyItemRemoved(position)
                    playlistAdapter.notifyItemRangeChanged(position, allPlaylists.size - position)
                }
                savePlaylists(allPlaylists)

                // 3. Handle internal state changes
                if (wasViewing) {
                    viewingPlaylist = null
                }
                if (wasPlaying) {
                    activeLists.removeAll { it.associatedPlaylistId == playlist.id }
                    startMusicService(MusicService.ACTION_STOP)
                    currentTrackIndex = -1
                    initializeActiveLists(true)
                }

                // 4. Force a refresh of the rest of the tab UI (like the header)
                activeTab?.let { setActiveTab(it) }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    override fun onDuplicatePlaylistClicked(playlist: Playlist, position: Int) {
        if (!isProUser) {
            Toast.makeText(this, getString(R.string.buy_pro_for_unlimited_playlists), Toast.LENGTH_SHORT).show()
            showUpgradeOptionsDialog()
            return
        }

        var newName = "${playlist.name} (Copy)"
        var copyIndex = 2
        while (allPlaylists.any { it.name.equals(newName, ignoreCase = true) }) {
            newName = "${playlist.name} (Copy $copyIndex)"
            copyIndex++
        }

        val newPlaylist = Playlist(
            name = newName,
            trackUris = playlist.trackUris.toMutableList()
        )

        allPlaylists.add(position + 1, newPlaylist)
        savePlaylists(allPlaylists)

        if (::playlistAdapter.isInitialized && binding.trackListRecyclerView.adapter == playlistAdapter) {
            playlistAdapter.notifyItemInserted(position + 1)
        }

        Toast.makeText(this, getString(R.string.created_playlist, newName), Toast.LENGTH_SHORT).show()
        if (activeTab == binding.tabPlaylists) {
            binding.txtHeader.text = "Playlists (${allPlaylists.size})"
        }
    }

    // --- FIX: Renamed function to match interface ---
    override fun onRenamePlaylistClicked(playlist: Playlist, position: Int) {
        val input = EditText(this).apply {
            setText(playlist.name)
            hint = "Playlist Name"
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.light_gray))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 16)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.rename_playlist))
            .setView(container)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty() && newName != playlist.name) {
                    // Check if name already exists (excluding the current playlist)
                    if (allPlaylists.none { it.id != playlist.id && it.name.equals(newName, ignoreCase = true) }) {
                        playlist.name = newName
                        savePlaylists(allPlaylists)

                        // Update adapter
                        if (::playlistAdapter.isInitialized && binding.trackListRecyclerView.adapter == playlistAdapter) {
                            playlistAdapter.notifyItemChanged(position)
                        }

                        // Update any active lists that were linked
                        activeLists.filter { it.associatedPlaylistId == playlist.id }.forEach {
                            it.name = newName
                        }
                        updateHeaderText() // Update header if it was showing this name

                        Toast.makeText(this, getString(R.string.playlist_renamed), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, getString(R.string.playlist_with_name_exists), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }
    // --- END FIX ---


    override fun onPlaylistSelected(playlist: Playlist) {
        viewingPlaylist = playlist
        setActiveTab(binding.tabPlaylists)
    }

    // --- Tab Helper Functions ---
    private fun setupAlphabetScroller() {
        val letters = "ABCDEFGHIJKLMNOPQRSTUVWXYZ#"
        letters.forEach { char ->
            val tv = TextView(this).apply {
                text = char.toString()
                textSize = 10f
                setTextColor(ContextCompat.getColor(this@MainActivity, R.color.colorWhite))
                gravity = android.view.Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT, 
                    0, 
                    1f
                )
            }
            binding.alphabetScroller.addView(tv)
        }

        binding.alphabetScroller.setOnTouchListener { v, event ->
            val y = event.y
            val height = v.height
            if (height > 0) {
                val index = ((y / height) * letters.length).toInt().coerceIn(0, letters.length - 1)
                val letter = letters[index]
                scrollToLetter(letter)
            }
            true
        }
    }

    private fun scrollToLetter(letter: Char) {
        if (activeTab != binding.tabTracks || !::trackListAdapter.isInitialized) return
        val tracks = trackListAdapter.playlist
        val index = if (letter == '#') {
            tracks.indexOfFirst { it.title.isNotEmpty() && !it.title.first().isLetter() }
        } else {
            tracks.indexOfFirst { it.title.startsWith(letter, ignoreCase = true) }
        }
        if (index != -1) {
            (binding.trackListRecyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(index, 0)
        }
    }

    private fun setActiveTab(activeTabView: TextView) {
        var finalActiveTabView = activeTabView
        if (activeTabView == binding.tabMedia && !AppConfig.MASTER_MEDIA_GATE) {
            finalActiveTabView = binding.tabControls
        }

        listOf(binding.tabControls, binding.tabTracks, binding.varBtnAdd, binding.tabPlaylists, binding.tabMedia).forEach {
            it.setTextColor(ContextCompat.getColor(this, R.color.light_gray))
            it.setTypeface(null, android.graphics.Typeface.NORMAL)
        }
        finalActiveTabView.setTextColor(ContextCompat.getColor(this, R.color.colorWhite))
        finalActiveTabView.setTypeface(null, android.graphics.Typeface.BOLD)
        activeTab = finalActiveTabView

        val isControls = finalActiveTabView == binding.tabControls
        val isTracks = finalActiveTabView == binding.tabTracks
        val isAdd = finalActiveTabView == binding.varBtnAdd
        val isPlaylists = finalActiveTabView == binding.tabPlaylists
        val isCamera = finalActiveTabView == binding.tabMedia

        if (!isControls && !isCamera) {
            setSwitchArmed(false)
        }

        binding.txtHeader.isVisible = isControls || isTracks || isPlaylists
        binding.btnFullscreenNowPlaying.isVisible =
            isControls && currentActiveListIndex == 0 && activeLists.getOrNull(0)?.tracks?.isNotEmpty() == true
        binding.btnSavePlaylist.isVisible = false
        binding.btnSavePlaylistBottom.isVisible = isPlaylists && viewingPlaylist != null
        binding.mainControlsContainer.isVisible = !isCamera
        binding.topControls.isVisible = !isCamera
        binding.bottomControls.isVisible = !isCamera

        // --- FULL SCREEN CAMERA FIX ---
        // We remove root padding when in camera mode to allow it to be truly edge-to-edge.
        // We also ensure the minimized lists are hidden in camera mode.
        if (isCamera) {
            binding.rootLayout.setPadding(0, 0, 0, 0)
        } else {
            // Force re-application of system bar padding for non-camera tabs
            androidx.core.view.ViewCompat.requestApplyInsets(binding.rootLayout)
        }

        binding.subTabPlaylistContainer.isVisible = isPlaylists
        if (isPlaylists) updateSubTabSelection()

        val controlsListMinimized = isControls && currentActiveListIndex in activeLists.indices && activeLists[currentActiveListIndex].isMinimized

        binding.trackListRecyclerView.isVisible = isTracks || isAdd || (isPlaylists && viewingPlaylist != null) || (isControls && !controlsListMinimized)

        // --- CLEAN UP MINIMIZED LISTS ---
        // Only show minimized lists when EXPLICITLY in minimized view on the Controls tab.
        // If a list is expanded, we hide the others to keep the UI clean as requested.
        binding.minimizedListContainer.isVisible = isControls && controlsListMinimized
        binding.alphabetScroller.isVisible = isTracks
        // Show play controls if NOT minimized
        val showPlayControls = isControls && !controlsListMinimized
        binding.btnPlayStopGroup.isVisible = showPlayControls
        binding.btnClearList.isVisible = showPlayControls && currentActiveListIndex == 0
        binding.btnSaveNowPlaying.isVisible = showPlayControls && currentActiveListIndex == 0
        binding.btnGlobalRunThrough.isVisible = showPlayControls && currentActiveListIndex == 0

        binding.fadeControlsLayout.isVisible = isControls
        binding.btnAddFilesStaging.isVisible = isAdd
        binding.btnAddPlaylist.isVisible = isPlaylists && viewingPlaylist == null
        binding.btnExportPlaylists.isVisible = isPlaylists && viewingPlaylist == null && allPlaylists.isNotEmpty()
        binding.btnImportPlaylists.isVisible = isPlaylists && viewingPlaylist == null
        binding.stagingActionsLayout.isVisible = isAdd
        binding.listContainer.isVisible = !isCamera
        binding.btnLinkPlaylist.isVisible = isControls && controlsListMinimized

        // Selection UI management
        val isSelectionTab = isTracks || (isPlaylists && viewingPlaylist != null)
        binding.selectAllCheckbox.isVisible = isSelectionTab
        binding.multiSelectActionsLayout.isVisible = isSelectionTab
        if (isSelectionTab) {
            binding.selectAllCheckbox.isChecked = false 
            updateMultiSelectHeader()
        }

        if (isCamera) {
            binding.cameraComposeView.isVisible = true
            binding.cameraComposeView.alpha = 1f
            binding.cameraComposeView.translationZ = 0f
            binding.cameraComposeView.layoutParams = android.widget.RelativeLayout.LayoutParams(
                android.widget.RelativeLayout.LayoutParams.MATCH_PARENT,
                android.widget.RelativeLayout.LayoutParams.MATCH_PARENT
            )
        } else {
            binding.cameraComposeView.isVisible = true 
            binding.cameraComposeView.alpha = 0f
            binding.cameraComposeView.translationZ = -100f
            binding.cameraComposeView.layoutParams = android.widget.RelativeLayout.LayoutParams(
                1, 1
            )
        }

        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null

        binding.txtHeader.isClickable = (isPlaylists && viewingPlaylist != null) || (isControls && activeLists.isNotEmpty())

        when (activeTabView) {
            binding.tabControls -> showCurrentPlaylistView()
            binding.tabTracks -> showAllTracksView()
            binding.varBtnAdd -> showAddTracksView()
            binding.tabPlaylists -> if (isViewingRoutines) showRoutinesView() else showPlaylistsView()
        }
        updateHeaderText()
    }

    private fun updateSubTabSelection() {
        if (isViewingRoutines) {
            binding.subTabRoutinesOnly.setTextColor(ContextCompat.getColor(this, R.color.colorWhite))
            binding.subTabRoutinesOnly.setTypeface(null, android.graphics.Typeface.BOLD)
            binding.subTabPlaylistsOnly.setTextColor(ContextCompat.getColor(this, R.color.light_gray))
            binding.subTabPlaylistsOnly.setTypeface(null, android.graphics.Typeface.NORMAL)
        } else {
            binding.subTabPlaylistsOnly.setTextColor(ContextCompat.getColor(this, R.color.colorWhite))
            binding.subTabPlaylistsOnly.setTypeface(null, android.graphics.Typeface.BOLD)
            binding.subTabRoutinesOnly.setTextColor(ContextCompat.getColor(this, R.color.light_gray))
            binding.subTabRoutinesOnly.setTypeface(null, android.graphics.Typeface.NORMAL)
        }
    }

    private fun saveViewingPlaylist() {
        viewingPlaylist?.let { pl ->
            if (::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
                pl.trackUris.clear()
                pl.trackUris.addAll(trackListAdapter.playlist.map { it.uri })
                savePlaylists(allPlaylists)
                Toast.makeText(this, "Playlist '${pl.name}' saved.", Toast.LENGTH_SHORT).show()
                // Update any active lists that are linked to this playlist
                activeLists.filter { it.associatedPlaylistId == pl.id }.forEach { activeList ->
                    activeList.tracks.clear()
                    activeList.tracks.addAll(trackListAdapter.playlist)
                }
                saveActiveListsState(activeLists, currentActiveListIndex)
                notifyServiceCacheRefresh()
            }
        }
    }


    // --- REMOVED toggleFullScreen() function ---

    private fun updateHeaderText() {
        binding.txtHeader.text = when {
            activeTab == binding.tabControls -> activeLists.getOrNull(currentActiveListIndex)?.name ?: getString(R.string.now_playing)
            activeTab == binding.tabTracks -> getString(R.string.all_tracks_count, allSavedTracks.size)
            activeTab == binding.varBtnAdd -> getString(R.string.add_tracks_staging)
            activeTab == binding.tabPlaylists -> {
                if (isViewingRoutines) {
                    val routinesOnly = allPlaylists.filter { it.isRoutine }
                    if (viewingPlaylist == null) "Routines (${routinesOnly.size})" else getString(R.string.back_button_label, viewingPlaylist?.name)
                } else {
                    val playlistsOnly = allPlaylists.filter { !it.isRoutine }
                    if (viewingPlaylist == null) getString(R.string.playlists_count, playlistsOnly.size) else getString(R.string.back_button_label, viewingPlaylist?.name)
                }
            }
            else -> getString(R.string.main)
        }
        if (activeTab == binding.tabControls && activeLists.isNotEmpty() && currentActiveListIndex in activeLists.indices) {
            val currentListInfo = activeLists[currentActiveListIndex]
            val arrow = ContextCompat.getDrawable(this, if (currentListInfo.isMinimized) android.R.drawable.arrow_up_float else android.R.drawable.arrow_down_float)
            binding.txtHeader.setCompoundDrawablesWithIntrinsicBounds(null, null, arrow, null)
        } else {
            binding.txtHeader.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
        }
    }

    private fun showFullscreenNowPlaying() {
        if (activeLists.getOrNull(0)?.tracks?.isEmpty() != false) return

        fullscreenNowPlayingDialog?.dismiss()
        val dialogBinding = DialogFullscreenNowPlayingBinding.inflate(layoutInflater)
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen).apply {
            setContentView(dialogBinding.root)
            setOnDismissListener {
                fullscreenNowPlayingDialog = null
                fullscreenNowPlayingBinding = null
            }
        }
        fullscreenNowPlayingDialog = dialog
        fullscreenNowPlayingBinding = dialogBinding
        dialogBinding.btnCloseFullscreen.setOnClickListener { dialog.dismiss() }
        dialogBinding.btnFullscreenPrevious.setOnClickListener {
            startMusicService(MusicService.ACTION_PREV)
        }
        dialogBinding.btnFullscreenPlayPause.setOnClickListener {
            startMusicService(MusicService.ACTION_PLAY_PAUSE)
        }
        dialogBinding.btnFullscreenNext.setOnClickListener {
            startMusicService(MusicService.ACTION_NEXT)
        }

        dialog.show()
        dialog.window?.let { window ->
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            WindowInsetsControllerCompat(window, window.decorView).apply {
                hide(WindowInsetsCompat.Type.systemBars())
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        }
        updateFullscreenNowPlaying()
        startMusicService(MusicService.ACTION_REQUEST_PLAYBACK_STATE)
    }

    private fun updateFullscreenNowPlaying() {
        val dialogBinding = fullscreenNowPlayingBinding ?: return
        val nowPlayingList = activeLists.getOrNull(0)
        val tracks = nowPlayingList?.tracks.orEmpty()
        val hasCurrentTrack = currentTrackIndex in tracks.indices

        dialogBinding.txtFullscreenPlaylistName.text =
            nowPlayingList?.name ?: getString(R.string.now_playing)
        dialogBinding.txtFullscreenCurrentTrack.text =
            if (hasCurrentTrack) tracks[currentTrackIndex].title else getString(R.string.nothing_playing)

        dialogBinding.txtFullscreenNextTrack.text = when {
            hasCurrentTrack && currentTrackIndex + 1 in tracks.indices -> tracks[currentTrackIndex + 1].title
            hasCurrentTrack -> getString(R.string.end_of_playlist)
            tracks.isNotEmpty() -> tracks.first().title
            else -> getString(R.string.end_of_playlist)
        }

        val effectiveState = if (latestPlaybackState == PlaybackStateCompat.STATE_NONE) {
            prefs.getInt("current_playback_state", PlaybackStateCompat.STATE_NONE)
        } else latestPlaybackState
        dialogBinding.txtFullscreenPlaybackState.text = when (effectiveState) {
            PlaybackStateCompat.STATE_PLAYING -> getString(R.string.playback_playing)
            PlaybackStateCompat.STATE_PAUSED -> getString(R.string.playback_paused)
            else -> getString(R.string.playback_stopped)
        }
        dialogBinding.btnFullscreenPlayPause.text = getString(
            if (effectiveState == PlaybackStateCompat.STATE_PLAYING) R.string.pause else R.string.play
        )

        val hasPreviousTrack = hasCurrentTrack && currentTrackIndex > 0
        dialogBinding.btnFullscreenPrevious.isEnabled = hasPreviousTrack
        dialogBinding.btnFullscreenPrevious.alpha = if (hasPreviousTrack) 1f else 0.4f

        val hasNextTrack = hasCurrentTrack && currentTrackIndex + 1 in tracks.indices
        dialogBinding.btnFullscreenNext.isEnabled = hasNextTrack
        dialogBinding.btnFullscreenNext.alpha = if (hasNextTrack) 1f else 0.4f
    }


    private fun showCurrentPlaylistView() {
        Log.d("MainActivity", "Show Controls")
        updateControlsView()
    }

    private fun updateControlsView() {
        if (activeTab != binding.tabControls) return

        binding.minimizedListContainer.removeAllViews()
        binding.btnLinkPlaylist.isVisible = false
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null

        if (activeLists.isEmpty()) {
            binding.txtHeader.text = getString(R.string.now_playing)
            binding.txtHeader.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0)
            binding.txtStatus.text = "(Empty)"
            binding.trackListRecyclerView.isVisible = false
            binding.minimizedListContainer.isVisible = false
            binding.btnPlayStopGroup.isVisible = false
            binding.btnClearList.isVisible = false
            binding.btnSaveNowPlaying.isVisible = false
            binding.btnFullscreenNowPlaying.isVisible = false
            binding.btnGlobalRunThrough.isVisible = false
            return
        }

        if (currentActiveListIndex !in activeLists.indices) {
            currentActiveListIndex = 0
        }

        val currentListInfo = activeLists[currentActiveListIndex]

        binding.txtHeader.text = currentListInfo.name
        val arrow = ContextCompat.getDrawable(this, if (currentListInfo.isMinimized) android.R.drawable.arrow_up_float else android.R.drawable.arrow_down_float)
        binding.txtHeader.setCompoundDrawablesWithIntrinsicBounds(null, null, arrow, null)
        binding.txtHeader.isClickable = true

        // Show/Hide based on minimized state
        val showPlayControls = !currentListInfo.isMinimized
        binding.btnPlayStopGroup.isVisible = showPlayControls
        binding.btnClearList.isVisible = showPlayControls && currentActiveListIndex == 0
        binding.btnSaveNowPlaying.isVisible = showPlayControls && currentActiveListIndex == 0
        binding.btnFullscreenNowPlaying.isVisible =
            currentActiveListIndex == 0 && currentListInfo.tracks.isNotEmpty()
        binding.btnGlobalRunThrough.isVisible = showPlayControls && currentActiveListIndex == 0

        if (currentListInfo.isMinimized) {
            binding.trackListRecyclerView.isVisible = false
            binding.minimizedListContainer.isVisible = true
            binding.txtStatus.text = "(Minimized)"
            binding.btnLinkPlaylist.isVisible = true

            activeLists.forEachIndexed { index, listInfo ->
                addMinimizedListView(listInfo, index)
            }

        } else {
            // Is expanded
            binding.trackListRecyclerView.isVisible = true
            binding.minimizedListContainer.isVisible = activeLists.size > 1
            binding.minimizedListContainer.removeAllViews()
            // --- FIX 4 ---
            binding.txtStatus.text = "(${currentListInfo.tracks.size} tracks)"
            binding.btnLinkPlaylist.isVisible = false

            var hasOtherMinimized = false
            activeLists.forEachIndexed { index, listInfo ->
                if (index != currentActiveListIndex) {
                    addMinimizedListView(listInfo, index)
                    hasOtherMinimized = true
                }
            }
            binding.minimizedListContainer.isVisible = hasOtherMinimized


            val displayTrackIndex = if(currentActiveListIndex == 0) currentTrackIndex else -1

            // Always create a new adapter for the Controls view to ensure it has the correct mode and data
            trackListAdapter = TrackListAdapter(currentListInfo.tracks, displayTrackIndex , this, AdapterMode.NOW_PLAYING).apply {
                onSelectionChanged = { updateMultiSelectHeader() }
            }
            binding.trackListRecyclerView.adapter = trackListAdapter

            if (currentActiveListIndex == 0) {
                updateGlobalRunThroughButtonState(currentListInfo.tracks.all { it.runThrough })
            }

            val callback = TrackMoveCallback(trackListAdapter, this)
            itemTouchHelper = ItemTouchHelper(callback)
            itemTouchHelper?.attachToRecyclerView(binding.trackListRecyclerView)

        }
        updateFullscreenNowPlaying()
    }


    private fun addMinimizedListView(listInfo: LoadedListInfo, listIndex: Int) {
        val inflater = LayoutInflater.from(this)
        val view = inflater.inflate(R.layout.minimized_list_item, binding.minimizedListContainer, false)

        val nameTextView = view.findViewById<TextView>(R.id.minimizedListName)
        val statusTextView = view.findViewById<TextView>(R.id.minimizedListStatus)
        val switchButton = view.findViewById<Button>(R.id.btnSwitchList)
        val deleteButton = view.findViewById<ImageButton>(R.id.btnDeleteMinList)
        val infoContainer = view.findViewById<LinearLayout>(R.id.minimizedInfoContainer)


        val isCurrentlyPlaying = (listIndex == 0)

        nameTextView.text = listInfo.name
        statusTextView.text = getString(R.string.tracks_count, listInfo.tracks.size) + if(isCurrentlyPlaying) " " + getString(R.string.playing_status) else ""
        view.background = ContextCompat.getDrawable(this, if (isCurrentlyPlaying) R.color.colorTrackPlaying else R.color.dark_background_subtle)

        if (isCurrentlyPlaying && activeLists.size > 1) {
            switchButton.isVisible = true
            if (isSwitchArmed) {
                switchButton.text = getString(R.string.armed)
                var buttonDrawable = switchButton.background
                buttonDrawable = DrawableCompat.wrap(buttonDrawable)
                DrawableCompat.setTint(buttonDrawable, ContextCompat.getColor(this, android.R.color.holo_green_dark))
                switchButton.background = buttonDrawable

            } else {
                switchButton.text = getString(R.string.switch_string)
                var buttonDrawable = switchButton.background
                buttonDrawable = DrawableCompat.wrap(buttonDrawable)
                DrawableCompat.setTintList(buttonDrawable, ContextCompat.getColorStateList(this, R.color.purple_button))
                switchButton.background = buttonDrawable
            }
            switchButton.setOnClickListener {
                if (isSwitchArmed) {
                    Log.d("MainActivity", "Armed button tapped, sending PLAY_PAUSE to trigger switch.")
                    startMusicService(MusicService.ACTION_PLAY_PAUSE)
                } else {
                    Log.d("MainActivity", "Switch button tapped, arming switch.")
                    setSwitchArmed(true)
                }
            }
        } else if (!isCurrentlyPlaying) {
            switchButton.isVisible = true
            switchButton.text = getString(R.string.switch_string)
            var buttonDrawable = switchButton.background
            buttonDrawable = DrawableCompat.wrap(buttonDrawable)
            DrawableCompat.setTintList(buttonDrawable, ContextCompat.getColorStateList(this, R.color.purple_button))
            switchButton.background = buttonDrawable
            switchButton.setOnClickListener {
                switchPlayingList(listIndex)
            }
        } else {
            switchButton.isVisible = false
        }


        deleteButton.isVisible = !isCurrentlyPlaying
        deleteButton.setOnClickListener {
            showRemoveListConfirmation(listIndex)
        }


        infoContainer.setOnClickListener {
            switchToDisplayList(listIndex)
        }

        binding.minimizedListContainer.addView(view)
    }


    private fun switchPlayingList(targetIndex: Int) {
        if (targetIndex < 0 || targetIndex >= activeLists.size) {
            Log.e("MainActivity", "Invalid targetIndex $targetIndex for switchPlayingList. Size: ${activeLists.size}")
            return
        }
        if (targetIndex == 0) {
            Log.w("MainActivity", "Switch ignored: target is already playing list 0.")
            return
        }


        Log.d("MainActivity", "Switching PLAYING list to the list currently at index $targetIndex")
        resetSessionTimer() // Reset timer when switching lists
        startMusicService(MusicService.ACTION_PAUSE_ONLY)

        val listToMove : LoadedListInfo = activeLists.removeAt(targetIndex)
        activeLists.add(0, listToMove)


        currentActiveListIndex = 0
        currentTrackIndex = 0
        setSwitchArmed(false)

        if (activeLists.isNotEmpty()) {
            activeLists[0].isMinimized = false
        }
        updateControlsView()


        val fadeDuration = prefs.getFloat("fade_duration_s", 3.0f)
        val delayMillis = (fadeDuration * 1000).toLong() + 250

        handler.postDelayed({
            Log.d("MainActivity", "Fade delay complete. Loading new list to service.")

            val listLoaded = loadListAtIndexToService(0, false)

            if (listLoaded) {
                handler.postDelayed({
                    if(activeLists.isNotEmpty() && activeLists[0].tracks.isNotEmpty()) {
                        onTrackSingleTapped(0)
                    }
                }, 100)
            }
        }, delayMillis)
    }



    private fun switchToDisplayList(index: Int) {
        if (index !in activeLists.indices) return

        Log.d("MainActivity", "Switching DISPLAY view to active list index $index")

        if (currentActiveListIndex in activeLists.indices && currentActiveListIndex != index) {
            activeLists[currentActiveListIndex].isMinimized = true
        }

        if (currentActiveListIndex == 0 && index != 0) {
            setSwitchArmed(false)
        }

        currentActiveListIndex = index
        val newListInfo = activeLists[index]

        newListInfo.isMinimized = false
        updateControlsView()
    }



    private fun showAllTracksView() {
        Log.d("MainActivity", "Show All Tracks")
        setSwitchArmed(false)

        // Always create a new adapter for the All Tracks view to ensure it has the correct mode and data
        trackListAdapter = TrackListAdapter(allSavedTracks, -1, this, AdapterMode.ALL_TRACKS).apply {
            onSelectionChanged = { updateMultiSelectHeader() }
        }
        binding.trackListRecyclerView.adapter = trackListAdapter

        binding.txtStatus.text = "(${allSavedTracks.size} tracks)"

        itemTouchHelper?.attachToRecyclerView(null)
        val callback = TrackMoveCallback(trackListAdapter, this)
        itemTouchHelper = ItemTouchHelper(callback)
        itemTouchHelper?.attachToRecyclerView(binding.trackListRecyclerView)
    }
    private fun showAddTracksView() {
        Log.d("MainActivity", "Show Add Tab (Staging)")
        setSwitchArmed(false)
        binding.trackListRecyclerView.isVisible = true
        if (!::trackListAdapter.isInitialized || binding.trackListRecyclerView.adapter != trackListAdapter || trackListAdapter.mode != AdapterMode.STAGING || trackListAdapter.playlist != stagingTracks) {
            Log.d("MainActivity", "Setting TrackListAdapter for Staging")
            trackListAdapter = TrackListAdapter(stagingTracks, -1, this, AdapterMode.STAGING).apply {
                onSelectionChanged = { updateMultiSelectHeader() }
            }
            binding.trackListRecyclerView.adapter = trackListAdapter
        } else {
            Log.d("MainActivity", "Reusing TrackListAdapter for Staging")
            trackListAdapter.setAdapterMode(AdapterMode.STAGING)
        }
        binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
    }
    private fun showPlaylistsView() {
        Log.d("MainActivity", "Show Playlists (viewing: ${viewingPlaylist?.name})")
        setSwitchArmed(false)
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
        binding.trackListRecyclerView.isVisible = true

        val playlistsOnly = allPlaylists.filter { !it.isRoutine }

        if (viewingPlaylist == null) {
            if (binding.trackListRecyclerView.adapter != playlistAdapter) {
                binding.trackListRecyclerView.adapter = playlistAdapter
            }
            playlistAdapter.updateData(playlistsOnly)
            
            binding.txtStatus.text = "Select a playlist"
            binding.btnAddPlaylist.isVisible = isProUser || playlistsOnly.isEmpty()
            binding.btnGoPro.isVisible = !isProUser && playlistsOnly.isNotEmpty()
            binding.txtHeader.text = "Playlists (${playlistsOnly.size})"
            binding.txtHeader.isClickable = false
        } else {
            showSpecificPlaylistView(viewingPlaylist!!)
        }
    }

    private fun showRoutinesView() {
        Log.d("MainActivity", "Show Routines (viewing: ${viewingPlaylist?.name})")
        setSwitchArmed(false)
        itemTouchHelper?.attachToRecyclerView(null)
        itemTouchHelper = null
        binding.trackListRecyclerView.isVisible = true

        val routinesOnly = allPlaylists.filter { it.isRoutine }

        if (viewingPlaylist == null) {
            if (binding.trackListRecyclerView.adapter != playlistAdapter) {
                binding.trackListRecyclerView.adapter = playlistAdapter
            }
            playlistAdapter.updateData(routinesOnly)
            
            binding.txtStatus.text = "Select a routine"
            binding.btnAddPlaylist.isVisible = isProUser || routinesOnly.isEmpty()
            binding.btnGoPro.isVisible = !isProUser && routinesOnly.isNotEmpty()
            binding.txtHeader.text = "Routines (${routinesOnly.size})"
            binding.txtHeader.isClickable = false
        } else {
            showSpecificPlaylistView(viewingPlaylist!!)
        }
    }

    private fun showSpecificPlaylistView(playlist: Playlist) {
        val tracksInPlaylist = playlist.resolveTracks(allSavedTracks) { savePlaylists(allPlaylists) }.toMutableList()
        
        if (!::trackListAdapter.isInitialized || binding.trackListRecyclerView.adapter != trackListAdapter || trackListAdapter.mode != AdapterMode.PLAYLIST_VIEW || trackListAdapter.associatedPlaylist?.id != playlist.id) {
            trackListAdapter = TrackListAdapter(tracksInPlaylist, -1, this, AdapterMode.PLAYLIST_VIEW, playlist).apply {
                onSelectionChanged = { updateMultiSelectHeader() }
            }
            binding.trackListRecyclerView.adapter = trackListAdapter
        } else {
            trackListAdapter.setAdapterMode(AdapterMode.PLAYLIST_VIEW)
            trackListAdapter.associatedPlaylist = playlist
            trackListAdapter.notifyDataSetChanged()
        }
        
        binding.txtStatus.text = "(${tracksInPlaylist.size} tracks)"
        binding.btnAddPlaylist.isVisible = false
        binding.txtHeader.text = "${playlist.name} (${tracksInPlaylist.size} tracks) (<- Back)"
        binding.txtHeader.isClickable = true

        val callback = TrackMoveCallback(trackListAdapter, this)
        itemTouchHelper = ItemTouchHelper(callback)
        itemTouchHelper?.attachToRecyclerView(binding.trackListRecyclerView)
    }



    fun updateMinimizeHeaderState(listIndex: Int) {
        if (listIndex !in activeLists.indices) return

        if (activeTab == binding.tabControls && listIndex == currentActiveListIndex) {
            val listInfo = activeLists[listIndex]
            binding.txtHeader.text = listInfo.name
            val arrow = ContextCompat.getDrawable(this, if (listInfo.isMinimized) android.R.drawable.arrow_up_float else android.R.drawable.arrow_down_float)
            binding.txtHeader.setCompoundDrawablesWithIntrinsicBounds(null, null, arrow, null)
            if (listInfo.isMinimized) {
                updateControlsView()
            } else {
                if (!listInfo.isMinimized) {
                    // --- FIX 5 ---
                    binding.txtStatus.text = "(${listInfo.tracks.size})\ntracks"
                }
                if (listIndex == 0) {
                    updateGlobalRunThroughButtonState(listInfo.tracks.all { it.runThrough })
                }
            }
        } else if (activeTab == binding.tabControls && activeLists.isNotEmpty() && currentActiveListIndex in activeLists.indices && activeLists[currentActiveListIndex].isMinimized) {
            updateControlsView()
        }
    }


    private fun initializeActiveLists(forceEmpty: Boolean = false) {
        val (loadedLists, savedIndex) = loadActiveListsState(allSavedTracks)
        if (!forceEmpty && loadedLists.isNotEmpty()) {
            activeLists = loadedLists.toMutableList()
            currentActiveListIndex = savedIndex.coerceIn(0, (activeLists.size - 1).coerceAtLeast(0))
            Log.d("MainActivity", "Restored ${activeLists.size} active lists. Display index: $currentActiveListIndex")

            // Ensure the primary active list's name reflects the current locale for "Now Playing"
            if (activeLists.isNotEmpty() && activeLists[0].associatedPlaylistId == null) {
                activeLists[0].name = getString(R.string.now_playing)
            }

        } else {
            Log.d("MainActivity", "No saved state or forceEmpty=true. Initializing default 'Now Playing' list.")
            activeLists.clear()
            val initialTracks = if (forceEmpty) mutableListOf() else allSavedTracks.toMutableList()
            // Always set the initial name using the current locale
            val initialList = LoadedListInfo(name = getString(R.string.now_playing), tracks = initialTracks)
            activeLists.add(initialList)
            currentActiveListIndex = 0
        }

        if (activeLists.isNotEmpty() && activeLists[0].tracks.isNotEmpty()) {
            currentTrackIndex = prefs.getInt("current_track_index", 0).coerceIn(0 until activeLists[0].tracks.size)
        } else {
            currentTrackIndex = -1
        }

        isSwitchArmed = prefs.getBoolean("is_switch_armed", false)
    }



    private fun loadInitialData() {
        allPlaylists = loadPlaylists().toMutableList()
        val loaded: List<Track> = loadTracks()
        allSavedTracks = loaded.toMutableList()

        var didHealPlaylists = false
        allPlaylists.forEach { playlist ->
            playlist.resolveTracks(allSavedTracks) {
                didHealPlaylists = true
            }
        }
        if (didHealPlaylists) {
            Log.d("MainActivity", "Auto-healed playlist track URIs, resaving...")
            savePlaylists(allPlaylists)
        }

        var didUpdateDurations = false
        val retriever = MediaMetadataRetriever()
        allSavedTracks.forEach {
            if (it.durationMs <= 0L && it.uri.scheme != "maestrotap") {
                try {
                    retriever.setDataSource(this@MainActivity, it.uri)
                    val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION) 
                    it.durationMs = durationStr?.toLongOrNull() ?: 0L
                    if (it.durationMs > 0) didUpdateDurations = true
                    else Log.w("MainActivity", "Duration still 0 for ${it.uri}")
                } catch (e: Exception) {
                    Log.w("MainActivity", "Failed to get duration for saved track ${it.uri}", e)
                    it.durationMs = 0
                }
            }
        }
        try { retriever.release() } catch (e: Exception) { Log.e("MainActivity", "Error releasing retriever", e) }
        if (didUpdateDurations) {
            Log.d("MainActivity", "Updated durations for saved tracks, resaving...")
            saveTracks(allSavedTracks)
        }

        Log.d("MainActivity", "Loaded ${allSavedTracks.size} saved tracks and ${allPlaylists.size} playlists.")
    }



    private fun playTrackAtIndex(index: Int) {
        if (currentActiveListIndex == 0 && index >= 0 && index < activeLists.getOrNull(0)?.tracks?.size ?: 0) {
            val t: Track = activeLists[0].tracks[index]
            val i = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_SKIP_TO_INDEX
                putExtra(MusicService.EXTRA_INDEX, index)
                putExtra(MusicService.EXTRA_START_MS, t.startMs)
                putExtra(MusicService.EXTRA_END_MS, t.endMs ?: -1L)
                putExtra(MusicService.EXTRA_IS_LOOPING, t.isLooping)
                putExtra(MusicService.EXTRA_RUN_THROUGH, t.runThrough)
                putExtra(MusicService.EXTRA_PAUSE_AND_HOLD, t.pauseAndHold)
                putExtra(MusicService.EXTRA_VOLUME, t.volume)
                putStringArrayListExtra(MusicService.EXTRA_PAIRED_SFX_URIS, ArrayList(t.pairedSfxUris))
            }
            ContextCompat.startForegroundService(this, i)
            currentTrackIndex = index
            if (::trackListAdapter.isInitialized && !activeLists[0].isMinimized) {
                trackListAdapter.updateCurrentIndex(currentTrackIndex)
            }
        } else {
            Log.w("MainActivity", "playTrackAtIndex called for non-playing list or invalid index: $index")
        }
    }

    private fun notifyServiceCacheRefresh() {
        val i = Intent(this, MusicService::class.java).apply {
            action = MusicService.ACTION_REFRESH_CACHE
        }
        ContextCompat.startForegroundService(this, i)
    }

    private fun notifyServiceCurrentTrackUpdate() {
        if (currentActiveListIndex == 0 && currentTrackIndex >= 0 && currentTrackIndex < activeLists.getOrNull(0)?.tracks?.size ?: 0) {
            val t: Track = activeLists[0].tracks[currentTrackIndex]
            Log.d("MainActivity", "notifyServiceCurrentTrackUpdate: sending props for ${t.title}, pairedSfxUris.size=${t.pairedSfxUris.size}")
            val i = Intent(this, MusicService::class.java).apply {
                action = MusicService.ACTION_UPDATE_CURRENT_TRACK_PROPS
                putExtra(MusicService.EXTRA_START_MS, t.startMs)
                putExtra(MusicService.EXTRA_END_MS, t.endMs ?: -1L)
                putExtra(MusicService.EXTRA_IS_LOOPING, t.isLooping)
                putExtra(MusicService.EXTRA_RUN_THROUGH, t.runThrough)
                putExtra(MusicService.EXTRA_PAUSE_AND_HOLD, t.pauseAndHold)
                putExtra(MusicService.EXTRA_VOLUME, t.volume)
                putExtra(MusicService.EXTRA_LINK_NEXT, t.linkNext)
                putExtra(MusicService.EXTRA_LINK_DELAY_MS, t.linkDelayMs)
                putExtra(MusicService.EXTRA_PAIRED_SFX_URI, t.pairedSfxUri)
                putStringArrayListExtra(MusicService.EXTRA_PAIRED_SFX_URIS, ArrayList(t.pairedSfxUris))
            }
            ContextCompat.startForegroundService(this, i)
        }
    }
    private fun notifyServiceFadeDuration() { val i = Intent(this, MusicService::class.java).apply { action = MusicService.ACTION_SET_FADE_DURATION; putExtra(MusicService.EXTRA_FADE_SECONDS, fadeDurationSeconds) }; ContextCompat.startForegroundService(this, i) }

    private fun startMusicService(action: String, uriString: String? = null) {
        val intent = Intent(this, MusicService::class.java).setAction(action)
        if (uriString != null && action == MusicService.ACTION_SET_PLAYLIST) {
            intent.putExtra(MusicService.EXTRA_TRACK_IDS, uriString)
        } else if (action == MusicService.ACTION_SET_PLAYLIST && activeLists.isNotEmpty()) {
            val currentUris = activeLists[0].tracks.joinToString(";") { it.id }
            intent.putExtra(MusicService.EXTRA_TRACK_IDS, currentUris)
        }
        ContextCompat.startForegroundService(this, intent)
    }


    private fun loadListAtIndexToService(index: Int, autoPrepareFirst: Boolean = true): Boolean {
        if (index != 0 || index !in activeLists.indices) {
            Log.d("MainActivity", "loadListAtIndexToService called for non-zero index ($index) or invalid index. Service not updated.")
            return false
        }

        val listInfo = activeLists[index]
        val uris = listInfo.tracks.joinToString(";") { it.id }
        currentTrackIndex = if (listInfo.tracks.isEmpty()) -1 else 0

        Log.d("MainActivity", "Loading list '${listInfo.name}' (index 0) with ${listInfo.tracks.size} tracks into service.")
        startMusicService(MusicService.ACTION_SET_PLAYLIST, uris)
        prefs.edit().putInt("current_track_index", currentTrackIndex).apply()

        if (currentTrackIndex != -1 && autoPrepareFirst) {
            handler.postDelayed({ onTrackSingleTapped(currentTrackIndex) }, 100)
        } else if (currentTrackIndex == -1) {
            startMusicService(MusicService.ACTION_STOP)
        }
        return true
    }


    // --- Dialog Helpers ---

    private fun showPrivacyPolicyDialog() {
        try {
            val policyText = assets.open("privacy_policy.md").bufferedReader().use { it.readText() }
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.privacy_policy))
                .setMessage(policyText)
                .setPositiveButton(android.R.string.ok, null)
                .show()
        } catch (e: Exception) {
            Log.e("MainActivity", "Error reading privacy policy", e)
            Toast.makeText(this, "Could not load privacy policy.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showAddPlaylistDialog(isRoutine: Boolean = false) {
        val typeStr = if (isRoutine) "Routine" else "Playlist"
        val input = EditText(this).apply {
            hint = "$typeStr Name"
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.light_gray))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 16)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(if (isRoutine) "Create New Routine" else getString(R.string.create_new_playlist_title))
            .setView(container)
            .setPositiveButton(getString(R.string.create)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    if (allPlaylists.none { it.name.equals(name, ignoreCase = true) }) {
                        val newPlaylist = Playlist(name = name, isRoutine = isRoutine)
                        allPlaylists.add(newPlaylist)
                        savePlaylists(allPlaylists)
                        
                        if (isRoutine) {
                            showRoutinesView()
                        } else {
                            showPlaylistsView()
                        }
                    } else {
                        Toast.makeText(this, "$typeStr with name already exists", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, "Name cannot be empty", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showTrialChoiceDialog(targetTabView: TextView) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.buy_pro_for_media_features))
            .setMessage("Media features are part of the Pro version. Would you like to activate your free 3-month trial or purchase Pro now?")
            .setPositiveButton(getString(R.string.activate_trial)) { _, _ ->
                activateTrialDirectly()
            }
            .setNeutralButton("Purchase Pro") { _, _ ->
                showUpgradeOptionsDialog()
            }
            .setNegativeButton("Redeem Code") { _, _ ->
                redirectToPlayStoreRedeem()
            }
            .show()
    }

    private fun showUpgradeOptionsDialog() {
        AlertDialog.Builder(this)
            .setTitle("Get MaestroTap Pro")
            .setMessage("MaestroTap Pro unlocks unlimited playlists, routines, import/export, and advanced media/streaming features.")
            .setPositiveButton("Purchase Pro") { _, _ ->
                proVersionManager.launchPurchaseFlow(this)
            }
            .setNeutralButton("Redeem Code") { _, _ ->
                redirectToPlayStoreRedeem()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun redirectToPlayStoreRedeem() {
        val redeemUrl = "https://play.google.com/redeem"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(redeemUrl)).apply {
            setPackage("com.android.vending")
        }
        try {
            startActivity(intent)
        } catch (e: android.content.ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(redeemUrl)))
            } catch (e2: Exception) {
                Toast.makeText(this, "Could not open Play Store. Please go to Google Play Store -> Redeem.", Toast.LENGTH_LONG).show()
            }
        }
    }

    fun activateTrialDirectly() {
        val result = proVersionManager.activateTrialDirectly()
        when (result) {
            "SUCCESS" -> {
                Toast.makeText(this, "3-Month Pro Trial Activated!", Toast.LENGTH_SHORT).show()
                if (AppConfig.isMediaEnabled(this)) {
                    binding.tabMedia.visibility = View.VISIBLE
                    setupCameraComposeView()
                    setActiveTab(binding.tabMedia)
                }
            }
            "ALREADY_USED" -> {
                Toast.makeText(this, "A 3-month trial has already been used on this device.", Toast.LENGTH_LONG).show()
            }
            else -> {
                Toast.makeText(this, "Activation failed.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun activateFoundingUserPro() {
        if (!AppConfig.ENABLE_FOUNDING_USER_OFFER) return

        if (proVersionManager.claimFoundingUserAccess()) {
            Toast.makeText(this, R.string.founding_user_pro_unlocked, Toast.LENGTH_LONG).show()
            if (AppConfig.isMediaEnabled(this)) {
                binding.tabMedia.visibility = View.VISIBLE
                setupCameraComposeView()
            }
        } else {
            Toast.makeText(this, R.string.founding_user_pro_failed, Toast.LENGTH_SHORT).show()
        }
    }

    fun showPromoCodeDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.enter_code)
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.light_gray))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 16)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.enter_promo_code))
            .setView(container)
            .setPositiveButton(getString(R.string.submit)) { _, _ ->
                val enteredCode = input.text.toString().trim()
                
                // 1. Try 3-Month Hardware-Linked Promo
                val promoStatus = proVersionManager.validatePromoCode(enteredCode)
                
                when (promoStatus) {
                    "SUCCESS" -> {
                        Toast.makeText(this, "3-Month Pro Promo Activated!", Toast.LENGTH_SHORT).show()
                        if (AppConfig.isMediaEnabled(this)) {
                            binding.tabMedia.visibility = View.VISIBLE
                            setupCameraComposeView()
                        }
                        return@setPositiveButton
                    }
                    "ALREADY_USED" -> {
                        Toast.makeText(this, "This device has already used a 3-month promo.", Toast.LENGTH_LONG).show()
                        return@setPositiveButton
                    }
                    // If "INVALID", fall through to check permanent codes
                }

                // Developer-only overrides must never ship as release authorization.
                if (BuildConfig.DEBUG && enteredCode == "MAESTRO_PRO_2025") {
                    prefs.edit().putBoolean("is_pro_promo", true).apply()
                    proVersionManager.forceFreeMode = false 
                    proVersionManager.checkProStatus()
                    Toast.makeText(this, getString(R.string.pro_version_unlocked), Toast.LENGTH_SHORT).show()
                } else if (BuildConfig.DEBUG && enteredCode == "FREE") {
                    prefs.edit().putBoolean("is_pro_promo", false).apply()
                    proVersionManager.forceFreeMode = true // Enable developer override
                    proVersionManager.checkProStatus()
                    Toast.makeText(this, "Free version enabled for testing.", Toast.LENGTH_SHORT).show()
                } else if (BuildConfig.DEBUG && enteredCode == "STAGE_2026") {
                    prefs.edit().putBoolean("runtime_media_enabled", true).apply()
                    binding.tabMedia.visibility = View.VISIBLE
                    setupCameraComposeView()
                    // Tell service to start media tasks (listener, etc)
                    startService(Intent(this, MusicService::class.java).apply {
                        action = "com.maestrotap.app.action.REINIT_MEDIA"
                    })
                    Toast.makeText(this, "Media Features: FULLY ENABLED.", Toast.LENGTH_SHORT).show()
                } else if (BuildConfig.DEBUG && enteredCode == "STOPSTAGE") {
                    prefs.edit().putBoolean("runtime_media_enabled", false).apply()
                    binding.tabMedia.visibility = View.GONE
                    if (activeTab == binding.tabMedia) {
                        setActiveTab(binding.tabControls)
                    }
                    binding.cameraComposeView.setContent {} // Kills the compose tree
                    com.maestrotap.app.camera.CameraStateStore.appMode = null
                    com.maestrotap.app.camera.CameraStateStore.clearCommand()
                    com.maestrotap.app.camera.CameraStateStore.isStreaming = false
                    Toast.makeText(this, "Media Features: DISABLED & STOPPED.", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, getString(R.string.invalid_code), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun setupCameraComposeView() {
        binding.cameraComposeView.apply {
            setViewCompositionStrategy(androidx.compose.ui.platform.ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@MainActivity))
            setContent {
                var lastCueClickTime by remember { mutableStateOf(0L) }
                com.maestrotap.app.camera.IntegratedCameraUI(
                    onAddCueTrack = { type, targetId, action ->
                        if (!isProUser) {
                            Toast.makeText(this@MainActivity, getString(R.string.buy_pro_for_media_features), Toast.LENGTH_SHORT).show()
                            showUpgradeOptionsDialog()
                            return@IntegratedCameraUI
                        }
                        
                        val now = System.currentTimeMillis()
                        if (now - lastCueClickTime < 500) return@IntegratedCameraUI // Debounce
                        lastCueClickTime = now

                        val cueUri = Uri.parse("maestrotap://$type/$action/$targetId")
                        val cueTrack = Track(
                            uri = cueUri,
                            title = "[${type.uppercase()} ${if(targetId==0)"ALL" else targetId} ${action.uppercase()}] Media Cue",
                            durationMs = 0L
                        )
                        
                        // Add to master library so service can find it by ID
                        allSavedTracks.add(cueTrack)
                        saveTracks(allSavedTracks, sync = true)
                        notifyServiceCacheRefresh()
                        
                        addTrackToSpecificActiveList(cueTrack, 0, if (currentActiveListIndex == 0) currentTrackIndex else -1)
                    },
                    onClose = {
                        setActiveTab(binding.tabControls)
                    }
                )
            }
        }
    }

    // --- THIS IS THE FIXED FUNCTION ---
    private fun moveAllStagingToMain() {
        if (stagingTracks.isEmpty()) {
            Toast.makeText(this, getString(R.string.staging_list_empty), Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            val tracksToAdd = stagingTracks.toList()
            val newTracksToSave = tracksToAdd.filter { tr -> allSavedTracks.none { it.uri == tr.uri } }
            if (newTracksToSave.isNotEmpty()) {
                allSavedTracks.addAll(newTracksToSave)
                allSavedTracks.sortBy { it.title.lowercase() }
                saveTracks(allSavedTracks)
                notifyServiceCacheRefresh()
                Log.d("MainActivity", "Saved ${newTracksToSave.size} new tracks to master list")
            }

            withContext(Dispatchers.Main) {
                if (activeLists.isEmpty()) {
                    activeLists.add(LoadedListInfo(name = getString(R.string.now_playing), tracks = mutableListOf()))
                    currentActiveListIndex = 0
                    loadListAtIndexToService(0, false)
                }
                addTracksToSpecificActiveList(tracksToAdd, 0)
                stagingTracks.clear()
                if (activeTab == binding.varBtnAdd && ::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
                    trackListAdapter.notifyDataSetChanged()
                }

                Toast.makeText(this@MainActivity, getString(R.string.moved_all_tracks_to_now_playing), Toast.LENGTH_SHORT).show()
                if (activeTab == binding.varBtnAdd) {
                    updateHeaderText()
                    binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
                }
            }
        }
    }
    // --- END OF FIXED FUNCTION ---


    private fun moveAllStagingToPlaylist() {
        if (stagingTracks.isEmpty()) {
            Toast.makeText(this, getString(R.string.staging_list_empty), Toast.LENGTH_SHORT).show()
            return
        }
        if (allPlaylists.isEmpty()) {
            Toast.makeText(this, getString(R.string.create_a_playlist_first), Toast.LENGTH_SHORT).show()
            return
        }

        val playlistNames = allPlaylists.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.add_staging_tracks_to))
            .setItems(playlistNames) { dialog, which ->
                val selectedPlaylist = allPlaylists[which]
                addTracksToPlaylistAndClearStaging(stagingTracks.toList(), selectedPlaylist)
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun moveStagingToAllTracks() {
        if (stagingTracks.isEmpty()) {
            Toast.makeText(this, getString(R.string.staging_list_empty), Toast.LENGTH_SHORT).show()
            return
        }

        val newTracksToSave = stagingTracks.filter { tr -> allSavedTracks.none { it.uri == tr.uri } }
        if (newTracksToSave.isNotEmpty()) {
            allSavedTracks.addAll(newTracksToSave)
            allSavedTracks.sortBy { it.title.lowercase() }
            saveTracks(allSavedTracks)
            Log.d("MainActivity", "Saved ${newTracksToSave.size} new tracks to master list")
        }

        val totalTracksAdded = stagingTracks.size
        stagingTracks.clear()

        if (activeTab == binding.varBtnAdd && ::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
            trackListAdapter.notifyDataSetChanged()
            updateHeaderText()
            binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
        }

        Toast.makeText(this, "Saved $totalTracksAdded tracks to the master list.", Toast.LENGTH_SHORT).show()
    }

    private fun showAddSelectedToPlaylistDialog(selectedTracks: List<Track>) {
        if (allPlaylists.isEmpty()) {
            Toast.makeText(this, getString(R.string.create_a_playlist_first), Toast.LENGTH_SHORT).show()
            return
        }
        val playlistNames = allPlaylists.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.add_selected_to_playlist_title, selectedTracks.size))
            .setItems(playlistNames) { dialog, which ->
                val selectedPlaylist = allPlaylists[which]
                if (canAddTracks(selectedPlaylist.trackUris.size, selectedTracks.size)) {
                    val urisToAdd = selectedTracks.map { it.uri }.filter { uri -> !selectedPlaylist.trackUris.contains(uri) }
                    selectedPlaylist.trackUris.addAll(urisToAdd)
                    savePlaylists(allPlaylists)
                    Toast.makeText(this, getString(R.string.added_tracks_to, urisToAdd.size, selectedPlaylist.name), Toast.LENGTH_SHORT).show()
                    clearSelection()
                }
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun showDeleteSelectedConfirmationDialog(selectedTracks: List<Track>) {
        val count = selectedTracks.size
        
        if (activeTab == binding.tabPlaylists && viewingPlaylist != null) {
            val pl = viewingPlaylist!!
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.remove_from_playlist))
                .setMessage(getString(R.string.delete_selection_confirmation, count))
                .setPositiveButton(getString(R.string.remove_from_playlist)) { _, _ ->
                    val urisToRemove = selectedTracks.map { it.uri }.toSet()
                    pl.trackUris.removeAll(urisToRemove)
                    savePlaylists(allPlaylists)
                    
                    val iterator = trackListAdapter.playlist.iterator()
                    while (iterator.hasNext()) {
                        val track = iterator.next()
                        if (urisToRemove.contains(track.uri)) {
                            iterator.remove()
                        }
                    }
                    trackListAdapter.notifyDataSetChanged()
                    clearSelection()
                    Toast.makeText(this, getString(R.string.delete_selection_toast, count), Toast.LENGTH_SHORT).show()
                    updateHeaderText()
                    binding.txtStatus.text = "(${pl.trackUris.size} tracks)"
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
        } else {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.delete_track)) // Re-using for now, will create a specific one if needed
                .setMessage(getString(R.string.delete_selection_confirmation, count))
                .setPositiveButton(getString(R.string.delete)) { _, _ ->
                    selectedTracks.forEach { deleteTrackFromApp(it, -1) }
                    clearSelection()
                    Toast.makeText(this, getString(R.string.delete_selection_toast, count), Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(getString(R.string.cancel), null)
                .show()
        }
    }

    private fun showDeleteAllTracksConfirmationDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_delete_all, null)
        val editTextConfirm = dialogView.findViewById<EditText>(R.id.editTextConfirmDelete)

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.delete_all_tracks))
            .setMessage(getString(R.string.delete_all_tracks_confirmation))
            .setView(dialogView)
            .setPositiveButton(getString(R.string.delete_all)) { _, _ ->
                deleteAllTracks()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()

        val positiveButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        positiveButton.isEnabled = false

        editTextConfirm.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                positiveButton.isEnabled = s.toString() == "DELETE"
            }
        })
    }

    private fun deleteAllTracks() {
        allSavedTracks.clear()
        allPlaylists.forEach { it.trackUris.clear() }
        activeLists.clear()

        saveTracks(allSavedTracks)
        savePlaylists(allPlaylists)
        saveActiveListsState(activeLists, 0)

        // Stop music and update UI
        startMusicService(MusicService.ACTION_STOP)
        currentTrackIndex = -1
        initializeActiveLists(true) // Re-initialize with empty lists
        if (::trackListAdapter.isInitialized) {
            trackListAdapter.notifyDataSetChanged()
        }
        setActiveTab(binding.tabTracks) // Refresh the current tab
        Toast.makeText(this, getString(R.string.all_tracks_deleted), Toast.LENGTH_SHORT).show()
    }

    public fun showLanguageDialog() {
        val languages = arrayOf("English", "Español")
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.select_language))
            .setItems(languages) { dialog, which ->
                val languageCode = when (which) {
                    0 -> "en"
                    1 -> "es"
                    else -> "en"
                }
                setLocale(languageCode)
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    @Suppress("DEPRECATION")
    fun setLocale(languageCode: String) {
        val locale = Locale(languageCode)
        Locale.setDefault(locale)
        val resources = resources
        val configuration = resources.configuration
        configuration.setLocale(locale)
        resources.updateConfiguration(configuration, resources.displayMetrics)
        
        // Save the chosen language to SharedPreferences
        val editor = getSharedPreferences("maestro_prefs", Context.MODE_PRIVATE).edit()
        editor.putString("language", languageCode)
        editor.apply()
        
        recreate()

        // The stray "Reproduciendo" issue is handled by updating the name in initializeActiveLists
        // which will be called again during the recreate() lifecycle.
        // We ensure that the primary active list's name is updated to the current locale's "Now Playing" string.
    }

    @Suppress("DEPRECATION")



    private fun addTracksToPlaylistAndClearStaging(tracks: List<Track>, playlist: Playlist) {
        if (!canAddTracks(playlist.trackUris.size, tracks.size)) return

        val newTracksToSave = tracks.filter { tr -> allSavedTracks.none { it.uri == tr.uri } }
        if (newTracksToSave.isNotEmpty()) {
            allSavedTracks.addAll(newTracksToSave)
            allSavedTracks.sortBy { it.title.lowercase() }
            saveTracks(allSavedTracks)
            Log.d("MainActivity", "Saved ${newTracksToSave.size} new tracks to master list")
        }
        playlist.trackUris.addAll(tracks.map { it.uri })
        savePlaylists(allPlaylists)
        Toast.makeText(this, getString(R.string.added_tracks_to, tracks.size, playlist.name), Toast.LENGTH_SHORT).show()

        stagingTracks.clear()
        if (activeTab == binding.varBtnAdd && ::trackListAdapter.isInitialized && binding.trackListRecyclerView.adapter == trackListAdapter) {
            trackListAdapter.notifyDataSetChanged()
            updateHeaderText()
            binding.txtStatus.text = "(${stagingTracks.size} tracks pending)"
        }
    }

    private fun showLinkPlaylistDialog() {
        if (allPlaylists.isEmpty()) {
            Toast.makeText(this, getString(R.string.no_playlists_to_link), Toast.LENGTH_SHORT).show()
            return
        }
        val playlistNames = allPlaylists.map { it.name }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.link_next_playlist))
            .setItems(playlistNames) { dialog, which ->
                val selectedPlaylist = allPlaylists[which]
                linkPlaylist(selectedPlaylist)
                dialog.dismiss()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun linkPlaylist(playlist: Playlist) {
        val tracksToLink = playlist.resolveTracks(allSavedTracks) { savePlaylists(allPlaylists) }.toMutableList()

        if (tracksToLink.isEmpty()) {
            Toast.makeText(this, getString(R.string.playlist_is_empty_or_missing_tracks, playlist.name), Toast.LENGTH_SHORT).show()
            return
        }

        val newList = LoadedListInfo(
            name = playlist.name,
            tracks = tracksToLink,
            isMinimized = true,
            associatedPlaylistId = playlist.id
        )
        activeLists.add(newList)
        Log.d("MainActivity", "Linked playlist '${playlist.name}'. Total active lists: ${activeLists.size}")
        updateControlsView()
        Toast.makeText(this, getString(R.string.linked_playlist, playlist.name), Toast.LENGTH_SHORT).show()
    }

    private fun setSwitchArmed(armed: Boolean) {
        isSwitchArmed = armed
        startMusicService(if (armed) MusicService.ACTION_ARM_SWITCH else MusicService.ACTION_DISARM_SWITCH)

        if (activeTab == binding.tabControls) {
            updateControlsView()
        }
    }


    // --- Clear List Button Logic ---
    private fun showClearListConfirmation() {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.clear_now_playing))
            .setMessage(getString(R.string.clear_now_playing_confirmation))
            .setPositiveButton(getString(R.string.clear)) { _, _ ->
                if (activeLists.isNotEmpty() && currentActiveListIndex == 0) {
                    activeLists[0].tracks.clear()
                    currentTrackIndex = -1
                    saveActiveListsState(activeLists, currentActiveListIndex)
                    trackListAdapter.notifyDataSetChanged()
                    startMusicService(MusicService.ACTION_STOP)
                    updateHeaderText()
                    binding.txtStatus.text = "(Empty)"
                    resetSessionTimer() // Reset the timer when the list is cleared
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }

    private fun clearActiveList(index: Int) {
        if (index !in activeLists.indices) return
        if (index != 0) {
            Log.w("MainActivity", "Attempted to clear non-playing list index $index")
            return
        }

        val listInfo = activeLists[index]
        listInfo.tracks.clear()
        Log.d("MainActivity", "Cleared list: ${listInfo.name}")

        if (index == 0) {
            // THIS IS THE FIX: Reset the list's identity
            listInfo.name = getString(R.string.now_playing)
            listInfo.associatedPlaylistId = null

            currentTrackIndex = -1
            startMusicService(MusicService.ACTION_SET_PLAYLIST, "")
            startMusicService(MusicService.ACTION_STOP)
            setSwitchArmed(false)
        }

        updateControlsView()
    }


    // --- Remove List Button Logic (from minimized view) ---
    private fun showRemoveListConfirmation(index: Int) {
        if (index !in activeLists.indices || index == 0) {
            Log.w("MainActivity", "Invalid index or attempt to remove playing list: $index")
            return
        }

        val listToRemove = activeLists[index]

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.remove_list_title))
            .setMessage(getString(R.string.remove_list_confirmation, listToRemove.name))
            .setPositiveButton(getString(R.string.remove)) { _, _ ->
                activeLists.removeAt(index)
                if (currentActiveListIndex == index) {
                    currentActiveListIndex = 0
                }
                updateControlsView()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }


    // --- Global Run Through Button Logic ---
    private fun toggleGlobalRunThrough() {
        if (activeTab != binding.tabControls || currentActiveListIndex != 0 || activeLists.isEmpty()) return

        val playingList = activeLists[0].tracks
        if (playingList.isEmpty()) return

        val allRunningThrough = playingList.all { it.runThrough }
        val newState = !allRunningThrough

        playingList.forEach { track ->
            track.runThrough = newState
            val allIdx = allSavedTracks.indexOfFirst { it.id == track.id }
            if (allIdx != -1) {
                allSavedTracks[allIdx] = track
            }
        }

        saveTracks(allSavedTracks)
        saveActiveListsState(activeLists, currentActiveListIndex)

        updateGlobalRunThroughButtonState(newState)

        if (::trackListAdapter.isInitialized && !activeLists[0].isMinimized) {
            trackListAdapter.notifyDataSetChanged()
        }

        notifyServiceCacheRefresh()
        notifyServiceCurrentTrackUpdate()

        Toast.makeText(this, if (newState) getString(R.string.global_follow_on_enabled) else getString(R.string.global_follow_on_disabled), Toast.LENGTH_SHORT).show()
    }

    private fun updateGlobalRunThroughButtonState(isAllRunning: Boolean) {
        val grayColor = ContextCompat.getColor(this, R.color.light_gray)
        val purpleColor = ContextCompat.getColor(this, R.color.purple_button)
        val tint = if (isAllRunning) purpleColor else grayColor
        binding.btnGlobalRunThrough.setColorFilter(tint, PorterDuff.Mode.SRC_IN)
    }


    // --- NEW: Logic for Save Now Playing Button ---
    private fun handleSaveNowPlaying() {
        if (activeLists.isEmpty() || currentActiveListIndex != 0) return
        val currentListInfo = activeLists[0]
        if (currentListInfo.tracks.isEmpty()) {
            Toast.makeText(this, getString(R.string.cannot_save_empty_list), Toast.LENGTH_SHORT).show()
            return
        }

        val associatedPlaylist = allPlaylists.find { it.id == currentListInfo.associatedPlaylistId }

        if (associatedPlaylist != null) {
            // Case 1: Already linked. Ask to Overwrite or Save as New.
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.save_playlist))
                .setMessage(getString(R.string.save_playlist_confirmation, currentListInfo.name))
                .setPositiveButton(getString(R.string.overwrite)) { _, _ ->
                    saveListToPlaylist(currentListInfo.tracks, associatedPlaylist)
                }
                .setNegativeButton(getString(R.string.save_as_new)) { _, _ ->
                    promptForNewPlaylistName(currentListInfo.tracks, getString(R.string.copy_of_playlist, currentListInfo.name))
                }
                .setNeutralButton(getString(R.string.cancel), null)
                .show()
        } else {
            // Case 2: Not linked. Prompt for new name.
            promptForNewPlaylistName(currentListInfo.tracks, currentListInfo.name)
        }
    }

    // Helper function to save (overwrite)
    private fun saveListToPlaylist(tracks: List<Track>, playlist: Playlist) {
        playlist.trackUris.clear()
        playlist.trackUris.addAll(tracks.map { it.uri })
        savePlaylists(allPlaylists)
        Toast.makeText(this, getString(R.string.saved_changes_to_playlist, playlist.name), Toast.LENGTH_SHORT).show()
    }

    // Helper function to prompt for a new name
    private fun promptForNewPlaylistName(tracks: List<Track>, defaultName: String) {
        if (!isProUser && allPlaylists.isNotEmpty()) {
            Toast.makeText(this, getString(R.string.buy_pro_for_unlimited_playlists), Toast.LENGTH_SHORT).show()
            showUpgradeOptionsDialog()
            return
        }

        if (!canAddTracks(0, tracks.size)) return

        val input = EditText(this).apply {
            setText(defaultName)
            hint = getString(R.string.playlist_name)
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.light_gray))
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 16)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.save_as_new_playlist))
            .setView(container)
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    if (allPlaylists.none { it.name.equals(name, ignoreCase = true) }) {
                        val newPlaylist = Playlist(name = name, trackUris = tracks.map { it.uri }.toMutableList())
                        allPlaylists.add(newPlaylist)
                        savePlaylists(allPlaylists)
                        Toast.makeText(this, getString(R.string.saved_as_new_playlist, newPlaylist.name), Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, getString(R.string.playlist_with_name_exists), Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .show()
    }


    private fun toAudioTracks(uris: List<Uri>): List<Track> {
        val retriever = MediaMetadataRetriever()
        val tracks = mutableListOf<Track>()
        for (uri in uris) {
            var durationMs = 0L
            try {
                // --- THIS IS THE FIX ---
                retriever.setDataSource(this@MainActivity, uri)
                // --- END FIX ---

                val durationStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                durationMs = durationStr?.toLongOrNull() ?: 0L
                if (durationMs <= 0) {
                    Log.w("MainActivity", "Invalid duration ($durationMs) retrieved for $uri, setting to 0.")
                    durationMs = 0L
                }
            } catch (e: Exception) {
                Log.w("MainActivity", "Failed to get duration for $uri", e)
                durationMs = 0L
            }

            tracks.add(Track(
                uri = uri,
                title = getUriLabel(uri),
                durationMs = durationMs
            ))
        }
        try { retriever.release() } catch (e: Exception) { Log.e("MainActivity", "Error releasing retriever", e) }
        return tracks
    }


    private fun persistReadPermission(uri: Uri) {
        try {
            val flags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT && DocumentsContract.isDocumentUri(this, uri)) {
                contentResolver.takePersistableUriPermission(uri, flags)
            } else {
                grantUriPermission(packageName, uri, flags)
            }
        } catch (e: Exception) {
            Log.e("MaestroTap", "URI grant fail: ${e.message}", e)
            Toast.makeText(this, getString(R.string.perm_fail, getUriLabel(uri)), Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleInitializationError(e: Exception) {
        Log.e("MainActivity","FATAL UI Error!", e)
        Toast.makeText(this,getString(R.string.app_error_logcat), Toast.LENGTH_LONG).show()
        setContentView(TextView(this).apply {
            text = getString(R.string.app_error, e.message)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.colorWhite))
            setBackgroundColor(ContextCompat.getColor(this@MainActivity, R.color.black))
        })
    }

    private fun canAddTracks(currentSize: Int, tracksToAddSize: Int): Boolean {
        if (isProUser) return true
        if (currentSize + tracksToAddSize > 15) {
            Toast.makeText(this, getString(R.string.playlist_track_limit), Toast.LENGTH_LONG).show()
            return false
        }
        return true
    }
}
