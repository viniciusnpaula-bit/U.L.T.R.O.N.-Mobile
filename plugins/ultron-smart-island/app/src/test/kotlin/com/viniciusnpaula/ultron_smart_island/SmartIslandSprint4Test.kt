package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.model.ActivityKind
import com.viniciusnpaula.ultron_smart_island.model.IslandMode
import com.viniciusnpaula.ultron_smart_island.model.IslandPriorityQueue
import com.viniciusnpaula.ultron_smart_island.model.LockscreenPrivacy
import com.viniciusnpaula.ultron_smart_island.model.PrivacyConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIslandSprint4Test {

    @Test
    fun `IslandPriorityQueue resolves hierarchy and secondary split indicator`() {
        val confirmVsAll = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.CONFIRM,
            hasNotification = true,
            hasActiveMedia = true,
        )
        assertEquals(ActivityKind.ULTRON_CRITICAL, confirmVsAll.primary)
        assertEquals(ActivityKind.NOTIFICATION, confirmVsAll.secondary)

        val aiOverMedia = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.SPEAKING,
            hasNotification = false,
            hasActiveMedia = true,
        )
        assertEquals(ActivityKind.ULTRON_ACTIVE, aiOverMedia.primary)
        assertEquals(ActivityKind.MEDIA, aiOverMedia.secondary)

        val notifOverMedia = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.IDLE,
            hasNotification = true,
            hasActiveMedia = true,
        )
        assertEquals(ActivityKind.NOTIFICATION, notifOverMedia.primary)
        assertEquals(ActivityKind.MEDIA, notifOverMedia.secondary)

        val mediaOnly = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.IDLE,
            hasNotification = false,
            hasActiveMedia = true,
        )
        assertEquals(ActivityKind.MEDIA, mediaOnly.primary)
        assertEquals(ActivityKind.NONE, mediaOnly.secondary)

        val idle = IslandPriorityQueue.resolveSlots(
            coreMode = IslandMode.IDLE,
            hasNotification = false,
            hasActiveMedia = false,
        )
        assertEquals(ActivityKind.NONE, idle.primary)
        assertEquals(ActivityKind.NONE, idle.secondary)
    }

    @Test
    fun `IslandPriorityQueue enforces lockscreen privacy rules accurately`() {
        val disabledLocked = IslandPriorityQueue.formatForLockscreen(
            title = "João",
            subtitle = "Oi, tudo bem?",
            appLabel = "WhatsApp",
            isDeviceLocked = true,
            privacy = LockscreenPrivacy.DISABLED,
            showOnLockscreen = true,
        )
        assertFalse(disabledLocked.visible)
        assertTrue(disabledLocked.hideActions)

        val hiddenToggleLocked = IslandPriorityQueue.formatForLockscreen(
            title = "João",
            subtitle = "Oi, tudo bem?",
            appLabel = "WhatsApp",
            isDeviceLocked = true,
            privacy = LockscreenPrivacy.FULL_PREVIEW,
            showOnLockscreen = false,
        )
        assertFalse(hiddenToggleLocked.visible)

        val iconsOnlyLocked = IslandPriorityQueue.formatForLockscreen(
            title = "João",
            subtitle = "Senha secreta 1234",
            appLabel = "WhatsApp",
            isDeviceLocked = true,
            privacy = LockscreenPrivacy.ICONS_ONLY,
            showOnLockscreen = true,
        )
        assertTrue(iconsOnlyLocked.visible)
        assertEquals("WhatsApp", iconsOnlyLocked.title)
        assertFalse(iconsOnlyLocked.subtitle.contains("Senha"))
        assertTrue(iconsOnlyLocked.hideActions)

        val fullUnlocked = IslandPriorityQueue.formatForLockscreen(
            title = "João",
            subtitle = "Oi, tudo bem?",
            appLabel = "WhatsApp",
            isDeviceLocked = false,
            privacy = LockscreenPrivacy.ICONS_ONLY,
            showOnLockscreen = false,
        )
        assertTrue(fullUnlocked.visible)
        assertEquals("João", fullUnlocked.title)
        assertEquals("Oi, tudo bem?", fullUnlocked.subtitle)
        assertFalse(fullUnlocked.hideActions)
    }

    @Test
    fun `formatMediaDuration formats milliseconds to m ss`() {
        assertEquals("0:00", IslandPriorityQueue.formatMediaDuration(-50L))
        assertEquals("0:00", IslandPriorityQueue.formatMediaDuration(0L))
        assertEquals("0:05", IslandPriorityQueue.formatMediaDuration(5000L))
        assertEquals("3:05", IslandPriorityQueue.formatMediaDuration(185_000L))
        assertEquals("61:01", IslandPriorityQueue.formatMediaDuration(3_661_000L))
    }

    @Test
    fun `SmartIslandConfig persists excludedApps in privacyAndVisibility JSON`() {
        val cfg = SmartIslandConfig(
            privacyAndVisibility = PrivacyConfig(
                showOnLockscreen = true,
                lockscreenPrivacy = LockscreenPrivacy.FULL_PREVIEW,
                hideWhenIdle = true,
                idleTimeoutSec = 30,
                excludedApps = listOf(
                    "com.sec.android.app.camera",
                    "com.google.android.youtube",
                ),
            ),
        )
        val parsed = SmartIslandConfig.fromJson(cfg.toJson())
        assertTrue(parsed.privacyAndVisibility.showOnLockscreen)
        assertEquals(LockscreenPrivacy.FULL_PREVIEW, parsed.privacyAndVisibility.lockscreenPrivacy)
        assertTrue(parsed.privacyAndVisibility.hideWhenIdle)
        assertEquals(30, parsed.privacyAndVisibility.idleTimeoutSec)
        assertEquals(
            listOf("com.sec.android.app.camera", "com.google.android.youtube"),
            parsed.privacyAndVisibility.excludedApps,
        )
    }
}
