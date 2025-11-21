package com.example.maestrotap

import android.content.Context // Import Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log // Import Log
import org.json.JSONArray
import org.json.JSONObject

/* ------------ Model ------------ */
data class Track(
    val uri: Uri,
    val title: String = "Track",
    var startMs: Long = 0,
    var endMs: Long? = null,
    var isLooping: Boolean = false,
    var runThrough: Boolean = false,
    var durationMs: Long = 0, // Keep duration here
    var pauseAndHold: Boolean = false,
    var volume: Float = 1.0f, // <-- Added this property
    var isSelected: Boolean = false
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("uri", uri.toString())
            put("title", title)
            put("startMs", startMs)
            putOpt("endMs", endMs)
            put("isLooping", isLooping)
            put("runThrough", runThrough)
            put("durationMs", durationMs) // Save duration
            put("pauseAndHold", pauseAndHold)
            put("volume", volume) // <-- Added this for saving
        }
    }

    companion object {
        fun fromJson(json: JSONObject, context: Context): Track? {
            return try {
                val uri = Uri.parse(json.getString("uri"))
                Track(
                    uri = uri,
                    title = json.optString("title", "Track"),
                    startMs = json.optLong("startMs", 0),
                    endMs = if (json.has("endMs")) json.getLong("endMs") else null,
                    isLooping = json.optBoolean("isLooping", false),
                    runThrough = json.optBoolean("runThrough", false),
                    durationMs = json.optLong("durationMs", 0), // Load duration
                    pauseAndHold = json.optBoolean("pauseAndHold", false),
                    volume = json.optDouble("volume", 1.0).toFloat() // <-- Added this for loading
                )
            } catch (e: Exception) {
                Log.e("AppHelpers", "Failed to parse Track from JSON: $json", e)
                null
            }
        }
    }
}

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
    }
}

// Data class to represent the saved state of active lists
data class SavedActiveList(
    val name: String,
    val isMinimized: Boolean,
    val associatedPlaylistId: String?,
    val trackUris: List<String> // Save URIs as strings
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("name", name)
            put("isMinimized", isMinimized)
            putOpt("associatedPlaylistId", associatedPlaylistId)
            put("trackUris", JSONArray(trackUris))
        }
    }
    companion object {
        fun fromJson(json: JSONObject): SavedActiveList {
            val urisArray = json.getJSONArray("trackUris")
            val uris = mutableListOf<String>()
            for (i in 0 until urisArray.length()) {
                uris.add(urisArray.getString(i))
            }
            return SavedActiveList(
                name = json.getString("name"),
                isMinimized = json.getBoolean("isMinimized"),
                associatedPlaylistId = json.optString("associatedPlaylistId"), // Use optString for nullable
                trackUris = uris
            )
        }
    }
}


/* ------------ Persistence Helpers (As extension functions) ------------ */

private const val PREF = "maestro_prefs"
private const val PREF_TRACKS_JSON = "all_saved_tracks_json" // Renamed for clarity
private const val PREF_PLAYLISTS_JSON = "all_playlists_json"
private const val PREF_ACTIVE_LISTS_JSON = "active_lists_state_json" // New key
private const val PREF_ACTIVE_LIST_INDEX = "active_list_display_index" // New key

// Save all known tracks (master list)
fun Context.saveTracks(tracks: List<Track>) {
    val jsonArray = JSONArray()
    // Filter out potential nulls just in case, though Track itself shouldn't be null
    tracks.filterNotNull().forEach { track -> jsonArray.put(track.toJson()) }
    getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .edit().putString(PREF_TRACKS_JSON, jsonArray.toString()).apply()
}


// Load all known tracks (master list)
fun Context.loadTracks(): List<Track> {
    val jsonString = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .getString(PREF_TRACKS_JSON, null) ?: return emptyList()

    return try {
        val jsonArray = JSONArray(jsonString)
        buildList {
            for (i in 0 until jsonArray.length()) {
                val trackJson: JSONObject = jsonArray.getJSONObject(i)
                Track.fromJson(trackJson, this@loadTracks)?.let { track: Track ->
                    if (canReadUri(track.uri)) {
                        add(track)
                    } else {
                        Log.w("AppHelpers", "Permission lost for saved track: ${track.uri}")
                    }
                }
            }
        }
    } catch (t: Throwable) {
        Log.e("AppHelpers", "Failed to parse stored tracks JSON.", t)
        emptyList()
    }
}

