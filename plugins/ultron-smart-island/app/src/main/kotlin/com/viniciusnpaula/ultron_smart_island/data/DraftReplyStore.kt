package com.viniciusnpaula.ultron_smart_island.data

import android.content.Context
import org.json.JSONObject

/**
 * Armazena rascunhos de Resposta Rápida indexados por pacote/notificação para que o texto
 * digitado não se perca ao recolher a Smart Island antes do envio.
 */
object DraftReplyStore {

    private const val PREFS_NAME = "smart_island_reply_drafts"
    private const val KEY_DRAFTS_JSON = "drafts_json"
    private const val MAX_DRAFTS = 24

    private val memoryDrafts = object : LinkedHashMap<String, String>(MAX_DRAFTS, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean {
            return size > MAX_DRAFTS
        }
    }

    @Synchronized
    fun saveDraft(key: String, text: String, context: Context? = null) {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return
        if (text.isEmpty()) {
            memoryDrafts.remove(cleanKey)
        } else {
            memoryDrafts[cleanKey] = text.take(1000)
        }
        context?.let { persist(it) }
    }

    @Synchronized
    fun getDraft(key: String, context: Context? = null): String {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return ""
        if (memoryDrafts.isEmpty() && context != null) {
            restore(context)
        }
        return memoryDrafts[cleanKey].orEmpty()
    }

    @Synchronized
    fun clearDraft(key: String, context: Context? = null) {
        val cleanKey = key.trim()
        if (cleanKey.isEmpty()) return
        memoryDrafts.remove(cleanKey)
        context?.let { persist(it) }
    }

    @Synchronized
    fun size(): Int = memoryDrafts.size

    @Synchronized
    fun clearAll(context: Context? = null) {
        memoryDrafts.clear()
        context?.let { persist(it) }
    }

    private fun persist(context: Context) {
        try {
            val obj = JSONObject()
            for ((k, v) in memoryDrafts) {
                obj.put(k, v)
            }
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_DRAFTS_JSON, obj.toString())
                .apply()
        } catch (_: Throwable) {
        }
    }

    private fun restore(context: Context) {
        try {
            val raw = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_DRAFTS_JSON, null) ?: return
            val obj = JSONObject(raw)
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotEmpty()) {
                    memoryDrafts[k] = v
                }
            }
        } catch (_: Throwable) {
        }
    }
}
