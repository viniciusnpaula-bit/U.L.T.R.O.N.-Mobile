package com.viniciusnpaula.ultron_smart_island

import com.viniciusnpaula.ultron_smart_island.model.CutoutPosition
import com.viniciusnpaula.ultron_smart_island.model.IslandStyle
import com.viniciusnpaula.ultron_smart_island.model.LockscreenPrivacy
import com.viniciusnpaula.ultron_smart_island.model.SmartIslandConfig
import com.viniciusnpaula.ultron_smart_island.permissions.PermissionStatusChecker
import com.viniciusnpaula.ultron_smart_island.shizuku.ShizukuCommandBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartIslandSprint2Test {

    @Test
    fun `mergeAccessibilityServices handles null, preserves others, and prevents duplicates`() {
        val target =
            "com.viniciusnpaula.ultron_smart_island/com.viniciusnpaula.ultron_smart_island.service.SmartIslandAccessibilityService"

        assertEquals(target, ShizukuCommandBuilder.mergeAccessibilityServices(null, target))
        assertEquals(target, ShizukuCommandBuilder.mergeAccessibilityServices("null", target))

        val withOther = "com.example.reader/.ReaderService"
        assertEquals(
            "$withOther:$target",
            ShizukuCommandBuilder.mergeAccessibilityServices(withOther, target),
        )

        val shortExisting =
            "com.example.reader/.ReaderService:com.viniciusnpaula.ultron_smart_island/.service.SmartIslandAccessibilityService"
        assertEquals(
            shortExisting,
            ShizukuCommandBuilder.mergeAccessibilityServices(shortExisting, target),
        )
    }

    @Test
    fun `ShizukuCommandBuilder rejects unsafe characters in package and component names`() {
        assertTrue(ShizukuCommandBuilder.isValidPackageName("com.viniciusnpaula.ultron_smart_island"))
        assertFalse(ShizukuCommandBuilder.isValidPackageName("com.evil;rm -rf /"))
        assertFalse(ShizukuCommandBuilder.isValidPackageName("invalid"))

        assertTrue(
            ShizukuCommandBuilder.isValidComponentName(
                "com.viniciusnpaula.ultron_smart_island/.service.SmartIslandAccessibilityService",
            ),
        )
        assertFalse(
            ShizukuCommandBuilder.isValidComponentName(
                "com.evil/Svc && id",
            ),
        )
    }

    @Test
    fun `parseStepReport extracts OK and WARN status per step`() {
        val parsed = ShizukuCommandBuilder.parseStepReport(
            """
            NOTIFICATION_LISTENER=OK
            ACCESSIBILITY=OK
            BATTERY_WHITELIST=OK
            OVERLAY_APPOP=WARN:code=1 denied
            """.trimIndent(),
        )
        assertEquals(true, parsed["NOTIFICATION_LISTENER"])
        assertEquals(true, parsed["ACCESSIBILITY"])
        assertEquals(true, parsed["BATTERY_WHITELIST"])
        assertEquals(false, parsed["OVERLAY_APPOP"])
    }

    @Test
    fun `PermissionStatusChecker matches both full and shortened flattened components`() {
        val pkg = "com.viniciusnpaula.ultron_smart_island"
        val cls = "com.viniciusnpaula.ultron_smart_island.service.SmartIslandAccessibilityService"

        assertTrue(
            PermissionStatusChecker.isComponentEnabledInSetting(
                "$pkg/$cls",
                pkg,
                cls,
            ),
        )
        assertTrue(
            PermissionStatusChecker.isComponentEnabledInSetting(
                "com.other/.OtherService:$pkg/.service.SmartIslandAccessibilityService",
                pkg,
                cls,
            ),
        )
        assertFalse(
            PermissionStatusChecker.isComponentEnabledInSetting(
                "com.other/.OtherService",
                pkg,
                cls,
            ),
        )
    }

    @Test
    fun `SmartIslandConfig round-trips layout, appearance and privacy via JSON`() {
        val initial = SmartIslandConfig()
        val parsed = SmartIslandConfig.fromJson(initial.toJson())

        assertEquals(IslandStyle.PILL, parsed.layout.style)
        assertEquals(CutoutPosition.CENTER, parsed.layout.cutoutPosition)
        assertEquals(1.0f, parsed.appearance.opacity, 0.001f)
        assertEquals(LockscreenPrivacy.ICONS_ONLY, parsed.privacyAndVisibility.lockscreenPrivacy)
        assertTrue(parsed.tools.launcherApps.contains("com.whatsapp"))
    }
}
