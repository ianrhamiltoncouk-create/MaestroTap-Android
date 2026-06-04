package com.maestrotap.app

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

data class LoadedListInfo(
    var name: String,
    var tracks: MutableList<Track>,
    var isMinimized: Boolean = false,
    var associatedPlaylistId: String? = null
)

data class Playlist(
    var name: String,
    val trackUris: MutableList<Uri> = mutableListOf(),
    val id: String = java.util.UUID.randomUUID().toString(),
    var isRoutine: Boolean = false
) {
    fun toJson(associatedTracks: List<Track>? = null): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("id", id)
            put("isRoutine", isRoutine)
            put("trackUris", JSONArray(trackUris.map { it.toString() }))
            if (associatedTracks != null) {
                val tracksArray = JSONArray()
                associatedTracks.forEach { track ->
                    if (trackUris.contains(track.uri)) {
                        tracksArray.put(track.toJson())
                    }
                }
                put("tracks", tracksArray)
            }
        }
    }

    companion object {
        fun fromJson(json: JSONObject): Playlist {
            val name = json.getString("name")
            val id = json.optString("id", java.util.UUID.randomUUID().toString())
            val isRoutine = json.optBoolean("isRoutine", false)
            val urisArray = json.getJSONArray("trackUris")
            val uris = mutableListOf<Uri>()
            for (i in 0 until urisArray.length()) {
                uris.add(Uri.parse(urisArray.getString(i)))
            }
            return Playlist(name, uris, id, isRoutine)
        }

        fun extractTracksFromJson(json: JSONObject, context: android.content.Context): List<Track> {
            val extractedTracks = mutableListOf<Track>()
            if (json.has("tracks")) {
                val tracksArray = json.getJSONArray("tracks")
                for (i in 0 until tracksArray.length()) {
                    Track.fromJson(tracksArray.getJSONObject(i), context)?.let { extractedTracks.add(it) }
                }
            }
            return extractedTracks
        }

        fun fromJsonList(jsonString: String, context: android.content.Context): Pair<List<Playlist>, List<Track>> {
            val jsonArray = JSONArray(jsonString)
            val playlists = mutableListOf<Playlist>()
            val allExtractedTracks = mutableListOf<Track>()
            for (i in 0 until jsonArray.length()) {
                val jsonObj = jsonArray.getJSONObject(i)
                playlists.add(fromJson(jsonObj))
                allExtractedTracks.addAll(extractTracksFromJson(jsonObj, context))
            }
            return Pair(playlists, allExtractedTracks)
        }
    }
}

// Data class to represent the saved state of active lists
data class SavedActiveList(
    val name: String,
    val isMinimized: Boolean,
    val associatedPlaylistId: String?,
    val trackIds: List<String> = emptyList(),
    val trackUris: List<String> = emptyList() // Fallback
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("isMinimized", isMinimized)
            putOpt("associatedPlaylistId", associatedPlaylistId)
            put("trackIds", JSONArray(trackIds))
            put("trackUris", JSONArray(trackUris))
        }
    }
    companion object {
        fun fromJson(json: JSONObject): SavedActiveList {
            val ids = mutableListOf<String>()
            if (json.has("trackIds")) {
                val idsArray = json.getJSONArray("trackIds")
                for (i in 0 until idsArray.length()) { ids.add(idsArray.getString(i)) }
            }
            val uris = mutableListOf<String>()
            if (json.has("trackUris")) {
                val urisArray = json.getJSONArray("trackUris")
                for (i in 0 until urisArray.length()) { uris.add(urisArray.getString(i)) }
            }
            return SavedActiveList(
                name = json.getString("name"),
                isMinimized = json.getBoolean("isMinimized"),
                associatedPlaylistId = json.optString("associatedPlaylistId"),
                trackIds = ids,
                trackUris = uris
            )
        }
    }
}