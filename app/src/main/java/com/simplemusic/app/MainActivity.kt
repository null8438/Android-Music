package com.simplemusic.app

import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.random.Random

class MainActivity : BaseActivity() {

    private enum class Tab { ALBUMS, ARTISTS, SONGS, FAVORITES }

    /** 詳細画面の履歴（アーティスト → アルバム → 戻る、ができるように） */
    private sealed class Page {
        class AlbumPage(val album: Album) : Page()
        class ArtistPage(val artist: Artist, var showAlbums: Boolean = false) : Page()
    }

    // ---- ライブラリ画面 ----
    private lateinit var tabViews: Map<Tab, TextView>
    private lateinit var gridAlbums: GridView
    private lateinit var listArtists: ListView
    private lateinit var listSongs: ListView
    private lateinit var listFavorites: ListView
    private lateinit var emptyView: View
    private lateinit var txtEmpty: TextView
    private lateinit var btnEmptyPick: View
    private lateinit var txtStatus: TextView

    // ---- 検索 ----
    private lateinit var search: View
    private lateinit var searchEdit: EditText
    private lateinit var searchList: ListView
    private lateinit var searchEmpty: TextView

    // ---- 詳細画面 ----
    private lateinit var detail: View
    private lateinit var detailList: ListView
    private lateinit var header: View
    private lateinit var hCover: ImageView
    private lateinit var hTitle: TextView
    private lateinit var hSub: TextView
    private lateinit var hToggle: View
    private lateinit var hTabSongs: TextView
    private lateinit var hTabAlbums: TextView

    // ---- ミニプレーヤー ----
    private lateinit var mini: View
    private lateinit var miniCover: ImageView
    private lateinit var miniTitle: TextView
    private lateinit var miniArtist: TextView
    private lateinit var miniPlay: ImageButton
    private lateinit var miniProgress: ProgressBar

    // ---- 再生画面 ----
    private lateinit var nowPlaying: View
    private lateinit var npCover: ImageView
    private lateinit var npTitle: TextView
    private lateinit var npArtist: TextView
    private lateinit var npAlbum: TextView
    private lateinit var npSeek: SeekBar
    private lateinit var npPos: TextView
    private lateinit var npDur: TextView
    private lateinit var npPlay: ImageButton
    private lateinit var npShuffle: ImageButton
    private lateinit var npRepeat: ImageButton
    private lateinit var npFav: ImageButton

    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null

    private var lib: MusicLib = MusicLib.EMPTY
    private var tab = Tab.ALBUMS
    private var favs: MutableSet<String> = HashSet()
    private var favSongs: List<Song> = emptyList()
    private val pages = ArrayList<Page>()
    private var detailSongs: List<Song> = emptyList()
    private var currentUri: String? = null
    private var isPlaying = false
    private var shownArtKey: String? = "\u0001"
    private var pendingViewUri: Uri? = null
    private var userSeeking = false
    private var loadJob: Job? = null
    private var accent = 0

