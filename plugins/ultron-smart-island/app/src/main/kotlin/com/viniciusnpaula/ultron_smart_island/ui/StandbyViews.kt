package com.viniciusnpaula.ultron_smart_island.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.LinearLayout

/**
 * Display em matriz LED 5x7 pixelada para porcentagem/watts e standby na cor da persona ou carga.
 * Zero alocações em `onDraw()`.
 */
class LedMatrixTickView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IslandDesignTokens.POWER_CHARGING
    }
    private var textValue = "100%"

    fun update(text: String, color: Int) {
        val next = text.uppercase().take(8)
        val changed = textValue != next || dotPaint.color != color
        textValue = next
        dotPaint.color = color
        if (changed) {
            requestLayout()
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val len = textValue.length.coerceAtLeast(1)
        val charW = 5f * (1.7f * density)
        val spacing = 1.7f * density
        val desiredW = (len * charW + (len - 1) * spacing + 4f * density).toInt()
        val desiredH = (7f * (1.65f * density) + 2f * density).toInt()
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || textValue.isEmpty()) return

        val colsPerGlyph = 5
        val rows = 7
        val totalCols = textValue.length * colsPerGlyph + (textValue.length - 1)
        val cell = minOf(w / totalCols.coerceAtLeast(1), h / rows)
        val radius = cell * 0.36f
        val startX = (w - totalCols * cell) * 0.5f
        val startY = (h - rows * cell) * 0.5f

        var colCursor = 0
        for (ch in textValue) {
            val bitmap = glyphFor(ch)
            for (r in 0 until rows) {
                val mask = bitmap[r]
                for (c in 0 until colsPerGlyph) {
                    if ((mask and (1 shl (4 - c))) != 0) {
                        val cx = startX + (colCursor + c + 0.5f) * cell
                        val cy = startY + (r + 0.5f) * cell
                        canvas.drawCircle(cx, cy, radius, dotPaint)
                    }
                }
            }
            colCursor += colsPerGlyph + 1
        }
    }

    companion object {
        private val GLYPH_EMPTY = intArrayOf(0, 0, 0, 0, 0, 0, 0)
        private val GLYPH_0 = intArrayOf(0b01110, 0b10001, 0b10011, 0b10101, 0b11001, 0b10001, 0b01110)
        private val GLYPH_1 = intArrayOf(0b00100, 0b01100, 0b00100, 0b00100, 0b00100, 0b00100, 0b01110)
        private val GLYPH_2 = intArrayOf(0b01110, 0b10001, 0b00001, 0b00110, 0b01000, 0b10000, 0b11111)
        private val GLYPH_3 = intArrayOf(0b11110, 0b00001, 0b00001, 0b01110, 0b00001, 0b00001, 0b11110)
        private val GLYPH_4 = intArrayOf(0b00010, 0b00110, 0b01010, 0b10010, 0b11111, 0b00010, 0b00010)
        private val GLYPH_5 = intArrayOf(0b11111, 0b10000, 0b11110, 0b00001, 0b00001, 0b10001, 0b01110)
        private val GLYPH_6 = intArrayOf(0b01110, 0b10000, 0b11110, 0b10001, 0b10001, 0b10001, 0b01110)
        private val GLYPH_7 = intArrayOf(0b11111, 0b00001, 0b00010, 0b00100, 0b01000, 0b01000, 0b01000)
        private val GLYPH_8 = intArrayOf(0b01110, 0b10001, 0b10001, 0b01110, 0b10001, 0b10001, 0b01110)
        private val GLYPH_9 = intArrayOf(0b01110, 0b10001, 0b10001, 0b01111, 0b00001, 0b00001, 0b01110)
        private val GLYPH_PCT = intArrayOf(0b11001, 0b11010, 0b00010, 0b00100, 0b01000, 0b01011, 0b10011)
        private val GLYPH_W = intArrayOf(0b10001, 0b10001, 0b10001, 0b10101, 0b10101, 0b11011, 0b10001)
        private val GLYPH_COLON = intArrayOf(0b00000, 0b00100, 0b00100, 0b00000, 0b00100, 0b00100, 0b00000)
        private val GLYPH_DOT = intArrayOf(0b00000, 0b00000, 0b00000, 0b00000, 0b00000, 0b00110, 0b00110)

        fun glyphFor(ch: Char): IntArray = when (ch) {
            '0' -> GLYPH_0
            '1' -> GLYPH_1
            '2' -> GLYPH_2
            '3' -> GLYPH_3
            '4' -> GLYPH_4
            '5' -> GLYPH_5
            '6' -> GLYPH_6
            '7' -> GLYPH_7
            '8' -> GLYPH_8
            '9' -> GLYPH_9
            '%' -> GLYPH_PCT
            'W' -> GLYPH_W
            ':' -> GLYPH_COLON
            '.', ',' -> GLYPH_DOT
            else -> GLYPH_EMPTY
        }
    }
}

