package com.simplemusic.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** アルバムジャケットの保存・読み込み・色の抽出 */
object Covers {
    private const val MAX_SIZE = 640

    private val mem = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt()
    ) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount / 1024
    }
    private val colors = ConcurrentHashMap<String, Int>()

    /** 白系テーマのときは背景色を明るめに作る */
    @Volatile var light = false

    private fun dir(ctx: Context) = File(ctx.filesDir, "covers").apply { mkdirs() }

    private fun hash(key: String): String =
        MessageDigest.getInstance("MD5").digest(key.toByteArray())
            .joinToString("") { "%02x".format(it) }

    fun file(ctx: Context, key: String) = File(dir(ctx), hash(key) + ".jpg")
    private fun missingFile(ctx: Context, key: String) = File(dir(ctx), hash(key) + ".none")

    fun exists(ctx: Context, key: String) = file(ctx, key).exists()
    fun isMissing(ctx: Context, key: String) = missingFile(ctx, key).exists()
    fun markMissing(ctx: Context, key: String) { runCatching { missingFile(ctx, key).createNewFile() } }

    fun clearMemory() {
        mem.evictAll()
        colors.clear()
    }

    fun clearMissingMarkers(ctx: Context) {
        dir(ctx).listFiles()?.filter { it.name.endsWith(".none") }?.forEach { it.delete() }
    }

    fun saveUri(ctx: Context, key: String, uri: Uri): Boolean =
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        }.getOrNull()?.let { saveBytes(ctx, key, it) } ?: false

    fun saveBytes(ctx: Context, key: String, bytes: ByteArray): Boolean = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) return false
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= MAX_SIZE && bounds.outHeight / (sample * 2) >= MAX_SIZE) sample *= 2
        var bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val longest = maxOf(bmp.width, bmp.height)
        if (longest > MAX_SIZE) {
            val scale = MAX_SIZE.toFloat() / longest
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        }
        file(ctx, key).outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        true
    }.getOrDefault(false)

    private fun decode(f: File, px: Int): Bitmap? {
        if (!f.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= px) sample *= 2
        return BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** キーから決まる、ジャケットが無いとき用の色 */
    fun placeholderColor(key: String?): Int {
        val h = ((key?.hashCode() ?: 0) and 0x7fffffff) % 360
        return if (light) Color.HSVToColor(floatArrayOf(h.toFloat(), 0.30f, 0.80f))
        else Color.HSVToColor(floatArrayOf(h.toFloat(), 0.45f, 0.42f))
    }

    /** 背景用に、画像の平均色を落ち着いた暗めの色にする */
    private fun deepen(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        if (light) {
            hsv[1] = hsv[1].coerceAtMost(0.40f)
            hsv[2] = hsv[2].coerceIn(0.82f, 0.95f)
        } else {
            hsv[1] = hsv[1].coerceAtMost(0.75f)
            hsv[2] = hsv[2].coerceIn(0.22f, 0.45f)
        }
        return Color.HSVToColor(hsv)
    }

    fun colorOf(key: String, bmp: Bitmap): Int = colors.getOrPut("$light|$key") {
        deepen(Bitmap.createScaledBitmap(bmp, 1, 1, true).getPixel(0, 0))
    }

    fun setPlaceholder(iv: ImageView, key: String?) {
        iv.setBackgroundColor(placeholderColor(key))
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.setImageResource(R.drawable.ic_note_big)
    }

    fun setBitmap(iv: ImageView, bmp: Bitmap) {
        iv.background = null
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setImageBitmap(bmp)
    }

    /**
     * ImageView にジャケットを非同期で表示する。
     * onColor にはジャケットから作った背景色が渡される。
     */
    fun load(
        iv: ImageView,
        key: String?,
        scope: CoroutineScope,
        px: Int,
        onColor: ((Int) -> Unit)? = null
    ) {
        iv.tag = key
        if (key == null) {
            setPlaceholder(iv, null)
            onColor?.invoke(deepen(placeholderColor(null)))
            return
        }
        val memKey = "$px|$key"
        mem.get(memKey)?.let {
            setBitmap(iv, it)
            onColor?.invoke(colorOf(key, it))
            return
        }
        setPlaceholder(iv, key)
        val ctx = iv.context.applicationContext
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { runCatching { decode(file(ctx, key), px) }.getOrNull() }
            if (iv.tag != key) return@launch
            if (bmp != null) {
                mem.put(memKey, bmp)
                setBitmap(iv, bmp)
                onColor?.invoke(colorOf(key, bmp))
            } else {
                onColor?.invoke(deepen(placeholderColor(key)))
            }
        }
    }
}

/** 角丸にする */
fun View.roundCorners(radiusPx: Float) {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
    }
    clipToOutline = true
}

/** 丸くする */
fun View.circle() {
    outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) =
            outline.setOval(0, 0, view.width, view.height)
    }
    clipToOutline = true
}
