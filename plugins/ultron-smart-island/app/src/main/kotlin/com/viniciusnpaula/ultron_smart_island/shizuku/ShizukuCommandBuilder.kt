package com.viniciusnpaula.ultron_smart_island.shizuku

object ShizukuCommandBuilder {
    private val packageRegex = Regex("^[a-zA-Z0-9_.]+$")
    private val componentRegex = Regex("^[a-zA-Z0-9_.$]+/[a-zA-Z0-9_.$]+$")

    fun isValidPackageName(packageName: String?): Boolean {
        val v = packageName?.trim().orEmpty()
        return v.isNotEmpty() && v.contains('.') && packageRegex.matches(v)
    }

    fun isValidComponentName(componentName: String?): Boolean {
        val v = componentName?.trim().orEmpty()
        return v.isNotEmpty() && componentRegex.matches(v)
    }

    /**
     * Preserva outros serviços de acessibilidade já ativos no aparelho enquanto adiciona
     * `targetComponent` sem duplicá-lo.
     */
    fun mergeAccessibilityServices(existingRaw: String?, targetComponent: String): String {
        val target = targetComponent.trim()
        require(isValidComponentName(target)) { "Invalid accessibility component: $targetComponent" }

        val targetParts = target.split('/')
        val targetPkg = targetParts[0]
        val targetCls = targetParts[1].let { cls ->
            if (cls.startsWith('.')) "$targetPkg$cls" else cls
        }
        val normalizedFullTarget = "$targetPkg/$targetCls"

        val existing = existingRaw?.trim().orEmpty()
        if (existing.isEmpty() || existing.equals("null", ignoreCase = true)) {
            return target
        }

        val items = linkedSetOf<String>()
        var alreadyPresent = false
        for (entry in existing.split(':')) {
            val cleaned = entry.trim()
            if (cleaned.isEmpty() || cleaned.equals("null", ignoreCase = true)) continue
            val normalizedEntry = normalizeComponent(cleaned)
            if (normalizedEntry != null && normalizedEntry.equals(normalizedFullTarget, ignoreCase = true)) {
                alreadyPresent = true
            }
            items.add(cleaned)
        }
        if (!alreadyPresent) {
            items.add(target)
        }
        return items.joinToString(":")
    }

    fun parseStepReport(report: String?): Map<String, Boolean> {
        if (report.isNullOrBlank()) return emptyMap()
        val out = linkedMapOf<String, Boolean>()
        for (line in report.lineSequence()) {
            val trimmed = line.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx <= 0) continue
            val key = trimmed.substring(0, eqIdx).trim()
            val value = trimmed.substring(eqIdx + 1).trim()
            out[key] = value.startsWith("OK", ignoreCase = true)
        }
        return out
    }

    private fun normalizeComponent(raw: String): String? {
        val idx = raw.indexOf('/')
        if (idx <= 0 || idx >= raw.length - 1) return null
        val pkg = raw.substring(0, idx).trim()
        val cls = raw.substring(idx + 1).trim()
        val fullCls = if (cls.startsWith('.')) "$pkg$cls" else cls
        return "$pkg/$fullCls"
    }
}
