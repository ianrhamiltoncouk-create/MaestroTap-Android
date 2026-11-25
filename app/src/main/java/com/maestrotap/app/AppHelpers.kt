package com.maestrotap.app

import android.content.Context // Import Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log // Import Log
import org.json.JSONArray
import org.json.JSONObject

/* ------------ Model ------------ */
data class Track(
    var uri: Uri,
    var title: String = "Track",
    var startMs: Long = 0,
    var endMs: Long? = null,
    var isLooping: Boolean = false,
    var runThrough: Boolean = false,
    var durationMs: Long = 0, // Keep duration here
    var pauseAndHold: Boolean = false,
    var volume: Float = 1.0f,
    var isSelected: Boolean = false,
    var pairedSfxUri: String? = null,
    var pairedSfxName: String? = null,
    var pairedSfxUris: MutableList<String> = mutableListOf(),
    var pairedSfxNames: MutableList<String> = mutableListOf(),
    var pairedSfxVolumes: MutableList<Float> = mutableListOf(),
    var cameraCommand: Int = 0, // 0: None, 1: ON, 2: OFF
    var cameraTargetId: Int = 0, // 0: Broadcast, 1-N: Specific Camera
    var linkNext: Boolean = false, // Link to trigger the next track simultaneously
    var linkDelayMs: Long = 0, // Delay in ms before triggering the next track
    val id: String = java.util.UUID.randomUUID().toString()
) {
    fun toJson(): JSONObject {
        return JSONObject().apply {
            put("id", id)
            put("uri", uri.toString())
            put("title", title)
            put("startMs", startMs)
            putOpt("endMs", endMs)
            put("isLooping", isLooping)
            put("runThrough", runThrough)
            put("durationMs", durationMs) // Save duration
            put("pauseAndHold", pauseAndHold)
            put("volume", volume)
            putOpt("pairedSfxUri", pairedSfxUri)
            putOpt("pairedSfxName", pairedSfxName)
            put("pairedSfxUris", JSONArray(pairedSfxUris))
            put("pairedSfxNames", JSONArray(pairedSfxNames))
            put("pairedSfxVolumes", JSONArray(pairedSfxVolumes))
            put("cameraCommand", cameraCommand)
            put("cameraTargetId", cameraTargetId)
            put("linkNext", linkNext)
            put("linkDelayMs", linkDelayMs)
        }
    }

    companion object {
        fun fromJson(json: JSONObject, context: Context): Track? {
            return try {
                val uriStr = json.getString("uri")
                val uri = Uri.parse(uriStr)
                
                val sfxUris = mutableListOf<String>()
                if (json.has("pairedSfxUris")) {
                    val arr = json.getJSONArray("pairedSfxUris")
                    for (i in 0 until arr.length()) sfxUris.add(arr.getString(i))
                }
                val sfxNames = mutableListOf<String>()
                if (json.has("pairedSfxNames")) {
                    val arr = json.getJSONArray("pairedSfxNames")
                    for (i in 0 until arr.length()) sfxNames.add(arr.getString(i))
                }
                val sfxVolumes = mutableListOf<Float>()
                if (json.has("pairedSfxVolumes")) {
                    val arr = json.getJSONArray("pairedSfxVolumes")
                    for (i in 0 until arr.length()) sfxVolumes.add(arr.optDouble(i, 1.0).toFloat())
                }
                // Backwards compatibility: fill with 1.0 if volumes list is shorter than URIs
                while (sfxVolumes.size < sfxUris.size) sfxVolumes.add(1.0f)

                Track(
                    uri = uri,
                    // JSONObject evaluates function arguments eagerly. Passing
                    // getUriLabel(uri) as optString's default queried the URI even
                    // when a saved title existed; stale grants on Android 9 then
                    // caused the entire track to be discarded by the catch below.
                    title = json.optString("title").takeIf { it.isNotBlank() }
                        ?: context.getUriLabel(uri),
                    startMs = json.optLong("startMs", 0),
                    endMs = if (json.has("endMs")) json.getLong("endMs") else null,
                    isLooping = json.optBoolean("isLooping", false),
                    runThrough = json.optBoolean("runThrough", false),
                    durationMs = json.optLong("durationMs", 0),
                    pauseAndHold = json.optBoolean("pauseAndHold", false),
                    volume = json.optDouble("volume", 1.0).toFloat(),
                    pairedSfxUri = if (json.has("pairedSfxUri")) json.getString("pairedSfxUri") else null,
                    pairedSfxName = if (json.has("pairedSfxName")) json.getString("pairedSfxName") else null,
                    pairedSfxUris = sfxUris,
                    pairedSfxNames = sfxNames,
                    pairedSfxVolumes = sfxVolumes,
                    cameraCommand = json.optInt("cameraCommand", 0),
                    cameraTargetId = json.optInt("cameraTargetId", 0),
                    linkNext = json.optBoolean("linkNext", false),
                    linkDelayMs = json.optLong("linkDelayMs", 0),
                    id = json.optString("id", java.util.UUID.randomUUID().toString())
                )
            } catch (e: Exception) {
                null
            }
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
fun Context.saveTracks(tracks: List<Track>, sync: Boolean = false) {
    val jsonArray = JSONArray()
    // Filter out potential nulls just in case, though Track itself shouldn't be null
    tracks.filterNotNull().forEach { track -> jsonArray.put(track.toJson()) }
    val editor = getSharedPreferences(PREF, Context.MODE_PRIVATE)
        .edit().putString(PREF_TRACKS_JSON, jsonArray.toString())
    
    if (sync) editor.commit() else editor.apply()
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
                    add(track)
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

/* ------------ Smart Track Resolution & Auto-Healing ------------ */

fun getUriFileName(uri: Uri): String? {
    if (uri.scheme == "maestrotap") return null
    val path = uri.path ?: uri.toString()
    val unescaped = Uri.decode(path)
    val name = unescaped.substringAfterLast('/').substringAfterLast('%')
    return if (name.isNotBlank()) name.trim().lowercase() else null
}

fun List<Track>.findTrackForUri(targetUri: Uri): Track? {
    if (targetUri.scheme == "maestrotap") {
        return Track(uri = targetUri, title = targetUri.toString())
    }
    // 1. Try exact URI match
    firstOrNull { it.uri == targetUri }?.let { return it }

    // 2. Try fallback match by filename / last path segment
    val targetFileName = getUriFileName(targetUri) ?: return null
    return firstOrNull { getUriFileName(it.uri) == targetFileName }
}

fun Playlist.resolveTracks(allSavedTracks: List<Track>, onHealNeeded: (() -> Unit)? = null): List<Track> {
    var didHeal = false
    val resolved = mutableListOf<Track>()

    for (i in 0 until trackUris.size) {
        val uri = trackUris[i]
        if (uri.scheme == "maestrotap") {
            resolved.add(Track(uri = uri, title = uri.toString()))
            continue
        }
        val match = allSavedTracks.findTrackForUri(uri)
        if (match != null) {
            resolved.add(match)
            if (match.uri != uri) {
                trackUris[i] = match.uri
                didHeal = true
            }
        }
    }
    if (didHeal && onHealNeeded != null) {
        onHealNeeded()
    }
    return resolved
}

// Save the state of the active lists
fun Context.saveActiveListsState(activeLists: List<LoadedListInfo>, currentDisplayIndex: Int) {
    val savedLists = activeLists.map { listInfo ->
        SavedActiveList(
            name = listInfo.name,
            isMinimized = listInfo.isMinimized,
            associatedPlaylistId = listInfo.associatedPlaylistId,
            trackIds = listInfo.tracks.map { it.id },
            trackUris = listInfo.tracks.map { it.uri.toString() } // Save URIs as fallback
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
        val allTracksMapById = allSavedTracks.associateBy { it.id } // Map IDs to Tracks for quick lookup

        for (i in 0 until jsonArray.length()) {
            val savedListJson = jsonArray.getJSONObject(i)
            val savedList = SavedActiveList.fromJson(savedListJson)

            // Reconstruct the track list by looking up IDs first, then falling back to URIs/names
            val tracks = if (savedList.trackIds.isNotEmpty()) {
                savedList.trackIds.mapNotNull { id ->
                    allTracksMapById[id]
                }.toMutableList()
            } else {
                savedList.trackUris.mapNotNull { uriString ->
                    try {
                        allSavedTracks.findTrackForUri(Uri.parse(uriString))
                    } catch (e: Exception) {
                        Log.w("AppHelpers", "Failed to parse URI $uriString while loading active lists", e)
                        null
                    }
                }.toMutableList()
            }

            loadedLists.add(LoadedListInfo(
                name = savedList.name,
                tracks = tracks,
                isMinimized = savedList.isMinimized,
                associatedPlaylistId = savedList.associatedPlaylistId
            ))
        }
        Log.d("AppHelpers", "Loaded ${loadedLists.size} active lists state, saved index $savedIndex")
        // Ensure savedIndex is valid for the loaded lists
        val finalIndex = savedIndex.coerceIn(0, (loadedLists.size - 1).coerceAtLeast(0))
        return Pair(loadedLists, finalIndex)
    } catch (e: Exception) {
        Log.e("AppHelpers", "Failed to parse saved active lists state", e)
        return Pair(emptyList(), 0)
    }
}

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
    if (uri.scheme == "maestrotap") return true
    val uriString = uri.toString()
    val uriPath = uri.path ?: ""
    val hasPersistedPermission: Boolean = contentResolver.persistedUriPermissions.any {
        it.isReadPermission && (it.uri == uri || (it.uri.path != null && uriPath.contains(it.uri.path!!)))
    }
    if (hasPersistedPermission) return true
    return try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { true } ?: false
    } catch (e: SecurityException) { false }
    catch (e: Exception) { false }
}
