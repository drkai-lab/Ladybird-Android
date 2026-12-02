/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.ladybird.android.databinding.PlaylistActivityBinding

/**
 * Offline music playlist manager.
 *
 * Shows the tracks downloaded with yt-dlp (MusicLibrary) and the user's
 * playlists. Tapping a track plays it — and the rest of the current
 * list after it — through MediaPlaybackService, so playback continues
 * in the background with notification controls. Long-pressing a track
 * manages playlist membership and deletion.
 */
class PlaylistActivity : AppCompatActivity() {

    private lateinit var binding: PlaylistActivityBinding
    private lateinit var library: MusicLibrary
    private var currentPlaylist: String? = null
    private var viewTracks: List<MusicLibrary.Track> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = viewTracks.size
        override fun getItem(position: Int) = viewTracks[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: layoutInflater.inflate(
                android.R.layout.simple_list_item_2, parent, false
            )
            val track = viewTracks[position]
            view.findViewById<TextView>(android.R.id.text1).text = track.title
            val minutes = track.durationSec / 60
            val seconds = track.durationSec % 60
            view.findViewById<TextView>(android.R.id.text2).text =
                listOf(track.uploader, "%d:%02d".format(minutes, seconds))
                    .filter { it.isNotBlank() && it != "0:00" }
                    .joinToString(" · ")
            return view
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = PlaylistActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        // This screen draws edge-to-edge like the main one, but
        // never offset its content for the system bars, so the top
        // button row ended up buried under the status bar. Add the
        // bar insets on top of the layout's own padding (the main
        // screen does the same on its root).
        val baseLeft = binding.root.paddingLeft
        val baseTop = binding.root.paddingTop
        val baseRight = binding.root.paddingRight
        val baseBottom = binding.root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(
                baseLeft + bars.left, baseTop + bars.top,
                baseRight + bars.right, baseBottom + bars.bottom
            )
            insets
        }
        library = MusicLibrary(this)

        binding.trackList.adapter = adapter
        binding.trackList.setOnItemClickListener { _, _, position, _ -> playFrom(position) }
        binding.trackList.setOnItemLongClickListener { _, _, position, _ ->
            showTrackActions(viewTracks[position])
            true
        }
        binding.playlistSelectButton.setOnClickListener { showPlaylistChooser() }
        binding.playlistNewButton.setOnClickListener { showNewPlaylistDialog() }
        reload()
    }

    override fun onResume() {
        super.onResume()
        library = MusicLibrary(this)
        reload()
    }

    private fun reload() {
        viewTracks = currentPlaylist?.let { library.playlistTracks(it) } ?: library.tracks()
        binding.playlistCurrentLabel.text =
            currentPlaylist?.let { "プレイリスト: $it (${viewTracks.size}曲)" }
                ?: "ダウンロード済み (${viewTracks.size}曲)"
        adapter.notifyDataSetChanged()
    }

    private fun playFrom(position: Int) {
        val slice = viewTracks.drop(position)
        if (slice.isEmpty()) return
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_PLAY_LOCAL
            putExtra(
                MediaPlaybackService.EXTRA_PATHS,
                slice.map { library.fileFor(it).absolutePath }.toTypedArray()
            )
            putExtra(
                MediaPlaybackService.EXTRA_TITLES,
                slice.map { it.title }.toTypedArray()
            )
            putExtra(
                MediaPlaybackService.EXTRA_ARTISTS,
                slice.map { it.uploader }.toTypedArray()
            )
            putExtra(MediaPlaybackService.EXTRA_INDEX, 0)
        }
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "再生: ${slice.first().title}", Toast.LENGTH_SHORT).show()
    }

    private fun showTrackActions(track: MusicLibrary.Track) {
        val actions = mutableListOf("プレイリストに追加")
        if (currentPlaylist != null) actions.add("このプレイリストから外す")
        actions.add("ファイルごと削除")
        AlertDialog.Builder(this)
            .setTitle(track.title)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "プレイリストに追加" -> showAddToPlaylist(track)
                    "このプレイリストから外す" -> {
                        library.removeFromPlaylist(currentPlaylist!!, track.id)
                        reload()
                    }
                    "ファイルごと削除" -> {
                        library.deleteTrack(track.id)
                        reload()
                    }
                }
            }
            .show()
    }

    private fun showAddToPlaylist(track: MusicLibrary.Track) {
        val playlists = library.playlists()
        if (playlists.isEmpty()) {
            Toast.makeText(this, "プレイリストがありません。先に作成してください", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("追加先のプレイリスト")
            .setItems(playlists.map { it.name }.toTypedArray()) { _, which ->
                library.addToPlaylist(playlists[which].name, track.id)
                Toast.makeText(this, "追加しました: ${playlists[which].name}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showPlaylistChooser() {
        val playlists = library.playlists()
        val labels = listOf("ダウンロード済み（すべて）") + playlists.map { it.name }
        val builder = AlertDialog.Builder(this)
            .setTitle("表示するプレイリスト")
            .setItems(labels.toTypedArray()) { _, which ->
                currentPlaylist = if (which == 0) null else playlists[which - 1].name
                reload()
            }
        if (playlists.isNotEmpty()) {
            builder.setNeutralButton("プレイリストを削除") { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle("削除するプレイリスト")
                    .setItems(playlists.map { it.name }.toTypedArray()) { _, which ->
                        val name = playlists[which].name
                        library.deletePlaylist(name)
                        if (currentPlaylist == name) currentPlaylist = null
                        reload()
                    }
                    .show()
            }
        }
        builder.show()
    }

    private fun showNewPlaylistDialog() {
        val input = EditText(this)
        input.hint = "プレイリスト名"
        AlertDialog.Builder(this)
            .setTitle("新規プレイリスト")
            .setView(input)
            .setPositiveButton("作成") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    library.createPlaylist(name)
                    currentPlaylist = name
                    reload()
                }
            }
            .setNegativeButton("キャンセル", null)
            .show()
    }
}
