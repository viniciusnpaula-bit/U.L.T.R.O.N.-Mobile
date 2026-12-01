package com.viniciusnpaula.ultron_smart_island.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import kotlin.math.sin

/**
 * Anel progressivo de bateria (~16dp na pílula minimizada) com ícone geométrico de raio
 * desenhado via Path pré-alocado (zero alocações em `onDraw()`).
 */
class ChargingRingView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.0f * density
        color = Color.argb(46, 255, 255, 255)
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 2.1f * density
        color = IslandDesignTokens.POWER_CHARGING
    }
    private val boltPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IslandDesignTokens.POWER_CHARGING
    }
    private val arcRect = RectF()
    private val boltPath = Path()

    private var batteryPct = 100
    private var showBolt = true
    private var lowBatteryPulsing = false
    private var screenInteractive = true
    private var pulseAlpha = 1f
    private var cachedW = 0f
    private var cachedH = 0f

    private var pulseAnimator: ValueAnimator? = null

    fun update(pct: Int, accentColor: Int, showBolt: Boolean, lowBatteryPulse: Boolean, screenInteractive: Boolean) {
        val nextPct = pct.coerceIn(0, 100)
        val changed = batteryPct != nextPct ||
            arcPaint.color != accentColor ||
            this.showBolt != showBolt ||
            lowBatteryPulsing != lowBatteryPulse ||
            this.screenInteractive != screenInteractive
        batteryPct = nextPct
        arcPaint.color = accentColor
        boltPaint.color = accentColor
        this.showBolt = showBolt
        this.lowBatteryPulsing = lowBatteryPulse
        this.screenInteractive = screenInteractive
        syncPulse()
        if (changed) invalidate()
    }

    private fun syncPulse() {
        val shouldPulse = lowBatteryPulsing && screenInteractive && isAttachedToWindow && visibility == VISIBLE
        if (shouldPulse) {
            if (pulseAnimator?.isRunning != true) {
                pulseAnimator = ValueAnimator.ofFloat(0.45f, 1.0f).apply {
                    duration = 750L
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener {
                        pulseAlpha = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            pulseAnimator?.cancel()
            pulseAnimator = null
            pulseAlpha = 1f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncPulse()
    }

    override fun onDetachedFromWindow() {
        pulseAnimator?.cancel()
        pulseAnimator = null
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        syncPulse()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val pad = trackPaint.strokeWidth
        if (cachedW != w || cachedH != h) {
            cachedW = w
            cachedH = h
            arcRect.set(pad, pad, w - pad, h - pad)
            val cx = w * 0.5f
            val cy = h * 0.5f
            val s = minOf(w, h) * 0.24f
            boltPath.reset()
            boltPath.moveTo(cx + s * 0.15f, cy - s * 1.1f)
            boltPath.lineTo(cx - s * 0.72f, cy + s * 0.12f)
            boltPath.lineTo(cx - s * 0.05f, cy + s * 0.12f)
            boltPath.lineTo(cx - s * 0.20f, cy + s * 1.1f)
            boltPath.lineTo(cx + s * 0.72f, cy - s * 0.12f)
            boltPath.lineTo(cx + s * 0.05f, cy - s * 0.12f)
            boltPath.close()
        }

        val alphaInt = (pulseAlpha * 255f).toInt().coerceIn(40, 255)
        arcPaint.alpha = alphaInt
        boltPaint.alpha = alphaInt

        canvas.drawArc(arcRect, 0f, 360f, false, trackPaint)
        val sweep = (batteryPct / 100f) * 360f
        canvas.drawArc(arcRect, -90f, sweep, false, arcPaint)
        if (showBolt) {
            canvas.drawPath(boltPath, boltPaint)
        }
    }
}

/**
 * Barra líquida de carga com crista animada sutil para o cartão expandido de energia.
 * Zero alocações em `onDraw()` e pausa imediata com tela apagada ou carregamento pausado.
 */
class LiquidChargeBarView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(38, 255, 255, 255)
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IslandDesignTokens.POWER_CHARGING
    }
    private val clipPath = Path()
    private val rect = RectF()
    private val fillRect = RectF()

    private var batteryPct = 0
    private var isCharging = false
    private var screenInteractive = true
    private var phase = 0f
    private var animator: ValueAnimator? = null
    private var cachedW = 0f
    private var cachedH = 0f

    fun update(pct: Int, accentColor: Int, charging: Boolean, screenInteractive: Boolean) {
        this.batteryPct = pct.coerceIn(0, 100)
        this.isCharging = charging
        this.screenInteractive = screenInteractive
        fillPaint.color = accentColor
        syncAnimation()
        invalidate()
    }

    private fun syncAnimation() {
        val run = isCharging && screenInteractive && isAttachedToWindow && visibility == VISIBLE
        if (run) {
            if (animator?.isRunning != true) {
                animator = ValueAnimator.ofFloat(0f, (Math.PI * 2.0).toFloat()).apply {
                    duration = 1600L
                    repeatCount = ValueAnimator.INFINITE
                    addUpdateListener {
                        phase = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
        } else {
            animator?.cancel()
            animator = null
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        syncAnimation()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun setVisibility(visibility: Int) {
        super.setVisibility(visibility)
        syncAnimation()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val radius = h * 0.5f
        if (cachedW != w || cachedH != h) {
            cachedW = w
            cachedH = h
            rect.set(0f, 0f, w, h)
            clipPath.reset()
            clipPath.addRoundRect(rect, radius, radius, Path.Direction.CW)
        }

        val save = canvas.save()
        canvas.clipPath(clipPath)
        canvas.drawRect(rect, bgPaint)

        val shimmerFrac = if (isCharging) (sin(phase.toDouble()).toFloat() * 0.015f) else 0f
        val fillFrac = ((batteryPct / 100f) + shimmerFrac).coerceIn(0.04f, 1f)
        fillRect.set(0f, 0f, w * fillFrac, h)
        canvas.drawRoundRect(fillRect, radius, radius, fillPaint)
        canvas.restoreToCount(save)
    }
}

/**
 * Pulso luminoso transitório na borda inferior USB-C quando o carregador é conectado.
 * Janela sempre não-tocável (`FLAG_NOT_TOUCHABLE`) e removida automaticamente após ~900ms.
 */
class ChargingEdgeSurgeOverlay(
    private val context: Context,
    private val useAccessibilityOverlay: Boolean,
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var activeView: EdgeSurgeView? = null
    private var animator: ValueAnimator? = null

    fun trigger(accentColor: Int) {
        mainHandler.post {
            dismissNow()
            val view = EdgeSurgeView(context, accentColor)
            val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
            val type = if (useAccessibilityOverlay) {
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
            } else {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            }
            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                (44f * density).toInt(),
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                title = "UltronUsbEdgeSurge"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                lp.layoutInDisplayCutoutMode =
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }

            try {
                wm.addView(view, lp)
                activeView = view
                animator = ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = 900L
                    interpolator = DecelerateInterpolator()
                    addUpdateListener {
                        view.updateProgress(it.animatedValue as Float)
                    }
                    start()
                }
                mainHandler.postDelayed({ dismissNow() }, 940L)
            } catch (_: Throwable) {
                activeView = null
            }
        }
    }

    fun dismissNow() {
        animator?.cancel()
        animator = null
        val view = activeView ?: return
        activeView = null
        try {
            wm.removeViewImmediate(view)
        } catch (_: Throwable) {
        }
    }

    private class EdgeSurgeView(context: Context, private val accentColor: Int) : View(context) {
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private var progress = 0f
        private var cachedW = 0f
        private var cachedH = 0f

        fun updateProgress(p: Float) {
            progress = p.coerceIn(0f, 1f)
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            val wf = w.toFloat()
            val hf = h.toFloat()
            if (wf <= 0f || hf <= 0f) return
            cachedW = wf
            cachedH = hf
            glowPaint.shader = RadialGradient(
                wf * 0.5f,
                hf,
                (wf * 0.36f).coerceAtLeast(80f),
                IslandDesignTokens.withAlphaFraction(accentColor, 0.72f),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
            linePaint.shader = LinearGradient(
                0f,
                hf,
                wf,
                hf,
                intArrayOf(
                    Color.TRANSPARENT,
                    accentColor,
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.15f, 0.50f, 0.85f),
                Shader.TileMode.CLAMP,
            )
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (cachedW <= 0f || cachedH <= 0f) return
            val fade = if (progress < 0.3f) {
                progress / 0.3f
            } else {
                (1f - (progress - 0.3f) / 0.7f).coerceIn(0f, 1f)
            }
            val alphaInt = (fade * 255f).toInt().coerceIn(0, 255)
            glowPaint.alpha = alphaInt
            linePaint.alpha = alphaInt
            canvas.drawRect(0f, 0f, cachedW, cachedH, glowPaint)
            val barH = 3.5f * resources.displayMetrics.density
            canvas.drawRect(0f, cachedH - barH, cachedW, cachedH, linePaint)
        }
    }
}
