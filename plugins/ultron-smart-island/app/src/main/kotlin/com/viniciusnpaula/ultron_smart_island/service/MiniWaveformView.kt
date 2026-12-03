package com.viniciusnpaula.ultron_smart_island.service

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.sin

/**
 * Equalizador compacto de 5 barras estilizadas com cor extraída via Palette ou persona ativa.
 * Alocação zero em `onDraw()`, repouso achatado quando pausado (~3dp) e pausa total com tela desligada.
 */
class MiniWaveformView(context: Context) : View(context) {

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(56, 189, 248)
        style = Paint.Style.FILL
    }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private var playing = false
    private var attachedToWindow = false
    private var screenInteractive = true
    private var flatlined = false
    private var phase = 0f
    private var audioLevel = 0f

    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!shouldAnimate()) return
            phase += 0.52f
            invalidate()
            mainHandler.postDelayed(this, 100L)
        }
    }

    private val clearFlatlineRunnable = Runnable {
        flatlined = false
        syncTicker()
        invalidate()
    }

    @JvmOverloads
    fun update(color: Int, isPlaying: Boolean, level: Float = audioLevel) {
        val colorChanged = barPaint.color != color
        barPaint.color = color
        val playChanged = playing != isPlaying
        playing = isPlaying
        val clamped = level.coerceIn(0f, 1f)
        val levelChanged = kotlin.math.abs(audioLevel - clamped) > 0.02f
        audioLevel = clamped
        if (playChanged) {
            syncTicker()
        }
        if (colorChanged || playChanged || levelChanged) {
            invalidate()
        }
    }

    fun setScreenInteractive(interactive: Boolean) {
        if (screenInteractive == interactive) return
        screenInteractive = interactive
        syncTicker()
    }

    fun triggerFlatline(durationMs: Long = 350L) {
        flatlined = true
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(clearFlatlineRunnable)
        mainHandler.postDelayed(clearFlatlineRunnable, durationMs.coerceIn(150L, 1000L))
        invalidate()
    }

    private fun shouldAnimate(): Boolean =
        playing && !flatlined && attachedToWindow && screenInteractive && visibility == VISIBLE

    private fun syncTicker() {
        mainHandler.removeCallbacks(tickRunnable)
        if (shouldAnimate()) {
            mainHandler.post(tickRunnable)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachedToWindow = true
        syncTicker()
    }

    override fun onDetachedFromWindow() {
        attachedToWindow = false
        mainHandler.removeCallbacks(tickRunnable)
        mainHandler.removeCallbacks(clearFlatlineRunnable)
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        syncTicker()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        if (flatlined) {
            val lineH = (h * 0.16f).coerceAtLeast(2f)
            val top = (h - lineH) / 2f
            canvas.drawRoundRect(0f, top, w, top + lineH, lineH / 2f, lineH / 2f, barPaint)
            return
        }

        val barCount = 5
        val targetBarW = (2.1f * density).coerceAtMost(w / (barCount * 1.6f))
        val barWidth = targetBarW.coerceAtLeast(1.8f)
        val totalBarsW = barWidth * barCount
        val gap = ((w - totalBarsW) / (barCount - 1)).coerceAtLeast(1.5f)
        val startX = ((w - (totalBarsW + gap * (barCount - 1))) * 0.5f).coerceAtLeast(0f)
        val radius = barWidth * 0.5f
        val restingPx = (3.0f * density).coerceIn(barWidth, h)

        for (i in 0 until barCount) {
            val barH = if (playing) {
                val wave = (sin((phase + i * 1.05f).toDouble()) + 1.0) / 2.0
                val energyGain = (0.58f + audioLevel * 0.42f).coerceIn(0.45f, 1.0f)
                val fraction = ((0.24 + wave * 0.76) * energyGain).toFloat()
                (h * fraction).coerceAtLeast(restingPx)
            } else {
                when (i) {
                    1, 3 -> (restingPx * 1.15f).coerceAtMost(h)
                    2 -> (restingPx * 1.3f).coerceAtMost(h)
                    else -> restingPx
                }
            }
            val left = startX + i * (barWidth + gap)
            val top = (h - barH) * 0.5f
            canvas.drawRoundRect(left, top, left + barWidth, top + barH, radius, radius, barPaint)
        }
    }
}
