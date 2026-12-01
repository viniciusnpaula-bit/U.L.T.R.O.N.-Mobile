package com.viniciusnpaula.ultron_smart_island.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Drawable customizado com alocação zero no loop de renderização (`draw`).
 * Desenha superfície Obsidian, núcleo OLED preto para camuflagem de recorte,
 * brilho radial duplo (esquerda/direita) e contorno hairline de 0.8dp.
 */
class IslandBackgroundDrawable : Drawable() {

    private val surfacePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val leftGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rightGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val cutoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IslandDesignTokens.CUTOUT_CORE_BLACK
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }

    private val clipPath = Path()
    private val borderPath = Path()
    private val shapeRect = RectF()
    private val borderRect = RectF()
    private val cutoutRect = RectF()
    private val notchRadii = FloatArray(8)

    private var surfaceColor = IslandDesignTokens.OBSIDIAN_SURFACE
    private var surfaceAlphaFraction = IslandDesignTokens.OBSIDIAN_ALPHA_DEFAULT
    private var leftGlowColor = IslandDesignTokens.PERSONA_ULTRON
    private var rightGlowColor = IslandDesignTokens.PERSONA_ULTRON
    private var glowEnabled = true
    private var hairlineColor = IslandDesignTokens.PERSONA_ULTRON
    private var hairlineAlphaFraction = IslandDesignTokens.HAIRLINE_ALPHA_ACTIVE
    private var cornerRadiusPx = 24f
    private var isNotch = false
    private var isOval = false
    private var camouflageCutout = false
    private var density = 3f

    private var cachedWidth = -1
    private var cachedHeight = -1
    private var shadersDirty = true

    fun configure(
        surfaceColor: Int,
        surfaceAlphaFraction: Float,
        leftGlowColor: Int,
        rightGlowColor: Int,
        glowEnabled: Boolean,
        hairlineColor: Int,
        hairlineAlphaFraction: Float,
        cornerRadiusPx: Float,
        isNotch: Boolean,
        isOval: Boolean,
        camouflageCutout: Boolean,
        density: Float,
    ) {
        val changed = this.surfaceColor != surfaceColor ||
            this.surfaceAlphaFraction != surfaceAlphaFraction ||
            this.leftGlowColor != leftGlowColor ||
            this.rightGlowColor != rightGlowColor ||
            this.glowEnabled != glowEnabled ||
            this.hairlineColor != hairlineColor ||
            this.hairlineAlphaFraction != hairlineAlphaFraction ||
            this.cornerRadiusPx != cornerRadiusPx ||
            this.isNotch != isNotch ||
            this.isOval != isOval ||
            this.camouflageCutout != camouflageCutout ||
            this.density != density

        if (!changed) return

        this.surfaceColor = surfaceColor
        this.surfaceAlphaFraction = surfaceAlphaFraction
        this.leftGlowColor = leftGlowColor
        this.rightGlowColor = rightGlowColor
        this.glowEnabled = glowEnabled
        this.hairlineColor = hairlineColor
        this.hairlineAlphaFraction = hairlineAlphaFraction
        this.cornerRadiusPx = cornerRadiusPx
        this.isNotch = isNotch
        this.isOval = isOval
        this.camouflageCutout = camouflageCutout
        this.density = density.coerceAtLeast(1f)
        this.shadersDirty = true
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        shadersDirty = true
    }

    private fun rebuildGeometryAndShadersIfNeeded(w: Int, h: Int) {
        if (!shadersDirty && cachedWidth == w && cachedHeight == h) return
        cachedWidth = w
        cachedHeight = h
        shadersDirty = false

        val wf = w.toFloat()
        val hf = h.toFloat()
        val strokePx = (IslandDesignTokens.HAIRLINE_WIDTH_DP * density).coerceAtLeast(1.5f)
        val halfStroke = strokePx * 0.5f

        shapeRect.set(0f, 0f, wf, hf)
        borderRect.set(halfStroke, halfStroke, wf - halfStroke, hf - halfStroke)
        borderPaint.strokeWidth = strokePx

        clipPath.reset()
        when {
            isOval -> {
                clipPath.addOval(shapeRect, Path.Direction.CW)
            }
            isNotch -> {
                notchRadii[0] = 0f
                notchRadii[1] = 0f
                notchRadii[2] = 0f
                notchRadii[3] = 0f
                notchRadii[4] = cornerRadiusPx
                notchRadii[5] = cornerRadiusPx
                notchRadii[6] = cornerRadiusPx
                notchRadii[7] = cornerRadiusPx
                clipPath.addRoundRect(shapeRect, notchRadii, Path.Direction.CW)
                borderPath.reset()
                borderPath.addRoundRect(borderRect, notchRadii, Path.Direction.CW)
            }
            else -> {
                clipPath.addRoundRect(shapeRect, cornerRadiusPx, cornerRadiusPx, Path.Direction.CW)
            }
        }

        surfacePaint.color = IslandDesignTokens.withAlphaFraction(surfaceColor, surfaceAlphaFraction)

        if (glowEnabled) {
            val radiusL = (wf * 0.55f).coerceAtLeast(48f)
            val leftStart = IslandDesignTokens.withAlphaFraction(leftGlowColor, 0.21f)
            leftGlowPaint.shader = RadialGradient(
                wf * 0.14f,
                hf * 0.5f,
                radiusL,
                leftStart,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )

            val radiusR = (wf * 0.50f).coerceAtLeast(48f)
            val rightStart = IslandDesignTokens.withAlphaFraction(rightGlowColor, 0.18f)
            rightGlowPaint.shader = RadialGradient(
                wf * 0.88f,
                hf * 0.5f,
                radiusR,
                rightStart,
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP,
            )
        } else {
            leftGlowPaint.shader = null
            rightGlowPaint.shader = null
        }

        val borderStrong = IslandDesignTokens.withAlphaFraction(
            hairlineColor,
            hairlineAlphaFraction.coerceIn(0.08f, 0.55f),
        )
        val borderSoft = IslandDesignTokens.withAlphaFraction(
            IslandDesignTokens.GLASS_WHITE_NEUTRAL,
            (hairlineAlphaFraction * 0.60f).coerceIn(0.06f, 0.25f),
        )
        borderPaint.shader = LinearGradient(
            0f,
            0f,
            wf,
            hf,
            borderStrong,
            borderSoft,
            Shader.TileMode.CLAMP,
        )
    }

    override fun draw(canvas: Canvas) {
        val w = bounds.width()
        val h = bounds.height()
        if (w <= 0 || h <= 0) return

        rebuildGeometryAndShadersIfNeeded(w, h)

        val saveCount = canvas.save()
        canvas.clipPath(clipPath)

        canvas.drawRect(shapeRect, surfacePaint)

        if (glowEnabled) {
            canvas.drawRect(shapeRect, leftGlowPaint)
            canvas.drawRect(shapeRect, rightGlowPaint)
        }

        if (camouflageCutout && !isOval) {
            val cutoutW = (28f * density).coerceAtMost(w * 0.36f)
            val cutoutH = (22f * density).coerceAtMost(h * 0.72f)
            val cx = w * 0.5f
            cutoutRect.set(cx - cutoutW * 0.5f, 0f, cx + cutoutW * 0.5f, cutoutH)
            canvas.drawRoundRect(cutoutRect, cutoutH * 0.5f, cutoutH * 0.5f, cutoutPaint)
        }

        canvas.restoreToCount(saveCount)

        when {
            isOval -> canvas.drawOval(borderRect, borderPaint)
            isNotch -> canvas.drawPath(borderPath, borderPaint)
            else -> canvas.drawRoundRect(borderRect, cornerRadiusPx, cornerRadiusPx, borderPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        surfacePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        surfacePaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
