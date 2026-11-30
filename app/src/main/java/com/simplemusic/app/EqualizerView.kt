package com.simplemusic.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/** 再生中の曲に表示する、上下に動くバー */
class EqualizerView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val speeds = floatArrayOf(6.1f, 8.3f, 5.2f, 7.4f)
    private val phases = floatArrayOf(0f, 1.3f, 2.6f, 0.7f)
    private val still = floatArrayOf(0.45f, 0.8f, 0.55f, 0.35f)

    var color: Int = 0xFF2BD96B.toInt()
        set(v) { field = v; paint.color = v; invalidate() }

    /** true の間アニメーションする。false なら止まったバーを表示 */
    var animating = false
        set(v) { if (field != v) { field = v; invalidate() } }

    init { paint.color = color }

    override fun onDraw(canvas: Canvas) {
        val n = 4
        val w = width.toFloat()
        val h = height.toFloat()
        val gap = w * 0.12f
        val bw = (w - gap * (n - 1)) / n
        val t = SystemClock.uptimeMillis() / 1000f
        for (i in 0 until n) {
            val frac = if (animating) 0.2f + 0.8f * abs(sin(t * speeds[i] / 2f + phases[i])) else still[i]
            val left = i * (bw + gap)
            canvas.drawRect(left, h - h * frac, left + bw, h, paint)
        }
        if (animating && isShown) postInvalidateOnAnimation()
    }
}