    private val albumAdapter = AlbumGridAdapter()
    private val artistAdapter = ArtistAdapter { lib.artists }
    private val songAdapter = SongAdapter({ lib.songs }, showCover = true)
    private val favAdapter = SongAdapter({ favSongs }, showCover = true)
    private val detailAdapter = SongAdapter({ detailSongs }, showCover = false)
    private val artistAlbumsAdapter = AlbumRowAdapter()
    private val searchAdapter = SearchAdapter()

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            updateProgress()
            handler.postDelayed(this, 500)
        }
    }

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                nowPlaying.visibility == View.VISIBLE -> hideNowPlaying()
                detail.visibility == View.VISIBLE -> popPage()
                search.visibility == View.VISIBLE -> closeSearch()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        accent = themeColor(R.attr.appAccent)
        favs = AppSettings.favorites(this)
        bindViews()
        onBackPressedDispatcher.addCallback(this, backCallback)

        val kept = MusicLib.current
        if (kept != null && MusicLib.currentKey == libKey()) {
            lib = kept
            refreshLibrary()
        } else {
            reload(force = false)
        }
        selectTab(Tab.entries[savedInstanceState?.getInt("tab") ?: 0])

        if (savedInstanceState == null) handleViewIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab.ordinal)
    }

    override fun onResume() {
        super.onResume()
        // 設定画面でフォルダ・拡張子・再読み込みが指定されたら反映
        val force = AppSettings.consumeReload(this)
        if (force || (MusicLib.currentKey != null && MusicLib.currentKey != libKey()) ||
            (MusicLib.currentKey == null && Library.getTree(this) != null && loadJob?.isActive != true)
        ) {
            reload(force)
        }
    }

    private fun bindViews() {
        tabViews = mapOf(
            Tab.ALBUMS to findViewById(R.id.tabAlbums),
            Tab.ARTISTS to findViewById(R.id.tabArtists),
            Tab.SONGS to findViewById(R.id.tabSongs),
            Tab.FAVORITES to findViewById(R.id.tabFavorites)
        )
        tabViews.forEach { (t, v) -> v.setOnClickListener { selectTab(t) } }

        gridAlbums = findViewById(R.id.gridAlbums)
        listArtists = findViewById(R.id.listArtists)
        listSongs = findViewById(R.id.listSongs)
        listFavorites = findViewById(R.id.listFavorites)
        emptyView = findViewById(R.id.emptyView)
        txtEmpty = findViewById(R.id.txtEmpty)
        txtStatus = findViewById(R.id.txtStatus)
        btnEmptyPick = findViewById(R.id.btnEmptyPick)
        btnEmptyPick.isSelected = true
        btnEmptyPick.setOnClickListener { openSettings() }

        findViewById<View>(R.id.btnSettings).setOnClickListener { openSettings() }
        findViewById<View>(R.id.btnSearch).setOnClickListener { openSearch() }

        gridAlbums.numColumns = AppSettings.gridColumns(this)
        gridAlbums.adapter = albumAdapter
        gridAlbums.setOnItemClickListener { _, _, pos, _ -> pushPage(Page.AlbumPage(lib.albums[pos])) }
        listArtists.adapter = artistAdapter
        listArtists.setOnItemClickListener { _, _, pos, _ -> pushPage(Page.ArtistPage(lib.artists[pos])) }
        setupSongList(listSongs, songAdapter) { lib.songs }
        setupSongList(listFavorites, favAdapter) { favSongs }

        // 検索
        search = findViewById(R.id.search)
        searchEdit = findViewById(R.id.searchEdit)
        searchList = findViewById(R.id.searchList)
        searchEmpty = findViewById(R.id.searchEmpty)
        searchList.adapter = searchAdapter
        searchList.setOnItemClickListener { _, _, pos, _ -> searchAdapter.click(pos) }
        searchList.setOnItemLongClickListener { _, v, pos, _ ->
            val row = searchAdapter.rows[pos]
            if (row is SearchRow.SongRow) { showSongMenu(v, row.song); true } else false
        }
        searchEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) = searchAdapter.update(s?.toString().orEmpty())
        })
        findViewById<View>(R.id.btnSearchBack).setOnClickListener { closeSearch() }
        findViewById<View>(R.id.btnSearchClear).setOnClickListener { searchEdit.setText("") }

        // 詳細
        detail = findViewById(R.id.detail)
        detailList = findViewById(R.id.detailList)
        header = layoutInflater.inflate(R.layout.detail_header, detailList, false)
        hCover = header.findViewById(R.id.hCover)
        hTitle = header.findViewById(R.id.hTitle)
        hSub = header.findViewById(R.id.hSub)
        hToggle = header.findViewById(R.id.hToggle)
        hTabSongs = header.findViewById(R.id.hTabSongs)
        hTabAlbums = header.findViewById(R.id.hTabAlbums)
        val headerCover = minOf(scaled(220f), (resources.displayMetrics.widthPixels * 0.8f).toInt())
        hCover.setSize(headerCover, headerCover)
        detailList.addHeaderView(header, null, false)
        detailList.adapter = detailAdapter
        detailList.setOnItemClickListener { _, _, pos, _ ->
            val i = pos - detailList.headerViewsCount
            val page = pages.lastOrNull()
            if (page is Page.ArtistPage && page.showAlbums) {
                page.artist.albums.getOrNull(i)?.let { pushPage(Page.AlbumPage(it)) }
            } else if (i in detailSongs.indices) {
                playList(detailSongs, i)
            }
        }
        detailList.setOnItemLongClickListener { _, v, pos, _ ->
            val i = pos - detailList.headerViewsCount
            val page = pages.lastOrNull()
            if (!(page is Page.ArtistPage && page.showAlbums) && i in detailSongs.indices) {
                showSongMenu(v, detailSongs[i]); true
            } else false
        }
        hTabSongs.setOnClickListener { setArtistMode(false) }
        hTabAlbums.setOnClickListener { setArtistMode(true) }
        header.findViewById<View>(R.id.hPlay).setOnClickListener { playList(detailSongs, 0, shuffle = false) }
        header.findViewById<View>(R.id.hShuffle).setOnClickListener {
            if (detailSongs.isNotEmpty()) playList(detailSongs, Random.nextInt(detailSongs.size), shuffle = true)
        }
        findViewById<View>(R.id.btnDetailBack).setOnClickListener { popPage() }

        // ミニプレーヤーに隠れないよう、一覧の下に余白
        val bottomPad = scaled(64f) + (24 * dp).toInt()
        listOf(gridAlbums, listArtists, listSongs, listFavorites, detailList, searchList).forEach {
            it.setPadding(it.paddingLeft, it.paddingTop, it.paddingRight, bottomPad)
        }

        // ミニプレーヤー
        mini = findViewById(R.id.mini)
        miniCover = findViewById(R.id.miniCover)
        miniTitle = findViewById(R.id.miniTitle)
        miniArtist = findViewById(R.id.miniArtist)
        miniPlay = findViewById(R.id.miniPlay)
        miniProgress = findViewById(R.id.miniProgress)
        miniCover.roundCorners(4 * dp)
        miniCover.setSize(scaled(44f), scaled(44f))
        miniPlay.setSize(scaled(52f), scaled(52f))
        mini.setSize(mini.layoutParams.width, scaled(64f))
        mini.setOnClickListener { showNowPlaying() }
        miniPlay.setOnClickListener { togglePlay() }

        // 再生画面
        nowPlaying = findViewById(R.id.nowPlaying)
        npCover = findViewById(R.id.npCover)
        npTitle = findViewById(R.id.npTitle)
        npArtist = findViewById(R.id.npArtist)
        npAlbum = findViewById(R.id.npAlbum)
        npSeek = findViewById(R.id.npSeek)
        npPos = findViewById(R.id.npPos)
        npDur = findViewById(R.id.npDur)
        npPlay = findViewById(R.id.npPlay)
        npShuffle = findViewById(R.id.npShuffle)
        npRepeat = findViewById(R.id.npRepeat)
        npFav = findViewById(R.id.npFav)
        npCover.roundCorners(8 * dp)
        npTitle.isSelected = true
        setupCoverSwipe()
        findViewById<View>(R.id.npClose).setOnClickListener { hideNowPlaying() }
        findViewById<View>(R.id.npPrev).setOnClickListener { controller?.seekToPrevious() }
        findViewById<View>(R.id.npNext).setOnClickListener { controller?.seekToNext() }
        npPlay.setOnClickListener { togglePlay() }
        npFav.setOnClickListener { currentUri?.let { toggleFavorite(it) } }
        npArtist.setOnClickListener { currentSong()?.let { goArtist(it) } }
        npShuffle.setOnClickListener { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
        npRepeat.setOnClickListener {
            controller?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        npSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (fromUser) npPos.text = formatTime(progress.toLong())
            }
            override fun onStartTrackingTouch(sb: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(sb: SeekBar) {
                userSeeking = false
                controller?.seekTo(sb.progress.toLong())
            }
        })
    }

    private fun setupSongList(list: ListView, adapter: SongAdapter, source: () -> List<Song>) {
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> playList(source(), pos) }
        list.setOnItemLongClickListener { _, v, pos, _ ->
            source().getOrNull(pos)?.let { showSongMenu(v, it) }
            true
        }
    }

    private fun openSettings() = startActivity(Intent(this, SettingsActivity::class.java))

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
            updatePlayerUi()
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
        override fun onEvents(player: Player, events: Player.Events) = updatePlayerUi()
    }

    // =========================================================
    // 再生
    // =========================================================

    private fun Song.toMediaItem(): MediaItem {
        val art = Covers.file(this@MainActivity, albumKey)
        return MediaItem.Builder()
            .setMediaId(uri)
            .setUri(uri)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title)
                    .setArtist(artist)
                    .setAlbumTitle(album)
                    .setAlbumArtist(albumArtist)
                    .setTrackNumber(track.takeIf { it > 0 })
                    .apply { if (art.exists()) setArtworkUri(Uri.fromFile(art)) }
                    .build()
            )
            .build()
    }

    private fun playList(songs: List<Song>, index: Int, shuffle: Boolean? = null) {
        val c = controller ?: return
        if (songs.isEmpty()) return
        shuffle?.let { c.shuffleModeEnabled = it }
        c.setMediaItems(songs.map { it.toMediaItem() }, index, 0L)
        c.prepare()
        c.play()
    }

    private fun togglePlay() {
        val c = controller ?: return
        when {
            c.isPlaying -> c.pause()
            c.mediaItemCount == 0 -> playList(lib.songs, 0)
            else -> {
                if (c.playbackState == Player.STATE_IDLE) c.prepare()
                if (c.playbackState == Player.STATE_ENDED) c.seekToDefaultPosition(0)
                c.play()
            }
        }
    }

    private fun currentSong(): Song? = currentUri?.let { lib.byUri[it] }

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
        c.setMediaItem(
            MediaItem.Builder()
                .setMediaId(uri.toString())
                .setUri(uri)
                .setMediaMetadata(MediaMetadata.Builder().setTitle(name.substringBeforeLast('.')).build())
                .build()
        )
        c.prepare()
        c.play()
    }

    /** ジャケットを左右にスワイプして曲送り / 曲戻し */
    private fun setupCoverSwipe() {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        npCover.setOnTouchListener(object : View.OnTouchListener {
            var downX = 0f
            var dragging = false

            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.rawX
                        dragging = false
                        v.animate().cancel()
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - downX
                        if (!dragging && abs(dx) > slop) dragging = true
                        if (dragging) {
                            v.translationX = dx
                            v.alpha = 1f - (abs(dx) / v.width).coerceAtMost(1f) * 0.6f
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        val dx = e.rawX - downX
                        val c = controller
                        val toNext = dx < 0
                        val canMove = c != null && (if (toNext) c.hasNextMediaItem() else c.hasPreviousMediaItem())
                        if (dragging && abs(dx) > v.width / 4f && canMove) {
                            val dir = if (toNext) -1f else 1f
                            v.animate().translationX(dir * v.width * 1.1f).alpha(0f).setDuration(140)
                                .withEndAction {
                                    if (toNext) c?.seekToNextMediaItem() else c?.seekToPreviousMediaItem()
                                    v.translationX = -dir * v.width * 1.1f
                                    v.animate().translationX(0f).alpha(1f).setDuration(200).start()
                                }.start()
                        } else {
                            v.animate().translationX(0f).alpha(1f).setDuration(150).start()
                        }
                    }
                }
                return true
            }
        })
    }

    // =========================================================
    // ライブラリ
    // =========================================================

    private fun libKey(): String = "${Library.getTree(this)}|${Library.getExtText(this)}"

    private fun reload(force: Boolean) {
        val tree = Library.getTree(this)
        if (tree == null) {
            lib = MusicLib.EMPTY
            refreshLibrary()
            return
        }
        val key = libKey()
        val exts = Library.parseExts(Library.getExtText(this))
        if (force) Covers.clearMemory()
        loadJob?.cancel()
        txtStatus.visibility = View.VISIBLE
        txtStatus.setText(R.string.scanning)
        updateEmpty()
        val appCtx = applicationContext
        loadJob = lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                MusicLibrary.load(appCtx, tree, exts, force) { done, total ->
                    runOnUiThread { txtStatus.text = getString(R.string.reading_tags, done, total) }
                }
            }
            MusicLib.current = result
            MusicLib.currentKey = key
            lib = result
            txtStatus.visibility = View.GONE
            refreshLibrary()
        }
    }

    private fun refreshLibrary() {
        favSongs = lib.songs.filter { it.uri in favs }
        albumAdapter.notifyDataSetChanged()
        artistAdapter.notifyDataSetChanged()
        songAdapter.notifyDataSetChanged()
        favAdapter.notifyDataSetChanged()
        updateEmpty()
    }

    private fun updateEmpty() {
        val loading = txtStatus.visibility == View.VISIBLE
        val hasTree = Library.getTree(this) != null
        val (empty, msg) = when {
            loading -> false to 0
            lib.songs.isEmpty() -> true to (if (hasTree) R.string.no_songs else R.string.no_folder)
            tab == Tab.FAVORITES && favSongs.isEmpty() -> true to R.string.no_favorites
            else -> false to 0
        }
        emptyView.visibility = if (empty) View.VISIBLE else View.GONE
        if (empty) txtEmpty.setText(msg)
        btnEmptyPick.visibility = if (lib.songs.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun selectTab(t: Tab) {
        tab = t
        tabViews.forEach { (k, v) -> v.isSelected = k == t }
        gridAlbums.visibility = if (t == Tab.ALBUMS) View.VISIBLE else View.GONE
        listArtists.visibility = if (t == Tab.ARTISTS) View.VISIBLE else View.GONE
        listSongs.visibility = if (t == Tab.SONGS) View.VISIBLE else View.GONE
        listFavorites.visibility = if (t == Tab.FAVORITES) View.VISIBLE else View.GONE
        updateEmpty()
    }

    // =========================================================
    // お気に入り
    // =========================================================

    private fun toggleFavorite(uri: String) {
        if (!favs.remove(uri)) favs.add(uri)
        AppSettings.saveFavorites(this, favs)
        favSongs = lib.songs.filter { it.uri in favs }
        favAdapter.notifyDataSetChanged()
        songAdapter.notifyDataSetChanged()
        detailAdapter.notifyDataSetChanged()
        searchAdapter.notifyDataSetChanged()
        updateEmpty()
        updateFavButton()
    }

    private fun updateFavButton() {
        val fav = currentUri != null && currentUri in favs
        npFav.setImageResource(if (fav) R.drawable.ic_heart else R.drawable.ic_heart_outline)
        npFav.imageTintList = ColorStateList.valueOf(if (fav) accent else themeColor(R.attr.appText))
    }

    private fun showSongMenu(anchor: View, song: Song) {
        PopupMenu(this, anchor).apply {
            menu.add(0, 1, 0, if (song.uri in favs) R.string.fav_remove else R.string.fav_add)
            menu.add(0, 2, 1, R.string.go_album)
            menu.add(0, 3, 2, R.string.go_artist)
            setOnMenuItemClickListener {
                when (it.itemId) {
                    1 -> toggleFavorite(song.uri)
                    2 -> goAlbum(song)
                    3 -> goArtist(song)
                }
                true
            }
            show()
        }
    }

    private fun goAlbum(song: Song) {
        lib.albums.firstOrNull { it.key == song.albumKey }?.let {
            if (nowPlaying.visibility == View.VISIBLE) hideNowPlaying()
            pushPage(Page.AlbumPage(it))
        }
    }

    private fun goArtist(song: Song) {
        lib.artists.firstOrNull { it.name == song.albumArtist }?.let {
            if (nowPlaying.visibility == View.VISIBLE) hideNowPlaying()
            pushPage(Page.ArtistPage(it))
        }
    }

    // =========================================================
    // 検索
    // =========================================================

    private fun openSearch() {
        search.visibility = View.VISIBLE
        searchEdit.requestFocus()
        getSystemService(InputMethodManager::class.java)?.showSoftInput(searchEdit, InputMethodManager.SHOW_IMPLICIT)
        searchAdapter.update(searchEdit.text.toString())
        updateBack()
    }

    private fun closeSearch() {
        hideKeyboard()
        search.visibility = View.GONE
        updateBack()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(searchEdit.windowToken, 0)
    }

    private sealed class SearchRow {
        class Header(val title: String) : SearchRow()
        class ArtistRow(val artist: Artist) : SearchRow()
        class AlbumRow(val album: Album) : SearchRow()
        class SongRow(val song: Song, val index: Int) : SearchRow()
    }

    private inner class SearchAdapter : BaseAdapter() {
        var rows: List<SearchRow> = emptyList()
        private var songResults: List<Song> = emptyList()

        fun update(query: String) {
            val q = query.trim().lowercase()
            if (q.isEmpty()) {
                rows = emptyList(); songResults = emptyList()
                searchEmpty.visibility = View.GONE
                notifyDataSetChanged()
                return
            }
            fun m(s: String) = s.lowercase().contains(q)
            val artists = lib.artists.filter { m(it.name) }.take(10)
            val albums = lib.albums.filter { m(it.name) || m(it.artist) }.take(20)
            songResults = lib.songs.filter { m(it.title) || m(it.artist) || m(it.album) }.take(200)
            val songRows = ArrayList<SearchRow>()
            if (songResults.isNotEmpty()) {
                songRows += SearchRow.Header(getString(R.string.section_songs))
                songResults.forEachIndexed { i, s -> songRows += SearchRow.SongRow(s, i) }
            }
            val otherRows = ArrayList<SearchRow>()
            if (artists.isNotEmpty()) {
                otherRows += SearchRow.Header(getString(R.string.section_artists))
                artists.forEach { otherRows += SearchRow.ArtistRow(it) }
            }
            if (albums.isNotEmpty()) {
                otherRows += SearchRow.Header(getString(R.string.section_albums))
                albums.forEach { otherRows += SearchRow.AlbumRow(it) }
            }
            // 曲が多いときはアーティスト・アルバムを先に
            rows = if (songResults.size > 5) otherRows + songRows else songRows + otherRows
            searchEmpty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            notifyDataSetChanged()
        }

        fun click(pos: Int) {
            when (val row = rows.getOrNull(pos)) {
                is SearchRow.ArtistRow -> { hideKeyboard(); pushPage(Page.ArtistPage(row.artist)) }
                is SearchRow.AlbumRow -> { hideKeyboard(); pushPage(Page.AlbumPage(row.album)) }
                is SearchRow.SongRow -> { hideKeyboard(); playList(songResults, row.index) }
                else -> {}
            }
        }

        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 4
        override fun getItemViewType(position: Int) = when (rows[position]) {
            is SearchRow.Header -> 0
            is SearchRow.ArtistRow -> 1
            is SearchRow.AlbumRow -> 2
            is SearchRow.SongRow -> 3
        }
        override fun isEnabled(position: Int) = rows[position] !is SearchRow.Header

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
            when (val row = rows[position]) {
                is SearchRow.Header -> ((convertView ?: layoutInflater.inflate(R.layout.item_header, parent, false)) as TextView)
                    .also { it.text = row.title }
                is SearchRow.ArtistRow -> bindArtist(convertView, parent, row.artist)
                is SearchRow.AlbumRow -> bindAlbumRow(convertView, parent, row.album)
                is SearchRow.SongRow -> bindSong(convertView, parent, row.song, row.index, showCover = true)
            }
    }

    // =========================================================
    // 詳細画面（アルバム / アーティスト）
    // =========================================================

    private fun pushPage(page: Page) {
        pages += page
        renderPage(animate = detail.visibility != View.VISIBLE)
    }

    private fun popPage() {
        if (pages.isNotEmpty()) pages.removeAt(pages.size - 1)
        if (pages.isEmpty()) {
            detail.animate().alpha(0f).setDuration(120).withEndAction {
                detail.visibility = View.GONE
                updateBack()
            }.start()
        } else {
            renderPage(animate = false)
        }
    }

    private fun setArtistMode(albums: Boolean) {
        val page = pages.lastOrNull() as? Page.ArtistPage ?: return
        page.showAlbums = albums
        renderPage(animate = false, keepScroll = true)
    }

    private fun renderPage(animate: Boolean, keepScroll: Boolean = false) {
        val page = pages.lastOrNull() ?: return
        val coverKey: String?
        when (page) {
            is Page.AlbumPage -> {
                val a = page.album
                coverKey = a.key
                hTitle.text = a.name
                hSub.text = listOfNotNull(
                    a.artist, a.year.takeIf { it > 0 }?.toString(), "${a.songs.size}曲", formatTotal(a.songs)
                ).joinToString(" • ")
                hCover.roundCorners(4 * dp)
                hToggle.visibility = View.GONE
                detailSongs = a.songs
                detailAdapter.numbered = true
                detailList.adapter = detailAdapter
            }
            is Page.ArtistPage -> {
                val a = page.artist
                coverKey = a.albums.firstOrNull()?.key
                hTitle.text = a.name
                hSub.text = "${a.albums.size}枚のアルバム • ${a.songs.size}曲"
                hCover.circle()
                hToggle.visibility = View.VISIBLE
                hTabSongs.isSelected = !page.showAlbums
                hTabAlbums.isSelected = page.showAlbums
                detailSongs = a.songs
                detailAdapter.numbered = false
                artistAlbumsAdapter.albums = a.albums
                detailList.adapter = if (page.showAlbums) artistAlbumsAdapter else detailAdapter
            }
        }
        hCover.invalidateOutline()
        header.background = null
        Covers.load(hCover, coverKey, lifecycleScope, hCover.layoutParams.width) { color ->
            header.background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(color, themeColor(R.attr.appBg))
            )
        }
        detailAdapter.notifyDataSetChanged()
        artistAlbumsAdapter.notifyDataSetChanged()
        if (!keepScroll) detailList.setSelection(0)
        if (animate) {
            detail.visibility = View.VISIBLE
            detail.alpha = 0f
            detail.animate().alpha(1f).setDuration(150).start()
        } else {
            detail.visibility = View.VISIBLE
            detail.alpha = 1f
        }
        updateBack()
    }

    // =========================================================
    // 再生画面
    // =========================================================

    private fun showNowPlaying() {
        nowPlaying.visibility = View.VISIBLE
        mini.visibility = View.GONE
        val h = findViewById<View>(R.id.root).height.toFloat()
        nowPlaying.translationY = h
        nowPlaying.animate().translationY(0f).setDuration(250).start()
        updatePlayerUi()
        updateBack()
    }

    private fun hideNowPlaying() {
        val h = findViewById<View>(R.id.root).height.toFloat()
        nowPlaying.animate().translationY(h).setDuration(220).withEndAction {
            nowPlaying.visibility = View.GONE
            updatePlayerUi()
            updateBack()
        }.start()
        // 閉じ始めたらミニプレーヤーを戻す
        if ((controller?.mediaItemCount ?: 0) > 0) mini.visibility = View.VISIBLE
    }

    private fun updateBack() {
        backCallback.isEnabled = nowPlaying.visibility == View.VISIBLE ||
            detail.visibility == View.VISIBLE || search.visibility == View.VISIBLE
    }

    // =========================================================
    // 画面更新
    // =========================================================

    private fun updatePlayerUi() {
        val c = controller ?: return
        val hasItem = c.mediaItemCount > 0
        mini.visibility = if (hasItem && nowPlaying.visibility != View.VISIBLE) View.VISIBLE else View.GONE

        val playIcon = if (c.isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        miniPlay.setImageResource(playIcon)
        npPlay.setImageResource(playIcon)

        val white = themeColor(R.attr.appText)
        npShuffle.imageTintList = ColorStateList.valueOf(if (c.shuffleModeEnabled) accent else white)
        npRepeat.imageTintList =
            ColorStateList.valueOf(if (c.repeatMode == Player.REPEAT_MODE_OFF) white else accent)
        npRepeat.setImageResource(
            if (c.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat
        )

        val item = c.currentMediaItem
        val song = item?.mediaId?.let { lib.byUri[it] }
        val meta = c.mediaMetadata
        val title = song?.title ?: meta.title?.toString() ?: getString(R.string.not_playing)
        val artist = song?.artist ?: meta.artist?.toString() ?: ""
        val album = song?.album ?: meta.albumTitle?.toString() ?: ""
        miniTitle.text = title
        miniArtist.text = artist
        npTitle.text = title
        npArtist.text = artist
        npAlbum.text = album
        npFav.visibility = if (song != null) View.VISIBLE else View.INVISIBLE

        // ジャケットと背景色（曲が変わったときだけ）
        val artKey = song?.albumKey ?: item?.mediaId
        if (artKey != shownArtKey) {
            shownArtKey = artKey
            if (song != null) {
                Covers.load(miniCover, song.albumKey, lifecycleScope, scaled(44f))
                Covers.load(npCover, song.albumKey, lifecycleScope, (480 * dp).toInt()) { applyThemeColor(it) }
            } else {
                Covers.setPlaceholder(miniCover, artKey)
                Covers.setPlaceholder(npCover, artKey)
                applyThemeColor(Covers.placeholderColor(artKey))
            }
        }
        // 外部から開いたファイルは埋め込みジャケットを使う
        if (song == null) {
            meta.artworkData?.let { data ->
                BitmapFactory.decodeByteArray(data, 0, data.size)?.let { bmp ->
                    Covers.setBitmap(npCover, bmp)
                    Covers.setBitmap(miniCover, bmp)
                }
            }
        }

        val uri = item?.mediaId
        if (uri != currentUri || c.isPlaying != isPlaying) {
            currentUri = uri
            isPlaying = c.isPlaying
            songAdapter.notifyDataSetChanged()
            favAdapter.notifyDataSetChanged()
            detailAdapter.notifyDataSetChanged()
            searchAdapter.notifyDataSetChanged()
            updateFavButton()
        }
        updateProgress()
    }

    private fun applyThemeColor(color: Int) {
        mini.background = GradientDrawable().apply {
            cornerRadius = 8 * dp
            setColor(color)
        }
        nowPlaying.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(color, themeColor(R.attr.appBg))
        )
    }

    private fun updateProgress() {
        val c = controller ?: return
        val dur = c.duration.takeIf { it > 0 } ?: 0L
        val pos = c.currentPosition.coerceIn(0L, if (dur > 0) dur else Long.MAX_VALUE)
        miniProgress.progress = if (dur > 0) (pos * 1000 / dur).toInt() else 0
        npSeek.max = dur.coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        npDur.text = formatTime(dur)
        if (!userSeeking) {
            npSeek.progress = pos.coerceAtMost(dur).toInt()
            npPos.text = formatTime(pos)
        }
    }

    private fun formatTime(ms: Long): String {
        val s = ms / 1000
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60)
        else "%d:%02d".format(s / 60, s % 60)
    }

    private fun formatTotal(songs: List<Song>): String? {
        val min = songs.sumOf { it.duration } / 60000
        if (min <= 0) return null
        return if (min >= 60) "${min / 60}時間${min % 60}分" else "${min}分"
    }

    // =========================================================
    // 行の表示
    // =========================================================

    /** View の幅・高さを設定（ジャケットを文字サイズに合わせて拡大するため） */
    private fun View.setSize(w: Int, h: Int) {
        layoutParams = layoutParams.also { it.width = w; it.height = h }
    }

    private fun inflate(layout: Int, parent: ViewGroup): View =
        LayoutInflater.from(this).inflate(layout, parent, false)

    private fun bindArtist(convertView: View?, parent: ViewGroup, a: Artist): View {
        val v = convertView ?: inflate(R.layout.item_artist, parent).also {
            it.findViewById<View>(R.id.cover).apply { circle(); setSize(scaled(60f), scaled(60f)) }
            it.minimumHeight = scaled(76f)
        }
        v.findViewById<TextView>(R.id.name).text = a.name
        v.findViewById<TextView>(R.id.sub).text = "${a.albums.size}枚のアルバム • ${a.songs.size}曲"
        Covers.load(v.findViewById(R.id.cover), a.albums.firstOrNull()?.key, lifecycleScope, scaled(60f))
        return v
    }

    private fun bindAlbumRow(convertView: View?, parent: ViewGroup, a: Album): View {
        val v = convertView ?: inflate(R.layout.item_artist, parent).also {
            it.findViewById<View>(R.id.cover).apply { roundCorners(4 * dp); setSize(scaled(60f), scaled(60f)) }
            it.minimumHeight = scaled(76f)
        }
        v.findViewById<TextView>(R.id.name).text = a.name
        v.findViewById<TextView>(R.id.sub).text =
            listOfNotNull(a.year.takeIf { it > 0 }?.toString(), a.artist, "${a.songs.size}曲").joinToString(" • ")
        Covers.load(v.findViewById(R.id.cover), a.key, lifecycleScope, scaled(60f))
        return v
    }

    private fun bindSong(convertView: View?, parent: ViewGroup, s: Song, position: Int, showCover: Boolean, numbered: Boolean = false): View {
        val v = convertView ?: inflate(R.layout.item_song, parent).also {
            it.minimumHeight = scaled(64f)
            it.findViewById<View>(R.id.coverBox).apply { roundCorners(4 * dp); setSize(scaled(48f), scaled(48f)) }
            it.findViewById<View>(R.id.coverEq).setSize(scaled(18f), scaled(18f))
            it.findViewById<View>(R.id.numEq).setSize(scaled(14f), scaled(14f))
            it.findViewById<View>(R.id.numBox).apply { setSize(scaled(32f), layoutParams.height) }
            it.findViewById<View>(R.id.heart).setSize(scaled(13f), scaled(13f))
            it.findViewById<EqualizerView>(R.id.coverEq).color = accent
            it.findViewById<EqualizerView>(R.id.numEq).color = accent
            it.findViewById<ImageView>(R.id.heart).imageTintList = ColorStateList.valueOf(accent)
        }
        val coverBox = v.findViewById<View>(R.id.coverBox)
        val numBox = v.findViewById<View>(R.id.numBox)
        val num = v.findViewById<TextView>(R.id.num)
        val numEq = v.findViewById<EqualizerView>(R.id.numEq)
        val coverEq = v.findViewById<EqualizerView>(R.id.coverEq)
        val scrim = v.findViewById<View>(R.id.coverScrim)
        val title = v.findViewById<TextView>(R.id.title)
        val sub = v.findViewById<TextView>(R.id.sub)
        val current = s.uri == currentUri

        if (showCover) {
            coverBox.visibility = View.VISIBLE
            numBox.visibility = View.GONE
            Covers.load(v.findViewById(R.id.cover), s.albumKey, lifecycleScope, scaled(48f))
            scrim.visibility = if (current) View.VISIBLE else View.GONE
            coverEq.visibility = if (current) View.VISIBLE else View.GONE
            coverEq.animating = current && isPlaying
            numEq.animating = false
            sub.text = "${s.artist} • ${s.album}"
        } else {
            coverBox.visibility = View.GONE
            numBox.visibility = View.VISIBLE
            if (numbered) {
                num.text = if (s.track > 0) s.track.toString() else (position + 1).toString()
            } else {
                num.text = (position + 1).toString()
            }
            // 再生中は番号の代わりに動くバーを表示
            num.visibility = if (current) View.INVISIBLE else View.VISIBLE
            numEq.visibility = if (current) View.VISIBLE else View.GONE
            numEq.animating = current && isPlaying
            coverEq.animating = false
            sub.text = if (numbered) s.artist else s.album
        }
        title.text = s.title
        title.setTextColor(if (current) accent else themeColor(R.attr.appText))
        v.findViewById<View>(R.id.heart).visibility = if (s.uri in favs) View.VISIBLE else View.GONE
        v.findViewById<TextView>(R.id.dur).text = if (s.duration > 0) formatTime(s.duration) else ""
        return v
    }

    // =========================================================
    // アダプター
    // =========================================================

    private inner class AlbumGridAdapter : BaseAdapter() {
        override fun getCount() = lib.albums.size
        override fun getItem(position: Int) = lib.albums[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: inflate(R.layout.item_album, parent).also {
                it.findViewById<View>(R.id.cover).roundCorners(4 * dp)
            }
            val a = lib.albums[position]
            v.findViewById<TextView>(R.id.name).text = a.name
            v.findViewById<TextView>(R.id.sub).text = a.artist
            val px = (resources.displayMetrics.widthPixels / AppSettings.gridColumns(this@MainActivity))
            Covers.load(v.findViewById(R.id.cover), a.key, lifecycleScope, px)
            return v
        }
    }

    private inner class ArtistAdapter(private val source: () -> List<Artist>) : BaseAdapter() {
        override fun getCount() = source().size
        override fun getItem(position: Int) = source()[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) =
            bindArtist(convertView, parent, source()[position])
    }

    private inner class AlbumRowAdapter : BaseAdapter() {
        var albums: List<Album> = emptyList()
        override fun getCount() = albums.size
        override fun getItem(position: Int) = albums[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) =
            bindAlbumRow(convertView, parent, albums[position])
    }

    private inner class SongAdapter(
        private val source: () -> List<Song>,
        private val showCover: Boolean
    ) : BaseAdapter() {
        var numbered = false
        override fun getCount() = source().size
        override fun getItem(position: Int) = source()[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup) =
            bindSong(convertView, parent, source()[position], position, showCover, numbered)
    }
}
