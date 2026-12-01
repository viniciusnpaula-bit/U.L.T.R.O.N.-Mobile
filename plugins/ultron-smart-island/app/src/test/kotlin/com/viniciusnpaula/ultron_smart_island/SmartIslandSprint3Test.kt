package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.model.AppearanceConfig
import com.viniciusnpaula.ultron_smart_island.model.CutoutPosition
import com.viniciusnpaula.ultron_smart_island.model.DisplayCutoutDetector
import com.viniciusnpaula.ultron_smart_island.model.IslandStyle
import com.viniciusnpaula.ultron_smart_island.model.LandscapeMode
import com.viniciusnpaula.ultron_smart_island.model.LayoutConfig
import com.viniciusnpaula.ultron_smart_island.model.OemPreset
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIslandSprint3Test {

    @Test
    fun `OemPreset detectFromManufacturer maps major OEMs and falls back to CUSTOM`() {
        assertEquals(OemPreset.SAMSUNG_ONE_UI, OemPreset.detectFromManufacturer("samsung"))
        assertEquals(OemPreset.XIAOMI_HYPEROS, OemPreset.detectFromManufacturer("Xiaomi"))
        assertEquals(OemPreset.XIAOMI_HYPEROS, OemPreset.detectFromManufacturer("POCO"))
        assertEquals(OemPreset.MOTOROLA_PIXEL_AOSP, OemPreset.detectFromManufacturer("motorola"))
        assertEquals(OemPreset.MOTOROLA_PIXEL_AOSP, OemPreset.detectFromManufacturer("Google"))
        assertEquals(OemPreset.CUSTOM, OemPreset.detectFromManufacturer("UnknownVendor"))
    }

    @Test
    fun `OemPreset applies manufacturer offsets and CutoutPosition WIDE minimum width`() {
        val base = LayoutConfig(offsetX = 18, offsetY = 20, widthDp = 140)

        val samsung = OemPreset.applyPreset(base, OemPreset.SAMSUNG_ONE_UI)
        assertEquals(8, samsung.offsetY)
        assertEquals("SAMSUNG_ONE_UI", samsung.oemPreset)

        val custom = OemPreset.applyPreset(base, OemPreset.CUSTOM)
        assertEquals(18, custom.offsetX)
        assertEquals(20, custom.offsetY)
        assertEquals("CUSTOM", custom.oemPreset)

        val wide = OemPreset.applyCutoutProfile(base, CutoutPosition.WIDE)
        assertEquals(CutoutPosition.WIDE, wide.cutoutPosition)
        assertEquals(0, wide.offsetX)
        assertTrue(wide.widthDp >= 196)
    }

    @Test
    fun `DisplayCutoutDetector classifies left, center, right, and wide punch-holes`() {
        val base = LayoutConfig()

        val center = DisplayCutoutDetector.suggestLayoutFromCutoutRect(
            base = base,
            screenWidthPx = 1080,
            density = 3.0f,
            cutoutLeftPx = 510,
            cutoutTopPx = 24,
            cutoutRightPx = 570,
            cutoutBottomPx = 96,
        )
        assertEquals(CutoutPosition.CENTER, center.cutoutPosition)
        assertEquals(0, center.offsetX)
        assertEquals(8, center.offsetY)

        val left = DisplayCutoutDetector.suggestLayoutFromCutoutRect(
            base = base,
            screenWidthPx = 1080,
            density = 3.0f,
            cutoutLeftPx = 45,
            cutoutTopPx = 24,
            cutoutRightPx = 120,
            cutoutBottomPx = 96,
        )
        assertEquals(CutoutPosition.LEFT, left.cutoutPosition)
        assertTrue(left.offsetX >= 6)

        val right = DisplayCutoutDetector.suggestLayoutFromCutoutRect(
            base = base,
            screenWidthPx = 1080,
            density = 3.0f,
            cutoutLeftPx = 945,
            cutoutTopPx = 24,
            cutoutRightPx = 1020,
            cutoutBottomPx = 96,
        )
        assertEquals(CutoutPosition.RIGHT, right.cutoutPosition)
        assertTrue(right.offsetX >= 6)

        val wideNotch = DisplayCutoutDetector.suggestLayoutFromCutoutRect(
            base = base.copy(style = IslandStyle.NOTCH),
            screenWidthPx = 1080,
            density = 3.0f,
            cutoutLeftPx = 420,
            cutoutTopPx = 24,
            cutoutRightPx = 660,
            cutoutBottomPx = 102,
        )
        assertEquals(CutoutPosition.WIDE, wideNotch.cutoutPosition)
        assertEquals(0, wideNotch.offsetY)
        assertTrue(wideNotch.widthDp >= 196)
    }

    @Test
    fun `SmartIslandConfig persists Sprint 3 appearance and clamps opacity range`() {
        val cfg = SmartIslandConfig(
            layout = LayoutConfig(
                style = IslandStyle.NOTCH,
                cutoutPosition = CutoutPosition.LEFT,
                widthDp = 190,
                heightDp = 38,
                offsetX = 14,
                offsetY = 0,
                cornerRadiusDp = 18,
                oemPreset = "CUSTOM",
            ),
            appearance = AppearanceConfig(
                opacity = 0.2f,
                backgroundColor = "#141418",
                shadowElevationDp = 20,
                glowBorderEnabled = false,
                syncBackgroundWithUltronTheme = true,
                landscapeMode = LandscapeMode.MICRO_BUBBLE,
                autoShowOnNotification = false,
                autoShowDurationMs = 7000L,
            ),
        )

        val decoded = SmartIslandConfig.fromJson(cfg.toJson())
        assertEquals(IslandStyle.NOTCH, decoded.layout.style)
        assertEquals(CutoutPosition.LEFT, decoded.layout.cutoutPosition)
        assertEquals(190, decoded.layout.widthDp)
        assertEquals(0.5f, decoded.appearance.opacity, 0.001f)
        assertFalse(decoded.appearance.glowBorderEnabled)
        assertTrue(decoded.appearance.syncBackgroundWithUltronTheme)
        assertEquals(LandscapeMode.MICRO_BUBBLE, decoded.appearance.landscapeMode)
        assertFalse(decoded.appearance.autoShowOnNotification)
        assertEquals(7000L, decoded.appearance.autoShowDurationMs)
    }
}
