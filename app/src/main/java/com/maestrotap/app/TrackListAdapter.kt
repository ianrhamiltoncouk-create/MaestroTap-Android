package com.maestrotap.app

import android.content.Context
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

    private val TAG = "TrackListAdapter"
    private var expandedTrimPosition = -1
    private var expandedVolumePosition = -1
    var onSelectionChanged: (() -> Unit)? = null

    class TrackViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val itemContainer: View? = view.findViewById(R.id.trackItemContainer)
        val titleTextView: TextView? = view.findViewById(R.id.trackTitle)
        val durationTextView: TextView? = view.findViewById(R.id.trackDuration)
        val cueControlsContainer: LinearLayout? = view.findViewById(R.id.cueControlsContainer)
        val btnCueActionToggle: ImageButton? = view.findViewById(R.id.btnCueActionToggle)
        val btnCueTarget: Button? = view.findViewById(R.id.btnCueTarget)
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
        val layout = if (mode == AdapterMode.MULTI_SELECT) R.layout.track_list_item else R.layout.track_list_item_unified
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
        val cueBgColor = Color.parseColor("#1A237E") // Deep Blue for Media Cues
        val whiteColor = ContextCompat.getColor(context, R.color.colorWhite)
        val defaultTextColor = ContextCompat.getColor(context, R.color.colorTextDefault)
        val grayColor = ContextCompat.getColor(context, R.color.light_gray)

        val isCue = track.uri.scheme == "maestrotap"

        if (mode != AdapterMode.MULTI_SELECT) {
            holder.itemContainer?.isActivated = false
            val bgColor = when {
                isCurrent -> playingColor
                isCue -> cueBgColor
                else -> defaultColor
            }
            holder.itemContainer?.setBackgroundColor(bgColor)
        }
        
        if (isCue) {
            val host = track.uri.host?.lowercase() ?: "media"
            val action = track.uri.pathSegments.getOrNull(0)?.lowercase() ?: "start"
            val target = track.uri.pathSegments.getOrNull(1) ?: "0"
            
            holder.cueControlsContainer?.visibility = View.VISIBLE
            holder.durationTextView?.visibility = View.GONE
            holder.btnExpandTrim?.visibility = View.GONE
            holder.btnExpandVolume?.visibility = View.GONE
            holder.seekBarContainer?.visibility = View.GONE

            val actionIcon = when(host) {
                "camera" -> android.R.drawable.ic_menu_camera
                "image" -> android.R.drawable.ic_menu_gallery
                "video" -> android.R.drawable.ic_menu_slideshow
                else -> android.R.drawable.ic_menu_help
            }
            holder.btnCueActionToggle?.setImageResource(actionIcon)
            val actionColor = if (action == "start") Color.GREEN else Color.RED
            holder.btnCueActionToggle?.colorFilter = PorterDuffColorFilter(actionColor, PorterDuff.Mode.SRC_IN)
            
            holder.btnCueTarget?.text = if (target == "0") "ALL" else target

            holder.btnCueActionToggle?.setOnClickListener {
                val newAction = if (action == "start") "stop" else "start"
                val newUri = android.net.Uri.parse("maestrotap://$host/$newAction/$target")
                track.uri = newUri
                track.title = "[${host.uppercase()} ${if(target=="0")"ALL" else target} ${newAction.uppercase()}] Media Cue"
                notifyItemChanged(position, "STATE_UPDATE")
                listener.onTrackUpdated(position, track)
            }

            holder.btnCueTarget?.setOnClickListener {
                val currentId = target.toIntOrNull() ?: 0
                val nextId = (currentId + 1) % 5
                val newUri = android.net.Uri.parse("maestrotap://$host/$action/$nextId")
                track.uri = newUri
                track.title = "[${host.uppercase()} ${if(nextId==0)"ALL" else nextId} ${action.uppercase()}] Media Cue"
                notifyItemChanged(position, "STATE_UPDATE")
                listener.onTrackUpdated(position, track)
            }

            holder.titleTextView?.text = track.title
            holder.titleTextView?.setTextColor(actionColor)
        } else {
            holder.cueControlsContainer?.visibility = View.GONE
            holder.durationTextView?.visibility = View.VISIBLE
            holder.btnExpandTrim?.visibility = View.VISIBLE
            holder.btnExpandVolume?.visibility = View.VISIBLE
            
            holder.titleTextView?.setTextColor(if (isCurrent) whiteColor else defaultTextColor)
            holder.durationTextView?.setTextColor(if (isCurrent) whiteColor else grayColor)
        }

        if (isCurrent) {            // Countdown/Progress toggle
            val currentPos = (listener as? MainActivity)?.getCurrentPlaybackPos() ?: 0L
            
            // Sync SeekBar state here too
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
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) {
                    notifyItemChanged(pos, "STATE_UPDATE")
                }
            }
        } else {
            holder.durationTextView?.text = formatDuration(track.durationMs)
            holder.durationTextView?.setOnClickListener(null)
        }
    }

    private var lastDeleteTap = 0L

    private fun bindNowPlayingControls(holder: TrackViewHolder, track: Track, position: Int, isCurrent: Boolean) {
        val isCue = track.uri.scheme == "maestrotap"
        val context = holder.itemView.context
        
        holder.allTracksControlsContainer?.visibility = View.GONE
        holder.trackControlsContainer?.visibility = View.VISIBLE
        
        if (isCue) {
            holder.btnExpandTrim?.visibility = View.GONE
            holder.btnExpandVolume?.visibility = View.GONE
            holder.btnLinkSfx?.visibility = View.GONE
            holder.btnLoop?.visibility = View.GONE
            holder.btnRunThrough?.visibility = View.GONE
            holder.seekBarContainer?.visibility = View.GONE
            holder.trimControlsLayout?.visibility = View.GONE
            holder.volumeControlsLayout?.visibility = View.GONE
        } else {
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

        holder.btnLinkSfx?.setOnClickListener {
            val pos = holder.bindingAdapterPosition
            if (pos != RecyclerView.NO_POSITION && pos < playlist.size) {
                listener.onLinkSfxClicked(playlist[pos], pos)
            }
        }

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

        // --- FIXED DELETE LOGIC ---
        if (isCue) {
            // For cues: Double-tap to confirm delete safety
            holder.btnDeleteTrack?.setOnTouchListener(null)
            holder.btnDeleteTrack?.setOnClickListener {
                val now = System.currentTimeMillis()
                if (now - lastDeleteTap < 3000) {
                    // Confirmed within 3 seconds
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) listener.onTrackDeleteClicked(pos)
                    lastDeleteTap = 0L // Reset
                } else {
                    // First tap
                    lastDeleteTap = now
                    android.widget.Toast.makeText(context, "Tap again to delete Cue", android.widget.Toast.LENGTH_SHORT).show()
                    // Visual feedback
                    holder.btnDeleteTrack.animate().scaleX(1.4f).scaleY(1.4f).setDuration(200).withEndAction {
                        holder.btnDeleteTrack.animate().scaleX(1.0f).scaleY(1.0f).setDuration(200).start()
                    }.start()
                }
            }
        } else {
            // For audio tracks: Use a refined hold with immediate visual growth
            holder.btnDeleteTrack?.setOnClickListener(null)
            holder.btnDeleteTrack?.setOnTouchListener(object : View.OnTouchListener {
                private val handler = android.os.Handler(android.os.Looper.getMainLooper())
                private var isDeleted = false
                private val runnable = Runnable {
                    val pos = holder.bindingAdapterPosition
                    if (pos != RecyclerView.NO_POSITION) {
                        isDeleted = true
                        holder.btnDeleteTrack.animate().cancel()
                        holder.btnDeleteTrack.scaleX = 1.0f
                        holder.btnDeleteTrack.scaleY = 1.0f
                        listener.onTrackDeleteClicked(pos)
                    }
                }

                override fun onTouch(v: View?, event: MotionEvent?): Boolean {
                    when (event?.action) {
                        MotionEvent.ACTION_DOWN -> {
                            isDeleted = false
                            v?.parent?.requestDisallowInterceptTouchEvent(true)
                            handler.postDelayed(runnable, 1200) // 1.2s for solid safety
                            v?.animate()?.scaleX(1.5f)?.scaleY(1.5f)?.setDuration(1200)?.start()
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
        holder.allTracksControlsContainer?.visibility = View.VISIBLE
        holder.btnPlayNow?.visibility = View.VISIBLE
        holder.btnAddToPlaylist?.visibility = View.VISIBLE
        holder.btnDeleteMaster?.visibility = View.VISIBLE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.seekBarContainer?.visibility = View.GONE

        holder.btnPlayNow?.setOnClickListener { listener.onPlayTrackNowClicked(track) }
        holder.btnAddToPlaylist?.setOnClickListener { listener.onAddTrackToQueueClicked(track) }
        holder.btnDeleteMaster?.setOnClickListener { listener.onTrackDeleteMasterClicked(track, position) }
    }

    private fun bindPlaylistViewControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackControlsContainer?.visibility = View.GONE
        holder.allTracksControlsContainer?.visibility = View.VISIBLE
        holder.btnPlayNow?.visibility = View.VISIBLE
        holder.btnAddToPlaylist?.visibility = View.VISIBLE
        holder.btnDeleteFromPlaylist?.visibility = View.VISIBLE
        holder.btnExpandTrim?.visibility = View.VISIBLE
        holder.btnExpandVolume?.visibility = View.VISIBLE
        holder.seekBarContainer?.visibility = View.GONE

        holder.btnPlayNow?.setOnClickListener { listener.onPlayTrackNowClicked(track) }
        holder.btnAddToPlaylist?.setOnClickListener { listener.onAddTrackToQueueClicked(track) }
        holder.btnDeleteFromPlaylist?.setOnClickListener { associatedPlaylist?.let { listener.onRemoveTrackFromPlaylist(it, position) } }
    }

    private fun bindPlaylistDetailControls(holder: TrackViewHolder, track: Track, position: Int) {}

    private fun bindMultiSelectControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackCheckbox?.visibility = View.VISIBLE
        holder.trackCheckbox?.isChecked = track.isSelected
        holder.itemContainer?.isActivated = track.isSelected
        holder.trackCheckbox?.setOnCheckedChangeListener { _, isChecked ->
            track.isSelected = isChecked
            holder.itemContainer?.isActivated = isChecked
            onSelectionChanged?.invoke()
        }
        holder.itemView.setOnClickListener { holder.trackCheckbox?.toggle() }
    }

    private fun bindStagingControls(holder: TrackViewHolder, track: Track, position: Int) {
        holder.trackControlsContainer?.visibility = View.GONE
        holder.allTracksControlsContainer?.visibility = View.VISIBLE
        holder.btnPlayNow?.visibility = View.GONE
        holder.btnAddToPlaylist?.visibility = View.GONE
        holder.btnDeleteFromPlaylist?.visibility = View.VISIBLE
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
