package com.viniciusnpaula.ultron_smart_island.model

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class IslandStyle { PILL, NOTCH }
enum class CutoutPosition { CENTER, WIDE, LEFT, RIGHT }
enum class LandscapeMode { AUTO_HIDE, KEEP_VISIBLE, MICRO_BUBBLE }
enum class LockscreenPrivacy { DISABLED, ICONS_ONLY, FULL_PREVIEW }
enum class CompanionSide { LEFT, RIGHT }

enum class IslandThemePreset(val label: String) {
    OBSIDIAN("Obsidian"),
    DUSK("Dusk"),
    DRACULA("Dracula"),
    EVERFOREST("Everforest"),
    SYSTEM_ACCENT("Material You"),
    ;

    companion object {
        fun fromId(raw: String?, fallback: IslandThemePreset = OBSIDIAN): IslandThemePreset {
            if (raw.isNullOrBlank()) return fallback
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: fallback
        }
    }
}

enum class SpringProfile(
    val stiffness: Float,
    val dampingRatio: Float,
    val label: String,
) {
    SNAPPY(620f, 0.80f, "Rápido"),
    BALANCED(420f, 0.72f, "Equilibrado"),
    FLUID(280f, 0.62f, "Fluido"),
    ;

    companion object {
        fun fromId(raw: String?, fallback: SpringProfile = BALANCED): SpringProfile {
            if (raw.isNullOrBlank()) return fallback
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: fallback
        }
    }
}

data class AnimationConfig(
    val springStiffness: Float = 420f,
    val springDampingRatio: Float = 0.72f,
    val liveDragPreview: Boolean = true,
    val springProfilePortrait: SpringProfile = SpringProfile.BALANCED,
    val springProfileLandscape: SpringProfile = SpringProfile.SNAPPY,
)

data class AudioAndAiConfig(
    val micMuted: Boolean = false,
    val ttsMuted: Boolean = false,
    val splitModeEnabled: Boolean = false,
)

data class LayoutConfig(
    val style: IslandStyle = IslandStyle.PILL,
    val cutoutPosition: CutoutPosition = CutoutPosition.CENTER,
    val widthDp: Int = 144,
    val heightDp: Int = 35,
    val offsetX: Int = 0,
    val offsetY: Int = 8,
    val cornerRadiusDp: Int = 24,
    val oemPreset: String = "SAMSUNG_ONE_UI",
    val companionBubbleSide: CompanionSide = CompanionSide.RIGHT,
)

data class AppearanceConfig(
    val opacity: Float = 1.0f,
    val backgroundColor: String = "#000000",
    val shadowElevationDp: Int = 16,
    val glowBorderEnabled: Boolean = true,
    val syncBackgroundWithUltronTheme: Boolean = false,
    val landscapeMode: LandscapeMode = LandscapeMode.KEEP_VISIBLE,
    val autoShowOnNotification: Boolean = true,
    val autoShowDurationMs: Long = 4500L,
    val obsidianSurfaceEnabled: Boolean = true,
    val ambientGlowEnabled: Boolean = true,
    val ledMatrixStandbyEnabled: Boolean = true,
    val chargingEdgeSurgeEnabled: Boolean = true,
    val themePreset: IslandThemePreset = IslandThemePreset.OBSIDIAN,
)

data class PrivacyConfig(
    val showOnLockscreen: Boolean = true,
    val lockscreenPrivacy: LockscreenPrivacy = LockscreenPrivacy.ICONS_ONLY,
    val hideWhenIdle: Boolean = false,
    val idleTimeoutSec: Int = 10,
    val blockedNotificationPackages: List<String> = listOf(
        "com.nu.production",
        "com.itau",
        "br.com.intermedium",
        "com.bradesco",
    ),
    val autoHidePackages: List<String> = listOf(
        "com.sec.android.app.camera",
        "com.android.camera",
    ),
    val suppressNativeHeadsUp: Boolean = false,
) {
    // Alias compatível com chamadores da v1.0.
    val excludedApps: List<String>
        get() = autoHidePackages

    constructor(
        showOnLockscreen: Boolean = true,
        lockscreenPrivacy: LockscreenPrivacy = LockscreenPrivacy.ICONS_ONLY,
        hideWhenIdle: Boolean = false,
        idleTimeoutSec: Int = 10,
        excludedApps: List<String>,
    ) : this(
        showOnLockscreen = showOnLockscreen,
        lockscreenPrivacy = lockscreenPrivacy,
        hideWhenIdle = hideWhenIdle,
        idleTimeoutSec = idleTimeoutSec,
        autoHidePackages = excludedApps,
    )
}

