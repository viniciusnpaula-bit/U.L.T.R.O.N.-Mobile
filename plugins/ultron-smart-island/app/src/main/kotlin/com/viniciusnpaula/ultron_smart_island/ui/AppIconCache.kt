package com.viniciusnpaula.ultron_smart_island.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * Cache LRU thread-safe de ícones full-color de aplicativos (máx. 64 entradas)
 * para substituir o smallIcon monocromático genérico das notificações.
 */
object AppIconCache {

    private const val MAX_CACHE_ENTRIES = 64
    private val drawableCache = LruCache<String, Drawable>(MAX_CACHE_ENTRIES)
    private val bitmapCache = LruCache<String, Bitmap>(MAX_CACHE_ENTRIES)
    private val executor by lazy { Executors.newFixedThreadPool(2) }
    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun getCachedBitmap(packageName: String): Bitmap? {
        if (packageName.isBlank()) return null
        val bmp = synchronized(bitmapCache) { bitmapCache.get(packageName) }
        return if (bmp != null && !bmp.isRecycled) bmp else null
    }

    fun getCachedDrawable(packageName: String): Drawable? {
        if (packageName.isBlank()) return null
        return synchronized(drawableCache) { drawableCache.get(packageName) }
    }

    fun loadBitmapSync(context: Context, packageName: String, sizePx: Int = 64): Bitmap? {
        if (packageName.isBlank()) return null
        getCachedBitmap(packageName)?.let { return it }

        val drawable = loadDrawableSync(context, packageName) ?: return null
        val bmp = renderDrawableToBitmap(drawable, sizePx.coerceIn(24, 192)) ?: return null
        synchronized(bitmapCache) {
            bitmapCache.put(packageName, bmp)
        }
        return bmp
    }

    fun loadBitmapAsync(
        context: Context,
        packageName: String,
        sizePx: Int = 64,
        onLoaded: (Bitmap?) -> Unit,
    ) {
        getCachedBitmap(packageName)?.let {
            onLoaded(it)
            return
        }
        val appCtx = context.applicationContext
        executor.execute {
            val bmp = loadBitmapSync(appCtx, packageName, sizePx)
            mainHandler.post { onLoaded(bmp) }
        }
    }

    private fun loadDrawableSync(context: Context, packageName: String): Drawable? {
        getCachedDrawable(packageName)?.let { return it }
        return try {
            val drawable = context.packageManager.getApplicationIcon(packageName)
            synchronized(drawableCache) {
                drawableCache.put(packageName, drawable)
            }
            drawable
        } catch (_: Throwable) {
            null
        }
    }

    private fun renderDrawableToBitmap(drawable: Drawable, sizePx: Int): Bitmap? {
        return try {
            val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable.setBounds(0, 0, canvas.width, canvas.height)
            drawable.draw(canvas)
            bmp
        } catch (_: Throwable) {
            null
        }
    }
}
