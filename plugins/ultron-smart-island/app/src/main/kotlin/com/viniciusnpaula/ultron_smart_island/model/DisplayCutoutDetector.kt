package com.viniciusnpaula.ultron_smart_island.model

import android.app.Activity
import android.os.Build
import kotlin.math.roundToInt

object DisplayCutoutDetector {

    fun detectFromActivity(activity: Activity, base: LayoutConfig): LayoutConfig? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        val insets = activity.window?.decorView?.rootWindowInsets ?: return null
        val cutout = insets.displayCutout ?: return null
        val rect = cutout.boundingRects.firstOrNull() ?: return null
        val metrics = activity.resources.displayMetrics
        if (metrics.widthPixels <= 0 || metrics.density <= 0f) return null
        return suggestLayoutFromCutoutRect(
            base = base,
            screenWidthPx = metrics.widthPixels,
            density = metrics.density,
            cutoutLeftPx = rect.left,
            cutoutTopPx = rect.top,
            cutoutRightPx = rect.right,
            cutoutBottomPx = rect.bottom,
        )
    }

    /**
     * Calcula dimensões e posição sugeridas a partir do retângulo de recorte da câmera.
     */
    fun suggestLayoutFromCutoutRect(
        base: LayoutConfig,
        screenWidthPx: Int,
        density: Float,
        cutoutLeftPx: Int,
        cutoutTopPx: Int,
        cutoutRightPx: Int,
        cutoutBottomPx: Int,
    ): LayoutConfig {
        val safeWidth = screenWidthPx.coerceAtLeast(1)
        val safeDensity = density.coerceAtLeast(0.75f)
        val cutoutWidthDp = ((cutoutRightPx - cutoutLeftPx).coerceAtLeast(0) / safeDensity).roundToInt()
        val cutoutHeightDp = ((cutoutBottomPx - cutoutTopPx).coerceAtLeast(0) / safeDensity).roundToInt()
        val cutoutTopDp = (cutoutTopPx.coerceAtLeast(0) / safeDensity).roundToInt()

        val centerRatio = ((cutoutLeftPx + cutoutRightPx) / 2f) / safeWidth
        val position = when {
            centerRatio < 0.35f -> CutoutPosition.LEFT
            centerRatio > 0.65f -> CutoutPosition.RIGHT
            cutoutWidthDp >= 54 -> CutoutPosition.WIDE
            else -> CutoutPosition.CENTER
        }

        val suggestedWidth = (cutoutWidthDp + 96).coerceIn(132, 240)
        val suggestedHeight = (cutoutHeightDp + 6).coerceIn(30, 48)
        val suggestedOffsetY = if (base.style == IslandStyle.NOTCH) {
            0
        } else {
            cutoutTopDp.coerceIn(4, 24)
        }
        val suggestedOffsetX = when (position) {
            CutoutPosition.LEFT -> (cutoutLeftPx / safeDensity).roundToInt().coerceIn(6, 48)
            CutoutPosition.RIGHT ->
                ((safeWidth - cutoutRightPx) / safeDensity).roundToInt().coerceIn(6, 48)
            CutoutPosition.CENTER, CutoutPosition.WIDE -> 0
        }

        return base.copy(
            cutoutPosition = position,
            widthDp = if (position == CutoutPosition.WIDE) maxOf(suggestedWidth, 196) else suggestedWidth,
            heightDp = suggestedHeight,
            offsetX = suggestedOffsetX,
            offsetY = suggestedOffsetY,
        )
    }
}
