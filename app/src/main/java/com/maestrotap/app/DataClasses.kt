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
    val id: String = java.util.UUID.randomUUID().toString()
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("id", id)
            put("trackUris", JSONArray(trackUris.map { it.toString() }))
        }
    }

    companion object {
        fun fromJson(json: JSONObject): Playlist {
            val name = json.getString("name")
            val id = json.optString("id", java.util.UUID.randomUUID().toString())
            val urisArray = json.getJSONArray("trackUris")
            val uris = mutableListOf<Uri>()
            for (i in 0 until urisArray.length()) {
                uris.add(Uri.parse(urisArray.getString(i)))
            }
            return Playlist(name, uris, id)
        }

        fun fromJsonList(jsonString: String): List<Playlist> {
            val jsonArray = JSONArray(jsonString)
            val playlists = mutableListOf<Playlist>()
            for (i in 0 until jsonArray.length()) {
                playlists.add(fromJson(jsonArray.getJSONObject(i)))
            }
            return playlists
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