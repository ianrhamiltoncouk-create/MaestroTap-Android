package com.maestrotap.app

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

/**
 * This interface defines the actions that can be taken on a playlist
 * from the adapter. MainActivity will implement this.
 */
interface PlaylistActionListener {
    fun onLoadPlaylistClicked(playlist: Playlist)
    fun onDeletePlaylistClicked(playlist: Playlist, position: Int)
    fun onPlaylistSelected(playlist: Playlist)
    fun onDuplicatePlaylistClicked(playlist: Playlist, position: Int)
    fun onRenamePlaylistClicked(playlist: Playlist, position: Int) // <-- FIX: Name must match MainActivity
}

/**
 * This is the correct adapter for displaying the list of Playlists.
 */
class PlaylistAdapter(
    private var playlists: List<Playlist>,
    private val listener: PlaylistActionListener
) : RecyclerView.Adapter<PlaylistAdapter.PlaylistViewHolder>() {

    fun updateData(newList: List<Playlist>) {
        playlists = newList
        notifyDataSetChanged()
    }

    /**
     * The ViewHolder for a single playlist item.
     */
    class PlaylistViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        // These IDs must match your playlist_list_item.xml
        val playlistName: TextView = view.findViewById(R.id.playlistName)
        val trackCount: TextView = view.findViewById(R.id.playlistTrackCount)
        val loadButton: Button = view.findViewById(R.id.btnLoadPlaylist)
        val deleteButton: ImageButton = view.findViewById(R.id.btnDeletePlaylist)
        val infoContainer: View = view.findViewById(R.id.playlistInfoContainer)
        // Add reference for the duplicate button
        val duplicateButton: ImageButton? = view.findViewById(R.id.btnDuplicatePlaylist)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): PlaylistViewHolder {
        // This inflates the layout you just confirmed you have
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.playlist_list_item, parent, false)
        return PlaylistViewHolder(view)
    }

    override fun onBindViewHolder(holder: PlaylistViewHolder, position: Int) {
        val playlist = playlists[position]
        holder.playlistName.text = playlist.name
        holder.trackCount.text = "(${playlist.trackUris.size} tracks)"

        // --- Set listeners from the interface ---
        holder.loadButton.setOnClickListener {
            listener.onLoadPlaylistClicked(playlist)
        }

        holder.deleteButton.setOnClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition != RecyclerView.NO_POSITION) {
                listener.onDeletePlaylistClicked(playlist, currentPosition)
            }
        }

        // This listener handles clicking anywhere else on the item
        holder.infoContainer.setOnClickListener {
            listener.onPlaylistSelected(playlist)
        }

        // --- FIX: Long click listener now calls the correct function ---
        holder.infoContainer.setOnLongClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition != RecyclerView.NO_POSITION) {
                listener.onRenamePlaylistClicked(playlist, currentPosition)
            }
            true // Consume the long click
        }

        // Set listener for the duplicate button
        holder.duplicateButton?.setOnClickListener {
            val currentPosition = holder.bindingAdapterPosition
            if (currentPosition != RecyclerView.NO_POSITION) {
                listener.onDuplicatePlaylistClicked(playlist, currentPosition)
            }
        }

        // Tint the delete button to match the app's style
        holder.deleteButton.setColorFilter(
            ContextCompat.getColor(holder.itemView.context, R.color.light_gray)
        )
        // Tint the duplicate button
        holder.duplicateButton?.setColorFilter(
            ContextCompat.getColor(holder.itemView.context, R.color.light_gray)
        )
    }

    override fun getItemCount(): Int {
        return playlists.size
    }
}