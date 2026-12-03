package com.viniciusnpaula.ultron_smart_island.ui

import android.content.Context
import android.os.Build
import kotlin.math.roundToInt

data class IslandThemePalette(
    val surfaceColor: Int,
    val primaryAccent: Int,
    val secondaryAccent: Int,
)

/**
 * Tokens visuais centrais da linguagem OLED Obsidian + Ambient Glow + paletas Crest da Smart Island v2.2.0.
 */
object IslandDesignTokens {
    const val CUTOUT_CORE_BLACK: Int = 0xFF000000.toInt()
    const val OBSIDIAN_SURFACE: Int = 0xFF07090D.toInt()
    const val OBSIDIAN_DEEP: Int = 0xFF080A0F.toInt()
    const val OBSIDIAN_STEEL: Int = 0xFF252A30.toInt()
    const val OBSIDIAN_STEEL_60: Int = 0x99252A30.toInt()
    const val OBSIDIAN_HAIRLINE: Int = 0xFFBFC7CE.toInt()
    const val OBSIDIAN_HAIRLINE_10: Int = 0x1ABFC7CE
    const val OBSIDIAN_HAIRLINE_15: Int = 0x26BFC7CE
    const val OBSIDIAN_ALPHA_DEFAULT: Float = 0.94f

    const val DUSK_SURFACE: Int = 0xFF14161F.toInt()
    const val DUSK_ACCENT: Int = 0xFF60A5FA.toInt()
    const val DUSK_SECONDARY: Int = 0xFF38BDF8.toInt()

    const val DRACULA_SURFACE: Int = 0xFF1E1F29.toInt()
    const val DRACULA_ACCENT: Int = 0xFFFF5555.toInt()
    const val DRACULA_SECONDARY: Int = 0xFF8BE9FD.toInt()

    const val EVERFOREST_SURFACE: Int = 0xFF1E2326.toInt()
    const val EVERFOREST_ACCENT: Int = 0xFFA7C080.toInt()
    const val EVERFOREST_SECONDARY: Int = 0xFFE69875.toInt()

    const val TILE_SURFACE: Int = 0xFF15171C.toInt()
    const val TILE_SURFACE_ELEVATED: Int = 0xFF1E2028.toInt()
    const val TILE_BORDER_SUBTLE: Int = 0x18FFFFFF
    const val TEXT_PRIMARY: Int = 0xFFF5F5F7.toInt()
    const val TEXT_SECONDARY: Int = 0xFF9898A6.toInt()
    const val TEXT_MUTED: Int = 0xFF727280.toInt()

    const val AMBIENT_GLOW_ALPHA_MIN: Float = 0.15f
    const val AMBIENT_GLOW_ALPHA_MAX: Float = 0.24f
    const val AMBIENT_GLOW_ALPHA_DEFAULT: Float = 0.20f

    const val HAIRLINE_WIDTH_DP: Float = 0.8f
    const val HAIRLINE_ALPHA_ACTIVE: Float = 0.28f
    const val HAIRLINE_ALPHA_PAUSED: Float = 0.14f

    const val PERSONA_ULTRON: Int = 0xFFD92332.toInt()
    const val PERSONA_JARVIS: Int = 0xFF3E8FBF.toInt()
    const val PERSONA_VISAO: Int = 0xFFF5A623.toInt()

    const val POWER_CHARGING: Int = 0xFF10B981.toInt()
    const val POWER_LOW_BATTERY: Int = 0xFFEF4444.toInt()
    const val POWER_SAVER_AMBER: Int = 0xFFF59E0B.toInt()
    const val GLASS_WHITE_NEUTRAL: Int = 0xFFFFFFFF.toInt()

    val allPersonaColors: IntArray = intArrayOf(
        PERSONA_ULTRON,
        PERSONA_JARVIS,
        PERSONA_VISAO,
    )

    fun personaColor(persona: String?): Int {
        val clean = persona?.trim()?.uppercase().orEmpty()
        return when {
            clean.contains("JARVIS") -> PERSONA_JARVIS
            clean.contains("VISAO") || clean.contains("VISÃO") -> PERSONA_VISAO
            else -> PERSONA_ULTRON
        }
    }

    fun resolveThemePalette(
        presetId: String?,
        persona: String?,
        systemAccentColor: Int? = null,
    ): IslandThemePalette {
        val clean = presetId?.trim()?.uppercase().orEmpty()
        return when (clean) {
            "DUSK" -> IslandThemePalette(
                surfaceColor = DUSK_SURFACE,
                primaryAccent = clampMinLuminance(DUSK_ACCENT),
                secondaryAccent = clampMinLuminance(DUSK_SECONDARY),
            )
            "DRACULA" -> IslandThemePalette(
                surfaceColor = DRACULA_SURFACE,
                primaryAccent = clampMinLuminance(DRACULA_ACCENT),
                secondaryAccent = clampMinLuminance(DRACULA_SECONDARY),
            )
            "EVERFOREST" -> IslandThemePalette(
                surfaceColor = EVERFOREST_SURFACE,
                primaryAccent = clampMinLuminance(EVERFOREST_ACCENT),
                secondaryAccent = clampMinLuminance(EVERFOREST_SECONDARY),
            )
            "SYSTEM_ACCENT" -> {
                val baseAccent = clampMinLuminance(systemAccentColor ?: personaColor(persona))
                IslandThemePalette(
                    surfaceColor = OBSIDIAN_SURFACE,
                    primaryAccent = baseAccent,
                    secondaryAccent = baseAccent,
                )
            }
            else -> {
                val personaClr = personaColor(persona)
                IslandThemePalette(
                    surfaceColor = OBSIDIAN_SURFACE,
                    primaryAccent = personaClr,
                    secondaryAccent = personaClr,
                )
            }
        }
    }

    fun readAndroidSystemAccent(context: Context): Int? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return null
        return try {
            context.getColor(android.R.color.system_accent1_400)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Formata o título compacto de carregamento sem duplicar o percentual quando a matriz LED já o exibe.
     */
    fun formatCompactChargingTitle(
        batteryPct: Int,
        watts: Float,
        ledMatrixEnabled: Boolean,
    ): String {
        if (!ledMatrixEnabled) {
            return "Carregando $batteryPct%"
        }
        val roundedWatts = watts.roundToInt()
        return when {
            watts >= 15f -> "Turbo ${roundedWatts}W"
            watts >= 1f -> "${roundedWatts}W"
            else -> "Carregando"
        }
    }

    fun relativeLuminance(argb: Int): Float {
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    /**
     * Garante luminância mínima legível sobre fundo OLED preto (#000000 / #0D0F12).
     */
    fun clampMinLuminance(argb: Int, minLuminance: Float = 0.28f): Int {
        val target = minLuminance.coerceIn(0.05f, 0.90f)
        val currentLum = relativeLuminance(argb)
        if (currentLum >= target) {
            return (argb and 0x00FFFFFF) or (0xFF shl 24)
        }
        val r = (argb ushr 16) and 0xFF
        val g = (argb ushr 8) and 0xFF
        val b = argb and 0xFF
        val boost = ((target - currentLum) / (1f - currentLum).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
        val nr = (r + (255 - r) * boost).roundToInt().coerceIn(0, 255)
        val ng = (g + (255 - g) * boost).roundToInt().coerceIn(0, 255)
        val nb = (b + (255 - b) * boost).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (nr shl 16) or (ng shl 8) or nb
    }

    fun withAlphaFraction(argb: Int, fraction: Float): Int {
        val alpha = (fraction.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255)
        return (argb and 0x00FFFFFF) or (alpha shl 24)
    }
}
