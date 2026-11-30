package com.simplemusic.app

import android.app.AlertDialog
import android.content.ComponentName
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private lateinit var list: ListView
    private lateinit var txtEmpty: TextView
    private lateinit var txtCount: TextView
    private lateinit var txtTitle: TextView
    private lateinit var txtArtist: TextView
    private lateinit var txtPos: TextView
    private lateinit var txtDur: TextView
    private lateinit var seek: SeekBar
    private lateinit var btnPlay: ImageButton
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnRepeat: ImageButton

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var tracks: List<Track> = emptyList()
    private var currentId: String? = null
    private var pendingViewUri: Uri? = null
    private var userSeeking = false

    private val adapter = TrackAdapter()
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private val pickFolder =
        registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                runCatching {
                    contentResolver.takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
                    )
                }
                Library.setTree(this, uri)
                rescan()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        list = findViewById(R.id.list)
        txtEmpty = findViewById(R.id.txtEmpty)
        txtCount = findViewById(R.id.txtCount)
        txtTitle = findViewById(R.id.txtTitle)
        txtArtist = findViewById(R.id.txtArtist)
        txtPos = findViewById(R.id.txtPos)
        txtDur = findViewById(R.id.txtDur)
        seek = findViewById(R.id.seek)
        btnPlay = findViewById(R.id.btnPlay)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnRepeat = findViewById(R.id.btnRepeat)
        txtTitle.isSelected = true // マーキー表示

        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ -> playAt(position) }

        findViewById<View>(R.id.btnFolder).setOnClickListener { pickFolder.launch(Library.getTree(this)) }
        findViewById<View>(R.id.btnExt).setOnClickListener { showExtDialog() }
        findViewById<View>(R.id.btnPrev).setOnClickListener { controller?.seekToPrevious() }
        findViewById<View>(R.id.btnNext).setOnClickListener { controller?.seekToNext() }
        btnPlay.setOnClickListener {
            val c = controller ?: return@setOnClickListener
            when {
                c.isPlaying -> c.pause()
                c.mediaItemCount == 0 -> if (tracks.isNotEmpty()) playAt(0)
                else -> {
                    if (c.playbackState == Player.STATE_IDLE) c.prepare()
                    if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
                    c.play()
                }
            }
        }
        btnShuffle.setOnClickListener {
            controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled }
        }
        btnRepeat.setOnClickListener {
            controller?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) txtPos.text = formatTime(progress.toLong())
            }
            override fun onStartTrackingTouch(sb: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                controller?.seekTo(sb.progress.toLong())
            }
        })

        if (savedInstanceState == null) handleViewIntent(intent)
        rescan()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleViewIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener
            controller = c
            c.addListener(playerListener)
            playPendingViewUri()
            updateUi()
        }, MoreExecutors.directExecutor())
        handler.post(ticker)
    }

    override fun onStop() {
        handler.removeCallbacks(ticker)
        controller?.removeListener(playerListener)
        controller = null
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controllerFuture = null
        super.onStop()
    }

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = updateUi()
    }

    // ---- 再生 ----

    private fun Track.toMediaItem(): MediaItem =
        MediaItem.Builder()
            .setMediaId(uri.toString())
            .setUri(uri)
            .setMediaMetadata(MediaMetadata.Builder().setTitle(title).build())
            .build()

    private fun playAt(index: Int) {
        val c = controller ?: return
        c.setMediaItems(tracks.map { it.toMediaItem() }, index, 0L)
        c.prepare()
        c.play()
    }

    /** ファイルマネージャー等から「開く」で渡された曲を再生 */
    private fun handleViewIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW && intent.data != null) {
            pendingViewUri = intent.data
            playPendingViewUri()
        }
    }

    private fun playPendingViewUri() {
        val uri = pendingViewUri ?: return
        val c = controller ?: return
        pendingViewUri = null
        val name = runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { if (it.moveToFirst()) it.getString(0) else null }
        }.getOrNull() ?: uri.lastPathSegment ?: uri.toString()
        c.setMediaItem(Track(uri, name.substringBeforeLast('.'), "").toMediaItem())
        c.prepare()
        c.play()
    }

    // ---- ライブラリ ----

    private fun rescan() {
        val tree = Library.getTree(this)
        if (tree == null) {
            tracks = emptyList()
            refreshList()
            return
        }
        txtCount.setText(R.string.scanning)
        val exts = Library.parseExts(Library.getExtText(this))
        lifecycleScope.launch {
            tracks = withContext(Dispatchers.IO) { Library.scan(applicationContext, tree, exts) }
            refreshList()
        }
    }

    private fun refreshList() {
        adapter.notifyDataSetChanged()
        txtEmpty.visibility = if (tracks.isEmpty()) View.VISIBLE else View.GONE
        txtCount.text = if (Library.getTree(this) == null) "" else getString(R.string.track_count, tracks.size)
    }

    private fun showExtDialog() {
        val pad = (20 * resources.displayMetrics.density).toInt()
        val edit = EditText(this).apply {
            setText(Library.getExtText(this@MainActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val box = FrameLayout(this).apply {
            setPadding(pad, pad / 2, pad, 0)
            addView(edit)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.ext_dialog_title)
            .setView(box)
            .setPositiveButton(R.string.ok) { _, _ ->
                val exts = Library.parseExts(edit.text.toString())
                Library.setExtText(this, exts.joinToString(","))
                rescan()
            }
            .setNeutralButton(R.string.reset) { _, _ ->
                Library.setExtText(this, Library.DEFAULT_EXTS)
                rescan()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---- 画面更新 ----

    private fun updateUi() {
        val c = controller ?: return
        btnPlay.setImageResource(if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        btnShuffle.alpha = if (c.shuffleModeEnabled) 1f else 0.35f
        btnRepeat.alpha = if (c.repeatMode == Player.REPEAT_MODE_OFF) 0.35f else 1f
        btnRepeat.setImageResource(
            if (c.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat
        )

        val item = c.currentMediaItem
        val meta = c.mediaMetadata
        txtTitle.text = meta.title ?: item?.mediaMetadata?.title ?: getString(R.string.not_playing)
        txtArtist.text = listOfNotNull(meta.artist, meta.albumTitle).joinToString(" - ")

        val id = item?.mediaId
        if (id != currentId) {
            currentId = id
            adapter.notifyDataSetChanged()
            val idx = tracks.indexOfFirst { it.uri.toString() == id }
            if (idx >= 0 && (idx < list.firstVisiblePosition || idx > list.lastVisiblePosition)) {
                list.setSelection(idx)
            }
        }
        updateProgress()
    }

    private fun updateProgress() {
        val c = controller ?: return
        val dur = c.duration.takeIf { it > 0 } ?: 0L
        seek.max = dur.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        txtDur.text = formatTime(dur)
        if (!userSeeking) {
            seek.progress = c.currentPosition.coerceIn(0L, dur).toInt()
            txtPos.text = formatTime(c.currentPosition.coerceAtLeast(0L))
        }
    }

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(s / 60, s % 60)
    }

    private inner class TrackAdapter : BaseAdapter() {
        override fun getCount() = tracks.size
        override fun getItem(position: Int) = tracks[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView
                ?: layoutInflater.inflate(android.R.layout.simple_list_item_2, parent, false)
            val t = tracks[position]
            val t1 = v.findViewById<TextView>(android.R.id.text1)
            val t2 = v.findViewById<TextView>(android.R.id.text2)
            t1.text = t.title
            t1.setSingleLine(true)
            t2.text = t.folder
            t2.setSingleLine(true)
            val playing = t.uri.toString() == currentId
            t1.setTypeface(null, if (playing) Typeface.BOLD else Typeface.NORMAL)
            v.setBackgroundColor(if (playing) getColor(R.color.highlight) else Color.TRANSPARENT)
            return v
        }
    }
}