data class ToolsConfig(
    val historyEnabled: Boolean = true,
    val historyRetentionDays: Int = 14,
    val historyExcludedApps: List<String> = listOf(
        "com.nu.production",
        "com.itau",
        "br.com.intermedium",
    ),
    val launcherApps: List<String> = listOf(
        "com.whatsapp",
        "com.spotify.music",
        "org.telegram.messenger",
        "com.google.android.youtube",
    ),
    val chargingColor: String = "#10B981",
    val lowBatteryColor: String = "#EF4444",
    val bluetoothColor: String = "#38BDF8",
    val systemAlertColor: String = "#F59E0B",
    val quickPanelEnabled: Boolean = true,
    val lyricsEnabled: Boolean = true,
    val clipboardShelfEnabled: Boolean = false,
)

data class GesturesConfig(
    val singleTap: String = "DIRECT_OPEN_APP",
    val longPress: String = "EXPAND_CARD",
    val swipeLeft: String = "NEXT_OR_DISMISS",
    val swipeRight: String = "HIDE_TEMP",
    val swipeUp: String = "COLLAPSE_OR_STOP",
    val swipeDown: String = "EXPAND_CARD",
    val slideBlocked: Boolean = false,
)

data class SmartIslandConfig(
    val pluginVersion: String = "2.2.0",
    val theme: String = "ULTRON",
    val animation: AnimationConfig = AnimationConfig(),
    val layout: LayoutConfig = LayoutConfig(),
    val appearance: AppearanceConfig = AppearanceConfig(),
    val privacyAndVisibility: PrivacyConfig = PrivacyConfig(),
    val gestures: GesturesConfig = GesturesConfig(),
    val audioAndAI: AudioAndAiConfig = AudioAndAiConfig(),
    val tools: ToolsConfig = ToolsConfig(),
) {
    fun toJson(): String {
        val root = JSONObject()
        root.put("pluginVersion", pluginVersion)
        root.put("theme", theme)

        root.put(
            "animation",
            JSONObject().apply {
                put("springStiffness", animation.springStiffness.toDouble())
                put("springDampingRatio", animation.springDampingRatio.toDouble())
                put("liveDragPreview", animation.liveDragPreview)
                put("springProfilePortrait", animation.springProfilePortrait.name)
                put("springProfileLandscape", animation.springProfileLandscape.name)
            },
        )

        root.put(
            "layout",
            JSONObject().apply {
                put("style", layout.style.name)
                put("cutoutPosition", layout.cutoutPosition.name)
                put("widthDp", layout.widthDp)
                put("heightDp", layout.heightDp)
                put("offsetX", layout.offsetX)
                put("offsetY", layout.offsetY)
                put("cornerRadiusDp", layout.cornerRadiusDp)
                put("oemPreset", layout.oemPreset)
                put("companionBubbleSide", layout.companionBubbleSide.name)
            },
        )

        root.put(
            "appearance",
            JSONObject().apply {
                put("opacity", appearance.opacity.toDouble())
                put("backgroundColor", appearance.backgroundColor)
                put("shadowElevationDp", appearance.shadowElevationDp)
                put("glowBorderEnabled", appearance.glowBorderEnabled)
                put("syncBackgroundWithUltronTheme", appearance.syncBackgroundWithUltronTheme)
                put("landscapeMode", appearance.landscapeMode.name)
                put("landscapeRule", appearance.landscapeMode.name)
                put("autoShowOnNotification", appearance.autoShowOnNotification)
                put("autoShowDurationMs", appearance.autoShowDurationMs)
                put("obsidianSurfaceEnabled", appearance.obsidianSurfaceEnabled)
                put("ambientGlowEnabled", appearance.ambientGlowEnabled)
                put("ledMatrixStandbyEnabled", appearance.ledMatrixStandbyEnabled)
                put("chargingEdgeSurgeEnabled", appearance.chargingEdgeSurgeEnabled)
                put("themePreset", appearance.themePreset.name)
            },
        )

        root.put(
            "privacyAndVisibility",
            JSONObject().apply {
                put("showOnLockscreen", privacyAndVisibility.showOnLockscreen)
                put("lockscreenPrivacy", privacyAndVisibility.lockscreenPrivacy.name)
                put("hideWhenIdle", privacyAndVisibility.hideWhenIdle)
                put("idleTimeoutSec", privacyAndVisibility.idleTimeoutSec)
                put(
                    "blockedNotificationPackages",
                    JSONArray(privacyAndVisibility.blockedNotificationPackages),
                )
                put(
                    "autoHidePackages",
                    JSONArray(privacyAndVisibility.autoHidePackages),
                )
                put("suppressNativeHeadsUp", privacyAndVisibility.suppressNativeHeadsUp)
            },
        )

        root.put(
            "gestures",
            JSONObject().apply {
                put("tap", gestures.singleTap)
                put("singleTap", gestures.singleTap)
                put("longPress", gestures.longPress)
                put("swipeLeft", gestures.swipeLeft)
                put("swipeRight", gestures.swipeRight)
                put("swipeUp", gestures.swipeUp)
                put("swipeDown", gestures.swipeDown)
                put("slideBlocked", gestures.slideBlocked)
            },
        )

        root.put(
            "audioAndAI",
            JSONObject().apply {
                put("micMuted", audioAndAI.micMuted)
                put("ttsMuted", audioAndAI.ttsMuted)
                put("splitModeEnabled", audioAndAI.splitModeEnabled)
            },
        )

        root.put(
            "tools",
            JSONObject().apply {
                put("historyEnabled", tools.historyEnabled)
                put("historyRetentionDays", tools.historyRetentionDays)
                put("historyExcludedApps", JSONArray(tools.historyExcludedApps))
                put("launcherApps", JSONArray(tools.launcherApps))
                put("launcherFavorites", JSONArray(tools.launcherApps))
                put(
                    "eventColors",
                    JSONObject().apply {
                        put("charging", tools.chargingColor)
                        put("lowBattery", tools.lowBatteryColor)
                        put("bluetooth", tools.bluetoothColor)
                        put("systemAlert", tools.systemAlertColor)
                    },
                )
                put("quickPanelEnabled", tools.quickPanelEnabled)
                put("lyricsEnabled", tools.lyricsEnabled)
                put("clipboardShelfEnabled", tools.clipboardShelfEnabled)
            },
        )

        return root.toString()
    }

    companion object {
        fun fromJson(json: String?): SmartIslandConfig {
            if (json.isNullOrBlank()) return SmartIslandConfig()
            return try {
                val root = JSONObject(json)
                val animObj = root.optJSONObject("animation")
                val layoutObj = root.optJSONObject("layout")
                val appearanceObj = root.optJSONObject("appearance")
                val privacyObj = root.optJSONObject("privacyAndVisibility")
                val gesturesObj = root.optJSONObject("gestures")
                val audioObj = root.optJSONObject("audioAndAI")
                val toolsObj = root.optJSONObject("tools")
                val colorsObj = toolsObj?.optJSONObject("eventColors")

                val hasLauncherField = toolsObj?.has("launcherFavorites") == true ||
                    toolsObj?.has("launcherApps") == true
                val launcherRaw = toolsObj?.optJSONArray("launcherFavorites")
                    ?: toolsObj?.optJSONArray("launcherApps")
                val launcherList = readStringList(launcherRaw)

                val hasBlockedField = privacyObj?.has("blockedNotificationPackages") == true
                val hasHistExField = toolsObj?.has("historyExcludedApps") == true
                val blockedPkgs = when {
                    hasBlockedField -> readStringList(privacyObj?.optJSONArray("blockedNotificationPackages"))
                    hasHistExField -> readStringList(toolsObj?.optJSONArray("historyExcludedApps"))
                    else -> PrivacyConfig().blockedNotificationPackages
                }

                val hasAutoHideField = privacyObj?.has("autoHidePackages") == true
                val hasLegacyExcluded = privacyObj?.has("excludedApps") == true
                val autoHidePkgs = when {
                    hasAutoHideField -> readStringList(privacyObj?.optJSONArray("autoHidePackages"))
                    hasLegacyExcluded -> readStringList(privacyObj?.optJSONArray("excludedApps"))
                    else -> PrivacyConfig().autoHidePackages
                }

                val rawOpacity = appearanceObj?.optDouble("opacity", 1.0) ?: 1.0
                val normalizedOpacity = if (rawOpacity > 1.0) {
                    (rawOpacity / 100.0).toFloat()
                } else {
                    rawOpacity.toFloat()
                }.coerceIn(0.5f, 1.0f)

                val landscapeStr = appearanceObj?.optString("landscapeMode")?.ifBlank {
                    appearanceObj.optString("landscapeRule")
                }

                val tapStr = gesturesObj?.optString("tap")?.ifBlank {
                    gesturesObj.optString("singleTap")
                }

                SmartIslandConfig(
                    pluginVersion = root.optString("pluginVersion", "2.2.0"),
                    theme = root.optString("theme", "ULTRON").ifBlank { "ULTRON" },
                    animation = AnimationConfig(
                        springStiffness =
                            (animObj?.optDouble("springStiffness", 420.0) ?: 420.0)
                                .toFloat()
                                .coerceIn(150f, 1000f),
                        springDampingRatio =
                            (animObj?.optDouble("springDampingRatio", 0.72) ?: 0.72)
                                .toFloat()
                                .coerceIn(0.35f, 1.2f),
                        liveDragPreview = animObj?.optBoolean("liveDragPreview", true) ?: true,
                        springProfilePortrait = SpringProfile.fromId(
                            animObj?.optString("springProfilePortrait"),
                            SpringProfile.BALANCED,
                        ),
                        springProfileLandscape = SpringProfile.fromId(
                            animObj?.optString("springProfileLandscape"),
                            SpringProfile.SNAPPY,
                        ),
                    ),
                    layout = LayoutConfig(
                        style = parseEnum(layoutObj?.optString("style"), IslandStyle.PILL),
                        cutoutPosition = parseEnum(
                            layoutObj?.optString("cutoutPosition"),
                            CutoutPosition.CENTER,
                        ),
                        widthDp = (layoutObj?.optInt("widthDp", 144) ?: 144).coerceIn(80, 320),
                        heightDp = (layoutObj?.optInt("heightDp", 35) ?: 35).coerceIn(24, 80),
                        offsetX = (layoutObj?.optInt("offsetX", 0) ?: 0).coerceIn(-180, 180),
                        offsetY = (layoutObj?.optInt("offsetY", 8) ?: 8).coerceIn(0, 120),
                        cornerRadiusDp =
                            (layoutObj?.optInt("cornerRadiusDp", 24) ?: 24).coerceIn(0, 48),
                        oemPreset = layoutObj?.optString("oemPreset", "SAMSUNG_ONE_UI")
                            ?: "SAMSUNG_ONE_UI",
                        companionBubbleSide = parseEnum(
                            layoutObj?.optString("companionBubbleSide"),
                            CompanionSide.RIGHT,
                        ),
                    ),
                    appearance = AppearanceConfig(
                        opacity = normalizedOpacity,
                        backgroundColor = appearanceObj?.optString("backgroundColor", "#000000")
                            ?: "#000000",
                        shadowElevationDp =
                            (appearanceObj?.optInt("shadowElevationDp", 16) ?: 16).coerceIn(0, 24),
                        glowBorderEnabled =
                            appearanceObj?.optBoolean("glowBorderEnabled", true) ?: true,
                        syncBackgroundWithUltronTheme =
                            appearanceObj?.optBoolean("syncBackgroundWithUltronTheme", false)
                                ?: false,
                        landscapeMode = parseEnum(landscapeStr, LandscapeMode.KEEP_VISIBLE),
                        autoShowOnNotification =
                            appearanceObj?.optBoolean("autoShowOnNotification", true) ?: true,
                        autoShowDurationMs =
                            (appearanceObj?.optLong("autoShowDurationMs", 4500L) ?: 4500L)
                                .coerceIn(1000L, 15000L),
                        obsidianSurfaceEnabled =
                            appearanceObj?.optBoolean("obsidianSurfaceEnabled", true) ?: true,
                        ambientGlowEnabled =
                            appearanceObj?.optBoolean("ambientGlowEnabled", true) ?: true,
                        ledMatrixStandbyEnabled =
                            appearanceObj?.optBoolean("ledMatrixStandbyEnabled", true) ?: true,
                        chargingEdgeSurgeEnabled =
                            appearanceObj?.optBoolean("chargingEdgeSurgeEnabled", true) ?: true,
                        themePreset = IslandThemePreset.fromId(
                            appearanceObj?.optString("themePreset"),
                            IslandThemePreset.OBSIDIAN,
                        ),
                    ),
                    privacyAndVisibility = PrivacyConfig(
                        showOnLockscreen =
                            privacyObj?.optBoolean("showOnLockscreen", true) ?: true,
                        lockscreenPrivacy = parseEnum(
                            privacyObj?.optString("lockscreenPrivacy"),
                            LockscreenPrivacy.ICONS_ONLY,
                        ),
                        hideWhenIdle = privacyObj?.optBoolean("hideWhenIdle", false) ?: false,
                        idleTimeoutSec =
                            (privacyObj?.optInt("idleTimeoutSec", 10) ?: 10).coerceIn(5, 300),
                        blockedNotificationPackages = blockedPkgs,
                        autoHidePackages = autoHidePkgs,
                        suppressNativeHeadsUp =
                            privacyObj?.optBoolean("suppressNativeHeadsUp", false) ?: false,
                    ),
                    gestures = GesturesConfig(
                        singleTap = tapStr?.ifBlank { "DIRECT_OPEN_APP" } ?: "DIRECT_OPEN_APP",
                        longPress = gesturesObj?.optString("longPress", "EXPAND_CARD")
                            ?: "EXPAND_CARD",
                        swipeLeft = gesturesObj?.optString("swipeLeft", "NEXT_OR_DISMISS")
                            ?: "NEXT_OR_DISMISS",
                        swipeRight = gesturesObj?.optString("swipeRight", "HIDE_TEMP")
                            ?: "HIDE_TEMP",
                        swipeUp = gesturesObj?.optString("swipeUp", "COLLAPSE_OR_STOP")
                            ?: "COLLAPSE_OR_STOP",
                        swipeDown = gesturesObj?.optString("swipeDown", "EXPAND_CARD")
                            ?: "EXPAND_CARD",
                        slideBlocked = gesturesObj?.optBoolean("slideBlocked", false) ?: false,
                    ),
                    audioAndAI = AudioAndAiConfig(
                        micMuted = audioObj?.optBoolean("micMuted", false) ?: false,
                        ttsMuted = audioObj?.optBoolean("ttsMuted", false) ?: false,
                        splitModeEnabled = audioObj?.optBoolean("splitModeEnabled", false) ?: false,
                    ),
                    tools = ToolsConfig(
                        historyEnabled = toolsObj?.optBoolean("historyEnabled", true) ?: true,
                        historyRetentionDays =
                            (toolsObj?.optInt("historyRetentionDays", 14) ?: 14).coerceIn(1, 90),
                        historyExcludedApps = if (hasHistExField) {
                            readStringList(toolsObj?.optJSONArray("historyExcludedApps"))
                        } else {
                            blockedPkgs
                        },
                        launcherApps = if (!hasLauncherField && launcherList.isEmpty()) {
                            ToolsConfig().launcherApps
                        } else {
                            launcherList
                        },
                        chargingColor = colorsObj?.optString("charging", "#10B981") ?: "#10B981",
                        lowBatteryColor =
                            colorsObj?.optString("lowBattery", "#EF4444") ?: "#EF4444",
                        bluetoothColor = colorsObj?.optString("bluetooth", "#38BDF8") ?: "#38BDF8",
                        systemAlertColor =
                            colorsObj?.optString("systemAlert", "#F59E0B") ?: "#F59E0B",
                        quickPanelEnabled =
                            toolsObj?.optBoolean("quickPanelEnabled", true) ?: true,
                        lyricsEnabled = toolsObj?.optBoolean("lyricsEnabled", true) ?: true,
                        clipboardShelfEnabled =
                            toolsObj?.optBoolean("clipboardShelfEnabled", false) ?: false,
                    ),
                )
            } catch (_: Throwable) {
                SmartIslandConfig()
            }
        }

        private fun readStringList(array: JSONArray?): List<String> {
            if (array == null) return emptyList()
            val list = mutableListOf<String>()
            for (i in 0 until array.length()) {
                val pkg = array.optString(i, "").trim()
                if (pkg.isNotEmpty() && !list.contains(pkg)) {
                    list.add(pkg)
                }
            }
            return list
        }

        private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
            if (raw.isNullOrBlank()) return fallback
            return try {
                enumValueOf<T>(raw.trim().uppercase())
            } catch (_: Throwable) {
                fallback
            }
        }
    }
}

object SmartIslandConfigStore {
    private const val PREFS_NAME = "smart_island_config_prefs"
    private const val KEY_CONFIG_JSON = "config_json"

    fun load(context: Context): SmartIslandConfig {
        val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_CONFIG_JSON, null)
        return SmartIslandConfig.fromJson(raw)
    }

    fun save(context: Context, config: SmartIslandConfig) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CONFIG_JSON, config.toJson())
            .apply()
    }
}
