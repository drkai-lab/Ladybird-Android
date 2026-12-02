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
import android.widget.LinearLayout
import android.widget.ProgressBar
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

    // Shuffle / loop modes, persisted across visits and pushed to
    // the playback service both when playback starts and when they
    // are toggled mid-playback.
    private var shuffleOn = false
    private var loopMode = MediaPlaybackService.LOOP_OFF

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
            showTrackActions(position, viewTracks[position])
            true
        }
        binding.playlistSelectButton.setOnClickListener { showPlaylistChooser() }
        binding.playlistNewButton.setOnClickListener { showNewPlaylistDialog() }

        val modePrefs = getSharedPreferences("playback_modes", MODE_PRIVATE)
        shuffleOn = modePrefs.getBoolean("shuffle", false)
        loopMode = modePrefs.getInt("loop", MediaPlaybackService.LOOP_OFF)
        updateModeButtons()
        binding.shuffleButton.setOnClickListener {
            shuffleOn = !shuffleOn
            modePrefs.edit().putBoolean("shuffle", shuffleOn).apply()
            updateModeButtons()
            pushModesToService()
        }
        binding.loopButton.setOnClickListener {
            loopMode = (loopMode + 1) % 3
            modePrefs.edit().putInt("loop", loopMode).apply()
            updateModeButtons()
            pushModesToService()
        }
        reload()
        // Live download progress at the top of this screen; the
        // listener fires immediately with the current states.
        MusicDownloader.addProgressListener(downloadListener)
    }

    override fun onDestroy() {
        MusicDownloader.removeProgressListener(downloadListener)
        super.onDestroy()
    }

    /** Whether the last rendered states included an active download;
     *  when one finishes, the track list below is stale. */
    private var hadActiveDownload = false

    private val downloadListener: (List<MusicDownloader.DownloadState>) -> Unit =
        { states -> runOnUiThread { renderDownloads(states) } }

    /**
     * Render the download states into the box at the top: for each
     * active download a label, a progress bar and a detail line
     * (percent · speed · ETA). A failed download stays as a red
     * error row until tapped away — its outcome is never carried
     * by a Toast alone.
     */
    private fun renderDownloads(states: List<MusicDownloader.DownloadState>) {
        val box = binding.downloadsBox
        box.removeAllViews()
        box.visibility = if (states.isEmpty()) View.GONE else View.VISIBLE
        val density = resources.displayMetrics.density
        for (state in states) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (4 * density).toInt(), 0, (8 * density).toInt())
            }
            row.addView(TextView(this).apply {
                text = state.label
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            if (state.error != null) {
                row.addView(TextView(this).apply {
                    text = "ダウンロード失敗: ${state.error}（タップで消す）"
                    setTextColor(ContextCompat.getColor(context, android.R.color.holo_red_dark))
                })
                row.setOnClickListener { MusicDownloader.dismissDownloadState(state.id) }
            } else {
                row.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                    max = 100
                    isIndeterminate = state.percent == null
                    progress = state.percent?.toInt() ?: 0
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = (4 * density).toInt() }
                })
                val detail = listOfNotNull(
                    state.percent?.let { "${it.toInt()}%" },
                    state.speedText,
                    state.etaSeconds?.let { eta ->
                        if (eta < 60) "残り約${eta}秒" else "残り約${eta / 60}分"
                    }
                ).joinToString(" · ")
                row.addView(TextView(this).apply {
                    text = detail.ifEmpty { "ダウンロード中…" }
                })
            }
            box.addView(row)
        }
        val hasActive = states.any { it.error == null }
        if (hadActiveDownload && !hasActive) reload()
        hadActiveDownload = hasActive
    }

    override fun onResume() {
        super.onResume()
        library = MusicLibrary(this)
        reload()
    }

    private fun reload() {
        // The library snapshots its file at construction; without a
        // refresh, a download that finished while this screen was
        // open would never appear in the list.
        library.refresh()
        viewTracks = currentPlaylist?.let { library.playlistTracks(it) } ?: library.tracks()
        binding.playlistCurrentLabel.text =
            currentPlaylist?.let { "プレイリスト: $it (${viewTracks.size}曲)" }
                ?: "ダウンロード済み (${viewTracks.size}曲)"
        adapter.notifyDataSetChanged()
    }

    private fun updateModeButtons() {
        binding.shuffleButton.text = if (shuffleOn) "シャッフル: ON" else "シャッフル: OFF"
        binding.loopButton.text = when (loopMode) {
            MediaPlaybackService.LOOP_ALL -> "ループ: 全曲"
            MediaPlaybackService.LOOP_ONE -> "ループ: 1曲"
            else -> "ループ: なし"
        }
    }

    /** Mode changes apply to music that is already playing, too. */
    private fun pushModesToService() {
        if (!MediaPlaybackService.localPlaybackActive) return
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_SET_MODES
            putExtra(MediaPlaybackService.EXTRA_SHUFFLE, shuffleOn)
            putExtra(MediaPlaybackService.EXTRA_LOOP, loopMode)
        }
        startService(intent)
    }

    private fun playFrom(position: Int) {
        if (viewTracks.isEmpty()) return
        val intent = Intent(this, MediaPlaybackService::class.java).apply {
            action = MediaPlaybackService.ACTION_PLAY_LOCAL
            putExtra(
                MediaPlaybackService.EXTRA_PATHS,
                viewTracks.map { library.fileFor(it).absolutePath }.toTypedArray()
            )
            putExtra(
                MediaPlaybackService.EXTRA_TITLES,
                viewTracks.map { it.title }.toTypedArray()
            )
            putExtra(
                MediaPlaybackService.EXTRA_ARTISTS,
                viewTracks.map { it.uploader }.toTypedArray()
            )
            putExtra(MediaPlaybackService.EXTRA_INDEX, position)
            putExtra(MediaPlaybackService.EXTRA_SHUFFLE, shuffleOn)
            putExtra(MediaPlaybackService.EXTRA_LOOP, loopMode)
        }
        ContextCompat.startForegroundService(this, intent)
        Toast.makeText(this, "再生: ${viewTracks[position].title}", Toast.LENGTH_SHORT).show()
    }

    private fun showTrackActions(position: Int, track: MusicLibrary.Track) {
        val actions = mutableListOf("プレイリストに追加")
        if (currentPlaylist != null) {
            if (position > 0) actions.add("上へ移動")
            if (position < viewTracks.size - 1) actions.add("下へ移動")
            actions.add("このプレイリストから外す")
        }
        actions.add("ファイルごと削除")
        AlertDialog.Builder(this)
            .setTitle(track.title)
            .setItems(actions.toTypedArray()) { _, which ->
                when (actions[which]) {
                    "プレイリストに追加" -> showAddToPlaylist(track)
                    "上へ移動" -> {
                        library.moveInPlaylist(currentPlaylist!!, position, position - 1)
                        reload()
                    }
                    "下へ移動" -> {
                        library.moveInPlaylist(currentPlaylist!!, position, position + 1)
                        reload()
                    }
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
