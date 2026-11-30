package com.simplemusic.app

import android.content.Context

/** 表示設定とお気に入りの保存 */
object AppSettings {
    private fun p(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    val SIZE_LABELS = arrayOf("小", "標準", "大", "特大")
    private val FONT_SCALES = floatArrayOf(0.85f, 1f, 1.15f, 1.3f)
    private val DISPLAY_SCALES = floatArrayOf(0.85f, 1f, 1.12f, 1.25f)

    val GRID_LABELS = arrayOf("2列", "3列", "4列")
    private val GRID_COLS = intArrayOf(2, 3, 4)

    val ACCENT_LABELS = arrayOf("グリーン", "ブルー", "パープル", "ピンク", "オレンジ", "レッド", "シアン")
    val ACCENT_COLORS = intArrayOf(
        0xFF2BD96B.toInt(), 0xFF4C9AFF.toInt(), 0xFFB388FF.toInt(), 0xFFFF6FAE.toInt(),
        0xFFFFA040.toInt(), 0xFFFF5252.toInt(), 0xFF26D9D9.toInt()
    )
    private val ACCENT_STYLES = intArrayOf(
        R.style.Accent_Green, R.style.Accent_Blue, R.style.Accent_Purple, R.style.Accent_Pink,
        R.style.Accent_Orange, R.style.Accent_Red, R.style.Accent_Cyan
    )

    val BG_LABELS = arrayOf("ブラック", "チャコール", "ネイビー", "ワイン", "ホワイト", "ライトグレー")
    val BG_COLORS = intArrayOf(0xFF121212.toInt(), 0xFF1D1F24.toInt(), 0xFF0E1626.toInt(), 0xFF1E0F14.toInt(), 0xFFFFFFFF.toInt(), 0xFFF3F4F6.toInt())
    private val BG_STYLES = intArrayOf(R.style.Bg_Black, R.style.Bg_Charcoal, R.style.Bg_Navy, R.style.Bg_Wine, R.style.Bg_White, R.style.Bg_LightGray)

    const val FONT = "font_size"
    const val DISPLAY = "display_size"
    const val GRID = "grid_cols"
    const val ACCENT = "accent"
    const val BG = "bg"
    private val DEFAULTS = mapOf(FONT to 1, DISPLAY to 1, GRID to 0, ACCENT to 0, BG to 0)

    private const val STYLE_VERSION = "style_version"
    private const val RELOAD = "reload_requested"
    private const val FAVS = "favorites"

    fun get(ctx: Context, key: String): Int = p(ctx).getInt(key, DEFAULTS[key] ?: 0)

    /** 見た目の設定を変えると styleVersion が上がり、各画面が作り直される */
    fun set(ctx: Context, key: String, value: Int) {
        val prefs = p(ctx)
        prefs.edit()
            .putInt(key, value)
            .putInt(STYLE_VERSION, prefs.getInt(STYLE_VERSION, 0) + 1)
            .apply()
    }

    fun styleVersion(ctx: Context) = p(ctx).getInt(STYLE_VERSION, 0)

    /** 文字の大きさに合わせてジャケットや行の高さも拡大する倍率 */
    fun contentScale(ctx: Context) = fontScale(ctx)

    fun fontScale(ctx: Context) = FONT_SCALES[get(ctx, FONT).coerceIn(FONT_SCALES.indices)]
    fun displayScale(ctx: Context) = DISPLAY_SCALES[get(ctx, DISPLAY).coerceIn(DISPLAY_SCALES.indices)]
    fun gridColumns(ctx: Context) = GRID_COLS[get(ctx, GRID).coerceIn(GRID_COLS.indices)]
    fun accentStyle(ctx: Context) = ACCENT_STYLES[get(ctx, ACCENT).coerceIn(ACCENT_STYLES.indices)]
    fun bgStyle(ctx: Context) = BG_STYLES[get(ctx, BG).coerceIn(BG_STYLES.indices)]

    fun requestReload(ctx: Context) = p(ctx).edit().putBoolean(RELOAD, true).apply()
    fun consumeReload(ctx: Context): Boolean {
        val r = p(ctx).getBoolean(RELOAD, false)
        if (r) p(ctx).edit().putBoolean(RELOAD, false).apply()
        return r
    }

    fun favorites(ctx: Context): MutableSet<String> =
        HashSet(p(ctx).getStringSet(FAVS, emptySet()) ?: emptySet())

    fun saveFavorites(ctx: Context, set: Set<String>) =
        p(ctx).edit().putStringSet(FAVS, HashSet(set)).apply()
}
