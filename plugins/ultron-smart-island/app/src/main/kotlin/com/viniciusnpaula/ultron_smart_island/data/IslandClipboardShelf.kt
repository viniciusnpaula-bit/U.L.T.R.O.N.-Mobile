package com.viniciusnpaula.ultron_smart_island.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context

data class ClipboardShelfItem(
    val text: String,
    val timestampMs: Long,
)

/**
 * Prateleira de área de transferência somente em RAM (opt-in e fail-closed para segredos/OTPs/bancos).
 */
object IslandClipboardShelf {
    private const val MAX_ITEMS = 8
    private const val MAX_ENTRY_LEN = 240

    private val entries = ArrayList<ClipboardShelfItem>()
    private val otpRegex = Regex("^\\d{4,8}$")
    private val cardDigitsRegex = Regex("^\\d{13,19}$")
    private val sensitiveMarkers = listOf(
        "bearer ",
        "sk-",
        "ghp_",
        "gho_",
        "eyj",
        "password=",
        "senha=",
        "secret=",
        "-----begin ",
    )

    fun isSensitiveContent(raw: String): Boolean {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_ENTRY_LEN) return true
        if (otpRegex.matches(trimmed)) return true
        val compactDigits = trimmed.replace(" ", "").replace("-", "")
        if (cardDigitsRegex.matches(compactDigits)) return true
        val lower = trimmed.lowercase()
        return sensitiveMarkers.any { lower.contains(it) }
    }

    @Synchronized
    fun recordIfAllowed(
        text: String,
        enabled: Boolean,
        foregroundPackage: String,
        blockedPackages: List<String>,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!enabled) return false
        val pkg = foregroundPackage.trim()
        if (pkg.isNotEmpty() && blockedPackages.any { it.trim().equals(pkg, ignoreCase = true) }) {
            return false
        }
        val clean = text.trim()
        if (isSensitiveContent(clean)) return false

        entries.removeAll { it.text == clean }
        entries.add(0, ClipboardShelfItem(text = clean, timestampMs = nowMs))
        while (entries.size > MAX_ITEMS) {
            entries.removeAt(entries.lastIndex)
        }
        return true
    }

    @Synchronized
    fun items(): List<ClipboardShelfItem> = entries.toList()

    @Synchronized
    fun clear() {
        entries.clear()
    }

    fun copyToSystemClipboard(context: Context, text: String): Boolean {
        return try {
            val cb = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cb.setPrimaryClip(ClipData.newPlainText("SmartIslandShelf", text))
            true
        } catch (_: Throwable) {
            false
        }
    }
}