fun Context.savePlaylists(playlists: List<Playlist>) {
    val jsonArray = JSONArray()
    playlists.forEach { playlist -> jsonArray.put(playlist.toJson()) }
    getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .edit().putString(PREF_PLAYLISTS_JSON, jsonArray.toString()).apply()
    Log.d("AppHelpers", "Saved ${playlists.size} playlists")
}

fun Context.loadPlaylists(): List<Playlist> {
    val jsonString = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .getString(PREF_PLAYLISTS_JSON, null) ?: return emptyList()

    return try {
        val jsonArray = JSONArray(jsonString)
        buildList {
            for (i in 0 until jsonArray.length()) {
                val playlistJson = jsonArray.getJSONObject(i)
                add(Playlist.fromJson(playlistJson))
            }
        }
    } catch (e: Exception) {
        Log.e("AppHelpers", "Failed to parse stored playlists", e)
        emptyList()
    }
}

// Save the state of the active lists
fun Context.saveActiveListsState(activeLists: List<LoadedListInfo>, currentDisplayIndex: Int) {
    val savedLists = activeLists.map { listInfo ->
        SavedActiveList(
            name = listInfo.name,
            isMinimized = listInfo.isMinimized,
            associatedPlaylistId = listInfo.associatedPlaylistId,
            trackUris = listInfo.tracks.map { it.uri.toString() } // Save URIs as strings
        ).toJson()
    }
    val jsonArray = JSONArray(savedLists)
    getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .edit()
        .putString(PREF_ACTIVE_LISTS_JSON, jsonArray.toString())
        .putInt(PREF_ACTIVE_LIST_INDEX, currentDisplayIndex)
        .apply()
    Log.d("AppHelpers", "Saved active lists state (${activeLists.size} lists, current index $currentDisplayIndex)")
}

// Load the state of the active lists
fun Context.loadActiveListsState(allSavedTracks: List<Track>): Pair<List<LoadedListInfo>, Int> {
    val jsonString = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .getString(PREF_ACTIVE_LISTS_JSON, null)
    val savedIndex = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .getInt(PREF_ACTIVE_LIST_INDEX, 0)

    if (jsonString == null) {
        Log.d("AppHelpers", "No saved active lists state found.")
        return Pair(emptyList(), 0)
    }

    try {
        val jsonArray = JSONArray(jsonString)
        val loadedLists = mutableListOf<LoadedListInfo>()
        val allTracksMap = allSavedTracks.associateBy { it.uri } // Map URIs to Tracks for quick lookup

        for (i in 0 until jsonArray.length()) {
            val savedListJson = jsonArray.getJSONObject(i)
            val savedList = SavedActiveList.fromJson(savedListJson)

            // Reconstruct the track list by looking up URIs in allSavedTracks
            val tracks = savedList.trackUris.mapNotNull { uriString ->
                try {
                    allTracksMap[Uri.parse(uriString)]
                } catch (e: Exception) {
                    Log.w("AppHelpers", "Failed to parse URI $uriString while loading active lists", e)
                    null
                }
            }.toMutableList() // Keep it mutable

            loadedLists.add(LoadedListInfo(
                name = savedList.name,
                tracks = tracks,
                isMinimized = savedList.isMinimized,
                associatedPlaylistId = savedList.associatedPlaylistId
            ))
        }
        Log.d("AppHelpers", "Loaded ${loadedLists.size} active lists state, saved index $savedIndex")
        // Ensure savedIndex is valid for the loaded lists
        val finalIndex = savedIndex.coerceIn(0, (loadedLists.size - 1).coerceAtLeast(0)) // Ensure index isn't negative if list is empty
        return Pair(loadedLists, finalIndex)
    } catch (e: Exception) {
        Log.e("AppHelpers", "Failed to parse saved active lists state", e)
        return Pair(emptyList(), 0)
    }
}



// NOTE: toAudioTracks is NOT in this file, it will be in MainActivity.

/* ------------ General Helpers (As extension functions) ------------ */

fun Context.getUriLabel(uri: Uri): String {
    return try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx: Int = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nIdx != -1) c.getString(nIdx) else uri.lastPathSegment
            } else uri.lastPathSegment
        } ?: uri.lastPathSegment ?: "Unknown"
    } catch (e: Exception) {
        Log.w("AppHelpers", "Label fail: $uri", e)
        uri.lastPathSegment ?: "Unknown"
    }
}

fun Context.canReadUri(uri: Uri): Boolean {
    val hasPersistedPermission: Boolean = contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    if (hasPersistedPermission) return true
    return try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.close()
        true
    } catch (e: SecurityException) { false }
    catch (e: Exception) { false }
}