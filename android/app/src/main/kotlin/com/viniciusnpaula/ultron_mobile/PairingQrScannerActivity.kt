package com.viniciusnpaula.ultron_mobile

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.ResultPoint
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.BarcodeResult
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory

/**
 * Leitor de QR Code tático do U.L.T.R.O.N. Mobile para pareamento com o Desktop:
 * - Decodificação exclusiva de QR Code com autofoco contínuo
 * - Mira central escurecida com cantos luminosos e linha de varredura animada
 * - Controle de lanterna (flash) e atalho para colar link / inserir manualmente
 */
class PairingQrScannerActivity : Activity() {

    companion object {
        const val EXTRA_SCAN_RESULT = "SCAN_RESULT"
        const val EXTRA_ACCENT_COLOR = "ACCENT_COLOR"
        const val ACTION_PASTE_LINK = "__PASTE_LINK__"
    }

    private var barcodeView: DecoratedBarcodeView? = null
    private var reticleOverlay: ScannerReticleOverlayView? = null
    private var torchButton: TextView? = null
    private var torchEnabled = false
    private var decodedHandled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val accentColor = intent.getIntExtra(EXTRA_ACCENT_COLOR, Color.rgb(241, 13, 40))

        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }

        val scanner = DecoratedBarcodeView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setStatusText("")
            viewFinder?.visibility = View.GONE
            barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            barcodeView.cameraSettings.apply {
                isAutoFocusEnabled = true
                isContinuousFocusEnabled = true
            }
        }
        barcodeView = scanner
        root.addView(scanner)

        val overlay = ScannerReticleOverlayView(this, accentColor).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
        }
        reticleOverlay = overlay
        root.addView(overlay)

        // Barra superior HUD
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dpToPx(16f), statusBarTopPadding() + dpToPx(12f), dpToPx(16f), dpToPx(12f))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.TOP,
            )
        }

        val closeBtn = buildPillButton("✕ Fechar", Color.argb(190, 20, 20, 26), Color.WHITE) {
            setResult(Activity.RESULT_CANCELED)
            finish()
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dpToPx(10f), 0, dpToPx(10f), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "PAREAR COM PC"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            letterSpacing = 0.08f
            gravity = Gravity.CENTER
        })
        titleCol.addView(TextView(this).apply {
            text = "U.L.T.R.O.N. Desktop LAN / Tailscale"
            setTextColor(Color.rgb(186, 186, 198))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10.5f)
            gravity = Gravity.CENTER
        })

        val torchBtn = buildPillButton("Lanterna: OFF", Color.argb(190, 20, 20, 26), Color.WHITE) {
            toggleTorch()
        }
        torchButton = torchBtn

        topBar.addView(closeBtn)
        topBar.addView(titleCol)
        topBar.addView(torchBtn)
        root.addView(topBar)

        // Cartão inferior de orientação + atalho colar/manual
        val bottomCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpToPx(18f), dpToPx(16f), dpToPx(18f), navBarBottomPadding() + dpToPx(18f))
            background = GradientDrawable().apply {
                setColor(Color.argb(226, 12, 12, 16))
                cornerRadii = floatArrayOf(
                    dpToPx(20f).toFloat(), dpToPx(20f).toFloat(),
                    dpToPx(20f).toFloat(), dpToPx(20f).toFloat(),
                    0f, 0f, 0f, 0f,
                )
                setStroke(dpToPx(1f), Color.argb(90, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM,
            )
        }

        bottomCard.addView(TextView(this).apply {
            text = "Centralize o QR Code exibido no U.L.T.R.O.N. Desktop"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
        })
        bottomCard.addView(TextView(this).apply {
            text = "1. No PC, clique em \"Parear Celular\" na barra superior\n" +
                "2. Garanta que o celular e o PC estão no mesmo Wi-Fi ou Tailscale"
            setTextColor(Color.rgb(176, 176, 190))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dpToPx(6f), 0, dpToPx(12f))
            gravity = Gravity.CENTER
        })

        val pasteBtn = TextView(this).apply {
            text = "Colar link ultron://pair (área de transferência)"
            setTextColor(accentColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(dpToPx(14f), dpToPx(11f), dpToPx(14f), dpToPx(11f))
            background = GradientDrawable().apply {
                setColor(Color.argb(34, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                cornerRadius = dpToPx(10f).toFloat()
                setStroke(dpToPx(1f), Color.argb(135, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
            setOnClickListener {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_SCAN_RESULT, ACTION_PASTE_LINK))
                finish()
            }
        }
        bottomCard.addView(pasteBtn)
        root.addView(bottomCard)

        setContentView(root)

        scanner.decodeSingle(object : BarcodeCallback {
            override fun barcodeResult(result: BarcodeResult?) {
                val raw = result?.text?.trim().orEmpty()
                if (raw.isEmpty() || decodedHandled) return
                decodedHandled = true
                scanner.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_SCAN_RESULT, raw))
                finish()
            }

            override fun possibleResultPoints(resultPoints: MutableList<ResultPoint>?) = Unit
        })
    }

    private fun toggleTorch() {
        val scanner = barcodeView ?: return
        torchEnabled = !torchEnabled
        try {
            if (torchEnabled) {
                scanner.setTorchOn()
            } else {
                scanner.setTorchOff()
            }
        } catch (_: Exception) {
            torchEnabled = false
        }
        torchButton?.text = if (torchEnabled) "Lanterna: ON" else "Lanterna: OFF"
    }

    private fun buildPillButton(
        label: String,
        bgColor: Int,
        fgColor: Int,
        onClick: () -> Unit,
    ): TextView = TextView(this).apply {
        text = label
        setTextColor(fgColor)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        setPadding(dpToPx(12f), dpToPx(8f), dpToPx(12f), dpToPx(8f))
        background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadius = dpToPx(18f).toFloat()
            setStroke(dpToPx(1f), Color.argb(72, 255, 255, 255))
        }
        setOnClickListener { onClick() }
    }

    private fun statusBarTopPadding(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dpToPx(24f)
    }

    private fun navBarBottomPadding(): Int {
        val id = resources.getIdentifier("navigation_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dpToPx(12f)
    }

    private fun dpToPx(dp: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp, resources.displayMetrics).toInt()

    override fun onResume() {
        super.onResume()
        barcodeView?.resume()
        reticleOverlay?.startLaser()
    }

    override fun onPause() {
        reticleOverlay?.stopLaser()
        barcodeView?.pause()
        super.onPause()
    }

    private class ScannerReticleOverlayView(
        context: Context,
        private val accentColor: Int,
    ) : View(context) {

        private var laserFraction = 0f
        private var animator: ValueAnimator? = null
        private val frameRect = RectF()
        private val cornerPath = Path()

        private val scrimPaint = Paint().apply {
            color = Color.argb(158, 4, 4, 8)
            style = Paint.Style.FILL
        }
        private val clearPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val subtleBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(85, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = dp(1.2f)
        }
        private val cornerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.STROKE
            strokeWidth = dp(3.5f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val laserPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2.4f)
        }

        init {
            setLayerType(LAYER_TYPE_HARDWARE, null)
        }

        fun startLaser() {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 1900L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    laserFraction = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopLaser() {
            animator?.cancel()
            animator = null
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            val side = (minOf(w, h) * 0.66f).coerceIn(dp(200f), dp(300f))
            val left = (w - side) / 2f
            val top = (h * 0.44f - side / 2f).coerceAtLeast(dp(86f))
            frameRect.set(left, top, left + side, top + side)

            val r = dp(18f)
            canvas.drawRect(0f, 0f, w, h, scrimPaint)
            canvas.drawRoundRect(frameRect, r, r, clearPaint)
            canvas.drawRoundRect(frameRect, r, r, subtleBorderPaint)

            // Cantoneiras táticas
            val c = dp(28f)
            cornerPath.reset()
            // Top-left
            cornerPath.moveTo(frameRect.left, frameRect.top + c)
            cornerPath.lineTo(frameRect.left, frameRect.top + r)
            cornerPath.quadTo(frameRect.left, frameRect.top, frameRect.left + r, frameRect.top)
            cornerPath.lineTo(frameRect.left + c, frameRect.top)
            // Top-right
            cornerPath.moveTo(frameRect.right - c, frameRect.top)
            cornerPath.lineTo(frameRect.right - r, frameRect.top)
            cornerPath.quadTo(frameRect.right, frameRect.top, frameRect.right, frameRect.top + r)
            cornerPath.lineTo(frameRect.right, frameRect.top + c)
            // Bottom-right
            cornerPath.moveTo(frameRect.right, frameRect.bottom - c)
            cornerPath.lineTo(frameRect.right, frameRect.bottom - r)
            cornerPath.quadTo(frameRect.right, frameRect.bottom, frameRect.right - r, frameRect.bottom)
            cornerPath.lineTo(frameRect.right - c, frameRect.bottom)
            // Bottom-left
            cornerPath.moveTo(frameRect.left + c, frameRect.bottom)
            cornerPath.lineTo(frameRect.left + r, frameRect.bottom)
            cornerPath.quadTo(frameRect.left, frameRect.bottom, frameRect.left, frameRect.bottom - r)
            cornerPath.lineTo(frameRect.left, frameRect.bottom - c)
            canvas.drawPath(cornerPath, cornerPaint)

            // Linha animada de varredura
            val pad = dp(12f)
            val ly = frameRect.top + pad + (frameRect.height() - pad * 2f) * laserFraction
            laserPaint.shader = LinearGradient(
                frameRect.left + pad,
                ly,
                frameRect.right - pad,
                ly,
                intArrayOf(Color.TRANSPARENT, accentColor, Color.TRANSPARENT),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawLine(frameRect.left + pad, ly, frameRect.right - pad, ly, laserPaint)
        }

        private fun dp(v: Float): Float =
            TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    }
}
