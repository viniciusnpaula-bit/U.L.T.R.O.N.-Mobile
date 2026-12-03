package com.viniciusnpaula.ultron_mobile

import android.accessibilityservice.AccessibilityService
import android.app.KeyguardManager
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Serviço de Acessibilidade opcional do U.L.T.R.O.N. para automatizar toggles restritos no
 * Android 13+ (como ligar/desligar o Bluetooth na tela de configurações quando a API direta
 * BluetoothAdapter.enable/disable é bloqueada pelo sistema).
 */
class UltronAccessibilityService : AccessibilityService() {

    private class PendingToggleTask(
        val desiredEnabled: Boolean,
        val expiresAtMs: Long,
        val latch: CountDownLatch = CountDownLatch(1),
        val clickedOnce: AtomicBoolean = AtomicBoolean(false),
        val confirmed: AtomicBoolean = AtomicBoolean(false),
    )

    companion object {
        @Volatile
        var instance: UltronAccessibilityService? = null
            private set

        @Volatile
        private var pendingTask: PendingToggleTask? = null

        private val mainHandler = Handler(Looper.getMainLooper())
        private val combiningMarksRegex = Regex("""\p{InCombiningDiacriticalMarks}+""")

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            return try {
                val enabledServices = Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
                ) ?: return false
                val expected = ComponentName(context, UltronAccessibilityService::class.java)
                val expectedShort = expected.flattenToShortString().lowercase(Locale.ROOT)
                val expectedFull = expected.flattenToString().lowercase(Locale.ROOT)
                enabledServices.split(':').any { token ->
                    val norm = token.trim().lowercase(Locale.ROOT)
                    norm == expectedShort ||
                        norm == expectedFull ||
                        norm.endsWith("/.${UltronAccessibilityService::class.java.simpleName.lowercase(Locale.ROOT)}") ||
                        norm.endsWith(".${UltronAccessibilityService::class.java.simpleName.lowercase(Locale.ROOT)}")
                }
            } catch (_: Throwable) {
                false
            }
        }

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
        }

        fun disableService(): Boolean {
            val service = instance ?: return false
            return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                try {
                    service.disableSelf()
                    true
                } catch (_: Throwable) {
                    false
                }
            } else {
                false
            }
        }

        fun performBluetoothToggle(
            context: Context,
            desiredEnabled: Boolean,
            timeoutMs: Long = 6500L,
        ): Boolean {
            val service = instance ?: return false
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km?.isKeyguardLocked == true) {
                return false
            }

            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
                ?: return false
            if (adapter.isEnabled == desiredEnabled) {
                return true
            }

            val task = PendingToggleTask(
                desiredEnabled = desiredEnabled,
                expiresAtMs = System.currentTimeMillis() + timeoutMs,
            )
            pendingTask = task

            try {
                val settingsIntent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                context.startActivity(settingsIntent)

                // Tentativas proativas mesmo se a tela de configurações não emitir novos eventos após abrir
                for (delay in longArrayOf(450L, 900L, 1500L, 2300L)) {
                    mainHandler.postDelayed({
                        service.tryProcessPendingTask()
                    }, delay)
                }

                task.latch.await(timeoutMs, TimeUnit.MILLISECONDS)
                return task.confirmed.get() || adapter.isEnabled == desiredEnabled
            } catch (_: Throwable) {
                return adapter.isEnabled == desiredEnabled
            } finally {
                if (pendingTask === task) {
                    pendingTask = null
                }
            }
        }

        private fun foldText(raw: CharSequence?): String {
            if (raw.isNullOrBlank()) return ""
            val norm = Normalizer.normalize(raw, Normalizer.Form.NFD)
            return combiningMarksRegex.replace(norm, "").lowercase(Locale.ROOT).trim()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    override fun onInterrupt() {
        // Nada a fazer
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (pendingTask == null) return
        if (event?.packageName?.toString() != "com.android.settings") return
        tryProcessPendingTask()
    }

    private fun tryProcessPendingTask() {
        val task = pendingTask ?: return
        if (System.currentTimeMillis() > task.expiresAtMs) {
            task.latch.countDown()
            return
        }

        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            ?: return
        if (adapter.isEnabled == task.desiredEnabled) {
            confirmAndFinish(task)
            return
        }

        if (task.clickedOnce.get()) {
            return
        }

        val root = rootInActiveWindow ?: return
        try {
            if (root.packageName?.toString() != "com.android.settings") return
            val targetNode = findBluetoothToggleNode(root, task.desiredEnabled) ?: return
            if (adapter.isEnabled == task.desiredEnabled) {
                confirmAndFinish(task)
                return
            }
            if (!task.clickedOnce.compareAndSet(false, true)) {
                return
            }

            val clicked = clickNodeOrAncestor(targetNode)
            if (!clicked) {
                task.clickedOnce.set(false)
                return
            }

            // Aguarda confirmação real do BluetoothAdapter após o clique (até ~1500ms)
            for (delay in longArrayOf(250L, 550L, 900L, 1250L, 1500L)) {
                mainHandler.postDelayed({
                    if (pendingTask === task && !task.confirmed.get()) {
                        if (adapter.isEnabled == task.desiredEnabled) {
                            confirmAndFinish(task)
                        }
                    }
                }, delay)
            }
        } catch (_: Throwable) {
        } finally {
            @Suppress("DEPRECATION")
            try {
                root.recycle()
            } catch (_: Throwable) {
            }
        }
    }

    private fun confirmAndFinish(task: PendingToggleTask) {
        if (task.confirmed.compareAndSet(false, true)) {
            mainHandler.post {
                try {
                    performGlobalAction(GLOBAL_ACTION_BACK)
                } catch (_: Throwable) {
                }
                if (pendingTask === task) {
                    pendingTask = null
                }
                task.latch.countDown()
            }
        }
    }

    private fun findBluetoothToggleNode(
        root: AccessibilityNodeInfo,
        desiredEnabled: Boolean,
    ): AccessibilityNodeInfo? {
        val allNodes = mutableListOf<AccessibilityNodeInfo>()
        collectNodes(root, allNodes)

        var fallbackToggle: AccessibilityNodeInfo? = null
        var bestScore = Int.MIN_VALUE
        var bestNode: AccessibilityNodeInfo? = null

        for (node in allNodes) {
            val cls = node.className?.toString()?.lowercase(Locale.ROOT).orEmpty()
            val isToggleClass = node.isCheckable ||
                cls.contains("switch") ||
                cls.contains("compoundbutton") ||
                cls.contains("togglebutton")
            val label = buildCombinedLabel(node)
            val viewId = foldText(node.viewIdResourceName)

            val hasBtHint = label.contains("bluetooth") ||
                label.contains("ativad") ||
                label.contains("desativad") ||
                label.contains("usar") ||
                label.contains("use bluetooth") ||
                label == "on" ||
                label == "off" ||
                viewId.contains("switch") ||
                viewId.contains("toggle") ||
                viewId.contains("bluetooth")

            if (isToggleClass) {
                // Se o switch informa isChecked e já está no estado desejado, evita clicar errado
                if (node.isCheckable && node.isChecked == desiredEnabled) {
                    continue
                }
                var score = 10
                if (label.contains("bluetooth")) score += 40
                if (label.contains("usar") || label.contains("use bluetooth") || label.contains("ativad") || label.contains("desativad")) {
                    score += 25
                }
                if (viewId.contains("switch_widget") || viewId.contains("switch_bar") || viewId.contains("bluetooth")) {
                    score += 20
                }
                if (node.isClickable) score += 10
                if (score > bestScore) {
                    bestScore = score
                    bestNode = node
                }
                if (fallbackToggle == null && hasBtHint) {
                    fallbackToggle = node
                }
            } else if (node.isClickable && label.contains("bluetooth") &&
                (label.contains("ativ") || label.contains("desativ") || label.contains("usar") || label.contains("use"))
            ) {
                val score = 35
                if (score > bestScore) {
                    bestScore = score
                    bestNode = node
                }
            }
        }

        return bestNode ?: fallbackToggle
    }

    private fun collectNodes(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        out.add(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectNodes(child, out)
        }
    }

    private fun buildCombinedLabel(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        val ownText = foldText(node.text)
        val ownDesc = foldText(node.contentDescription)
        if (ownText.isNotEmpty()) parts.add(ownText)
        if (ownDesc.isNotEmpty()) parts.add(ownDesc)

        val parent = node.parent
        if (parent != null) {
            val pText = foldText(parent.text)
            val pDesc = foldText(parent.contentDescription)
            if (pText.isNotEmpty()) parts.add(pText)
            if (pDesc.isNotEmpty()) parts.add(pDesc)
            for (i in 0 until parent.childCount) {
                val sib = parent.getChild(i) ?: continue
                val sText = foldText(sib.text)
                val sDesc = foldText(sib.contentDescription)
                if (sText.isNotEmpty()) parts.add(sText)
                if (sDesc.isNotEmpty()) parts.add(sDesc)
            }
        }
        return parts.joinToString(" ")
    }

    private fun clickNodeOrAncestor(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.isClickable && cur.isEnabled) {
                if (cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
            }
            cur = cur.parent
            depth++
        }
        return node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
