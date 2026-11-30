package com.simplemusic.app

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import org.json.JSONObject
import java.io.File

data class Song(
    val uri: String,
    val fileName: String,
    val folder: String,
    val title: String,
    val artist: String,
    val album: String,
    val albumArtist: String,
    val track: Int,
    val disc: Int,
    val year: Int,
    val duration: Long
) {
    val albumKey: String get() = "$albumArtist\u0000$album"
}

data class Album(
    val key: String,
    val name: String,
    val artist: String,
    val year: Int,
    val songs: List<Song>
)

data class Artist(
    val name: String,
    val albums: List<Album>,
    val songs: List<Song>
)

class MusicLib(
    val songs: List<Song>,
    val albums: List<Album>,
    val artists: List<Artist>
) {
    val byUri: Map<String, Song> = songs.associateBy { it.uri }

    companion object {
        val EMPTY = MusicLib(emptyList(), emptyList(), emptyList())

        /** 画面回転などで再読み込みしないよう、プロセス内で保持 */
        @Volatile var current: MusicLib? = null
        @Volatile var currentKey: String? = null
    }
}

/** タグ情報の読み取り・キャッシュ・アルバム/アーティストへの整理 */
object MusicLibrary {

    private val CMP = String.CASE_INSENSITIVE_ORDER

    private class Tags(
        val title: String?, val artist: String?, val album: String?, val albumArtist: String?,
        val track: Int, val disc: Int, val year: Int, val duration: Long
    )

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, "tags.json")

    private fun readCache(ctx: Context): JSONObject =
        runCatching { JSONObject(cacheFile(ctx).readText()) }.getOrElse { JSONObject() }

    private fun num(s: String?): Int =
        s?.substringBefore('/')?.trim()?.toIntOrNull() ?: 0

    private fun year(s: String?): Int =
        s?.let { Regex("(\\d{4})").find(it)?.value?.toIntOrNull() } ?: 0

    private fun String?.clean(): String? = this?.trim()?.takeIf { it.isNotEmpty() }

    fun load(
        ctx: Context,
        tree: Uri,
        exts: Set<String>,
        forceCovers: Boolean,
        progress: (done: Int, total: Int) -> Unit
    ): MusicLib {
        val scan = Library.scan(ctx, tree, exts)
        val cache = readCache(ctx)
        val newCache = JSONObject()
        val unknownArtist = ctx.getString(R.string.unknown_artist)
        val unknownAlbum = ctx.getString(R.string.unknown_album)
        if (forceCovers) Covers.clearMissingMarkers(ctx)

        val triedEmbedded = HashSet<String>()
        val songs = ArrayList<Song>(scan.files.size)
        val total = scan.files.size

        scan.files.forEachIndexed { i, f ->
            val key = f.uri.toString()
            val cached = cache.optJSONObject(key)
            val tags: Tags
            var retriever: MediaMetadataRetriever? = null

            if (cached != null && cached.optLong("m") == f.modified && cached.optLong("s") == f.size) {
                tags = Tags(
                    cached.optString("t").clean(), cached.optString("ar").clean(),
                    cached.optString("al").clean(), cached.optString("aa").clean(),
                    cached.optInt("tn"), cached.optInt("dn"), cached.optInt("y"), cached.optLong("d")
                )
            } else {
                if (i % 10 == 0) progress(i, total)
                val r = MediaMetadataRetriever()
                tags = try {
                    r.setDataSource(ctx, f.uri)
                    retriever = r
                    Tags(
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE).clean(),
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST).clean(),
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM).clean(),
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST).clean(),
                        num(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)),
                        num(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)),
                        year(
                            r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_YEAR)
                                ?: r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE)
                        ),
                        r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    )
                } catch (e: Exception) {
                    runCatching { r.release() }
                    Tags(null, null, null, null, 0, 0, 0, 0L)
                }
            }

            newCache.put(key, JSONObject().apply {
                put("m", f.modified); put("s", f.size)
                put("t", tags.title ?: ""); put("ar", tags.artist ?: "")
                put("al", tags.album ?: ""); put("aa", tags.albumArtist ?: "")
                put("tn", tags.track); put("dn", tags.disc); put("y", tags.year); put("d", tags.duration)
            })

            val artist = tags.artist ?: tags.albumArtist ?: unknownArtist
            val folderName = f.folder.substringAfterLast('/').ifEmpty { unknownAlbum }
            val song = Song(
                uri = key,
                fileName = f.name,
                folder = f.folder,
                title = tags.title ?: f.name.substringBeforeLast('.'),
                artist = artist,
                album = tags.album ?: folderName,
                albumArtist = tags.albumArtist ?: artist,
                track = tags.track,
                disc = tags.disc,
                year = tags.year,
                duration = tags.duration
            )
            songs += song

            // 新しく読んだ曲なら、ついでに埋め込みジャケットを保存
            retriever?.let { r ->
                val ak = song.albumKey
                if (ak !in triedEmbedded && !Covers.exists(ctx, ak)) {
                    triedEmbedded += ak
                    runCatching { r.embeddedPicture }.getOrNull()?.let { Covers.saveBytes(ctx, ak, it) }
                }
            }
            runCatching { retriever?.release() }
        }
        progress(total, total)
        runCatching { cacheFile(ctx).writeText(newCache.toString()) }

        // アルバムにまとめる
        val albums = songs.groupBy { it.albumKey }.map { (key, list) ->
            val sorted = list.sortedWith(
                compareBy<Song> { it.disc }.thenBy { if (it.track == 0) Int.MAX_VALUE else it.track }
                    .thenComparator { a, b -> CMP.compare(a.fileName, b.fileName) }
            )
            Album(key, sorted[0].album, sorted[0].albumArtist, list.maxOf { it.year }, sorted)
        }.sortedWith { a, b -> CMP.compare(a.name, b.name) }

        // ジャケットが無いアルバムを補完（埋め込み画像 → フォルダ内の画像）
        for (album in albums) {
            if (Covers.exists(ctx, album.key) || Covers.isMissing(ctx, album.key)) continue
            var ok = false
            if (album.key !in triedEmbedded) {
                for (s in album.songs.take(2)) {
                    val r = MediaMetadataRetriever()
                    try {
                        r.setDataSource(ctx, Uri.parse(s.uri))
                        r.embeddedPicture?.let { ok = Covers.saveBytes(ctx, album.key, it) }
                    } catch (e: Exception) {
                    } finally {
                        runCatching { r.release() }
                    }
                    if (ok) break
                }
            }
            if (!ok) {
                for (folder in album.songs.map { it.folder }.distinct()) {
                    val img = scan.folderImages[folder] ?: continue
                    if (Covers.saveUri(ctx, album.key, img)) { ok = true; break }
                }
            }
            if (!ok) Covers.markMissing(ctx, album.key)
        }

        val artists = albums.groupBy { it.artist }.map { (name, list) ->
            val als = list.sortedWith(compareByDescending<Album> { it.year }.thenComparator { a, b -> CMP.compare(a.name, b.name) })
            Artist(name, als, als.flatMap { it.songs })
        }.sortedWith { a, b -> CMP.compare(a.name, b.name) }

        val allSongs = songs.sortedWith { a, b -> CMP.compare(a.title, b.title) }
        return MusicLib(allSongs, albums, artists)
    }
}
