package com.maestrotap.app

import android.content.Context
import android.graphics.Color // Import standard Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.Log
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.RangeSlider
import com.maestrotap.app.MusicService.Companion.ACTION_PLAYBACK_STATE_CHANGED
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import android.content.Intent
import android.content.IntentFilter
import android.content.BroadcastReceiver
import android.support.v4.media.session.PlaybackStateCompat
import java.util.Collections
import java.util.concurrent.TimeUnit
import kotlin.math.round
import kotlin.math.roundToLong // FIX: Corrected import syntax

interface TrackActionListener {
    fun onTrackUpdated(index: Int, updatedTrack: Track)
    fun onTrackSingleTapped(index: Int) // Now means PREPARE only
    fun onTrackDoubleTapped(index: Int) // Now means PLAY
    fun onTrackDeleteClicked(index: Int) // Remove from Now Playing
    fun onPlayTrackNowClicked(track: Track) // Add track to end of playing list & plays it
    fun onAddTrackToQueueClicked(track: Track) // Adds track to end of current playing list
    fun onRemoveTrackFromPlaylist(playlist: Playlist, position: Int) // Remove from specific playlist view
    fun onTrackSeek(positionMs: Long)
    fun onAddTrackToSpecificPlaylistClicked(track: Track)
    fun onTrackDeleteMasterClicked(track: Track, position: Int) // For the new "Del" button
    fun onTrackLongPressed(position: Int)
}

enum class AdapterMode {
    NOW_PLAYING,
    ALL_TRACKS,
    PLAYLIST_VIEW,
    STAGING,
    MULTI_SELECT
}

