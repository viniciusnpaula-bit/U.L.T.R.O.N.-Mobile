package com.viniciusnpaula.ultron_smart_island.ui

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import androidx.palette.graphics.Palette
import java.util.concurrent.Executors

data class ExtractedPalette(
    val primary: Int,
    val lightAccent: Int,
    val darkMuted: Int,
)

/**
 * Extrai e armazena em cache cores vibrantes de capas de mídia fora da main thread,
 * aplicando clamping de luminância mínima para leitura sobre fundo OLED preto.
 */
object MediaPaletteExtractor {

    private const val MAX_CACHE_SIZE = 48
    private val executor by lazy { Executors.newSingleThreadExecutor() }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val cache = object : LinkedHashMap<String, ExtractedPalette>(MAX_CACHE_SIZE, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ExtractedPalette>?): Boolean {
            return size > MAX_CACHE_SIZE
        }
    }

    fun selectPaletteColors(
        vibrant: Int?,
        lightVibrant: Int?,
        darkMuted: Int?,
        dominant: Int?,
        fallback: Int = IslandDesignTokens.PERSONA_JARVIS,
    ): ExtractedPalette {
        val rawPrimary = vibrant ?: dominant ?: lightVibrant ?: fallback
        val primary = IslandDesignTokens.clampMinLuminance(rawPrimary, minLuminance = 0.28f)
        val rawLight = lightVibrant ?: vibrant ?: primary
        val lightAccent = IslandDesignTokens.clampMinLuminance(rawLight, minLuminance = 0.42f)
        val muted = (darkMuted ?: IslandDesignTokens.OBSIDIAN_SURFACE) or (0xFF shl 24)
        return ExtractedPalette(
            primary = primary,
            lightAccent = lightAccent,
            darkMuted = muted,
        )
    }

    fun getCached(cacheKey: String): ExtractedPalette? {
        if (cacheKey.isBlank()) return null
        return synchronized(cache) { cache[cacheKey] }
    }

    fun extractAsync(
        art: Bitmap,
        cacheKey: String,
        fallback: Int = IslandDesignTokens.PERSONA_JARVIS,
        onResult: (ExtractedPalette) -> Unit,
    ) {
        getCached(cacheKey)?.let {
            onResult(it)
            return
        }
        executor.execute {
            val result = try {
                if (art.isRecycled) {
                    selectPaletteColors(null, null, null, null, fallback)
                } else {
                    val palette = Palette.from(art).generate()
                    selectPaletteColors(
                        vibrant = palette.vibrantSwatch?.rgb,
                        lightVibrant = palette.lightVibrantSwatch?.rgb,
                        darkMuted = palette.darkMutedSwatch?.rgb,
                        dominant = palette.dominantSwatch?.rgb,
                        fallback = fallback,
                    )
                }
            } catch (_: Throwable) {
                selectPaletteColors(null, null, null, null, fallback)
            }
            synchronized(cache) {
                cache[cacheKey] = result
            }
            mainHandler.post { onResult(result) }
        }
    }
}
