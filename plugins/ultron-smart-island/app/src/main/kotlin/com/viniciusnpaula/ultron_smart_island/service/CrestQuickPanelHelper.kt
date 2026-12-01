package com.viniciusnpaula.ultron_smart_island.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import java.util.Locale
import kotlin.math.roundToInt

data class CrestStatusSnapshot(
    val wifiConnected: Boolean,
    val bluetoothEnabled: Boolean,
    val bondedBtCount: Int,
    val dndEnabled: Boolean,
    val airplaneModeOn: Boolean,
    val nightModeOn: Boolean,
    val batterySaverOn: Boolean,
    val mediaVolumePct: Int,
    val ringVolumePct: Int,
    val brightnessPct: Int,
    val storageSummary: String,
)

/**
 * Helper nativo para o Painel Rápido estilo Crest dentro da Ilha Dinâmica (fail-closed).
 */
object CrestQuickPanelHelper {

    fun formatStorageSummary(freeBytes: Long, totalBytes: Long): String {
        if (totalBytes <= 0L) return "Armazenamento indisponível"
        val gb = 1_073_741_824.0
        val freeGb = (freeBytes.coerceAtLeast(0L).toDouble() / gb)
        val totalGb = (totalBytes.toDouble() / gb)
        return String.format(Locale.US, "%.1f GB livres / %.0f GB", freeGb, totalGb)
    }

    fun percentToStreamIndex(percent: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        val clamped = percent.coerceIn(0, 100)
        return ((clamped / 100f) * maxIndex).roundToInt().coerceIn(0, maxIndex)
    }

    fun streamIndexToPercent(index: Int, maxIndex: Int): Int {
        if (maxIndex <= 0) return 0
        val clamped = index.coerceIn(0, maxIndex)
        return ((clamped.toFloat() / maxIndex.toFloat()) * 100f).roundToInt().coerceIn(0, 100)
    }

    @SuppressLint("MissingPermission")
    fun readSnapshot(context: Context): CrestStatusSnapshot {
        val wifiConnected = try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val net = cm?.activeNetwork
            val caps = if (net != null) cm.getNetworkCapabilities(net) else null
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        } catch (_: Throwable) {
            false
        }

        val btResult = try {
            val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = bm?.adapter
            val enabled = adapter?.isEnabled == true
            val canReadBonded = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED
            val count = if (enabled && canReadBonded) {
                adapter?.bondedDevices?.size ?: 0
            } else {
                0
            }
            enabled to count
        } catch (_: Throwable) {
            false to 0
        }

        val dndEnabled = try {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            val filter = nm?.currentInterruptionFilter ?: NotificationManager.INTERRUPTION_FILTER_ALL
            filter != NotificationManager.INTERRUPTION_FILTER_ALL
        } catch (_: Throwable) {
            false
        }

        val airplaneOn = try {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        } catch (_: Throwable) {
            false
        }

        val nightOn = try {
            val mode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
            mode == Configuration.UI_MODE_NIGHT_YES
        } catch (_: Throwable) {
            false
        }

        val saverOn = try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            pm?.isPowerSaveMode == true
        } catch (_: Throwable) {
            false
        }

        val (mediaPct, ringPct) = try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am == null) {
                0 to 0
            } else {
                val mMax = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val mCur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
                val rMax = am.getStreamMaxVolume(AudioManager.STREAM_RING)
                val rCur = am.getStreamVolume(AudioManager.STREAM_RING)
                streamIndexToPercent(mCur, mMax) to streamIndexToPercent(rCur, rMax)
            }
        } catch (_: Throwable) {
            0 to 0
        }

        val brightnessPct = try {
            val raw = Settings.System.getInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                128,
            ).coerceIn(0, 255)
            ((raw / 255f) * 100f).roundToInt().coerceIn(0, 100)
        } catch (_: Throwable) {
            50
        }

        val storageSummary = try {
            val stat = StatFs(Environment.getDataDirectory().path)
            formatStorageSummary(stat.availableBytes, stat.totalBytes)
        } catch (_: Throwable) {
            "Armazenamento indisponível"
        }

        return CrestStatusSnapshot(
            wifiConnected = wifiConnected,
            bluetoothEnabled = btResult.first,
            bondedBtCount = btResult.second,
            dndEnabled = dndEnabled,
            airplaneModeOn = airplaneOn,
            nightModeOn = nightOn,
            batterySaverOn = saverOn,
            mediaVolumePct = mediaPct,
            ringVolumePct = ringPct,
            brightnessPct = brightnessPct,
            storageSummary = storageSummary,
        )
    }

    fun toggleOrOpenDnd(context: Context): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        if (nm != null && nm.isNotificationPolicyAccessGranted) {
            return try {
                val currentlyOn = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                nm.setInterruptionFilter(
                    if (currentlyOn) {
                        NotificationManager.INTERRUPTION_FILTER_ALL
                    } else {
                        NotificationManager.INTERRUPTION_FILTER_PRIORITY
                    },
                )
                true
            } catch (_: Throwable) {
                false
            }
        }
        startSettingsIntent(context, Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
        return false
    }

    fun openWifiPanel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (startSettingsIntent(context, Intent(Settings.Panel.ACTION_WIFI))) return
        }
        startSettingsIntent(context, Intent(Settings.ACTION_WIFI_SETTINGS))
    }

    fun openBluetoothSettings(context: Context) {
        startSettingsIntent(context, Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
    }

    fun openAirplaneSettings(context: Context) {
        startSettingsIntent(context, Intent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))
    }

    fun openNightDisplaySettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (startSettingsIntent(context, Intent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS))) return
        }
        startSettingsIntent(context, Intent(Settings.ACTION_DISPLAY_SETTINGS))
    }

    fun openStorageExplorer(context: Context) {
        val safIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        if (startSettingsIntent(context, safIntent)) return
        startSettingsIntent(context, Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
    }

    fun setStreamVolumePercent(context: Context, streamType: Int, percent: Int) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            val max = am.getStreamMaxVolume(streamType)
            val idx = percentToStreamIndex(percent, max)
            am.setStreamVolume(streamType, idx, 0)
        } catch (_: Throwable) {
        }
    }

    fun setBrightnessOrOpenSettings(context: Context, percent: Int): Boolean {
        return try {
            if (Settings.System.canWrite(context)) {
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL,
                )
                val level = ((percent.coerceIn(5, 100) / 100f) * 255f).roundToInt().coerceIn(10, 255)
                Settings.System.putInt(
                    context.contentResolver,
                    Settings.System.SCREEN_BRIGHTNESS,
                    level,
                )
                true
            } else {
                val intent = Intent(
                    Settings.ACTION_MANAGE_WRITE_SETTINGS,
                    Uri.parse("package:${context.packageName}"),
                )
                startSettingsIntent(context, intent)
                false
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun startSettingsIntent(context: Context, intent: Intent): Boolean {
        return try {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }
}
