package com.viniciusnpaula.ultron_vault

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PersistableBundle
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

interface ClipboardSink {
    fun setSensitiveText(label: String, text: String)
    fun clear()
}

interface WipeHandle {
    fun cancel()
}

interface WipeScheduler {
    fun schedule(delayMs: Long, task: Runnable): WipeHandle
}

class AndroidClipboardSink(
    context: Context,
) : ClipboardSink {
    private val clipboard =
        context.applicationContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

    override fun setSensitiveText(label: String, text: String) {
        val clip = ClipData.newPlainText(label, text)
        val extras = PersistableBundle().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
            } else {
                putBoolean("android.content.extra.IS_SENSITIVE", true)
            }
        }
        clip.description.extras = extras
        clipboard.setPrimaryClip(clip)
    }

    override fun clear() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                clipboard.clearPrimaryClip()
            } else {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: Throwable) {
            try {
                clipboard.setPrimaryClip(ClipData.newPlainText("", ""))
            } catch (_: Throwable) {
            }
        }
    }
}

class ScheduledExecutorWipeScheduler : WipeScheduler {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = ScheduledThreadPoolExecutor(1).apply {
        removeOnCancelPolicy = true
    }

    override fun schedule(delayMs: Long, task: Runnable): WipeHandle {
        val future: ScheduledFuture<*> = executor.schedule(
            { mainHandler.post(task) },
            delayMs,
            TimeUnit.MILLISECONDS,
        )
        return object : WipeHandle {
            override fun cancel() {
                future.cancel(false)
            }
        }
    }
}

/**
 * Copies vault credentials with `EXTRA_IS_SENSITIVE` and schedules an automatic
 * clipboard wipe after 30,000 ms (Contract 4.3 #5).
 */
class VaultClipboardManager(
    private val sink: ClipboardSink,
    private val scheduler: WipeScheduler = ScheduledExecutorWipeScheduler(),
    private val autoClearDelayMs: Long = AUTO_CLEAR_DELAY_MS,
) {
    companion object {
        const val AUTO_CLEAR_DELAY_MS = 30_000L
        const val CLIP_LABEL = "ultron_vault_secret"
    }

    private var pendingHandle: WipeHandle? = null

    @Volatile
    var wipeCount: Int = 0
        private set

    @Synchronized
    fun copySecret(secret: String, onWiped: (() -> Unit)? = null): Long {
        pendingHandle?.cancel()
        sink.setSensitiveText(CLIP_LABEL, secret)
        pendingHandle = scheduler.schedule(
            autoClearDelayMs,
            Runnable {
                wipeNow()
                onWiped?.invoke()
            },
        )
        return autoClearDelayMs
    }

    @Synchronized
    fun wipeNow() {
        pendingHandle?.cancel()
        pendingHandle = null
        sink.clear()
        wipeCount++
    }
}
