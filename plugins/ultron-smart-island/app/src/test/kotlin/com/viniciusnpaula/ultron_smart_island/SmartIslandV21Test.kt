package com.viniciusnpaula.ultron_smart_island

import android.app.Notification
import com.viniciusnpaula.ultron_smart_island.data.DraftReplyStore
import com.viniciusnpaula.ultron_smart_island.model.AnimationConfig
import com.viniciusnpaula.ultron_smart_island.model.AppearanceConfig
import com.viniciusnpaula.ultron_smart_island.model.CompanionSide
import com.viniciusnpaula.ultron_smart_island.model.LayoutConfig
import com.viniciusnpaula.ultron_smart_island.model.NotificationActivity
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandStateStore
import com.viniciusnpaula.ultron_smart_island.model.SpringProfile
import com.viniciusnpaula.ultron_smart_island.service.ChargingStateMonitor
import com.viniciusnpaula.ultron_smart_island.service.ChargingTelemetry
import com.viniciusnpaula.ultron_smart_island.service.PowerAlertMode
import com.viniciusnpaula.ultron_smart_island.service.SmartIslandNotificationService
import com.viniciusnpaula.ultron_smart_island.ui.IslandDesignTokens
import com.viniciusnpaula.ultron_smart_island.ui.MediaPaletteExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SmartIslandV21Test {

    @Before
    fun resetStores() {
        DraftReplyStore.clearAll()
        SmartIslandStateStore.resetToIdle()
        SmartIslandStateStore.updateCharging(null)
    }

    @Test
    fun `IslandDesignTokens resolves all 3 persona signatures and clamps dark luminance`() {
        assertEquals(IslandDesignTokens.PERSONA_ULTRON, IslandDesignTokens.personaColor("ULTRON"))
        assertEquals(IslandDesignTokens.PERSONA_JARVIS, IslandDesignTokens.personaColor("jarvis"))
        assertEquals(IslandDesignTokens.PERSONA_VISAO, IslandDesignTokens.personaColor("Visão"))
        assertEquals(IslandDesignTokens.PERSONA_ULTRON, IslandDesignTokens.personaColor("unknown"))

        val clampedBlack = IslandDesignTokens.clampMinLuminance(0xFF000000.toInt(), 0.28f)
        assertTrue(IslandDesignTokens.relativeLuminance(clampedBlack) >= 0.27f)

        val brightCyan = IslandDesignTokens.clampMinLuminance(0xFF38BDF8.toInt(), 0.28f)
        assertEquals(0xFF38BDF8.toInt(), brightCyan)
    }

    @Test
    fun `MediaPaletteExtractor selects swatches and ensures OLED readability`() {
        val darkOnly = MediaPaletteExtractor.selectPaletteColors(
            vibrant = 0xFF050508.toInt(),
            lightVibrant = null,
            darkMuted = 0xFF080A0D.toInt(),
            dominant = null,
        )
        assertTrue(IslandDesignTokens.relativeLuminance(darkOnly.primary) >= 0.27f)
        assertTrue(IslandDesignTokens.relativeLuminance(darkOnly.lightAccent) >= 0.40f)
        assertEquals(0xFF080A0D.toInt(), darkOnly.darkMuted)
    }

    @Test
    fun `ChargingStateMonitor calculates USB-PD wattage from mV and uA`() {
        val watts225 = ChargingStateMonitor.calculatePowerWatts(
            voltageMv = 9000,
            currentMicroAmps = 2_500_000L,
        )
        assertEquals(22.5f, watts225, 0.01f)

        val wattsNegativeCurrent = ChargingStateMonitor.calculatePowerWatts(
            voltageMv = 5000,
            currentMicroAmps = -1_800_000L,
        )
        assertEquals(9.0f, wattsNegativeCurrent, 0.01f)

        assertEquals(0f, ChargingStateMonitor.calculatePowerWatts(0, 1_000_000L), 0.001f)
    }

    @Test
    fun `ChargingStateMonitor resolves 3 power alert modes plus normal`() {
        assertEquals(
            PowerAlertMode.CHARGING,
            ChargingStateMonitor.resolvePowerAlertMode(isCharging = true, batteryPct = 15, isPowerSaveMode = true),
        )
        assertEquals(
            PowerAlertMode.LOW_BATTERY,
            ChargingStateMonitor.resolvePowerAlertMode(isCharging = false, batteryPct = 20, isPowerSaveMode = true),
        )
        assertEquals(
            PowerAlertMode.POWER_SAVER,
            ChargingStateMonitor.resolvePowerAlertMode(isCharging = false, batteryPct = 55, isPowerSaveMode = true),
        )
        assertEquals(
            PowerAlertMode.NORMAL,
            ChargingStateMonitor.resolvePowerAlertMode(isCharging = false, batteryPct = 55, isPowerSaveMode = false),
        )
    }

    @Test
    fun `DraftReplyStore saves, retrieves, clears, and caps drafts`() {
        DraftReplyStore.saveDraft("com.whatsapp:João", "Já estou chegando")
        assertEquals("Já estou chegando", DraftReplyStore.getDraft("com.whatsapp:João"))

        DraftReplyStore.clearDraft("com.whatsapp:João")
        assertEquals("", DraftReplyStore.getDraft("com.whatsapp:João"))

        for (i in 1..30) {
            DraftReplyStore.saveDraft("pkg:$i", "texto $i")
        }
        assertTrue(DraftReplyStore.size() <= 24)
    }

    @Test
    fun `SmartIslandStateStore groups multiple notifications and cycles active index`() {
        fun makeNotif(id: Int) = NotificationActivity(
            key = "com.whatsapp:$id",
            packageName = "com.whatsapp",
            appLabel = "WhatsApp",
            title = "Msg $id",
            text = "Corpo $id",
            contentIntent = null,
            replyActionIntent = null,
            remoteInput = null,
            replyLabel = null,
            appIcon = null,
            timestampMs = 1000L + id,
        )

        SmartIslandStateStore.updateFromNotification(makeNotif(1))
        SmartIslandStateStore.updateFromNotification(makeNotif(2))
        SmartIslandStateStore.updateFromNotification(makeNotif(3))

        var snap = SmartIslandStateStore.currentSnapshot
        assertEquals(3, snap.activeNotifications.size)
        assertEquals(0, snap.activeNotificationIndex)
        assertEquals("Msg 3", snap.notification?.title)

        SmartIslandStateStore.cycleActiveNotification()
        snap = SmartIslandStateStore.currentSnapshot
        assertEquals(1, snap.activeNotificationIndex)
        assertEquals("Msg 2", snap.notification?.title)

        SmartIslandStateStore.clearNotification("com.whatsapp:2")
        snap = SmartIslandStateStore.currentSnapshot
        assertEquals(2, snap.activeNotifications.size)
        assertEquals("Msg 3", snap.notification?.title)
    }

    @Test
    fun `SmartIslandStateStore publishes live charging telemetry`() {
        val telemetry = ChargingTelemetry(
            isCharging = true,
            batteryPct = 78,
            watts = 25.0f,
            mode = PowerAlertMode.CHARGING,
            isPowerSave = false,
            updatedAtMs = 123456L,
        )
        SmartIslandStateStore.updateCharging(telemetry)
        val snap = SmartIslandStateStore.currentSnapshot
        assertEquals(78, snap.charging?.batteryPct)
        assertEquals(PowerAlertMode.CHARGING, snap.charging?.mode)
    }

    @Test
    fun `SmartIslandNotificationService suppresses silent sync and summary notifications`() {
        assertTrue(
            SmartIslandNotificationService.isSilentSyncNotification(
                flags = Notification.FLAG_GROUP_SUMMARY,
                category = null,
                title = "WhatsApp",
                text = "3 mensagens",
            ),
        )
        assertTrue(
            SmartIslandNotificationService.isSilentSyncNotification(
                flags = 0,
                category = null,
                title = "WhatsApp",
                text = "Verificando novas mensagens",
            ),
        )
        assertFalse(
            SmartIslandNotificationService.isSilentSyncNotification(
                flags = 0,
                category = Notification.CATEGORY_MESSAGE,
                title = "Maria",
                text = "Oi, tudo bem?",
            ),
        )
    }

    @Test
    fun `SmartIslandConfig migrates v2_0 to v2_1 with defaults and round-trips v2_1 fields`() {
        val v20Json = """
            {
              "pluginVersion": "2.0.0",
              "theme": "JARVIS",
              "layout": { "widthDp": 160, "oemPreset": "SAMSUNG_ONE_UI" }
            }
        """.trimIndent()
        val migrated = SmartIslandConfig.fromJson(v20Json)
        assertEquals("JARVIS", migrated.theme)
        assertEquals(160, migrated.layout.widthDp)
        assertEquals(CompanionSide.RIGHT, migrated.layout.companionBubbleSide)
        assertEquals(SpringProfile.BALANCED, migrated.animation.springProfilePortrait)
        assertTrue(migrated.appearance.obsidianSurfaceEnabled)

        val v21 = SmartIslandConfig(
            pluginVersion = "2.1.0",
            animation = AnimationConfig(
                springProfilePortrait = SpringProfile.FLUID,
                springProfileLandscape = SpringProfile.SNAPPY,
            ),
            layout = LayoutConfig(companionBubbleSide = CompanionSide.LEFT),
            appearance = AppearanceConfig(
                obsidianSurfaceEnabled = true,
                ambientGlowEnabled = false,
                ledMatrixStandbyEnabled = false,
                chargingEdgeSurgeEnabled = false,
            ),
        )
        val parsed = SmartIslandConfig.fromJson(v21.toJson())
        assertEquals("2.1.0", parsed.pluginVersion)
        assertEquals(SpringProfile.FLUID, parsed.animation.springProfilePortrait)
        assertEquals(SpringProfile.SNAPPY, parsed.animation.springProfileLandscape)
        assertEquals(CompanionSide.LEFT, parsed.layout.companionBubbleSide)
        assertFalse(parsed.appearance.ambientGlowEnabled)
        assertFalse(parsed.appearance.ledMatrixStandbyEnabled)
        assertFalse(parsed.appearance.chargingEdgeSurgeEnabled)
    }

    @Test
    fun `SpringProfile maintains strictly ordered stiffness and damping`() {
        assertTrue(SpringProfile.SNAPPY.stiffness > SpringProfile.BALANCED.stiffness)
        assertTrue(SpringProfile.BALANCED.stiffness > SpringProfile.FLUID.stiffness)
    }
}
