package com.viniciusnpaula.ultron_smart_island.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

/**
 * Barra de progresso senoidal a 60fps para mídia na Smart Island v2.1.0.
 * - Onda suave quando em reprodução (`A * sin(wx + phi)`), decaindo para linha reta ao pausar.
 * - Alocação zero em `onDraw()`.
 * - Interrompe o Choreographer em tela desligada ou estado pausado estável.
 */
class WavySeekBarView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = IslandDesignTokens.PERSONA_JARVIS
    }
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(64, 255, 255, 255)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }
    private val wavePath = Path()

    private var progressFraction = 0f
    private var isPlaying = false
    private var screenInteractive = true
    private var attachedToWindow = false
    private var isDragging = false

    private var currentAmp = 0f
    private var phase = 0f
    private val maxAmp = 2.8f * density
    private var frameScheduled = false

    var onSeekChanged: ((Float) -> Unit)? = null
    var onSeekCommitted: ((Float) -> Unit)? = null

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            frameScheduled = false
            if (!attachedToWindow || !screenInteractive || visibility != VISIBLE) return

            val targetAmp = if (isPlaying) maxAmp else 0f
            currentAmp += (targetAmp - currentAmp) * 0.18f
            if (abs(targetAmp - currentAmp) < 0.05f) {
                currentAmp = targetAmp
            }
            if (isPlaying || currentAmp > 0.05f) {
                phase += 0.13f
                invalidate()
                scheduleNextFrame()
            } else {
                invalidate()
            }
        }
    }

    fun updateState(
        progressFraction: Float,
        accentColor: Int,
        isPlaying: Boolean,
        screenInteractive: Boolean,
    ) {
        val clamped = progressFraction.coerceIn(0f, 1f)
        if (!isDragging) {
            this.progressFraction = clamped
        }
        val playChanged = this.isPlaying != isPlaying
        val screenChanged = this.screenInteractive != screenInteractive
        this.isPlaying = isPlaying
        this.screenInteractive = screenInteractive
        activePaint.color = IslandDesignTokens.clampMinLuminance(accentColor, 0.34f)

        if (playChanged || screenChanged) {
            if (screenInteractive && attachedToWindow && visibility == VISIBLE) {
                scheduleNextFrame()
            }
        }
        invalidate()
    }

    private fun scheduleNextFrame() {
        if (frameScheduled) return
        if (!attachedToWindow || !screenInteractive || visibility != VISIBLE) return
        if (!isPlaying && currentAmp <= 0.05f) return
        frameScheduled = true
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    private fun cancelFrame() {
        if (!frameScheduled) return
        frameScheduled = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        attachedToWindow = true
        scheduleNextFrame()
    }

    override fun onDetachedFromWindow() {
        attachedToWindow = false
        cancelFrame()
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        if (visibility == VISIBLE) {
            scheduleNextFrame()
        } else {
            cancelFrame()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEnabled) return false
        val padH = 8f * density
        val usableW = (width.toFloat() - padH * 2f).coerceAtLeast(1f)
        val fraction = ((event.x - padH) / usableW).coerceIn(0f, 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                progressFraction = fraction
                onSeekChanged?.invoke(fraction)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    progressFraction = fraction
                    onSeekChanged?.invoke(fraction)
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (isDragging) {
                    isDragging = false
                    progressFraction = fraction
                    onSeekCommitted?.invoke(fraction)
                    invalidate()
                }
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                isDragging = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val padH = 8f * density
        val startX = padH
        val endX = (w - padH).coerceAtLeast(startX + 1f)
        val usableW = endX - startX
        val cy = h * 0.5f
        val thumbX = startX + usableW * progressFraction

        // Faixa inativa reta
        if (thumbX < endX) {
            canvas.drawLine(thumbX, cy, endX, cy, trackPaint)
        }

        // Faixa ativa senoidal (ou linha reta se pausada)
        if (thumbX > startX) {
            if (currentAmp <= 0.08f) {
                canvas.drawLine(startX, cy, thumbX, cy, activePaint)
            } else {
                wavePath.reset()
                wavePath.moveTo(startX, cy)
                val stepPx = (2.5f * density).coerceAtLeast(3f)
                val freq = 0.095f / density * 3f
                var x = startX + stepPx
                while (x < thumbX) {
                    val taper = ((x - startX) / (10f * density)).coerceIn(0f, 1f) *
                        ((thumbX - x) / (8f * density)).coerceIn(0f, 1f)
                    val y = cy + currentAmp * taper * sin(x * freq + phase)
                    wavePath.lineTo(x, y)
                    x += stepPx
                }
                wavePath.lineTo(thumbX, cy)
                canvas.drawPath(wavePath, activePaint)
            }
        }

        val thumbRadius = if (isDragging) 5.5f * density else 4.2f * density
        canvas.drawCircle(thumbX, cy, thumbRadius, thumbPaint)
    }
}
