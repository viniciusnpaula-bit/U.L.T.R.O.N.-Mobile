package com.viniciusnpaula.ultron_smart_island.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

data class NotificationHistoryItem(
    val id: Long,
    val notifKey: String,
    val packageName: String,
    val appName: String,
    val title: String,
    val text: String,
    val timestampMs: Long,
    val wasDismissed: Boolean,
)

class NotificationHistoryDb(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "smart_island_history.db"
        private const val DB_VERSION = 1
        private const val TABLE = "notification_history"

        @Volatile
        private var instance: NotificationHistoryDb? = null

        fun getInstance(context: Context): NotificationHistoryDb {
            return instance ?: synchronized(this) {
                instance ?: NotificationHistoryDb(context).also { instance = it }
            }
        }

        fun shouldRecordNotification(
            historyEnabled: Boolean,
            packageName: String,
            excludedApps: List<String>,
        ): Boolean {
            if (!historyEnabled) return false
            val pkg = packageName.trim()
            if (pkg.isEmpty()) return false
            return !excludedApps.any { it.trim().equals(pkg, ignoreCase = true) }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                notif_key TEXT,
                package_name TEXT NOT NULL,
                app_name TEXT NOT NULL,
                title TEXT NOT NULL,
                text TEXT NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                was_dismissed INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_history_ts ON $TABLE (timestamp_ms DESC)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE")
        onCreate(db)
    }

    fun insert(
        notifKey: String,
        packageName: String,
        appName: String,
        title: String,
        text: String,
        timestampMs: Long,
    ): Long {
        val values = ContentValues().apply {
            put("notif_key", notifKey)
            put("package_name", packageName)
            put("app_name", appName)
            put("title", title.take(120))
            put("text", text.take(400))
            put("timestamp_ms", timestampMs)
            put("was_dismissed", 0)
        }
        return writableDatabase.insert(TABLE, null, values)
    }

    fun markDismissedByKey(notifKey: String) {
        if (notifKey.isBlank()) return
        val values = ContentValues().apply {
            put("was_dismissed", 1)
        }
        writableDatabase.update(TABLE, values, "notif_key = ?", arrayOf(notifKey))
    }

    fun query(
        searchQuery: String? = null,
        packageFilter: String? = null,
        limit: Int = 100,
    ): List<NotificationHistoryItem> {
        val whereParts = mutableListOf<String>()
        val args = mutableListOf<String>()

        val q = searchQuery?.trim().orEmpty()
        if (q.isNotEmpty()) {
            val like = "%$q%"
            whereParts.add("(title LIKE ? OR text LIKE ? OR app_name LIKE ?)")
            args.add(like)
            args.add(like)
            args.add(like)
        }
        val pkg = packageFilter?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            whereParts.add("package_name = ?")
            args.add(pkg)
        }

        val whereClause = if (whereParts.isEmpty()) null else whereParts.joinToString(" AND ")
        val out = mutableListOf<NotificationHistoryItem>()
        readableDatabase.query(
            TABLE,
            arrayOf("id", "notif_key", "package_name", "app_name", "title", "text", "timestamp_ms", "was_dismissed"),
            whereClause,
            if (args.isEmpty()) null else args.toTypedArray(),
            null,
            null,
            "timestamp_ms DESC",
            limit.coerceIn(1, 300).toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(
                    NotificationHistoryItem(
                        id = cursor.getLong(0),
                        notifKey = cursor.getString(1) ?: "",
                        packageName = cursor.getString(2) ?: "",
                        appName = cursor.getString(3) ?: "",
                        title = cursor.getString(4) ?: "",
                        text = cursor.getString(5) ?: "",
                        timestampMs = cursor.getLong(6),
                        wasDismissed = cursor.getInt(7) == 1,
                    ),
                )
            }
        }
        return out
    }

    fun purgeOlderThanDays(days: Int, nowMs: Long = System.currentTimeMillis()): Int {
        val cutoff = nowMs - days.coerceIn(1, 365).toLong() * 86_400_000L
        return writableDatabase.delete(TABLE, "timestamp_ms < ?", arrayOf(cutoff.toString()))
    }

    fun clearAll() {
        writableDatabase.delete(TABLE, null, null)
    }

    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE", null).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }
}
