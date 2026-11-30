package com.simplemusic.app

import android.content.Context
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import androidx.activity.ComponentActivity

/** 文字の大きさ・表示サイズ・色合いの設定を反映する共通の親 */
open class BaseActivity : ComponentActivity() {

    private var appliedStyle = -1

    override fun attachBaseContext(newBase: Context) {
        val cfg = Configuration(newBase.resources.configuration)
        cfg.fontScale = cfg.fontScale * AppSettings.fontScale(newBase)
        cfg.densityDpi = (cfg.densityDpi * AppSettings.displayScale(newBase)).toInt()
        super.attachBaseContext(newBase.createConfigurationContext(cfg))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        theme.applyStyle(AppSettings.accentStyle(this), true)
        theme.applyStyle(AppSettings.bgStyle(this), true)
        appliedStyle = AppSettings.styleVersion(this)
        Covers.light = TypedValue().let { theme.resolveAttribute(R.attr.appIsLight, it, true) && it.data != 0 }
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.statusBarColor = themeColor(R.attr.appBg)
        @Suppress("DEPRECATION")
        window.navigationBarColor = themeColor(R.attr.appBg)
    }

    override fun onResume() {
        super.onResume()
        if (AppSettings.styleVersion(this) != appliedStyle) recreate()
    }

    fun themeColor(attr: Int): Int {
        val tv = TypedValue()
        theme.resolveAttribute(attr, tv, true)
        return tv.data
    }

    val dp: Float get() = resources.displayMetrics.density

    /** 文字の大きさに合わせた、ジャケット等のサイズ(px) */
    fun scaled(dpValue: Float): Int = (dpValue * dp * AppSettings.contentScale(this)).toInt()
}
