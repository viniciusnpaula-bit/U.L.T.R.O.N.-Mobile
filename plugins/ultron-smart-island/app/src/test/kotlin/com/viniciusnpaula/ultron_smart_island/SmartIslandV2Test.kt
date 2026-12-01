package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.model.ActivityKind
import com.viniciusnpaula.ultron_smart_island.model.AnimationConfig
import com.viniciusnpaula.ultron_smart_island.model.AppCategory
import com.viniciusnpaula.ultron_smart_island.model.AudioAndAiConfig
import com.viniciusnpaula.ultron_smart_island.model.GestureActionEngine
import com.viniciusnpaula.ultron_smart_island.model.GestureDirection
import com.viniciusnpaula.ultron_smart_island.model.GestureOutcome
import com.viniciusnpaula.ultron_smart_island.model.GesturesConfig
import com.viniciusnpaula.ultron_smart_island.model.InstalledAppEntry
import com.viniciusnpaula.ultron_smart_island.model.InstalledAppsCatalog
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIslandV2Test {

    @Test
    fun `classifyDragDelta detects left right up down and tap symmetrically`() {
        assertEquals(
            GestureDirection.SWIPE_LEFT,
            GestureActionEngine.classifyDragDelta(-45f, 8f, longPressFired = false),
        )
        assertEquals(
            GestureDirection.SWIPE_RIGHT,
            GestureActionEngine.classifyDragDelta(45f, -5f, longPressFired = false),
        )
        assertEquals(
            GestureDirection.SWIPE_UP,
            GestureActionEngine.classifyDragDelta(4f, -34f, longPressFired = false),
        )
        assertEquals(
            GestureDirection.SWIPE_DOWN,
            GestureActionEngine.classifyDragDelta(-6f, 35f, longPressFired = false),
        )
        assertEquals(
            GestureDirection.TAP,
            GestureActionEngine.classifyDragDelta(5f, 4f, longPressFired = false),
        )
        assertNull(
            GestureActionEngine.classifyDragDelta(0f, 0f, longPressFired = true),
        )
    }

    @Test
    fun `long press cancellation and live drag preview follow 10dp and 16dp rules`() {
        assertFalse(GestureActionEngine.shouldCancelLongPress(8f, 9f))
        assertTrue(GestureActionEngine.shouldCancelLongPress(11f, 0f))
        assertTrue(GestureActionEngine.shouldCancelLongPress(0f, -12f))

        assertNull(GestureActionEngine.previewDragDirection(10f, -10f))
        assertEquals(GestureDirection.SWIPE_LEFT, GestureActionEngine.previewDragDirection(-20f, 4f))
        assertEquals(GestureDirection.SWIPE_RIGHT, GestureActionEngine.previewDragDirection(22f, -3f))
        assertEquals(GestureDirection.SWIPE_UP, GestureActionEngine.previewDragDirection(2f, -19f))
        assertEquals(GestureDirection.SWIPE_DOWN, GestureActionEngine.previewDragDirection(3f, 20f))
    }

    @Test
    fun `all 12 configurable actions resolve cleanly and independently per direction`() {
        assertEquals(12, GestureActionEngine.allConfigurableActions.size)

        val cfg = GesturesConfig(
            singleTap = "ACTIVATE_AI",
            longPress = "OPEN_LAUNCHER",
            swipeLeft = "PREV_TRACK",
            swipeRight = "HIDE_TEMP",
            swipeUp = "TAKE_SCREENSHOT",
            swipeDown = "OPEN_HISTORY",
        )

        assertEquals(
            GestureOutcome.ACTIVATE_AI,
            GestureActionEngine.resolveGesture(
                GestureDirection.TAP,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.PREV_TRACK,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_LEFT,
                cfg,
                ActivityKind.MEDIA,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.HIDE_TEMP,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_RIGHT,
                cfg,
                ActivityKind.MEDIA,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.TAKE_SCREENSHOT,
            GestureActionEngine.resolveGesture(
                GestureDirection.SWIPE_UP,
                cfg,
                ActivityKind.NONE,
                isExpanded = false,
                hasInlineReply = false,
            ),
        )
        assertEquals(
            GestureOutcome.OPEN_HISTORY,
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
    fun `InstalledAppsCatalog categorizes, filters, and extracts banks and media apps`() {
        val sampleApps = listOf(
            InstalledAppEntry("com.nu.production", "Nubank", AppCategory.BANKS),
            InstalledAppEntry("com.itau", "Itaú", AppCategory.BANKS),
            InstalledAppEntry("com.whatsapp", "WhatsApp", AppCategory.MESSAGING),
            InstalledAppEntry("com.dts.freefireth", "Free Fire", AppCategory.MEDIA_GAMES),
            InstalledAppEntry("com.google.android.youtube", "YouTube", AppCategory.MEDIA_GAMES),
        )

        assertEquals(
            AppCategory.BANKS,
            InstalledAppsCatalog.categorizeApp("com.c6bank.app", "C6 Bank"),
        )
        assertEquals(
            AppCategory.MESSAGING,
            InstalledAppsCatalog.categorizeApp("org.telegram.messenger", "Telegram"),
        )
        assertEquals(
            AppCategory.SOCIAL,
            InstalledAppsCatalog.categorizeApp("com.instagram.android", "Instagram"),
        )
        assertEquals(
            AppCategory.MEDIA_GAMES,
            InstalledAppsCatalog.categorizeApp("com.spotify.music", "Spotify"),
        )

        assertEquals(2, InstalledAppsCatalog.bankPackages(sampleApps).size)
        assertEquals(2, InstalledAppsCatalog.mediaGamePackages(sampleApps).size)
        assertEquals(
            1,
            InstalledAppsCatalog.filterApps(sampleApps, "free", AppCategory.MEDIA_GAMES).size,
        )
        assertEquals(
            1,
            InstalledAppsCatalog.filterApps(sampleApps, "nu.production", AppCategory.ALL).size,
        )
    }

    @Test
    fun `SmartIslandConfig v2 round-trips full schema and migrates v1 fields`() {
        val v2 = SmartIslandConfig(
            pluginVersion = "2.0.0",
            theme = "JARVIS",
            animation = AnimationConfig(
                springStiffness = 500f,
                springDampingRatio = 0.68f,
                liveDragPreview = false,
            ),
            audioAndAI = AudioAndAiConfig(
                micMuted = true,
                ttsMuted = true,
                splitModeEnabled = true,
            ),
        )
        val parsedV2 = SmartIslandConfig.fromJson(v2.toJson())
        assertEquals("2.0.0", parsedV2.pluginVersion)
        assertEquals("JARVIS", parsedV2.theme)
        assertEquals(500f, parsedV2.animation.springStiffness, 0.01f)
        assertEquals(0.68f, parsedV2.animation.springDampingRatio, 0.01f)
        assertFalse(parsedV2.animation.liveDragPreview)
        assertTrue(parsedV2.audioAndAI.micMuted)
        assertTrue(parsedV2.audioAndAI.ttsMuted)
        assertTrue(parsedV2.audioAndAI.splitModeEnabled)

        val v1Json = """
            {
              "pluginVersion": "1.0.0",
              "appearance": { "opacity": 80, "landscapeRule": "MICRO_BUBBLE" },
              "privacyAndVisibility": { "excludedApps": ["com.netflix.mediaclient"] },
              "tools": { "historyExcludedApps": ["com.nu.production"] }
            }
        """.trimIndent()
        val migrated = SmartIslandConfig.fromJson(v1Json)
        assertEquals(0.8f, migrated.appearance.opacity, 0.001f)
        assertEquals(listOf("com.netflix.mediaclient"), migrated.privacyAndVisibility.autoHidePackages)
        assertEquals(
            listOf("com.nu.production"),
            migrated.privacyAndVisibility.blockedNotificationPackages,
        )
    }
}
