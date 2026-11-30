package com.simplemusic.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

/** フォルダ内で見つかった音声ファイル */
data class AudioFile(
    val uri: Uri,
    val name: String,
    val folder: String,
    val modified: Long,
    val size: Long
)

class ScanResult(
    val files: List<AudioFile>,
    /** フォルダパス -> そのフォルダのジャケット画像 (cover.jpg など) */
    val folderImages: Map<String, Uri>
)

/** 設定の保存とフォルダのスキャン */
object Library {
    private const val PREFS = "settings"
    private const val KEY_TREE = "tree_uri"
    private const val KEY_EXTS = "extensions"

    const val DEFAULT_EXTS = "mp3,m4a,aac,flac,wav,ogg,oga,opus,mka,webm,mp4,3gp,amr,mid,midi"
    private val IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getTree(ctx: Context): Uri? = prefs(ctx).getString(KEY_TREE, null)?.let(Uri::parse)
    fun setTree(ctx: Context, uri: Uri) = prefs(ctx).edit().putString(KEY_TREE, uri.toString()).apply()

    fun getExtText(ctx: Context): String = prefs(ctx).getString(KEY_EXTS, DEFAULT_EXTS) ?: DEFAULT_EXTS
    fun setExtText(ctx: Context, text: String) = prefs(ctx).edit().putString(KEY_EXTS, text).apply()

    fun parseExts(text: String): Set<String> =
        text.split(',', ' ', '、', '\n')
            .map { it.trim().trimStart('.', '*').lowercase() }
            .filter { it.isNotEmpty() }
            .toSet()

    /** ジャケット画像らしいファイル名ほど小さい値 */
    private fun imagePriority(name: String): Int {
        val n = name.substringBeforeLast('.').lowercase()
        return when {
            n == "cover" || n == "folder" -> 0
            n == "front" || n.startsWith("albumart") -> 1
            n.contains("cover") || n.contains("front") -> 2
            else -> 3
        }
    }

    /** 選択フォルダ以下を再帰的に探して、対象拡張子のファイルを返す */
    fun scan(ctx: Context, tree: Uri, exts: Set<String>): ScanResult {
        val files = mutableListOf<AudioFile>()
        val images = HashMap<String, Pair<Int, Uri>>()
        val stack = ArrayList<Pair<String, String>>()
        stack.add(DocumentsContract.getTreeDocumentId(tree) to "")
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_LAST_MODIFIED,
            Document.COLUMN_SIZE
        )
        while (stack.isNotEmpty()) {
            val (docId, path) = stack.removeAt(stack.size - 1)
            val folder = path.ifEmpty { "/" }
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            try {
                ctx.contentResolver.query(children, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == Document.MIME_TYPE_DIR) {
                            if (!name.startsWith(".")) stack.add(id to "$path/$name")
                            continue
                        }
                        val ext = name.substringAfterLast('.', "").lowercase()
                        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                        if (ext in exts) {
                            files += AudioFile(
                                uri, name, folder,
                                if (c.isNull(3)) 0L else c.getLong(3),
                                if (c.isNull(4)) 0L else c.getLong(4)
                            )
                        } else if (ext in IMAGE_EXTS) {
                            val p = imagePriority(name)
                            val cur = images[folder]
                            if (cur == null || p < cur.first) images[folder] = p to uri
                        }
                    }
                }
            } catch (e: Exception) {
                // 読めないフォルダは飛ばす
            }
        }
        return ScanResult(files, images.mapValues { it.value.second })
    }
}