/**
 * Feixe sutil de varredura ao desbloquear o aparelho (`ACTION_USER_PRESENT`).
 * Auto-oculta ao concluir e cancela imediatamente se a tela apagar.
 */
class UnlockScanView(context: Context) : View(context) {

    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private var beamProgress = 0f
    private var scanColor = IslandDesignTokens.PERSONA_ULTRON
    private var animator: ValueAnimator? = null
    private var cachedW = 0f
    private var cachedBeamW = 48f
    private var shaderDirty = true

    fun triggerScan(color: Int) {
        if (scanColor != color) {
            scanColor = color
            shaderDirty = true
        }
        visibility = VISIBLE
        animator?.cancel()
        animator = ValueAnimator.ofFloat(-0.2f, 1.2f).apply {
            duration = 620L
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener {
                beamProgress = it.animatedValue as Float
                invalidate()
                if (beamProgress >= 1.19f) {
                    visibility = GONE
                }
            }
            start()
        }
    }

    fun cancelScan() {
        animator?.cancel()
        animator = null
        visibility = GONE
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            cachedW = w.toFloat()
            cachedBeamW = (cachedW * 0.28f).coerceAtLeast(36f)
            shaderDirty = true
        }
    }

    private fun ensureShader() {
        if (!shaderDirty || cachedW <= 0f) return
        shaderDirty = false
        val half = cachedBeamW * 0.5f
        beamPaint.shader = LinearGradient(
            -half,
            0f,
            half,
            0f,
            intArrayOf(
                Color.TRANSPARENT,
                IslandDesignTokens.withAlphaFraction(scanColor, 0.52f),
                Color.TRANSPARENT,
            ),
            null,
            Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || visibility != VISIBLE) return

        ensureShader()
        val center = w * beamProgress
        val half = cachedBeamW * 0.5f
        val save = canvas.save()
        canvas.translate(center, 0f)
        canvas.drawRect(-half, 0f, half, h, beamPaint)
        canvas.restoreToCount(save)
    }
}

/**
 * Constelação U.L.T.R.O.N. com os 4 nós de persona (ULTRON, JARVIS, VISÃO, EDITH).
 * Toque rápido aciona a escuta/barge-in da IA.
 */
class PersonaConstellationView(context: Context) : LinearLayout(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val dotViews = ArrayList<View>(4)
    private val dotPaints = IslandDesignTokens.allPersonaColors

    var onConstellationClick: (() -> Unit)? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val padH = (6f * density).toInt()
        val padV = (4f * density).toInt()
        setPadding(padH, padV, padH, padV)

        for (idx in dotPaints.indices) {
            val dot = View(context).apply {
                val baseSize = (5f * density).toInt()
                layoutParams = LayoutParams(baseSize, baseSize).apply {
                    if (idx > 0) marginStart = (4f * density).toInt()
                }
            }
            dotViews.add(dot)
            addView(dot)
        }
        setOnClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            onConstellationClick?.invoke()
        }
    }

    fun setActivePersona(persona: String?) {
        val activeColor = IslandDesignTokens.personaColor(persona)
        for (idx in dotViews.indices) {
            val dotColor = dotPaints[idx]
            val isActive = dotColor == activeColor
            val sizePx = if (isActive) (7.5f * density).toInt() else (4.5f * density).toInt()
            val v = dotViews[idx]
            val lp = (v.layoutParams as LayoutParams)
            if (lp.width != sizePx || lp.height != sizePx) {
                lp.width = sizePx
                lp.height = sizePx
                v.layoutParams = lp
            }
            v.alpha = if (isActive) 1.0f else 0.42f
            v.setBackgroundColor(dotColor)
            v.clipToOutline = true
            v.outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setOval(0, 0, view.width, view.height)
                }
            }
        }
    }
}
