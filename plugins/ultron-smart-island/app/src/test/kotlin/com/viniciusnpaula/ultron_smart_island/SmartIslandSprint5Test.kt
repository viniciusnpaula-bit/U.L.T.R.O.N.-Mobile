package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.data.NotificationHistoryDb
import com.viniciusnpaula.ultron_smart_island.model.ActivityKind
import com.viniciusnpaula.ultron_smart_island.model.GestureActionEngine
import com.viniciusnpaula.ultron_smart_island.model.GestureDirection
import com.viniciusnpaula.ultron_smart_island.model.GestureOutcome
import com.viniciusnpaula.ultron_smart_island.model.GesturesConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.model.ToolsConfig
import com.viniciusnpaula.ultron_smart_island.service.SystemEventMonitor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIslandSprint5Test {

    @Test
    fun `GestureActionEngine resolves all 6 directions and contextual media notification actions`() {
        val cfg = GesturesConfig(
            singleTap = "EXPAND_OR_OPEN",
            longPress = "OPEN_LAUNCHER",
            swipeLeft = "DISMISS_OR_NEXT",
            swipeRight = "HIDE_TEMP",
            swipeUp = "COLLAPSE_OR_STOP_TTS",
            swipeDown = "OPEN_NOTIFICATION_SHADE",
        )

        assertEquals(
            GestureOutcome.EXPAND_CARD,
            GestureActionEngine.resolveGesture(
                GestureDirection.TAP,
                cfg,
                ActivityKind.NOTIFICATION,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.OPEN_NOTIFICATION_OR_CORE,
            GestureActionEngine.resolveGesture(
                GestureDirection.TAP,
                cfg,
                ActivityKind.NOTIFICATION,
                isExpanded = true,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.OPEN_LAUNCHER,
            GestureActionEngine.resolveGesture(
                GestureDirection.LONG_PRESS,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.NEXT_TRACK,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_LEFT,
                cfg,
                ActivityKind.MEDIA,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.DISMISS_NOTIFICATION,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_LEFT,
                cfg,
                ActivityKind.NOTIFICATION,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.HIDE_TEMP,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_RIGHT,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.STOP_ULTRON,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_UP,
                cfg,
                ActivityKind.ULTRON_ACTIVE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.OPEN_NOTIFICATION_SHADE,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_DOWN,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
    }

    @Test
    fun `GestureActionEngine handles custom LOCK_SCREEN and OPEN_HISTORY`() {
        val cfg = GesturesConfig(
            longPress = "OPEN_HISTORY",
            swipeUp = "LOCK_SCREEN",
        )
        assertEquals(
            GestureOutcome.OPEN_HISTORY,
            GestureActionEngine.resolveGesture(
                GestureDirection.LONG_PRESS,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.LOCK_SCREEN,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_UP,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
    }

    @Test
    fun `NotificationHistoryDb shouldRecordNotification filters disabled and excluded bank apps`() {
        val banks = listOf("com.nu.production", "com.itau")

        assertFalse(NotificationHistoryDb.shouldRecordNotification(false, "com.whatsapp", banks))
        assertFalse(NotificationHistoryDb.shouldRecordNotification(true, "com.nu.production", banks))
        assertFalse(NotificationHistoryDb.shouldRecordNotification(true, "COM.ITAU", banks))
        assertTrue(NotificationHistoryDb.shouldRecordNotification(true, "com.whatsapp", banks))
    }

    @Test
    fun `SystemEventMonitor maps U L T R O N persona palette hex colors`() {
        assertEquals("#F10D28", SystemEventMonitor.resolvePersonaColorHex("ULTRON"))
        assertEquals("#38BDF8", SystemEventMonitor.resolvePersonaColorHex("Jarvis"))
        assertEquals("#F59E0B", SystemEventMonitor.resolvePersonaColorHex("Visão"))
        assertEquals("#22C55E", SystemEventMonitor.resolvePersonaColorHex("EDITH"))
    }

    @Test
    fun `SmartIslandConfig persists Sprint 5 tools and gestures via JSON`() {
        val cfg = SmartIslandConfig(
            tools = ToolsConfig(
                historyEnabled = true,
                historyRetentionDays = 30,
                historyExcludedApps = listOf("com.nu.production"),
                launcherApps = listOf("com.whatsapp", "com.spotify.music", "com.android.chrome"),
                chargingColor = "#06B6D4",
                lowBatteryColor = "#EF4444",
                bluetoothColor = "#3B82F6",
                systemAlertColor = "#F59E0B",
            ),
            gestures = GesturesConfig(
                singleTap = "TOGGLE_EXPAND",
                longPress = "OPEN_HISTORY",
                swipeLeft = "NEXT_TRACK",
                swipeRight = "PREV_TRACK",
                swipeUp = "LOCK_SCREEN",
                swipeDown = "OPEN_LAUNCHER",
            ),
        )

        val decoded = SmartIslandConfig.fromJson(cfg.toJson())
        assertEquals(30, decoded.tools.historyRetentionDays)
        assertEquals(listOf("com.nu.production"), decoded.tools.historyExcludedApps)
        assertEquals(
            listOf("com.whatsapp", "com.spotify.music", "com.android.chrome"),
            decoded.tools.launcherApps,
        )
        assertEquals("#06B6D4", decoded.tools.chargingColor)
        assertEquals("TOGGLE_EXPAND", decoded.gestures.singleTap)
        assertEquals("OPEN_HISTORY", decoded.gestures.longPress)
        assertEquals("LOCK_SCREEN", decoded.gestures.swipeUp)
    }
}
