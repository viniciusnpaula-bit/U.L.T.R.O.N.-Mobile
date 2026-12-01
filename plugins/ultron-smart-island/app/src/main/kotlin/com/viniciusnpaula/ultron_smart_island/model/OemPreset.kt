package com.viniciusnpaula.ultron_smart_island.model

enum class OemPreset(
    val id: String,
    val displayName: String,
    val batteryTip: String,
) {
    SAMSUNG_ONE_UI(
        id = "SAMSUNG_ONE_UI",
        displayName = "Samsung (One UI)",
        batteryTip = "Samsung One UI: compensa a barra de status mais alta. Em Bateria, mantenha o ULTRON Dynamic islands fora de 'Apps em suspensão profunda'.",
    ),
    XIAOMI_HYPEROS(
        id = "XIAOMI_HYPEROS",
        displayName = "Xiaomi (HyperOS / MIUI)",
        batteryTip = "Xiaomi HyperOS/MIUI: ative 'Início automático' e 'Exibir janelas pop-up em segundo plano' em Informações do App.",
    ),
    MOTOROLA_PIXEL_AOSP(
        id = "MOTOROLA_PIXEL_AOSP",
        displayName = "Motorola / Pixel (AOSP)",
        batteryTip = "Android padrão: alinhamento automático ao recorte da câmera frontal com deslocamento vertical mínimo.",
    ),
    CUSTOM(
        id = "CUSTOM",
        displayName = "Personalizado",
        batteryTip = "Modo personalizado: todas as dimensões e deslocamentos X e Y ficam livres para ajuste manual.",
    );

    companion object {
        fun fromId(id: String?): OemPreset {
            val clean = id?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.id == clean } ?: SAMSUNG_ONE_UI
        }

        fun detectFromManufacturer(manufacturer: String?): OemPreset {
            val m = manufacturer?.trim()?.lowercase().orEmpty()
            return when {
                m.contains("samsung") -> SAMSUNG_ONE_UI
                m.contains("xiaomi") || m.contains("redmi") || m.contains("poco") -> XIAOMI_HYPEROS
                m.contains("motorola") || m.contains("google") || m.contains("pixel") ->
                    MOTOROLA_PIXEL_AOSP
                else -> CUSTOM
            }
        }

        fun applyPreset(layout: LayoutConfig, preset: OemPreset): LayoutConfig {
            return when (preset) {
                SAMSUNG_ONE_UI -> layout.copy(
                    oemPreset = preset.id,
                    offsetY = if (layout.style == IslandStyle.NOTCH) 0 else 8,
                    widthDp = 152,
                    heightDp = 34,
                    cornerRadiusDp = 24,
                )
                XIAOMI_HYPEROS -> layout.copy(
                    oemPreset = preset.id,
                    offsetY = if (layout.style == IslandStyle.NOTCH) 0 else 6,
                    widthDp = 148,
                    heightDp = 34,
                    cornerRadiusDp = 24,
                )
                MOTOROLA_PIXEL_AOSP -> layout.copy(
                    oemPreset = preset.id,
                    offsetY = if (layout.style == IslandStyle.NOTCH) 0 else 4,
                    widthDp = 144,
                    heightDp = 32,
                    cornerRadiusDp = 22,
                )
                CUSTOM -> layout.copy(oemPreset = preset.id)
            }
        }

        fun applyCutoutProfile(layout: LayoutConfig, position: CutoutPosition): LayoutConfig {
            return when (position) {
                CutoutPosition.CENTER -> layout.copy(
                    cutoutPosition = position,
                    offsetX = 0,
                    widthDp = layout.widthDp.coerceIn(136, 220),
                )
                CutoutPosition.WIDE -> layout.copy(
                    cutoutPosition = position,
                    offsetX = 0,
                    widthDp = maxOf(layout.widthDp, 196),
                )
                CutoutPosition.LEFT -> layout.copy(
                    cutoutPosition = position,
                    offsetX = 12,
                )
                CutoutPosition.RIGHT -> layout.copy(
                    cutoutPosition = position,
                    offsetX = 12,
                )
            }
        }
    }
}
