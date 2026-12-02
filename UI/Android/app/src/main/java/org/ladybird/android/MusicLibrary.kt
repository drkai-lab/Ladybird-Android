/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Offline music library: tracks downloaded with yt-dlp live as audio
 * files in filesDir/music, and this class keeps their metadata plus
 * user playlists in a small JSON document next to them.
 */
class MusicLibrary(context: Context) {

    data class Track(
        val id: String,
        val title: String,
        val uploader: String,
        val sourceUrl: String,
        val fileName: String,
        val durationSec: Int
    )

    data class Playlist(
        val name: String,
        val trackIds: MutableList<String>
    )

    val dir: File = File(context.filesDir, "music").apply { mkdirs() }
    private val metaFile = File(dir, "library.json")
    private val lock = Any()
    private val trackList = mutableListOf<Track>()
    private val playlistList = mutableListOf<Playlist>()

    init {
        load()
    }

    fun tracks(): List<Track> = synchronized(lock) { trackList.toList() }

    fun track(id: String): Track? = synchronized(lock) { trackList.firstOrNull { it.id == id } }

    fun fileFor(track: Track): File = File(dir, track.fileName)

    fun addTrack(track: Track) = synchronized(lock) {
        // Another instance (the playlist screen) may have edited
        // playlists since this instance was created; re-read first
        // so saving does not clobber those edits.
        load()
        trackList.removeAll { it.id == track.id }
        trackList.add(track)
        saveLocked()
    }

    /** Re-read the library file. Instances snapshot the file at
     *  construction, so a screen that stays open while a download
     *  finishes elsewhere must refresh to see the new track. */
    fun refresh() = load()

    fun deleteTrack(id: String) = synchronized(lock) {
        val track = trackList.firstOrNull { it.id == id } ?: return@synchronized
        File(dir, track.fileName).delete()
        trackList.remove(track)
        for (playlist in playlistList) playlist.trackIds.removeAll { it == id }
        saveLocked()
    }

    fun playlists(): List<Playlist> = synchronized(lock) {
        playlistList.map { Playlist(it.name, it.trackIds.toMutableList()) }
    }

    fun createPlaylist(name: String) = synchronized(lock) {
        if (playlistList.none { it.name == name }) {
            playlistList.add(Playlist(name, mutableListOf()))
            saveLocked()
        }
    }

    fun deletePlaylist(name: String) = synchronized(lock) {
        playlistList.removeAll { it.name == name }
        saveLocked()
    }

    fun addToPlaylist(name: String, trackId: String) = synchronized(lock) {
        val playlist = playlistList.firstOrNull { it.name == name } ?: return@synchronized
        if (trackId !in playlist.trackIds) {
            playlist.trackIds.add(trackId)
            saveLocked()
        }
    }

    fun removeFromPlaylist(name: String, trackId: String) = synchronized(lock) {
        val playlist = playlistList.firstOrNull { it.name == name } ?: return@synchronized
        playlist.trackIds.removeAll { it == trackId }
        saveLocked()
    }

    /** Move a track within a playlist (reorder). */
    fun moveInPlaylist(name: String, fromIndex: Int, toIndex: Int) = synchronized(lock) {
        val playlist = playlistList.firstOrNull { it.name == name } ?: return@synchronized
        if (fromIndex !in playlist.trackIds.indices || toIndex !in playlist.trackIds.indices) {
            return@synchronized
        }
        val id = playlist.trackIds.removeAt(fromIndex)
        playlist.trackIds.add(toIndex, id)
        saveLocked()
    }

    fun playlistTracks(name: String): List<Track> = synchronized(lock) {
        val playlist = playlistList.firstOrNull { it.name == name } ?: return@synchronized emptyList()
        playlist.trackIds.mapNotNull { id -> trackList.firstOrNull { it.id == id } }
    }

    private fun load() = synchronized(lock) {
        trackList.clear()
        playlistList.clear()
        if (!metaFile.exists()) return@synchronized
        try {
            val root = JSONObject(metaFile.readText())
            val tracksJson = root.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until tracksJson.length()) {
                val obj = tracksJson.getJSONObject(i)
                trackList.add(
                    Track(
                        id = obj.getString("id"),
                        title = obj.optString("title"),
                        uploader = obj.optString("uploader"),
                        sourceUrl = obj.optString("sourceUrl"),
                        fileName = obj.getString("fileName"),
                        durationSec = obj.optInt("durationSec")
                    )
                )
            }
            val playlistsJson = root.optJSONArray("playlists") ?: JSONArray()
            for (i in 0 until playlistsJson.length()) {
                val obj = playlistsJson.getJSONObject(i)
                val ids = obj.optJSONArray("trackIds") ?: JSONArray()
                playlistList.add(
                    Playlist(
                        obj.getString("name"),
                        MutableList(ids.length()) { ids.getString(it) }
                    )
                )
            }
        } catch (e: Exception) {
            // A corrupt library file must not take the browser down;
            // start empty and let new downloads rebuild it.
            trackList.clear()
            playlistList.clear()
        }
    }

    private fun saveLocked() {
        val root = JSONObject()
        root.put("tracks", JSONArray().apply {
            for (track in trackList) {
                put(JSONObject().apply {
                    put("id", track.id)
                    put("title", track.title)
                    put("uploader", track.uploader)
                    put("sourceUrl", track.sourceUrl)
                    put("fileName", track.fileName)
                    put("durationSec", track.durationSec)
                })
            }
        })
        root.put("playlists", JSONArray().apply {
            for (playlist in playlistList) {
                put(JSONObject().apply {
                    put("name", playlist.name)
                    put("trackIds", JSONArray(playlist.trackIds))
                })
            }
        })
        metaFile.writeText(root.toString())
    }
}