class TrackListAdapter(
    val playlist: MutableList<Track>, // Made public for ItemTouchHelper
    private var currentTrackIndex: Int,
    private val listener: TrackActionListener,
    internal var mode: AdapterMode = AdapterMode.NOW_PLAYING,
    internal var associatedPlaylist: Playlist? = null // Made internal
) : RecyclerView.Adapter<TrackListAdapter.TrackViewHolder>() {

    var onSelectionChanged: (() -> Unit)? = null

    private var expandedTrimPosition: Int = -1
    private var expandedVolumePosition: Int = -1 // <-- NEW: State for volume
    private val TAG = "TrackListAdapter"
    private var currentPlaybackPositionMs: Long = 0
    private var isPlaying = false
    private var context: Context? = null // To register receiver

    // --- NEW: State for countdown toggle ---
    private var showTimeRemaining: Boolean = false

    class TrackViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val titleTextView: TextView? = view.findViewById(R.id.trackTitle)
        val durationTextView: TextView? = view.findViewById(R.id.trackDuration)
        val itemContainer: View? = view.findViewById(R.id.trackItemContainer)
        val btnExpandTrim: ImageButton? = view.findViewById(R.id.btnExpandTrim)
        val trimControlsLayout: LinearLayout? = view.findViewById(R.id.trimControlsLayout)
        val btnLoop: ImageButton? = view.findViewById(R.id.btnLoop)
        val btnRunThrough: ImageButton? = view.findViewById(R.id.btnRunThrough)
        val rangeSlider: RangeSlider? = view.findViewById(R.id.rangeSliderTrim)
        val textTrimStart: TextView? = view.findViewById(R.id.textTrimStart)
        val textTrimEnd: TextView? = view.findViewById(R.id.textTrimEnd)
        val seekBarProgress: SeekBar? = view.findViewById(R.id.seekBarProgress)
        val seekBarContainer: FrameLayout? = view.findViewById(R.id.seekBarContainer)
        val btnDeleteTrack: ImageButton? = view.findViewById(R.id.btnDeleteTrack)
        val allTracksControlsContainer: LinearLayout? = view.findViewById(R.id.allTracksControlsContainer)
        val btnPlayNow: Button? = view.findViewById(R.id.btnPlayNow)
        val btnAddToPlaylist: Button? = view.findViewById(R.id.btnAddToPlaylist)
        val trackControlsContainer: LinearLayout? = view.findViewById(R.id.trackControlsContainer)
        val btnDeleteFromPlaylist: ImageButton? = view.findViewById(R.id.btnDeleteFromPlaylist)
        val btnAddToSpecificPlaylist: Button? = view.findViewById(R.id.btnAddToSpecificPlaylist)
        val btnDeleteMaster: ImageButton? = view.findViewById(R.id.btnDeleteMaster) // Changed from Button? to ImageButton?
        val btnPause: ImageButton? = view.findViewById(R.id.btnPause)
        val trackCheckbox: android.widget.CheckBox? = view.findViewById(R.id.trackCheckbox)

        // --- Volume Controls ---
        val btnExpandVolume: ImageButton? = view.findViewById(R.id.btnExpandVolume) // <-- NEW: Button
        val volumeControlsLayout: LinearLayout? = view.findViewById(R.id.volumeControlsLayout)
        val seekBarVolume: SeekBar? = view.findViewById(R.id.seekBarVolume)
    }

    private val playbackStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_PLAYBACK_STATE_CHANGED) {
                val newState = intent.getIntExtra(MusicService.EXTRA_PLAYBACK_STATE, PlaybackStateCompat.STATE_NONE)
                updatePlaybackState(newState)
            }
        }
    }

    override fun onAttachedToRecyclerView(recyclerView: RecyclerView) {
        super.onAttachedToRecyclerView(recyclerView)
        context = recyclerView.context
        context?.let {
            LocalBroadcastManager.getInstance(it).registerReceiver(playbackStateReceiver, IntentFilter(ACTION_PLAYBACK_STATE_CHANGED))
        }
    }

    override fun onDetachedFromRecyclerView(recyclerView: RecyclerView) {
        super.onDetachedFromRecyclerView(recyclerView)
        context?.let {
            LocalBroadcastManager.getInstance(it).unregisterReceiver(playbackStateReceiver)
        }
        context = null
    }


    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.track_list_item_unified, parent, false)
        return TrackViewHolder(view)
    }

    fun setAdapterMode(newMode: AdapterMode) {
        mode = newMode
        expandedTrimPosition = -1
        expandedVolumePosition = -1
        notifyDataSetChanged()
    }

    fun updatePlaybackState(newState: Int) {
        val newIsPlaying = newState == PlaybackStateCompat.STATE_PLAYING
        if (newIsPlaying != isPlaying) {
            isPlaying = newIsPlaying
        }
    }


    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        if (position < 0 || position >= playlist.size) {
            Log.e(TAG, "Invalid position $position for playlist size ${playlist.size}")
            return
        }
        val track = playlist[position]
        val context = holder.itemView.context
        val isCurrent = (mode == AdapterMode.NOW_PLAYING && position == currentTrackIndex)

        bindBaseTrackData(holder, track, context, isCurrent)

        when (mode) {
            AdapterMode.NOW_PLAYING -> bindNowPlayingControls(holder, track, position, isCurrent)
            AdapterMode.ALL_TRACKS -> bindAllTracksControls(holder, track, position)
            AdapterMode.PLAYLIST_VIEW -> bindPlaylistViewControls(holder, track, position)
            AdapterMode.STAGING -> bindStagingControls(holder, track, position)
            AdapterMode.MULTI_SELECT -> bindMultiSelectControls(holder, track, position)
        }
    }

    private fun bindMultiSelectControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackCheckbox?.visibility = View.VISIBLE
        holder.trackCheckbox?.isChecked = track.isSelected
        holder.itemContainer?.isActivated = track.isSelected
        holder.itemContainer?.setBackgroundResource(R.drawable.track_item_selector)

        // Hide all other controls
        holder.allTracksControlsContainer?.visibility = View.GONE
        holder.trackControlsContainer?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.GONE
        holder.btnExpandVolume?.visibility = View.GONE
        holder.trimControlsLayout?.visibility = View.GONE
        holder.seekBarContainer?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnPause?.visibility = View.GONE
        holder.volumeControlsLayout?.visibility = View.GONE

        holder.durationTextView?.text = formatDuration(track.durationMs)
        holder.durationTextView?.setOnClickListener(null)

        holder.itemContainer?.setOnClickListener {
            track.isSelected = !track.isSelected
            holder.trackCheckbox?.isChecked = track.isSelected
            holder.itemContainer?.isActivated = track.isSelected
            onSelectionChanged?.invoke()
        }

        holder.trackCheckbox?.setOnCheckedChangeListener { _, isChecked ->
            track.isSelected = isChecked
            holder.itemContainer?.isActivated = isChecked
            onSelectionChanged?.invoke()
        }
    }


    private fun bindBaseTrackData(holder: TrackViewHolder, track: Track, context: Context, isCurrent: Boolean) {
        holder.titleTextView?.text = track.title.replace(".mp3", "", ignoreCase = true)

        val playingColor = ContextCompat.getColor(context, R.color.colorTrackPlaying)
        val defaultColor = ContextCompat.getColor(context, R.color.dark_background_subtle)
        val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
        val defaultTextColor = ContextCompat.getColor(context, R.color.colorTextDefault)
        val grayColor = ContextCompat.getColor(context, R.color.light_gray)

        val shouldHighlight = (mode == AdapterMode.NOW_PLAYING && holder.bindingAdapterPosition == currentTrackIndex)
        if (mode != AdapterMode.MULTI_SELECT) {
            holder.itemContainer?.setBackgroundColor(if (shouldHighlight) playingColor else defaultColor)
        }
        holder.titleTextView?.setTextColor(if (shouldHighlight) whiteColor else defaultTextColor)
        holder.durationTextView?.setTextColor(if (shouldHighlight) whiteColor else grayColor)
    }


    private fun bindNowPlayingControls(holder: TrackViewHolder, track: Track, position: Int, isCurrent: Boolean) {
        holder.allTracksControlsContainer?.visibility = View.GONE
        holder.trackControlsContainer?.visibility = View.VISIBLE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.btnLoop?.visibility = View.VISIBLE
        holder.btnRunThrough?.visibility = View.VISIBLE
        holder.btnDeleteTrack?.visibility = View.VISIBLE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnAddToSpecificPlaylist?.visibility = View.GONE
        holder.btnDeleteMaster?.visibility = View.GONE

        // --- "Pause and Hold" toggle ---
        val context = holder.itemView.context
        val grayColor = ContextCompat.getColor(context, R.color.light_gray)
        val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
        val purpleText = ContextCompat.getColor(context, R.color.purple_text)

        holder.btnPause?.visibility = View.VISIBLE
        holder.btnPause?.colorFilter = PorterDuffColorFilter(if (track.pauseAndHold) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
        holder.btnPause?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < playlist.size) {
                val clickedTrack = playlist[pos]
                clickedTrack.pauseAndHold = !clickedTrack.pauseAndHold
                notifyItemChanged(pos)
                listener.onTrackUpdated(pos, clickedTrack)
            }
        }

        holder.btnLoop?.colorFilter = PorterDuffColorFilter(if (track.isLooping) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
        holder.btnRunThrough?.colorFilter = PorterDuffColorFilter(if (track.runThrough) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
        // Removed: holder.btnDeleteTrack?.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN)

        // --- Separate expand logic ---
        val isTrimExpanded = holder.bindingAdapterPosition == expandedTrimPosition
        val isVolumeExpanded = holder.bindingAdapterPosition == expandedVolumePosition

        val expandIcon = android.R.drawable.arrow_down_float // (v)
        val collapseIcon = android.R.drawable.arrow_up_float   // (^)

        // Set icons for trim
        holder.btnExpandTrim?.setImageResource(if (isTrimExpanded) collapseIcon else expandIcon)
        // Set icon AND TINT for volume
        holder.btnExpandVolume?.setImageResource(android.R.drawable.ic_lock_silent_mode_off) // Speaker icon
        holder.btnExpandVolume?.colorFilter = PorterDuffColorFilter(if (isVolumeExpanded) purpleColor else purpleText, PorterDuff.Mode.SRC_IN)
        // --- END FIX ---

        // Hide all sliders by default
        holder.seekBarContainer?.visibility = View.GONE
        holder.trimControlsLayout?.visibility = View.GONE
        holder.volumeControlsLayout?.visibility = View.GONE

        if (isCurrent) {
            // CURRENTLY PLAYING TRACK: Show Seek Bar OR Volume, but never Trim
            if (showTimeRemaining) {
                val remaining = (track.durationMs - currentPlaybackPositionMs).coerceAtLeast(0)
                holder.durationTextView?.text = "-${formatDuration(remaining)}"
            } else {
                holder.durationTextView?.text = formatDuration(currentPlaybackPositionMs)
            }

            if (isTrimExpanded) {
                holder.seekBarContainer?.visibility = View.VISIBLE
            }

            if (isVolumeExpanded) {
                holder.volumeControlsLayout?.visibility = View.VISIBLE
                setupVolumeSlider(holder, track)
            }

            holder.trimControlsLayout?.visibility = View.GONE

        } else {
            // NOT PLAYING TRACK: Show Trim OR Volume, but never Seek Bar
            holder.durationTextView?.text = formatDuration(track.durationMs)

            if (isTrimExpanded) {
                holder.trimControlsLayout?.visibility = View.VISIBLE
                setupTrimSlider(holder, track, track.durationMs)
            }

            if (isVolumeExpanded) {
                holder.volumeControlsLayout?.visibility = View.VISIBLE
                setupVolumeSlider(holder, track)
            }
        }

        // --- Make the duration TextView clickable ---
        holder.durationTextView?.setOnClickListener {
            showTimeRemaining = !showTimeRemaining
            notifyItemRangeChanged(0, itemCount, "STATE_UPDATE")
        }

        val gestureDetector = GestureDetector(holder.itemView.context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) { listener.onTrackSingleTapped(pos) }
                return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) { listener.onTrackDoubleTapped(pos) }
                return true
            }
        })
        holder.itemContainer?.setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event); true }

        holder.btnLoop?.setOnClickListener { val pos = holder.bindingAdapterPosition; if (pos != RecyclerView.NO_POSITION && pos < playlist.size) { playlist[pos].isLooping = !playlist[pos].isLooping; notifyItemChanged(pos); listener.onTrackUpdated(pos, playlist[pos]) } }
        holder.btnRunThrough?.setOnClickListener { val pos = holder.bindingAdapterPosition; if (pos != RecyclerView.NO_POSITION && pos < playlist.size) { playlist[pos].runThrough = !playlist[pos].runThrough; notifyItemChanged(pos); listener.onTrackUpdated(pos, playlist[pos]) } }

        holder.btnExpandTrim?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val prev = expandedTrimPosition
                expandedTrimPosition = if (prev == pos) -1 else pos

                if (expandedTrimPosition != -1 && expandedVolumePosition == pos) {
                    expandedVolumePosition = -1
                }

                if (prev != -1 && prev != pos && prev < itemCount) notifyItemChanged(prev)
                notifyItemChanged(pos)
            }
        }

        holder.btnExpandVolume?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val prev = expandedVolumePosition
                expandedVolumePosition = if (prev == pos) -1 else pos

                if (expandedVolumePosition != -1 && expandedTrimPosition == pos) {
                    expandedTrimPosition = -1
                }

                if (prev != -1 && prev != pos && prev < itemCount) notifyItemChanged(prev)
                notifyItemChanged(pos)
            }
        }

        holder.btnDeleteTrack?.setOnLongClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                listener.onTrackDeleteClicked(pos)
            }
            true // Consume the long click
        }
        holder.btnDeleteTrack?.tooltipText = context.getString(R.string.long_press_to_delete)

        val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
        val grayColorOriginal = ContextCompat.getColor(context, R.color.light_gray)
        val originalDurationColor = if (isCurrent) whiteColor else grayColorOriginal

        holder.seekBarProgress?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    if (showTimeRemaining) {
                        val remaining = (track.durationMs - progress).coerceAtLeast(0)
                        holder.durationTextView?.text = "-${formatDuration(remaining)}"
                    } else {
                        holder.durationTextView?.text = formatDuration(progress.toLong())
                    }
                    holder.durationTextView?.setTextColor(ContextCompat.getColor(context, R.color.colorTrackPlaying))
                }
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                seekBar?.let {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        val seekedPosition = it.progress.toLong()
                        Log.d(TAG, "Seek bar stopped at ${seekedPosition}ms")
                        listener.onTrackSeek(seekedPosition)

                        if (showTimeRemaining) {
                            val remaining = (track.durationMs - seekedPosition).coerceAtLeast(0)
                            holder.durationTextView?.text = "-${formatDuration(remaining)}"
                        } else {
                            holder.durationTextView?.text = formatDuration(seekedPosition)
                        }

                        holder.durationTextView?.setTextColor(originalDurationColor)
                    }
                }
            }
        })
    }

    private fun bindAllTracksControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.allTracksControlsContainer?.visibility = View.VISIBLE
        holder.trackControlsContainer?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.GONE
        holder.btnExpandVolume?.visibility = View.GONE
        holder.trimControlsLayout?.visibility = View.GONE
        holder.seekBarContainer?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnPause?.visibility = View.GONE
        holder.volumeControlsLayout?.visibility = View.GONE

        holder.durationTextView?.text = formatDuration(track.durationMs)
        holder.durationTextView?.setOnClickListener(null)

        holder.btnPlayNow?.visibility = View.VISIBLE
        holder.btnAddToPlaylist?.visibility = View.VISIBLE
        holder.btnAddToSpecificPlaylist?.visibility = View.VISIBLE
        holder.btnDeleteMaster?.visibility = View.VISIBLE

        holder.btnPlayNow?.text = "Now"
        holder.btnAddToPlaylist?.text = "Queue"
        holder.btnAddToSpecificPlaylist?.text = "Playlist"

        holder.btnPlayNow?.setOnClickListener { val p = holder.bindingAdapterPosition; if (p != RecyclerView.NO_POSITION) listener.onPlayTrackNowClicked(playlist[p]) }
        holder.btnAddToPlaylist?.setOnClickListener { val p = holder.bindingAdapterPosition; if (p != RecyclerView.NO_POSITION) listener.onAddTrackToQueueClicked(playlist[p]) }
        holder.btnAddToSpecificPlaylist?.setOnClickListener { val p = holder.bindingAdapterPosition; if (p != RecyclerView.NO_POSITION) listener.onAddTrackToSpecificPlaylistClicked(playlist[p]) }
        holder.btnDeleteMaster?.setOnClickListener { val p = holder.bindingAdapterPosition; if (p != RecyclerView.NO_POSITION) listener.onTrackDeleteMasterClicked(playlist[p], p) }
        holder.itemContainer?.setOnTouchListener(null)
        holder.itemContainer?.setOnClickListener(null)
        holder.itemContainer?.setOnLongClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION) {
                listener.onTrackLongPressed(p)
            }
            true
        }
    }

    private fun bindPlaylistViewControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.allTracksControlsContainer?.visibility = View.VISIBLE
        holder.trackControlsContainer?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.GONE
        holder.btnExpandVolume?.visibility = View.GONE
        holder.trimControlsLayout?.visibility = View.GONE
        holder.seekBarContainer?.visibility = View.GONE
        holder.btnPause?.visibility = View.GONE
        holder.volumeControlsLayout?.visibility = View.GONE

        holder.durationTextView?.text = formatDuration(track.durationMs)
        holder.durationTextView?.setOnClickListener(null)

        holder.btnPlayNow?.visibility = View.GONE
        holder.btnAddToPlaylist?.visibility = View.GONE
        holder.btnAddToSpecificPlaylist?.visibility = View.GONE
        holder.btnDeleteMaster?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.VISIBLE
        // Removed: holder.btnDeleteFromPlaylist?.let { it.setColorFilter(Color.WHITE, PorterDuff.Mode.SRC_IN) }

        holder.btnDeleteFromPlaylist?.setOnClickListener {
            val p = holder.bindingAdapterPosition
            if (p != RecyclerView.NO_POSITION && associatedPlaylist != null) {
                listener.onRemoveTrackFromPlaylist(associatedPlaylist!!, p)
            }
        }
        holder.itemContainer?.setOnTouchListener(null); holder.itemContainer?.setOnClickListener(null)
    }

    private fun bindStagingControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.allTracksControlsContainer?.visibility = View.GONE
        holder.trackControlsContainer?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.GONE
        holder.btnExpandVolume?.visibility = View.GONE
        holder.trimControlsLayout?.visibility = View.GONE
        holder.seekBarContainer?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnAddToSpecificPlaylist?.visibility = View.GONE
        holder.btnDeleteMaster?.visibility = View.GONE
        holder.btnPause?.visibility = View.GONE
        holder.volumeControlsLayout?.visibility = View.GONE

        holder.durationTextView?.text = formatDuration(track.durationMs)
        holder.durationTextView?.setOnClickListener(null)

        holder.itemContainer?.setOnTouchListener(null); holder.itemContainer?.setOnClickListener(null)
    }


    private fun setupTrimSlider(holder: TrackViewHolder, track: Track, totalDurationMs: Long) {
        if (totalDurationMs <= 0) {
            Log.w(TAG, "Skipping TrimSlider setup for track with duration $totalDurationMs: ${track.title}")
            holder.trimControlsLayout?.isVisible = false
            return
        }
        holder.trimControlsLayout?.isVisible = true
        holder.rangeSlider?.isVisible = true

        try {
            val slider = holder.rangeSlider!!; val textStart = holder.textTrimStart!!; val textEnd = holder.textTrimEnd!!
            val maxDuration = totalDurationMs.toFloat().coerceAtLeast(1f)

            slider.thumbRadius = 1
            slider.thumbElevation = 0f
            val step = 0f
            slider.valueFrom = 0f; slider.valueTo = maxDuration; slider.stepSize = step
            val startF = track.startMs.toFloat(); val endF = track.endMs?.toFloat() ?: maxDuration
            val finalStart = startF.coerceIn(slider.valueFrom, slider.valueTo)
            val finalEnd = endF.coerceIn(finalStart, slider.valueTo)

            if (!finalStart.isFinite() || !finalEnd.isFinite()) {
                Log.e(TAG, "Invalid slider values: start=$finalStart, end=$finalEnd for track $track")
                if (slider.valueFrom.isFinite() && slider.valueTo.isFinite() && slider.valueFrom <= slider.valueTo) {
                    slider.values = listOf(slider.valueFrom, slider.valueTo)
                } else {
                    slider.values = listOf(0f, 1f.coerceAtMost(maxDuration))
                }
            } else if (finalStart <= finalEnd) {
                slider.values = listOf(finalStart, finalEnd)
            } else {
                slider.values = listOf(slider.valueFrom, slider.valueTo)
            }

            textStart.text = "Start: ${formatDuration(slider.values[0].toLong())}"
            textEnd.text = "End: ${formatDuration(if (slider.values[1] >= maxDuration) totalDurationMs else slider.values[1].toLong())}"
            slider.clearOnChangeListeners(); slider.clearOnSliderTouchListeners()
            slider.addOnChangeListener { s, _, fu -> if (fu) { val v = s.values; textStart.text = "Start: ${formatDuration(v[0].toLong())}"; textEnd.text = "End: ${formatDuration(if (v[1] >= maxDuration) totalDurationMs else v[1].toLong())}" } }
            slider.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: RangeSlider) {}
                override fun onStopTrackingTouch(slider: RangeSlider) {
                    val pos = holder.bindingAdapterPosition;
                    if (pos == RecyclerView.NO_POSITION || pos >= playlist.size) return
                    val v = slider.values; val t = playlist[pos];
                    val newStartMs = v[0].roundToLong()
                    val newEndMs = if (v[1] >= maxDuration) null else v[1].roundToLong()
                    t.startMs = newStartMs.coerceAtLeast(0L)
                    t.endMs = newEndMs
                    if (t.endMs != null && t.startMs >= t.endMs!!) {
                        t.startMs = (t.endMs!! - 1).coerceAtLeast(0L)
                    }
                    else if (t.endMs == null && t.startMs >= totalDurationMs) {
                        t.startMs = (totalDurationMs - 1).coerceAtLeast(0L)
                    }
                    if (t.startMs.toFloat() != v[0] || (t.endMs?.toFloat() ?: maxDuration) != v[1]) {
                        if ((t.endMs?.toFloat() ?: maxDuration).isFinite() && t.startMs.toFloat().isFinite()) {
                            try {
                                slider.setValues(t.startMs.toFloat(), t.endMs?.toFloat() ?: maxDuration)
                            } catch (e: Exception) {
                                Log.e(TAG, "Error setting slider values: ${e.message}")
                            }
                        }
                    }
                    textStart.text = "Start: ${formatDuration(t.startMs)}";
                    textEnd.text = "End: ${formatDuration(t.endMs ?: totalDurationMs)}"
                    listener.onTrackUpdated(pos, t)
                }
            })
        } catch (e: Exception) { Log.e(TAG, "Error RangeSlider @ ${holder.bindingAdapterPosition} for track $track", e); holder.trimControlsLayout?.isVisible = false }
    }

    private fun setupVolumeSlider(holder: TrackViewHolder, track: Track) {
        try {
            holder.volumeControlsLayout?.isVisible = true
            holder.seekBarVolume?.let { volSlider ->
                volSlider.progress = (track.volume * 100).toInt()
                volSlider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {}
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {
                        val pos = holder.bindingAdapterPosition
                        if (pos != RecyclerView.NO_POSITION && pos < playlist.size && seekBar != null) {
                            val t = playlist[pos]
                            t.volume = seekBar.progress / 100f
                            Log.d(TAG, "Volume for track $pos set to ${t.volume}")
                            listener.onTrackUpdated(pos, t)
                        }
                    }
                })
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error setting up volume slider @ ${holder.bindingAdapterPosition}", e)
            holder.volumeControlsLayout?.isVisible = false
        }
    }


    fun updatePlaybackPosition(positionMs: Long) {
        currentPlaybackPositionMs = positionMs
        if (currentTrackIndex != -1 && currentTrackIndex < itemCount) {
            notifyItemChanged(currentTrackIndex, PAYLOAD_PROGRESS_UPDATE)
        }
    }


    companion object {
        const val PAYLOAD_PROGRESS_UPDATE = "PROGRESS_UPDATE"
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int, payloads: MutableList<Any>) {
        val isCurrent = (mode == AdapterMode.NOW_PLAYING && position == currentTrackIndex)

        val expandIcon = android.R.drawable.arrow_down_float // Declare here
        val collapseIcon = android.R.drawable.arrow_up_float // Declare here

        if (payloads.contains("STATE_UPDATE")) {
            if (position >= 0 && position < playlist.size) {
                val track = playlist[position]
                val context = holder.itemView.context

                // 1. Re-run the highlight logic
                val playingColor = ContextCompat.getColor(context, R.color.colorTrackPlaying)
                val defaultColor = ContextCompat.getColor(context, R.color.dark_background_subtle)
                val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
                val defaultTextColor = ContextCompat.getColor(context, R.color.colorTextDefault)
                val grayColor = ContextCompat.getColor(context, R.color.light_gray)

                if (mode != AdapterMode.MULTI_SELECT) {
                    holder.itemContainer?.setBackgroundColor(if (isCurrent) playingColor else defaultColor)
                }
                holder.titleTextView?.setTextColor(if (isCurrent) whiteColor else defaultTextColor)

                // 2. Re-run the "pause/hold" button logic
                if (mode == AdapterMode.NOW_PLAYING) {
                    holder.btnPause?.visibility = View.VISIBLE
                    val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
                    holder.btnPause?.colorFilter = PorterDuffColorFilter(if (track.pauseAndHold) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
                }

                // 3. Re-run the duration text/color logic
                if (isCurrent) {
                    if (showTimeRemaining) {
                        val remaining = (track.durationMs - currentPlaybackPositionMs).coerceAtLeast(0)
                        holder.durationTextView?.text = "-${formatDuration(remaining)}"
                    } else {
                        holder.durationTextView?.text = formatDuration(currentPlaybackPositionMs)
                    }
                    holder.durationTextView?.setTextColor(whiteColor)
                } else {
                    holder.durationTextView?.text = formatDuration(track.durationMs)
                    holder.durationTextView?.setTextColor(grayColor)
                }

                // 4. Re-run the slider visibility logic
                val isTrimExpanded = holder.bindingAdapterPosition == expandedTrimPosition
                val isVolumeExpanded = holder.bindingAdapterPosition == expandedVolumePosition

                // --- THIS IS THE FIX ---
                // Set icons for trim
                holder.btnExpandTrim?.setImageResource(if (isTrimExpanded) collapseIcon else expandIcon)
                // Set icon AND TINT for volume
                holder.btnExpandVolume?.setImageResource(android.R.drawable.ic_lock_silent_mode_off) // Speaker icon
                val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
                val purpleText = ContextCompat.getColor(context, R.color.purple_text)
                holder.btnExpandVolume?.colorFilter = PorterDuffColorFilter(if (isVolumeExpanded) purpleColor else purpleText, PorterDuff.Mode.SRC_IN)
                // --- END FIX ---

                if (isCurrent) {
                    holder.trimControlsLayout?.visibility = View.GONE
                    holder.seekBarContainer?.visibility = if (isTrimExpanded) View.VISIBLE else View.GONE
                    holder.volumeControlsLayout?.visibility = if (isVolumeExpanded) View.VISIBLE else View.GONE
                } else {
                    holder.seekBarContainer?.visibility = View.GONE
                    holder.trimControlsLayout?.visibility = if (isTrimExpanded) View.VISIBLE else View.GONE
                    holder.volumeControlsLayout?.visibility = if (isVolumeExpanded) View.VISIBLE else View.GONE
                }
            }
        }
        // --- END STATE_UPDATE BLOCK ---

        // Handle progress update (can be combined with state update)
        if (payloads.contains(PAYLOAD_PROGRESS_UPDATE)) {
            if (mode == AdapterMode.NOW_PLAYING && isCurrent) {
                if (position >= 0 && position < playlist.size) {
                    val track = playlist[position]
                    val context = holder.itemView.context
                    val isTrimExpanded = holder.bindingAdapterPosition == expandedTrimPosition

                    if (isTrimExpanded) {
                        val totalDurationMs = track.durationMs
                        if (showTimeRemaining) {
                            val remaining = (totalDurationMs - currentPlaybackPositionMs).coerceAtLeast(0)
                            holder.durationTextView?.text = "-${formatDuration(remaining)}"
                        } else {
                            holder.durationTextView?.text = formatDuration(currentPlaybackPositionMs)
                        }
                        holder.seekBarProgress?.let { sb ->
                            sb.max = totalDurationMs.toInt().coerceAtLeast(1)
                            sb.progress = currentPlaybackPositionMs.toInt().coerceIn(0, totalDurationMs.toInt())
                        }
                    } else {
                        if (showTimeRemaining) {
                            val remaining = (track.durationMs - currentPlaybackPositionMs).coerceAtLeast(0)
                            holder.durationTextView?.text = "-${formatDuration(remaining)}"
                        } else {
                            holder.durationTextView?.text = formatDuration(currentPlaybackPositionMs)
                        }
                    }

                    val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
                    holder.durationTextView?.setTextColor(whiteColor)
                }
            }
        }

        // If there were no (or unknown) payloads, run the full bind
        if (payloads.isEmpty()) {
            if (position >= 0 && position < playlist.size) {
                try {
                    super.onBindViewHolder(holder, position, payloads)
                } catch (e: Exception) {
                    Log.e(TAG, "Exception in super.onBindViewHolder: ${e.message}")
                }
            } else {
                Log.e(TAG, "Invalid position $position in onBindViewHolder without payload. Size: ${playlist.size}")
            }
        }
    }


    fun getSelectedTracks(): List<Track> {
        return playlist.filter { it.isSelected }
    }

    override fun getItemCount(): Int {
        return playlist.size
    }


    private var oldIndex = -1 // Keep track of old index for payload updates
    fun updateCurrentIndex(newIndex: Int) {
        if (newIndex != currentTrackIndex) {
            val oldTrim = expandedTrimPosition
            val oldVol = expandedVolumePosition

            oldIndex = currentTrackIndex;
            currentTrackIndex = newIndex

            // --- NEW LOGIC ---
            // Automatically expand the seek bar for the new track
            expandedTrimPosition = newIndex
            // Automatically collapse the volume for the new track
            expandedVolumePosition = -1
            // --- END NEW LOGIC ---

            // Notify the old *playing* track
            if (oldIndex != -1 && oldIndex < playlist.size) {
                notifyItemChanged(oldIndex, "STATE_UPDATE")
            }
            // Notify the new *playing* track
            if (newIndex != -1 && newIndex < playlist.size) {
                notifyItemChanged(newIndex, "STATE_UPDATE")
            }

            // Notify the previously expanded *trim* track (if it wasn't the old/new playing track)
            if (oldTrim != -1 && oldTrim != oldIndex && oldTrim != newIndex) {
                notifyItemChanged(oldTrim, "STATE_UPDATE")
            }
            // Notify the previously expanded *volume* track (if it wasn't the old/new playing track)
            if (oldVol != -1 && oldVol != oldIndex && oldVol != newIndex) {
                notifyItemChanged(oldVol, "STATE_UPDATE")
            }
        }
    }


    private fun formatDuration(millis: Long): String {
        if (millis <= 0) return "0:00"
        val totalSeconds = TimeUnit.MILLISECONDS.toSeconds(millis)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format("%d:%02d", minutes, seconds)
    }
}