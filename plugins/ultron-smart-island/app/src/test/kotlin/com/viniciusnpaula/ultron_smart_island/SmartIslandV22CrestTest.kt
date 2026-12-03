package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.data.IslandClipboardShelf
import com.viniciusnpaula.ultron_smart_island.model.ActivityKind
import com.viniciusnpaula.ultron_smart_island.model.AppearanceConfig
import com.viniciusnpaula.ultron_smart_island.model.GestureActionEngine
import com.viniciusnpaula.ultron_smart_island.model.GestureDirection
import com.viniciusnpaula.ultron_smart_island.model.GestureOutcome
import com.viniciusnpaula.ultron_smart_island.model.GesturesConfig
import com.viniciusnpaula.ultron_smart_island.model.IslandMode
import com.viniciusnpaula.ultron_smart_island.model.IslandPriorityQueue
import com.viniciusnpaula.ultron_smart_island.model.IslandThemePreset
import com.viniciusnpaula.ultron_smart_island.model.IslandTimerEngine
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.model.ToolsConfig
import com.viniciusnpaula.ultron_smart_island.service.CrestQuickPanelHelper
import com.viniciusnpaula.ultron_smart_island.service.LrcLine
import com.viniciusnpaula.ultron_smart_island.service.LrclibLyricsClient
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SmartIslandV22CrestTest {

    @Before
    fun setup() {
        IslandClipboardShelf.clear()
        SmartIslandStateStore.clearTimer()
        SmartIslandStateStore.resetToIdle()
    }

    @Test
    fun `IslandDesignTokens resolves all 5 Crest and system presets with readable luminance`() {
        val obsidian = IslandDesignTokens.resolveThemePalette("OBSIDIAN", "JARVIS")
        assertEquals(IslandDesignTokens.OBSIDIAN_SURFACE, obsidian.surfaceColor)
        assertEquals(IslandDesignTokens.PERSONA_JARVIS, obsidian.primaryAccent)

        val dusk = IslandDesignTokens.resolveThemePalette("DUSK", "ULTRON")
        assertEquals(IslandDesignTokens.DUSK_SURFACE, dusk.surfaceColor)
        assertEquals(IslandDesignTokens.DUSK_ACCENT, dusk.primaryAccent)
        assertTrue(IslandDesignTokens.relativeLuminance(dusk.primaryAccent) >= 0.27f)

        val dracula = IslandDesignTokens.resolveThemePalette("DRACULA", "ULTRON")
        assertEquals(IslandDesignTokens.DRACULA_SURFACE, dracula.surfaceColor)
        assertEquals(IslandDesignTokens.DRACULA_ACCENT, dracula.primaryAccent)
        assertEquals(IslandDesignTokens.DRACULA_SECONDARY, dracula.secondaryAccent)

        val everforest = IslandDesignTokens.resolveThemePalette("EVERFOREST", "ULTRON")
        assertEquals(IslandDesignTokens.EVERFOREST_SURFACE, everforest.surfaceColor)

        val sysDark = IslandDesignTokens.resolveThemePalette(
            "SYSTEM_ACCENT",
            "ULTRON",
            systemAccentColor = 0xFF040507.toInt(),
        )
        assertEquals(IslandDesignTokens.OBSIDIAN_SURFACE, sysDark.surfaceColor)
        assertTrue(IslandDesignTokens.relativeLuminance(sysDark.primaryAccent) >= 0.27f)
    }

    @Test
    fun `IslandTimerEngine lifecycle and IslandPriorityQueue TIMER ranking`() {
        val now = 1_000_000L
        val timer = IslandTimerEngine.createTimer(durationMinutes = 25, label = "Deep Work", nowMs = now)
        assertTrue(timer.isRunning)
        assertEquals(1_500_000L, timer.effectiveRemainingMs(now))
        assertEquals("25:00", IslandTimerEngine.formatRemaining(timer.effectiveRemainingMs(now)))

        val paused = IslandTimerEngine.pause(timer, nowMs = now + 60_000L)
        assertFalse(paused.isRunning)
        assertEquals(1_440_000L, paused.effectiveRemainingMs(now + 120_000L))
        assertEquals("24:00", IslandTimerEngine.formatRemaining(paused.effectiveRemainingMs(now + 120_000L)))

        val resumed = IslandTimerEngine.resume(paused, nowMs = now + 120_000L)
        assertTrue(resumed.isRunning)
        val plusOne = IslandTimerEngine.addSeconds(resumed, 60, nowMs = now + 120_000L)
        assertEquals(1_500_000L, plusOne.effectiveRemainingMs(now + 120_000L))
        assertEquals("1:01:05", IslandTimerEngine.formatRemaining(3_665_000L))

        val timerOverMedia = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.IDLE,
            hasNotification = false,
            hasActiveMedia = true,
            hasActiveTimer = true,
        )
        assertEquals(ActivityKind.TIMER, timerOverMedia.primary)
        assertEquals(ActivityKind.MEDIA, timerOverMedia.secondary)

        val notifOverTimer = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.IDLE,
            hasNotification = true,
            hasActiveMedia = true,
            hasActiveTimer = true,
        )
        assertEquals(ActivityKind.NOTIFICATION, notifOverTimer.primary)
        assertEquals(ActivityKind.TIMER, notifOverTimer.secondary)
    }

    @Test
    fun `LrclibLyricsClient enforces HTTPS host allowlist and parses synced LRC`() {
        assertNull(LrclibLyricsClient.buildTrustedRequestUrl("   ", "Artist"))
        val built = LrclibLyricsClient.buildTrustedRequestUrl("Starboy", "The Weeknd", 230)
        assertNotNull(built)
        assertTrue(built!!.startsWith("https://lrclib.net/api/get?"))
        assertTrue(LrclibLyricsClient.isTrustedLyricsUrl(built))
        assertFalse(LrclibLyricsClient.isTrustedLyricsUrl("http://lrclib.net/api/get?track_name=a"))
        assertFalse(LrclibLyricsClient.isTrustedLyricsUrl("https://evil.example.com/api/get"))

        val rawLrc = """
            [00:12.50]Second line
            [00:05.100][00:25.00]Repeated chorus
            [00:08.00]
            [invalid] ignored
        """.trimIndent()
        val parsed = LrclibLyricsClient.parseLrc(rawLrc)
        assertEquals(3, parsed.size)
        assertEquals(5100L, parsed[0].timeMs)
        assertEquals("Repeated chorus", parsed[0].text)
        assertEquals(12500L, parsed[1].timeMs)
        assertEquals("Second line", parsed[1].text)
        assertEquals(25000L, parsed[2].timeMs)

        assertNull(LrclibLyricsClient.activeLineAt(parsed, 4000L))
        assertEquals("Repeated chorus", LrclibLyricsClient.activeLineAt(parsed, 5100L))
        assertEquals("Second line", LrclibLyricsClient.activeLineAt(parsed, 15000L))
        assertEquals("Repeated chorus", LrclibLyricsClient.activeLineAt(parsed, 30000L))
    }

    @Test
    fun `IslandClipboardShelf enforces opt-in, bank blocks, secret filters and 8-item cap`() {
        val blocked = listOf("com.nu.production", "com.itau")

        assertFalse(
            IslandClipboardShelf.recordIfAllowed("hello", enabled = false, "com.whatsapp", blocked),
        )
        assertFalse(
            IslandClipboardShelf.recordIfAllowed("pix 123", enabled = true, "com.nu.production", blocked),
        )
        assertFalse(
            IslandClipboardShelf.recordIfAllowed("482910", enabled = true, "com.whatsapp", blocked),
        )
        assertFalse(
            IslandClipboardShelf.recordIfAllowed("4111-1111-1111-1111", enabled = true, "com.whatsapp", blocked),
        )
        assertFalse(
            IslandClipboardShelf.recordIfAllowed("Bearer eyJhbGciOi", enabled = true, "com.whatsapp", blocked),
        )
        assertFalse(
            IslandClipboardShelf.recordIfAllowed("ghp_1234567890abcdef", enabled = true, "com.whatsapp", blocked),
        )

        for (i in 1..10) {
            assertTrue(
                IslandClipboardShelf.recordIfAllowed("Nota útil #$i", enabled = true, "com.whatsapp", blocked, nowMs = i.toLong()),
            )
        }
        val items = IslandClipboardShelf.items()
        assertEquals(8, items.size)
        assertEquals("Nota útil #10", items.first().text)

        assertTrue(
            IslandClipboardShelf.recordIfAllowed("Nota útil #5", enabled = true, "com.whatsapp", blocked, nowMs = 99L),
        )
        assertEquals(8, IslandClipboardShelf.items().size)
        assertEquals("Nota útil #5", IslandClipboardShelf.items().first().text)
    }

    @Test
    fun `CrestQuickPanelHelper formats storage and converts audio stream indices`() {
        val gb = 1_073_741_824L
        assertEquals("42.5 GB livres / 128 GB", CrestQuickPanelHelper.formatStorageSummary((42.5 * gb).toLong(), 128 * gb))
        assertEquals("Armazenamento indisponível", CrestQuickPanelHelper.formatStorageSummary(0L, 0L))

        assertEquals(0, CrestQuickPanelHelper.percentToStreamIndex(0, 15))
        assertEquals(8, CrestQuickPanelHelper.percentToStreamIndex(50, 15))
        assertEquals(15, CrestQuickPanelHelper.percentToStreamIndex(100, 15))
        assertEquals(53, CrestQuickPanelHelper.streamIndexToPercent(8, 15))
    }

    @Test
    fun `GestureActionEngine preserves 12 core actions and resolves new Crest actions`() {
        assertEquals(12, GestureActionEngine.allConfigurableActions.size)
        assertEquals(15, GestureActionEngine.allPickerActions.size)

        val cfg = GesturesConfig(
            singleTap = "OPEN_QUICK_PANEL",
            longPress = "TOGGLE_SLIDE_LOCK",
            swipeDown = "START_QUICK_TIMER",
        )
        assertEquals(
            GestureOutcome.OPEN_QUICK_PANEL,
            GestureActionEngine.resolveGesture(GestureDirection.TAP, cfg, ActivityKind.NONE, isExpanded = false, hasInlineReply = false),
        )
        assertEquals(
            GestureOutcome.TOGGLE_SLIDE_LOCK,
            GestureActionEngine.resolveGesture(GestureDirection.LONG_PRESS, cfg, ActivityKind.NONE, isExpanded = false, hasInlineReply = false),
        )
        assertEquals(
            GestureOutcome.START_QUICK_TIMER,
            GestureActionEngine.resolveGesture(GestureDirection.SWIPE_DOWN, cfg, ActivityKind.NONE, isExpanded = false, hasInlineReply = false),
        )
    }

    @Test
    fun `SmartIslandConfig migrates v2_1 to v2_2 defaults and round-trips v2_2 fields`() {
        val v21Json = """
            {
              "pluginVersion": "2.1.0",
              "appearance": { "obsidianSurfaceEnabled": true }
            }
        """.trimIndent()
        val migrated = SmartIslandConfig.fromJson(v21Json)
        assertEquals(IslandThemePreset.OBSIDIAN, migrated.appearance.themePreset)
        assertFalse(migrated.gestures.slideBlocked)
        assertTrue(migrated.tools.quickPanelEnabled)
        assertTrue(migrated.tools.lyricsEnabled)
        assertFalse(migrated.tools.clipboardShelfEnabled)

        val v22 = SmartIslandConfig(
            pluginVersion = "2.2.0",
            appearance = AppearanceConfig(themePreset = IslandThemePreset.DRACULA),
            gestures = GesturesConfig(slideBlocked = true),
            tools = ToolsConfig(
                quickPanelEnabled = false,
                lyricsEnabled = false,
                clipboardShelfEnabled = true,
            ),
        )
        val parsed = SmartIslandConfig.fromJson(v22.toJson())
        assertEquals("2.2.0", parsed.pluginVersion)
        assertEquals(IslandThemePreset.DRACULA, parsed.appearance.themePreset)
        assertTrue(parsed.gestures.slideBlocked)
        assertFalse(parsed.tools.quickPanelEnabled)
        assertFalse(parsed.tools.lyricsEnabled)
        assertTrue(parsed.tools.clipboardShelfEnabled)
    }

    @Test
    fun `formatCompactChargingTitle avoids duplicating percentage when LED matrix is visible`() {
        assertEquals(
            "Turbo 25W",
            IslandDesignTokens.formatCompactChargingTitle(batteryPct = 66, watts = 25.0f, ledMatrixEnabled = true),
        )
        assertEquals(
            "10W",
            IslandDesignTokens.formatCompactChargingTitle(batteryPct = 66, watts = 10.2f, ledMatrixEnabled = true),
        )
        assertEquals(
            "Carregando",
            IslandDesignTokens.formatCompactChargingTitle(batteryPct = 66, watts = 0.2f, ledMatrixEnabled = true),
        )
        assertEquals(
            "Carregando 66%",
            IslandDesignTokens.formatCompactChargingTitle(batteryPct = 66, watts = 25.0f, ledMatrixEnabled = false),
        )
    }

    @Test
    fun `SmartIslandStateStore tracks audioLevel and suppressHeadsUp and config preserves suppressNativeHeadsUp`() {
        SmartIslandStateStore.updateAudioLevel(0.74f)
        assertEquals(0.74f, SmartIslandStateStore.currentSnapshot.audioLevel, 0.01f)

        SmartIslandStateStore.updateHeadsUpSuppression(true)
        assertTrue(SmartIslandStateStore.currentSnapshot.suppressHeadsUp)

        val cfg = SmartIslandConfig(
            privacyAndVisibility = com.viniciusnpaula.ultron_smart_island.model.PrivacyConfig(
                suppressNativeHeadsUp = true,
            ),
            tools = ToolsConfig(launcherApps = emptyList()),
        )
        val parsed = SmartIslandConfig.fromJson(cfg.toJson())
        assertTrue(parsed.privacyAndVisibility.suppressNativeHeadsUp)
        assertTrue(parsed.tools.launcherApps.isEmpty())
    }
}
