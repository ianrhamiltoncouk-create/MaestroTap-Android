package com.maestrotap.app

import android.content.Context
import android.net.Uri
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.Log
import android.view.GestureDetector
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.slider.RangeSlider
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

interface TrackActionListener {
    fun onTrackUpdated(index: Int, updatedTrack: Track)
    fun onTrackSingleTapped(index: Int)
    fun onTrackDoubleTapped(index: Int)
    fun onTrackDeleteClicked(index: Int)
    fun onPlayTrackNowClicked(track: Track)
    fun onAddTrackToQueueClicked(track: Track)
    fun onAddTrackToSpecificPlaylistClicked(track: Track)
    fun onTrackDeleteMasterClicked(track: Track, position: Int)
    fun onTrackLongPressed(position: Int)
    fun onLinkSfxClicked(track: Track, position: Int)
    fun onRemoveTrackFromPlaylist(playlist: Playlist, position: Int)
    fun onTrackSeek(positionMs: Long)
}

enum class AdapterMode {
    NOW_PLAYING,
    ALL_TRACKS,
    PLAYLIST_VIEW,
    PLAYLIST_DETAIL,
    MULTI_SELECT,
    STAGING
}

class TrackListAdapter(
    var playlist: MutableList<Track>,
    private var currentTrackIndex: Int,
    private val listener: TrackActionListener,
    var mode: AdapterMode = AdapterMode.ALL_TRACKS,
    var associatedPlaylist: Playlist? = null
) : RecyclerView.Adapter<TrackListAdapter.TrackViewHolder>() {

    init {
        setHasStableIds(false)
    }

    override fun getItemId(position: Int): Long {
        return position.toLong()
    }

    private val TAG = "TrackListAdapter"
    private var expandedTrimPosition = -1
    private var expandedVolumePosition = -1
    private var expandedCueSettingsPosition = -1
    var onSelectionChanged: (() -> Unit)? = null

    class TrackViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val itemContainer: View? = view.findViewById(R.id.trackItemContainer)
        val titleTextView: TextView? = view.findViewById(R.id.trackTitle)
        val durationTextView: TextView? = view.findViewById(R.id.trackDuration)
        val cueControlsContainer: LinearLayout? = view.findViewById(R.id.cueControlsContainer)
        val btnCueActionToggle: ImageButton? = view.findViewById(R.id.btnCueActionToggle)
        val btnCueTarget: Button? = view.findViewById(R.id.btnCueTarget)
        val btnLinkNext: ImageButton? = view.findViewById(R.id.btnLinkNext)
        val btnDeleteCue: ImageButton? = view.findViewById(R.id.btnDeleteCue)
        val btnExpandCueSettings: ImageButton? = view.findViewById(R.id.btnExpandCueSettings)
        val cueSettingsLayout: LinearLayout? = view.findViewById(R.id.cueSettingsLayout)
        val textCueDelayLabel: TextView? = view.findViewById(R.id.textCueDelayLabel)
        val seekBarCueDelay: SeekBar? = view.findViewById(R.id.seekBarCueDelay)
        val btnExpandTrim: ImageButton? = view.findViewById(R.id.btnExpandTrim)
        val trimControlsLayout: LinearLayout? = view.findViewById(R.id.trimControlsLayout)
        val rangeSlider: RangeSlider? = view.findViewById(R.id.rangeSliderTrim)
        val textTrimStart: TextView? = view.findViewById(R.id.textTrimStart)
        val textTrimEnd: TextView? = view.findViewById(R.id.textTrimEnd)
        val btnExpandVolume: ImageButton? = view.findViewById(R.id.btnExpandVolume)
        val volumeControlsLayout: LinearLayout? = view.findViewById(R.id.volumeControlsLayout)
        val seekBarVolume: SeekBar? = view.findViewById(R.id.seekBarVolume)
        val trackControlsContainer: LinearLayout? = view.findViewById(R.id.trackControlsContainer)
        val allTracksControlsContainer: LinearLayout? = view.findViewById(R.id.allTracksControlsContainer)
        val btnLoop: ImageButton? = view.findViewById(R.id.btnLoop)
        val btnRunThrough: ImageButton? = view.findViewById(R.id.btnRunThrough)
        val btnDeleteTrack: ImageButton? = view.findViewById(R.id.btnDeleteTrack)
        val btnPlayNow: Button? = view.findViewById(R.id.btnPlayNow)
        val btnAddToPlaylist: Button? = view.findViewById(R.id.btnAddToPlaylist)
        val btnDeleteFromPlaylist: ImageButton? = view.findViewById(R.id.btnDeleteFromPlaylist)
        val btnAddToSpecificPlaylist: Button? = view.findViewById(R.id.btnAddToSpecificPlaylist)
        val btnDeleteMaster: ImageButton? = view.findViewById(R.id.btnDeleteMaster)
        val btnLinkSfx: ImageButton? = view.findViewById(R.id.btnLinkSfx)
        val trackCheckbox: android.widget.CheckBox? = view.findViewById(R.id.trackCheckbox)
        val seekBarProgress: SeekBar? = view.findViewById(R.id.seekBarProgress)
        val seekBarContainer: View? = view.findViewById(R.id.seekBarContainer)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val layout = R.layout.track_list_item_unified
        val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
        return TrackViewHolder(view)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        val track = playlist[position]
        val context = holder.itemView.context
        val isCurrent = (mode == AdapterMode.NOW_PLAYING && position == currentTrackIndex)

        bindBaseTrackData(holder, track, context, isCurrent, position)
        bindTrimControls(holder, track)
        bindVolumeControls(holder, track)
        bindCueSettings(holder, track)

        when (mode) {
            AdapterMode.NOW_PLAYING -> bindNowPlayingControls(holder, track, position, isCurrent)
            AdapterMode.ALL_TRACKS -> bindAllTracksControls(holder, track, position)
            AdapterMode.PLAYLIST_VIEW -> bindPlaylistViewControls(holder, track, position)
            AdapterMode.PLAYLIST_DETAIL -> bindPlaylistDetailControls(holder, track, position)
            AdapterMode.MULTI_SELECT -> bindMultiSelectControls(holder, track, position)
            AdapterMode.STAGING -> bindStagingControls(holder, track, position)
        }
    }

    private var showTimeRemaining = false

    private fun setupSeekBarListener(holder: TrackViewHolder) {
        holder.seekBarProgress?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {}
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                sb?.let { listener.onTrackSeek(it.progress.toLong()) }
            }
        })
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.isEmpty()) {
            super.onBindViewHolder(holder, position, payloads)
        } else {
            val track = playlist[position]
            val isCurrent = (mode == AdapterMode.NOW_PLAYING && position == currentTrackIndex)

            if (payloads.contains("INDEX_UPDATE") || payloads.contains("STATE_UPDATE")) {
                bindBaseTrackData(holder, track, holder.itemView.context, isCurrent, position)
                if (mode == AdapterMode.NOW_PLAYING) {
                    val isTrimExpanded = position == expandedTrimPosition
                    val isVolumeExpanded = position == expandedVolumePosition
                    
                    if (isCurrent) {
                        holder.trimControlsLayout?.visibility = View.GONE
                        holder.seekBarContainer?.visibility = View.VISIBLE
                        // Update SeekBar max and progress
                        holder.seekBarProgress?.max = track.durationMs.toInt()
                        val currentPos = (listener as? MainActivity)?.getCurrentPlaybackPos() ?: 0L
                        holder.seekBarProgress?.progress = currentPos.toInt()
                        setupSeekBarListener(holder)
                    } else {
                        holder.seekBarContainer?.visibility = View.GONE
                        holder.trimControlsLayout?.visibility = if (isTrimExpanded) View.VISIBLE else View.GONE
                    }
                    holder.volumeControlsLayout?.visibility = if (isVolumeExpanded) View.VISIBLE else View.GONE

                    val context = holder.itemView.context
                    val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
                    val grayColor = ContextCompat.getColor(context, R.color.light_gray)

                    holder.btnLoop?.colorFilter = PorterDuffColorFilter(if (track.isLooping) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
                    holder.btnRunThrough?.colorFilter = PorterDuffColorFilter(if (track.runThrough) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
                }
            }
        }
    }

    private fun bindBaseTrackData(holder: TrackViewHolder, track: Track, context: Context, isCurrent: Boolean, position: Int) {
        val baseTitle = track.title.replace(".mp3", "", ignoreCase = true)
        holder.titleTextView?.text = if (track.pairedSfxName != null) "$baseTitle (+ SFX: ${track.pairedSfxName})" else baseTitle

        val playingColor = ContextCompat.getColor(context, R.color.colorTrackPlaying)
        val defaultColor = ContextCompat.getColor(context, R.color.dark_background_subtle)
        val cueBgColor = Color.parseColor("#1A151E") // Maestro Dark Purple for Media Cues
        val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
        val defaultTextColor = ContextCompat.getColor(context, R.color.colorTextDefault)
        val grayColor = ContextCompat.getColor(context, R.color.light_gray)

        val isCue = track.uri.scheme == "maestrotap"
        val startColor = ContextCompat.getColor(context, R.color.green_button)
        val stopColor = ContextCompat.getColor(context, R.color.red_error)
        
        var titleColor = if (isCurrent) whiteColor else defaultTextColor
        if (isCue) {
            val isStart = track.title.contains("START", ignoreCase = true)
            val isStop = track.title.contains("STOP", ignoreCase = true)
            
            if (isStart) titleColor = startColor
            else if (isStop) titleColor = stopColor
        }

        // Checkbox management
        val showCheckbox = (mode != AdapterMode.NOW_PLAYING && mode != AdapterMode.STAGING)
        holder.trackCheckbox?.visibility = if (showCheckbox) View.VISIBLE else View.GONE
        if (showCheckbox) {
            holder.trackCheckbox?.setOnCheckedChangeListener(null) // Prevent recursive calls during binding
            holder.trackCheckbox?.isChecked = track.isSelected
            holder.itemContainer?.isActivated = track.isSelected
            holder.trackCheckbox?.setOnCheckedChangeListener { _, isChecked ->
                track.isSelected = isChecked
                holder.itemContainer?.isActivated = isChecked
                onSelectionChanged?.invoke()
            }
            // If checkbox is visible, allow clicking the item to toggle it
            holder.itemContainer?.setOnClickListener {
                holder.trackCheckbox?.toggle()
            }
        } else {
            holder.itemContainer?.setOnClickListener(null)
        }

        // ABSOLUTE ISOLATION: Reset every single possible modified view state to prevent recycled shadows
        holder.itemContainer?.setBackgroundColor(if (isCurrent) playingColor else if (isCue) cueBgColor else defaultColor)
        holder.titleTextView?.alpha = 1.0f
        holder.titleTextView?.translationX = 0f
        
        holder.titleTextView?.setTextColor(titleColor)
        
        if (isCue) {
            // SHOW ONLY CUE CONTROLS
            holder.cueControlsContainer?.visibility = View.VISIBLE
            
            // Set icon and target text
            val type = track.uri.host?.lowercase() ?: "camera"
            val targetId = track.uri.pathSegments.getOrNull(1) ?: "0"
            holder.btnCueTarget?.text = if (targetId == "0") "ALL" else targetId
            
            val iconRes = when (type) {
                "camera" -> android.R.drawable.ic_menu_camera
                "image" -> android.R.drawable.ic_menu_gallery
                "video" -> android.R.drawable.ic_menu_slideshow
                else -> android.R.drawable.ic_menu_camera
            }
            holder.btnCueActionToggle?.setImageResource(iconRes)
            
            val isStart = track.title.contains("START", ignoreCase = true)
            val isStop = track.title.contains("STOP", ignoreCase = true)
            val iconColor = if (isStart) startColor else if (isStop) stopColor else grayColor
            holder.btnCueActionToggle?.setColorFilter(iconColor, PorterDuff.Mode.SRC_IN)
            
            holder.btnCueTarget?.setOnClickListener {
                val tid = track.uri.pathSegments.getOrNull(1) ?: "0"
                val currentId = tid.toIntOrNull() ?: 0
                val nextId = (currentId + 1) % 9 // 0 to 8
                val action = track.uri.pathSegments.getOrNull(0) ?: "start"
                track.uri = Uri.parse("maestrotap://$type/$action/$nextId")
                track.title = "[${type.uppercase()} ${if(nextId==0)"ALL" else nextId} ${action.uppercase()}] Media Cue"
                holder.btnCueTarget?.text = if (nextId == 0) "ALL" else nextId.toString()
                holder.titleTextView?.text = track.title
                
                // Update color immediately
                if (track.title.contains("START", ignoreCase = true)) holder.titleTextView?.setTextColor(startColor)
                else if (track.title.contains("STOP", ignoreCase = true)) holder.titleTextView?.setTextColor(stopColor)
                
                // NOTIFY LISTENER TO SAVE
                listener.onTrackUpdated(holder.bindingAdapterPosition, track)
            }

            // SIMULTANEOUS LINK (Sideways V)
            val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
            val grayColor = ContextCompat.getColor(context, R.color.light_gray)
            holder.btnLinkNext?.visibility = View.VISIBLE
            holder.btnLinkNext?.colorFilter = PorterDuffColorFilter(if (track.linkNext) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
            holder.btnLinkNext?.setOnClickListener {
                track.linkNext = !track.linkNext
                notifyItemChanged(holder.bindingAdapterPosition, "STATE_UPDATE")
                listener.onTrackUpdated(holder.bindingAdapterPosition, track)
            }

            // DELETE CUE (Rubbish Bin)
            holder.btnDeleteCue?.visibility = View.VISIBLE
            holder.btnDeleteCue?.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    listener.onTrackDeleteClicked(pos)
                }
            }

            holder.btnExpandCueSettings?.setColorFilter(grayColor, PorterDuff.Mode.SRC_IN)
            
            // HIDE ALL AUDIO ELEMENTS
            holder.durationTextView?.visibility = View.GONE
            holder.btnExpandTrim?.visibility = View.GONE
            holder.btnExpandVolume?.visibility = View.GONE
            holder.seekBarContainer?.visibility = View.GONE
            holder.trimControlsLayout?.visibility = View.GONE
            holder.volumeControlsLayout?.visibility = View.GONE
            holder.btnLoop?.visibility = View.GONE
            holder.btnRunThrough?.visibility = View.GONE
            holder.btnLinkSfx?.visibility = View.GONE
        } else {
            // HIDE CUE CONTROLS
            holder.cueControlsContainer?.visibility = View.GONE
            
            // SHOW STANDARD AUDIO ELEMENTS
            holder.durationTextView?.visibility = View.VISIBLE
            holder.btnExpandTrim?.visibility = View.VISIBLE
            holder.btnExpandVolume?.visibility = View.VISIBLE
            holder.btnLinkSfx?.visibility = View.VISIBLE
            holder.btnLoop?.visibility = View.VISIBLE
            holder.btnRunThrough?.visibility = View.VISIBLE
            
            val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
            val grayColor = ContextCompat.getColor(context, R.color.light_gray)
            
            val hasSfx = track.pairedSfxUri != null || track.pairedSfxUris.isNotEmpty()
            holder.btnLinkSfx?.colorFilter = PorterDuffColorFilter(if (hasSfx) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
            
            holder.btnLinkSfx?.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    listener.onLinkSfxClicked(track, pos)
                }
            }
            
            holder.titleTextView?.setTextColor(if (isCurrent) whiteColor else defaultTextColor)
            holder.durationTextView?.setTextColor(if (isCurrent) whiteColor else grayColor)
            
            if (isCurrent) {
                val currentPos = (listener as? MainActivity)?.getCurrentPlaybackPos() ?: 0L
                holder.seekBarContainer?.visibility = View.VISIBLE
                holder.seekBarProgress?.max = track.durationMs.toInt()
                holder.seekBarProgress?.progress = currentPos.toInt()

                if (showTimeRemaining) {
                    val remaining = (track.durationMs - currentPos).coerceAtLeast(0)
                    holder.durationTextView?.text = "-${formatDuration(remaining)}"
                } else {
                    holder.durationTextView?.text = formatDuration(currentPos)
                }
                holder.durationTextView?.setOnClickListener {
                    showTimeRemaining = !showTimeRemaining
                    notifyItemChanged(holder.bindingAdapterPosition, "STATE_UPDATE")
                }
            } else {
                holder.seekBarContainer?.visibility = View.GONE
                holder.durationTextView?.text = formatDuration(track.durationMs)
                holder.durationTextView?.setOnClickListener(null)
            }
        }
    }

    private var lastDeleteTap = 0L

    private fun bindNowPlayingControls(holder: TrackViewHolder, track: Track, position: Int, isCurrent: Boolean) {
        val isCue = track.uri.scheme == "maestrotap"
        val context = holder.itemView.context
        
        holder.allTracksControlsContainer?.visibility = View.GONE
        holder.trackControlsContainer?.visibility = View.VISIBLE
        
        if (isCue) {
            holder.trackControlsContainer?.visibility = View.GONE
            holder.btnExpandTrim?.visibility = View.GONE
            holder.btnExpandVolume?.visibility = View.GONE
            holder.btnLinkSfx?.visibility = View.GONE
            holder.btnLoop?.visibility = View.GONE
            holder.btnRunThrough?.visibility = View.GONE
            holder.seekBarContainer?.visibility = View.GONE
            holder.trimControlsLayout?.visibility = View.GONE
            holder.volumeControlsLayout?.visibility = View.GONE
        } else {
            holder.trackControlsContainer?.visibility = View.VISIBLE
            holder.btnExpandTrim?.visibility = View.VISIBLE
            holder.btnExpandVolume?.visibility = View.VISIBLE
            holder.btnLinkSfx?.visibility = View.VISIBLE
            holder.btnLoop?.visibility = View.VISIBLE
            holder.btnRunThrough?.visibility = View.VISIBLE
            
            val isTrimExpanded = position == expandedTrimPosition
            val isVolumeExpanded = position == expandedVolumePosition
            
            if (isCurrent) {
                holder.trimControlsLayout?.visibility = View.GONE
                holder.seekBarContainer?.visibility = View.VISIBLE
                holder.seekBarProgress?.max = track.durationMs.toInt()
            } else {
                holder.seekBarContainer?.visibility = View.GONE
                holder.trimControlsLayout?.visibility = if (isTrimExpanded) View.VISIBLE else View.GONE
            }
            holder.volumeControlsLayout?.visibility = if (isVolumeExpanded) View.VISIBLE else View.GONE
        }

        val purpleColor = ContextCompat.getColor(context, R.color.purple_button)
        val grayColor = ContextCompat.getColor(context, R.color.light_gray)

        val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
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
        holder.itemContainer?.setOnTouchListener { _, event -> gestureDetector.onTouchEvent(event) }

        holder.btnLoop?.colorFilter = PorterDuffColorFilter(if (track.isLooping) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
        holder.btnLoop?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < playlist.size) {
                playlist[pos].isLooping = !playlist[pos].isLooping
                notifyItemChanged(pos, "STATE_UPDATE")
                listener.onTrackUpdated(pos, playlist[pos])
            }
        }

        holder.btnRunThrough?.colorFilter = PorterDuffColorFilter(if (track.runThrough) purpleColor else grayColor, PorterDuff.Mode.SRC_IN)
        holder.btnRunThrough?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < playlist.size) {
                playlist[pos].runThrough = !playlist[pos].runThrough
                notifyItemChanged(pos, "STATE_UPDATE")
                listener.onTrackUpdated(pos, playlist[pos])
            }
        }

        // --- SIMPLIFIED DELETE LOGIC ---
        holder.btnDeleteTrack?.setOnTouchListener(null)
        holder.btnDeleteTrack?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                listener.onTrackDeleteClicked(pos)
            }
        }

        if (isCurrent && holder.seekBarProgress != null) {
            holder.seekBarProgress.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {}
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    sb?.let { listener.onTrackSeek(it.progress.toLong()) }
                }
            })
        }
    }

    private fun bindAllTracksControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackControlsContainer?.visibility = View.GONE
        holder.allTracksControlsContainer?.visibility = View.GONE // Hidden as requested by user
        holder.btnPlayNow?.visibility = View.GONE
        holder.btnAddToPlaylist?.visibility = View.GONE
        holder.btnDeleteMaster?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.seekBarContainer?.visibility = View.GONE

        holder.btnPlayNow?.setOnClickListener { listener.onPlayTrackNowClicked(track) }
        holder.btnAddToPlaylist?.setOnClickListener { listener.onAddTrackToQueueClicked(track) }
        holder.btnDeleteMaster?.setOnClickListener { listener.onTrackDeleteMasterClicked(track, position) }
    }

    private fun bindPlaylistViewControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackControlsContainer?.visibility = View.GONE
        holder.allTracksControlsContainer?.visibility = View.GONE // Hidden as requested by user
        holder.btnPlayNow?.visibility = View.GONE
        holder.btnAddToPlaylist?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.seekBarContainer?.visibility = View.GONE

        holder.btnPlayNow?.setOnClickListener { listener.onPlayTrackNowClicked(track) }
        holder.btnAddToPlaylist?.setOnClickListener { listener.onAddTrackToQueueClicked(track) }
        holder.btnDeleteFromPlaylist?.setOnClickListener { associatedPlaylist?.let { listener.onRemoveTrackFromPlaylist(it, position) } }
    }

    private fun bindPlaylistDetailControls(holder: TrackViewHolder, track: Track, position: Int) {}

    private fun bindMultiSelectControls(holder: TrackViewHolder, track: Track, position: Int) {
        // Handled in bindBaseTrackData
    }

    private fun bindStagingControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackControlsContainer?.visibility = View.GONE
        holder.allTracksControlsContainer?.visibility = View.GONE // Hidden as requested by user
        holder.btnPlayNow?.visibility = View.GONE
        holder.btnAddToPlaylist?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.GONE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.seekBarContainer?.visibility = View.GONE
        
        holder.btnDeleteFromPlaylist?.setOnTouchListener(object : View.OnTouchListener {
            private val handler = android.os.Handler(android.os.Looper.getMainLooper())
            private var isDeleted = false
            private val runnable = Runnable {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    isDeleted = true
                    holder.btnDeleteFromPlaylist.animate().cancel()
                    holder.btnDeleteFromPlaylist.scaleX = 1.0f
                    holder.btnDeleteFromPlaylist.scaleY = 1.0f
                    listener.onTrackDeleteClicked(pos)
                }
            }

            override fun onTouch(v: View?, event: MotionEvent?): Boolean {
                when (event?.action) {
                    MotionEvent.ACTION_DOWN -> {
                        isDeleted = false
                        v?.parent?.requestDisallowInterceptTouchEvent(true)
                        handler.postDelayed(runnable, 2000)
                        v?.animate()?.scaleX(1.2f)?.scaleY(1.2f)?.setDuration(2000)?.start()
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        handler.removeCallbacks(runnable)
                        if (!isDeleted) {
                            v?.animate()?.cancel()
                            v?.animate()?.scaleX(1.0f)?.scaleY(1.0f)?.setDuration(200)?.start()
                        }
                        v?.parent?.requestDisallowInterceptTouchEvent(false)
                        return true
                    }
                }
                return false
            }
        })
    }

    private fun bindTrimControls(holder: TrackViewHolder, track: Track) {
        val isExpanded = expandedTrimPosition == holder.bindingAdapterPosition
        holder.trimControlsLayout?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        holder.btnExpandTrim?.rotation = if (isExpanded) 180f else 0f

        if (isExpanded) {
            holder.rangeSlider?.valueFrom = 0f
            holder.rangeSlider?.valueTo = track.durationMs.toFloat().coerceAtLeast(1f)
            holder.rangeSlider?.values = listOf(track.startMs.toFloat(), (track.endMs ?: track.durationMs).toFloat())
            holder.textTrimStart?.text = formatDuration(track.startMs)
            holder.textTrimEnd?.text = formatDuration(track.endMs ?: track.durationMs)

            holder.rangeSlider?.addOnChangeListener { slider, _, fromUser ->
                if (fromUser) {
                    val values = slider.values
                    track.startMs = values[0].roundToLong()
                    track.endMs = values[1].roundToLong()
                    holder.textTrimStart?.text = formatDuration(track.startMs)
                    holder.textTrimEnd?.text = formatDuration(track.endMs!!)
                }
            }
            holder.rangeSlider?.addOnSliderTouchListener(object : RangeSlider.OnSliderTouchListener {
                override fun onStartTrackingTouch(slider: RangeSlider) {}
                override fun onStopTrackingTouch(slider: RangeSlider) { listener.onTrackUpdated(holder.bindingAdapterPosition, track) }
            })
        }

        holder.btnExpandTrim?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val prev = expandedTrimPosition
                expandedTrimPosition = if (prev == pos) -1 else pos
                if (prev != -1) notifyItemChanged(prev)
                notifyItemChanged(pos)
            }
        }
    }

    private fun bindCueSettings(holder: TrackViewHolder, track: Track) {
        val isCue = track.uri.scheme == "maestrotap"
        val isExpanded = expandedCueSettingsPosition == holder.bindingAdapterPosition
        
        holder.btnExpandCueSettings?.visibility = if (isCue) View.VISIBLE else View.GONE
        holder.cueSettingsLayout?.visibility = if (isCue && isExpanded) View.VISIBLE else View.GONE
        holder.btnExpandCueSettings?.rotation = if (isExpanded) 180f else 0f

        if (isCue && isExpanded) {
            val delayS = track.linkDelayMs / 1000f
            holder.textCueDelayLabel?.text = "Audio Delay: ${String.format("%.1f", delayS)}s"
            holder.seekBarCueDelay?.progress = (track.linkDelayMs / 100).toInt() // 0-50 steps of 0.1s
            
            holder.seekBarCueDelay?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val newDelay = prg * 100L
                        track.linkDelayMs = newDelay
                        holder.textCueDelayLabel?.text = "Audio Delay: ${String.format("%.1f", newDelay / 1000f)}s"
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {
                    listener.onTrackUpdated(holder.bindingAdapterPosition, track)
                }
            })
        }

        holder.btnExpandCueSettings?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val prev = expandedCueSettingsPosition
                expandedCueSettingsPosition = if (prev == pos) -1 else pos
                if (prev != -1) notifyItemChanged(prev)
                notifyItemChanged(pos)
            }
        }
    }

    private fun bindVolumeControls(holder: TrackViewHolder, track: Track) {
        val isExpanded = expandedVolumePosition == holder.bindingAdapterPosition
        holder.volumeControlsLayout?.visibility = if (isExpanded) View.VISIBLE else View.GONE
        holder.btnExpandVolume?.rotation = if (isExpanded) 180f else 0f

        if (isExpanded) {
            holder.seekBarVolume?.progress = (track.volume * 100).toInt()
            holder.seekBarVolume?.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, prg: Int, fromUser: Boolean) { if (fromUser) track.volume = prg.toFloat() / 100f }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) { listener.onTrackUpdated(holder.bindingAdapterPosition, track) }
            })
        }

        holder.btnExpandVolume?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION) {
                val prev = expandedVolumePosition
                expandedVolumePosition = if (prev == pos) -1 else pos
                if (prev != -1) notifyItemChanged(prev)
                notifyItemChanged(pos)
            }
        }
    }

    fun setAdapterMode(newMode: AdapterMode) {
        this.mode = newMode
        notifyDataSetChanged()
    }

    fun getSelectedTracks(): List<Track> = playlist.filter { it.isSelected }
    override fun getItemCount(): Int = playlist.size

    fun updateCurrentIndex(newIndex: Int) {
        if (newIndex != currentTrackIndex) {
            val oldIdx = currentTrackIndex
            currentTrackIndex = newIndex
            if (oldIdx in playlist.indices) {
                notifyItemChanged(oldIdx)
            }
            if (newIndex in playlist.indices) {
                notifyItemChanged(newIndex)
            }
        }
    }

    private var currentPlaybackState: Int = android.support.v4.media.session.PlaybackStateCompat.STATE_NONE

    fun updatePlaybackState(state: Int) {
        if (state != currentPlaybackState) {
            currentPlaybackState = state
            if (currentTrackIndex in playlist.indices) {
                notifyItemChanged(currentTrackIndex, "STATE_UPDATE")
            }
        }
    }

    fun updatePlaybackPosition(pos: Long) {
        if (currentTrackIndex in playlist.indices) {
            // Find the visible ViewHolder for the current track and update its seekbar directly
            (listener as? MainActivity)?.let { activity ->
                val recyclerView = activity.findViewById<RecyclerView>(R.id.trackListRecyclerView)
                val holder = recyclerView?.findViewHolderForAdapterPosition(currentTrackIndex) as? TrackViewHolder
                holder?.seekBarProgress?.progress = pos.toInt()
                val track = playlist[currentTrackIndex]
                if (showTimeRemaining) {
                    val remaining = (track.durationMs - pos).coerceAtLeast(0)
                    holder?.durationTextView?.text = "-${formatDuration(remaining)}"
                } else {
                    holder?.durationTextView?.text = formatDuration(pos)
                }
            }
        }
    }

    private fun formatDuration(millis: Long): String {
        if (millis <= 0) return "0:00"
        val seconds = TimeUnit.MILLISECONDS.toSeconds(millis)
        return String.format("%d:%02d", seconds / 60, seconds % 60)
    }
}
