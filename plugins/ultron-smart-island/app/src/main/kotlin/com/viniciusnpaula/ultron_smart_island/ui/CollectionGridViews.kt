package com.viniciusnpaula.ultron_smart_island.ui

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.viniciusnpaula.ultron_smart_island.R
import kotlin.math.abs

/**
 * Tile `+` arredondado (`38x38dp`, `radius 10dp`) sempre travado como último item
 * do grid de coleções da Smart Island.
 */
class CollectionAddTileView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val cornerPx = 10f * density
    private val plusSizePx = 18f * density
    private val plusStrokePx = 1.75f * density

    private var activeAccentColor: Int = IslandDesignTokens.PERSONA_ULTRON
    private var pressedState: Boolean = false

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = IslandDesignTokens.OBSIDIAN_STEEL_60
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f // 1px hairline
        color = IslandDesignTokens.OBSIDIAN_HAIRLINE_15
    }

    private val plusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = plusStrokePx
        strokeCap = Paint.Cap.ROUND
        color = IslandDesignTokens.OBSIDIAN_HAIRLINE
    }

    init {
        contentDescription = "Adicionar à coleção"
        isClickable = true
        isFocusable = true
    }

    fun setActiveAccentColor(accentColor: Int) {
        if (activeAccentColor != accentColor) {
            activeAccentColor = accentColor
            if (pressedState) invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sizePx = (38f * density).toInt()
        setMeasuredDimension(
            resolveSize(sizePx, widthMeasureSpec),
            resolveSize(sizePx, heightMeasureSpec),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedState = true
                animate().cancel()
                animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                pressedState = false
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                invalidate()
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val halfStroke = 0.5f
        canvas.drawRoundRect(
            halfStroke,
            halfStroke,
            w - halfStroke,
            h - halfStroke,
            cornerPx,
            cornerPx,
            bgPaint,
        )

        borderPaint.color = if (pressedState) {
            activeAccentColor
        } else {
            IslandDesignTokens.OBSIDIAN_HAIRLINE_15
        }
        borderPaint.strokeWidth = if (pressedState) (1.25f * density) else 1f
        canvas.drawRoundRect(
            halfStroke,
            halfStroke,
            w - halfStroke,
            h - halfStroke,
            cornerPx,
            cornerPx,
            borderPaint,
        )

        val cx = w * 0.5f
        val cy = h * 0.5f
        val arm = plusSizePx * 0.5f
        canvas.drawLine(cx - arm, cy, cx + arm, cy, plusPaint)
        canvas.drawLine(cx, cy - arm, cx, cy + arm, plusPaint)
    }
}

/**
 * Micro-orbe interativo sempre visível à direita da pílula compacta:
 * - 1 toque: escuta / barge-in
 * - 2 toques: play/pause mídia ou hard-stop TTS
 * - Swipe horizontal: alterna título da faixa vs status do assistente
 */
class MicroOrbView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * density
    }
    private val specPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(215, 255, 255, 255)
    }

    private var accentColor: Int = IslandDesignTokens.PERSONA_ULTRON
    private var audioLevel: Float = 0f
    private var activeListening: Boolean = false
    private var lastW = 0f
    private var lastH = 0f
    private var shaderAccent = 0

    var onSingleTap: (() -> Unit)? = null
    var onDoubleTap: (() -> Unit)? = null
    var onHorizontalSwipe: (() -> Unit)? = null

    private var downX = 0f
    private var downY = 0f
    private var swipeConsumed = false

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (swipeConsumed) return false
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onSingleTap?.invoke()
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (swipeConsumed) return false
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onDoubleTap?.invoke()
                return true
            }
        },
    )

    init {
        contentDescription = "Orbe interativo"
        isClickable = true
        isFocusable = true
    }

    fun update(accent: Int, level: Float, listening: Boolean) {
        val clamped = level.coerceIn(0f, 1f)
        val changed = accentColor != accent ||
            abs(audioLevel - clamped) > 0.02f ||
            activeListening != listening
        accentColor = accent
        audioLevel = clamped
        activeListening = listening
        if (changed) {
            if (shaderAccent != accent) {
                glowPaint.shader = null
            }
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val sizePx = (24f * density).toInt()
        setMeasuredDimension(
            resolveSize(sizePx, widthMeasureSpec),
            resolveSize(sizePx, heightMeasureSpec),
        )
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                swipeConsumed = false
                parent?.requestDisallowInterceptTouchEvent(true)
                animate().cancel()
                animate().scaleX(0.90f).scaleY(0.90f).setDuration(80L).start()
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downX
                val dy = event.rawY - downY
                if (!swipeConsumed && abs(dx) > touchSlop * 1.4f && abs(dx) > abs(dy) * 1.2f) {
                    swipeConsumed = true
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onHorizontalSwipe?.invoke()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                animate().cancel()
                animate().scaleX(1f).scaleY(1f).setDuration(130L).start()
            }
        }
        gestureDetector.onTouchEvent(event)
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f
        val cy = h * 0.5f
        val maxR = minOf(w, h) * 0.48f
        if (glowPaint.shader == null || lastW != w || lastH != h || shaderAccent != accentColor) {
            lastW = w
            lastH = h
            shaderAccent = accentColor
            glowPaint.shader = RadialGradient(
                cx,
                cy,
                maxR,
                intArrayOf(
                    IslandDesignTokens.withAlphaFraction(accentColor, 0.58f),
                    IslandDesignTokens.withAlphaFraction(accentColor, 0.12f),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.2f, 0.72f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }

        val gain = (1.0f + audioLevel * 0.28f + if (activeListening) 0.12f else 0f).coerceAtMost(1.35f)
        canvas.drawCircle(cx, cy, maxR * gain.coerceAtMost(1.05f), glowPaint)

        val coreR = (minOf(w, h) * 0.25f) * (0.94f + audioLevel * 0.22f)
        corePaint.color = accentColor
        canvas.drawCircle(cx, cy, coreR, corePaint)

        ringPaint.color = IslandDesignTokens.withAlphaFraction(
            if (activeListening) Color.WHITE else accentColor,
            if (activeListening) 0.72f else 0.48f,
        )
        canvas.drawCircle(cx, cy, coreR + 2.2f * density, ringPaint)
        canvas.drawCircle(cx - coreR * 0.28f, cy - coreR * 0.28f, coreR * 0.26f, specPaint)
    }
}

/**
 * Helper compartilhado para renderizar o grid de coleções (`38x38dp`, `gap: 10dp`)
 * com reordenação/remoção por long-press (zero badges `x`) e o tile `+` sempre por último.
 */
object CollectionGridHelper {

    fun populateGrid(
        context: Context,
        container: LinearLayout,
        packages: List<String>,
        accentColor: Int,
        columns: Int = 5,
        onLaunchApp: (String) -> Unit,
        onUpdatePackages: (List<String>) -> Unit,
        onAddClick: () -> Unit,
    ) {
        container.removeAllViews()
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        fun dp(v: Int): Int = (v * density).toInt()
        val gapPx = dp(10)
        val tileSizePx = dp(38)

        // Monta itens: apps salvos + marcador nulo representando o tile "+" travado no fim.
        val items: List<String?> = packages + listOf(null)
        val rows = items.chunked(columns.coerceAtLeast(1))

        for ((rowIdx, rowItems) in rows.withIndex()) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                if (rowIdx > 0) {
                    setPadding(0, gapPx, 0, 0)
                }
            }
            for ((colIdx, pkg) in rowItems.withIndex()) {
                val itemLp = LinearLayout.LayoutParams(tileSizePx, tileSizePx).apply {
                    if (colIdx > 0) marginStart = gapPx
                }
                if (pkg == null) {
                    val addTile = CollectionAddTileView(context).apply {
                        layoutParams = itemLp
                        setActiveAccentColor(accentColor)
                        setOnClickListener {
                            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                            onAddClick()
                        }
                    }
                    row.addView(addTile)
                } else {
                    val appTile = buildSavedAppTile(
                        context = context,
                        pkg = pkg,
                        tileSizePx = tileSizePx,
                        cornerPx = 10f * density,
                        accentColor = accentColor,
                        onTap = { onLaunchApp(pkg) },
                        onLongPress = {
                            showSavedAppMenu(
                                context = context,
                                pkg = pkg,
                                packages = packages,
                                onUpdatePackages = onUpdatePackages,
                            )
                        },
                    )
                    appTile.layoutParams = itemLp
                    row.addView(appTile)
                }
            }
            container.addView(row)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun buildSavedAppTile(
        context: Context,
        pkg: String,
        tileSizePx: Int,
        cornerPx: Float,
        accentColor: Int,
        onTap: () -> Unit,
        onLongPress: () -> Unit,
    ): View {
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val label = resolveShortLabel(context, pkg)

        val tile = FrameLayout(context).apply {
            contentDescription = label
            isClickable = true
            isFocusable = true
            background = GradientDrawable().apply {
                cornerRadius = cornerPx
                setColor(IslandDesignTokens.OBSIDIAN_STEEL_60)
                setStroke(1, IslandDesignTokens.OBSIDIAN_HAIRLINE_15)
            }
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                onTap()
            }
            setOnLongClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                onLongPress()
                true
            }
            setOnTouchListener { v, ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        v.animate().cancel()
                        v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(90L).start()
                        (v.background as? GradientDrawable)?.setStroke(
                            (1.25f * density).toInt().coerceAtLeast(1),
                            accentColor,
                        )
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        v.animate().cancel()
                        v.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                        (v.background as? GradientDrawable)?.setStroke(
                            1,
                            IslandDesignTokens.OBSIDIAN_HAIRLINE_15,
                        )
                    }
                }
                false
            }
        }

        val iconPad = (6f * density).toInt()
        val iconView = ImageView(context).apply {
            layoutParams = FrameLayout.LayoutParams(
                tileSizePx - iconPad * 2,
                tileSizePx - iconPad * 2,
                Gravity.CENTER,
            )
            scaleType = ImageView.ScaleType.CENTER_CROP
            clipToOutline = true
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(v: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, v.width, v.height, 6f * density)
                }
            }
        }

        val cached = AppIconCache.getCachedBitmap(pkg)
        if (cached != null) {
            iconView.setImageBitmap(cached)
        } else {
            iconView.setImageResource(R.drawable.ic_island_apps)
            iconView.imageTintList = ColorStateList.valueOf(IslandDesignTokens.TEXT_SECONDARY)
            AppIconCache.loadBitmapAsync(context, pkg, 64) { bmp ->
                if (bmp != null) {
                    iconView.imageTintList = null
                    iconView.setImageBitmap(bmp)
                }
            }
        }

        tile.addView(iconView)
        return tile
    }

    private fun showSavedAppMenu(
        context: Context,
        pkg: String,
        packages: List<String>,
        onUpdatePackages: (List<String>) -> Unit,
    ) {
        val idx = packages.indexOf(pkg)
        if (idx < 0) return
        val label = resolveShortLabel(context, pkg)
        val options = mutableListOf<Pair<String, () -> Unit>>()
        if (idx > 0) {
            options.add("Mover para esquerda" to {
                val next = packages.toMutableList()
                next[idx] = next[idx - 1]
                next[idx - 1] = pkg
                onUpdatePackages(next)
            })
        }
        if (idx < packages.lastIndex) {
            options.add("Mover para direita" to {
                val next = packages.toMutableList()
                next[idx] = next[idx + 1]
                next[idx + 1] = pkg
                onUpdatePackages(next)
            })
        }
        options.add("Remover da coleção" to {
            onUpdatePackages(packages.filterNot { it == pkg })
        })

        try {
            val dlg = AlertDialog.Builder(context)
                .setTitle(label)
                .setItems(options.map { it.first }.toTypedArray()) { _, which ->
                    options.getOrNull(which)?.second?.invoke()
                }
                .create()
            if (context !is android.app.Activity) {
                dlg.window?.setType(android.view.WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
            }
            dlg.show()
        } catch (_: Throwable) {
            // Fallback seguro caso o WindowManager bloqueie AlertDialog em overlay sem token.
            onUpdatePackages(packages.filterNot { it == pkg })
        }
    }

    private fun resolveShortLabel(context: Context, pkg: String): String {
        return try {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            context.packageManager.getApplicationLabel(ai).toString()
        } catch (_: Throwable) {
            pkg.substringAfterLast('.').replaceFirstChar { it.uppercase() }
        }
    }
}
