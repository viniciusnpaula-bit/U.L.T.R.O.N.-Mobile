package com.viniciusnpaula.ultron_mobile

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import kotlin.math.max

/**
 * BroadcastReceiver acionado pelo AlarmManager quando um fluxo ou ação agendada pelo
 * WorkflowSchedulerService atinge seu horário de execução.
 *
 * - Para fluxos 100% seguros (whitelist em [WorkflowNativeExecutor]): executa nativamente em 2º plano
 *   mesmo com o aplicativo fechado, atualiza o SQLite (`ultron_workflows.db`), reagenda recorrências
 *   e notifica o usuário com resultado real e honesto.
 * - Para fluxos sensíveis/críticos: mantém o bloqueio fail-closed entregando o evento ao Flutter
 *   sob avaliação do AuthGate/ActionGate.
 */
class WorkflowAlarmReceiver : BroadcastReceiver() {
    companion object {
        const val ACTION_TRIGGER_WORKFLOW = "com.viniciusnpaula.ultron_mobile.TRIGGER_WORKFLOW"
        const val EXTRA_WORKFLOW_ID = "workflow_id"
        const val EXTRA_WORKFLOW_NAME = "workflow_name"
        private const val CHANNEL_ID = "ultron_workflows_channel"
        private const val NOTIFICATION_BASE_ID = 46000
        private const val ALARM_REQUEST_BASE_ID = 60_000
        private const val WORKFLOWS_DB_NAME = "ultron_workflows.db"

        fun computeNextTriggerMs(
            prevNextRunMs: Long?,
            intervalMinutes: Int,
            nowMs: Long,
        ): Long {
            val stepMs = intervalMinutes.coerceAtLeast(1) * 60_000L
            var candidate = if (prevNextRunMs != null && prevNextRunMs > 0L) {
                prevNextRunMs + stepMs
            } else {
                nowMs + stepMs
            }
            while (candidate <= nowMs) {
                candidate += stepMs
            }
            return candidate
        }

        fun scheduleAlarm(
            context: Context,
            flowId: Int,
            name: String,
            triggerAtMs: Long,
            intervalMinutes: Int = 0,
        ): Boolean {
            return try {
                val alarmManager =
                    context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
                val intent = Intent(context, WorkflowAlarmReceiver::class.java).apply {
                    action = ACTION_TRIGGER_WORKFLOW
                    putExtra(EXTRA_WORKFLOW_ID, flowId)
                    putExtra(EXTRA_WORKFLOW_NAME, name)
                }
                val pending = PendingIntent.getBroadcast(
                    context,
                    ALARM_REQUEST_BASE_ID + flowId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                val safeTrigger = max(triggerAtMs, System.currentTimeMillis() + 1_000L)
                // Sempre agendamos disparo único exato (mesmo quando recorrente; o onReceive reagenda o próximo)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    if (alarmManager.canScheduleExactAlarms()) {
                        alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pending)
                    } else {
                        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pending)
                    }
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, safeTrigger, pending)
                } else {
                    alarmManager.setExact(AlarmManager.RTC_WAKEUP, safeTrigger, pending)
                }
                true
            } catch (_: Exception) {
                false
            }
        }

        fun cancelAlarm(context: Context, flowId: Int): Boolean {
            return try {
                val alarmManager =
                    context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
                val intent = Intent(context, WorkflowAlarmReceiver::class.java).apply {
                    action = ACTION_TRIGGER_WORKFLOW
                }
                val pending = PendingIntent.getBroadcast(
                    context,
                    ALARM_REQUEST_BASE_ID + flowId,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
                alarmManager.cancel(pending)
                pending.cancel()
                true
            } catch (_: Exception) {
                false
            }
        }

        /**
         * Reagenda no AlarmManager todos os fluxos habilitados persistidos no SQLite
         * (`ultron_workflows.db`), garantindo sobrevivência após reboot e atualização de APK.
         */
        fun reschedulePersistedWorkflows(context: Context): Int {
            val dbFile = context.getDatabasePath(WORKFLOWS_DB_NAME)
            if (dbFile == null || !dbFile.exists()) return 0
            var rescheduled = 0
            var db: SQLiteDatabase? = null
            try {
                db = SQLiteDatabase.openDatabase(
                    dbFile.path,
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                )
                db.rawQuery("PRAGMA busy_timeout = 3000", null).close()
                val nowMs = System.currentTimeMillis()
                val updates = mutableListOf<Pair<Int, Long>>()

                db.rawQuery(
                    "SELECT id, name, next_run_ms, interval_minutes FROM workflows WHERE enabled = 1 AND next_run_ms IS NOT NULL",
                    null,
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        val id = cursor.getInt(0)
                        val name = cursor.getString(1)?.trim().orEmpty().ifEmpty { "Fluxo #$id" }
                        val nextRunMs = cursor.getLong(2)
                        val intervalMinutes = cursor.getInt(3)
                        if (nextRunMs > nowMs) {
                            if (scheduleAlarm(context, id, name, nextRunMs, intervalMinutes)) {
                                rescheduled++
                            }
                        } else if (intervalMinutes > 0) {
                            val nextFuture = computeNextTriggerMs(nextRunMs, intervalMinutes, nowMs)
                            updates.add(id to nextFuture)
                            if (scheduleAlarm(context, id, name, nextFuture, intervalMinutes)) {
                                rescheduled++
                            }
                        }
                    }
                }

                for ((id, nextFuture) in updates) {
                    val cv = ContentValues().apply { put("next_run_ms", nextFuture) }
                    db.update("workflows", cv, "id = ?", arrayOf(id.toString()))
                }
            } catch (_: Exception) {
                // Banco ainda não criado ou schema incompatível: ignora sem falhar no boot.
            } finally {
                try {
                    db?.close()
                } catch (_: Exception) {}
            }
            return rescheduled
        }

        /**
         * Cria ou atualiza um fluxo nativo seguro diretamente do 2º plano (ex.: comando de voz
         * com o app fechado) e agenda o alarme no AlarmManager.
         */
        fun createNativeWorkflowFromBackground(
            context: Context,
            name: String,
            stepsPayload: String,
            triggerAtMs: Long,
            scheduleLabel: String,
            intervalMinutes: Int = 0,
        ): Int? {
            if (!WorkflowNativeExecutor.canExecuteFullyNatively(stepsPayload)) {
                return null
            }
            val dbFile = context.getDatabasePath(WORKFLOWS_DB_NAME) ?: return null
            dbFile.parentFile?.mkdirs()
            val cleanName = name.trim().replace(Regex("""\s+"""), "_").ifEmpty {
                "acao_${System.currentTimeMillis() / 1000}"
            }
            var db: SQLiteDatabase? = null
            return try {
                db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
                db.rawQuery("PRAGMA busy_timeout = 3000", null).close()
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS workflows (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        name TEXT NOT NULL UNIQUE,
                        steps_payload TEXT NOT NULL,
                        schedule_spec TEXT NOT NULL DEFAULT '',
                        next_run_ms INTEGER,
                        interval_minutes INTEGER NOT NULL DEFAULT 0,
                        enabled INTEGER NOT NULL DEFAULT 1,
                        last_run_ms INTEGER,
                        last_status TEXT NOT NULL DEFAULT 'IDLE'
                    )
                    """.trimIndent(),
                )

                var existingId: Int? = null
                db.rawQuery(
                    "SELECT id FROM workflows WHERE lower(name) = lower(?) LIMIT 1",
                    arrayOf(cleanName),
                ).use { c ->
                    if (c.moveToFirst()) {
                        existingId = c.getInt(0)
                    }
                }

                val cv = ContentValues().apply {
                    put("name", cleanName)
                    put("steps_payload", stepsPayload)
                    put("schedule_spec", scheduleLabel)
                    put("next_run_ms", triggerAtMs)
                    put("interval_minutes", intervalMinutes)
                    put("enabled", 1)
                }

                val existing = existingId
                val flowId = if (existing != null) {
                    db.update("workflows", cv, "id = ?", arrayOf(existing.toString()))
                    existing
                } else {
                    val inserted = db.insert("workflows", null, cv)
                    if (inserted <= 0L) return null
                    inserted.toInt()
                }

                scheduleAlarm(context, flowId, cleanName, triggerAtMs, intervalMinutes)
                flowId
            } catch (_: Exception) {
                null
            } finally {
                try {
                    db?.close()
                } catch (_: Exception) {}
            }
        }
    }

    private data class WorkflowRow(
        val id: Int,
        val name: String,
        val stepsPayload: String,
        val nextRunMs: Long?,
        val intervalMinutes: Int,
        val enabled: Boolean,
    )

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val flowId = intent.getIntExtra(EXTRA_WORKFLOW_ID, 0)
        if (flowId <= 0) return
        val extraName = intent.getStringExtra(EXTRA_WORKFLOW_NAME)?.trim().orEmpty()
            .ifEmpty { "Fluxo #$flowId" }

        val pendingResult = goAsync()
        Thread {
            try {
                handleTrigger(context.applicationContext, flowId, extraName)
            } finally {
                pendingResult.finish()
            }
        }.start()
    }

    private fun handleTrigger(context: Context, flowId: Int, fallbackName: String) {
        val row = readWorkflowRow(context, flowId)
        if (row != null && !row.enabled) {
            return
        }

        val flowName = row?.name?.ifBlank { fallbackName } ?: fallbackName
        val stepsPayload = row?.stepsPayload.orEmpty()

        if (row != null && WorkflowNativeExecutor.canExecuteFullyNatively(stepsPayload)) {
            val exec = WorkflowNativeExecutor.executeSteps(context, stepsPayload)
            val nowMs = System.currentTimeMillis()
            val nextMs = if (row.intervalMinutes > 0) {
                computeNextTriggerMs(row.nextRunMs, row.intervalMinutes, nowMs)
            } else {
                null
            }
            updateWorkflowAfterNativeRun(
                context = context,
                flowId = flowId,
                flowName = flowName,
                lastRunMs = nowMs,
                lastStatus = exec.status,
                nextRunMs = nextMs,
                intervalMinutes = row.intervalMinutes,
            )

            val summary = if (exec.logs.isNotEmpty()) {
                exec.logs.joinToString(" • ")
            } else {
                "Ação agendada \"$flowName\" executada."
            }

            // Notifica Flutter apenas para atualizar o feed/lista se o app estiver aberto (sem reexecutar!)
            MainActivity.notifyWorkflowExecutedNatively(flowId, "⚙️ $flowName: $summary")

            val title = if (exec.needsBluetoothSettings) {
                "⚠️ Toque para concluir: $flowName"
            } else if (exec.status == "FAILED") {
                "❌ Falha na ação agendada: $flowName"
            } else {
                "⚙️ Ação agendada executada: $flowName"
            }
            postWorkflowNotification(
                context = context,
                flowId = flowId,
                title = title,
                body = summary,
                openBluetoothSettings = exec.needsBluetoothSettings,
            )
            return
        }

        // Fluxos sensíveis/críticos/Skills permanecem protegidos via AuthGate no Flutter.
        MainActivity.notifyWorkflowTriggered(flowId)
        postWorkflowNotification(
            context = context,
            flowId = flowId,
            title = "⚙️ Fluxo Agendado U.L.T.R.O.N.",
            body = "Fluxo \"$flowName\" acionado (sujeito ao AuthGate).",
            openBluetoothSettings = false,
        )
    }

    private fun readWorkflowRow(context: Context, flowId: Int): WorkflowRow? {
        val dbFile = context.getDatabasePath(WORKFLOWS_DB_NAME)
        if (dbFile == null || !dbFile.exists()) return null
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READONLY,
            )
            db.rawQuery("PRAGMA busy_timeout = 3000", null).close()
            db.rawQuery(
                "SELECT id, name, steps_payload, next_run_ms, interval_minutes, enabled FROM workflows WHERE id = ? LIMIT 1",
                arrayOf(flowId.toString()),
            ).use { c ->
                if (!c.moveToFirst()) return null
                WorkflowRow(
                    id = c.getInt(0),
                    name = c.getString(1)?.trim().orEmpty(),
                    stepsPayload = c.getString(2)?.trim().orEmpty(),
                    nextRunMs = if (c.isNull(3)) null else c.getLong(3),
                    intervalMinutes = c.getInt(4),
                    enabled = c.getInt(5) == 1,
                )
            }
        } catch (_: Exception) {
            null
        } finally {
            try {
                db?.close()
            } catch (_: Exception) {}
        }
    }

    private fun updateWorkflowAfterNativeRun(
        context: Context,
        flowId: Int,
        flowName: String,
        lastRunMs: Long,
        lastStatus: String,
        nextRunMs: Long?,
        intervalMinutes: Int,
    ) {
        val dbFile = context.getDatabasePath(WORKFLOWS_DB_NAME)
        if (dbFile != null && dbFile.exists()) {
            var db: SQLiteDatabase? = null
            try {
                db = SQLiteDatabase.openDatabase(
                    dbFile.path,
                    null,
                    SQLiteDatabase.OPEN_READWRITE,
                )
                db.rawQuery("PRAGMA busy_timeout = 3000", null).close()
                val cv = ContentValues().apply {
                    put("last_run_ms", lastRunMs)
                    put("last_status", lastStatus)
                    if (nextRunMs != null) {
                        put("next_run_ms", nextRunMs)
                    } else {
                        putNull("next_run_ms")
                    }
                }
                db.update("workflows", cv, "id = ?", arrayOf(flowId.toString()))
            } catch (_: Exception) {
            } finally {
                try {
                    db?.close()
                } catch (_: Exception) {}
            }
        }

        if (nextRunMs != null && intervalMinutes > 0) {
            scheduleAlarm(context, flowId, flowName, nextRunMs, intervalMinutes)
        }
    }

    private fun postWorkflowNotification(
        context: Context,
        flowId: Int,
        title: String,
        body: String,
        openBluetoothSettings: Boolean,
    ) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "U.L.T.R.O.N. Fluxos e Ações Agendadas",
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "Execuções e alertas de ações agendadas no U.L.T.R.O.N."
                },
            )
        }

        val clickIntent = if (openBluetoothSettings) {
            Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        } else {
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }

        val pending = PendingIntent.getActivity(
            context,
            NOTIFICATION_BASE_ID + flowId,
            clickIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .build()

        try {
            nm.notify(NOTIFICATION_BASE_ID + flowId, notification)
        } catch (_: SecurityException) {
            // POST_NOTIFICATIONS negada.
        }
    }
}
