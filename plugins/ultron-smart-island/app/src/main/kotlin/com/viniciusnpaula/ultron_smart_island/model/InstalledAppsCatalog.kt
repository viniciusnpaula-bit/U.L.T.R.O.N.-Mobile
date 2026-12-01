package com.viniciusnpaula.ultron_smart_island.model

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Build

enum class AppCategory(val label: String) {
    ALL("Todos"),
    BANKS("Bancos"),
    MESSAGING("Mensagens"),
    SOCIAL("Social"),
    MEDIA_GAMES("Mídia & Jogos"),
    UTILITIES("Utilitários"),
}

data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val category: AppCategory,
    val icon: Drawable? = null,
)

object InstalledAppsCatalog {

    private val bankHints = listOf(
        "nu.production",
        "nubank",
        "itau",
        "bradesco",
        "intermedium",
        "santander",
        "bb.android",
        "caixa",
        "mercadopago",
        "picpay",
        "c6bank",
        "btgpactual",
        "xpi",
        "pagbank",
        "next",
        "neon",
        "authenticator",
        "authy",
        "bank",
        "banco",
        "wallet",
    )

    private val messagingHints = listOf(
        "whatsapp",
        "telegram",
        "discord",
        "signal",
        "messaging",
        "mms",
        "slack",
        "teams",
        "messenger",
    )

    private val socialHints = listOf(
        "instagram",
        "facebook",
        "twitter",
        "x.android",
        "tiktok",
        "reddit",
        "threads",
        "linkedin",
        "pinterest",
        "snapchat",
    )

    private val mediaGameHints = listOf(
        "youtube",
        "spotify",
        "netflix",
        "twitch",
        "primevideo",
        "disney",
        "hbo",
        "max",
        "deezer",
        "music",
        "camera",
        "gallery",
        "game",
        "freefire",
        "genshin",
        "pubg",
        "roblox",
        "brawlstars",
        "codm",
        "vlc",
    )

    fun categorizeApp(
        packageName: String,
        label: String,
        appCategoryInt: Int = -1,
    ): AppCategory {
        val pkgLower = packageName.lowercase()
        val labelLower = label.lowercase()

        if (bankHints.any { pkgLower.contains(it) || labelLower.contains(it) }) {
            return AppCategory.BANKS
        }
        if (messagingHints.any { pkgLower.contains(it) || labelLower.contains(it) }) {
            return AppCategory.MESSAGING
        }
        if (socialHints.any { pkgLower.contains(it) || labelLower.contains(it) }) {
            return AppCategory.SOCIAL
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (appCategoryInt == ApplicationInfo.CATEGORY_GAME ||
                appCategoryInt == ApplicationInfo.CATEGORY_VIDEO ||
                appCategoryInt == ApplicationInfo.CATEGORY_AUDIO ||
                appCategoryInt == ApplicationInfo.CATEGORY_IMAGE
            ) {
                return AppCategory.MEDIA_GAMES
            }
        }
        if (mediaGameHints.any { pkgLower.contains(it) || labelLower.contains(it) }) {
            return AppCategory.MEDIA_GAMES
        }
        return AppCategory.UTILITIES
    }

    fun filterApps(
        apps: List<InstalledAppEntry>,
        query: String,
        category: AppCategory,
    ): List<InstalledAppEntry> {
        val cleanQuery = query.trim().lowercase()
        return apps.filter { entry ->
            val categoryMatch = category == AppCategory.ALL || entry.category == category
            val textMatch = cleanQuery.isEmpty() ||
                entry.label.lowercase().contains(cleanQuery) ||
                entry.packageName.lowercase().contains(cleanQuery)
            categoryMatch && textMatch
        }
    }

    fun bankPackages(apps: List<InstalledAppEntry>): List<String> =
        apps.filter { it.category == AppCategory.BANKS }.map { it.packageName }

    fun mediaGamePackages(apps: List<InstalledAppEntry>): List<String> =
        apps.filter { it.category == AppCategory.MEDIA_GAMES }.map { it.packageName }

    fun loadInstalledApps(context: Context): List<InstalledAppEntry> {
        val pm = context.packageManager
        val ownPkg = context.packageName
        val rawApps = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getInstalledApplications(0)
            }
        } catch (_: Throwable) {
            emptyList()
        }

        val entries = ArrayList<InstalledAppEntry>(rawApps.size)
        for (ai in rawApps) {
            val pkg = ai.packageName ?: continue
            if (pkg == ownPkg) continue
            // Inclui apps com atalho Launcher ou não-sistema para manter a lista completa e útil.
            val hasLaunch = try {
                pm.getLaunchIntentForPackage(pkg) != null
            } catch (_: Throwable) {
                false
            }
            val isSystemOnly = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                (ai.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0 &&
                !hasLaunch
            if (isSystemOnly) continue

            val label = try {
                pm.getApplicationLabel(ai).toString().trim().ifBlank { pkg }
            } catch (_: Throwable) {
                pkg
            }
            val icon = try {
                pm.getApplicationIcon(ai)
            } catch (_: Throwable) {
                null
            }
            val catInt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ai.category else -1
            entries.add(
                InstalledAppEntry(
                    packageName = pkg,
                    label = label,
                    category = categorizeApp(pkg, label, catInt),
                    icon = icon,
                ),
            )
        }
        return entries.sortedBy { it.label.lowercase() }
    }
}
