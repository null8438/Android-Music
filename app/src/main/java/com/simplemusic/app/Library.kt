package com.simplemusic.app

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document

data class Track(val uri: Uri, val title: String, val folder: String)

/** 設定の保存とフォルダのスキャン */
object Library {
    private const val PREFS = "settings"
    private const val KEY_TREE = "tree_uri"
    private const val KEY_EXTS = "extensions"

    const val DEFAULT_EXTS = "mp3,m4a,aac,flac,wav,ogg,oga,opus,mka,webm,mp4,3gp,amr,mid,midi"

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

    /** 選択フォルダ以下を再帰的に探して、対象拡張子のファイルを返す */
    fun scan(ctx: Context, tree: Uri, exts: Set<String>): List<Track> {
        val result = mutableListOf<Track>()
        val stack = ArrayDeque<Pair<String, String>>()
        stack.add(DocumentsContract.getTreeDocumentId(tree) to "")
        val projection = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE
        )
        while (stack.isNotEmpty()) {
            val (docId, path) = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
            try {
                ctx.contentResolver.query(children, projection, null, null, null)?.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == Document.MIME_TYPE_DIR) {
                            if (!name.startsWith(".")) stack.add(id to "$path/$name")
                        } else {
                            val ext = name.substringAfterLast('.', "").lowercase()
                            if (ext in exts) {
                                result += Track(
                                    DocumentsContract.buildDocumentUriUsingTree(tree, id),
                                    name.substringBeforeLast('.'),
                                    path.ifEmpty { "/" }
                                )
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                // 読めないフォルダは飛ばす
            }
        }
        val cmp = String.CASE_INSENSITIVE_ORDER
        return result.sortedWith { a, b ->
            val f = cmp.compare(a.folder, b.folder)
            if (f != 0) f else cmp.compare(a.title, b.title)
        }
    }
}
