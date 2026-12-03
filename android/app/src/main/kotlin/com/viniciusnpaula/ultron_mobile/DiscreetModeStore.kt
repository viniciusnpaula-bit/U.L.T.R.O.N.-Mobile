package com.viniciusnpaula.ultron_mobile

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import org.json.JSONArray

/**
 * Estado e regras determinísticas do Modo Público / Discreto Automático (Fase 1.2).
 *
 * Modos:
 * - [MODE_AUTO]: silencia o TTS automaticamente quando não há fone conectado E o aparelho
 *   está fora das redes Wi-Fi confiáveis configuradas pelo operador.
 * - [MODE_MANUAL_ON]: sempre silencioso (apenas háptico + notificação discreta).
 * - [MODE_MANUAL_OFF]: sempre fala (ignora contexto público).
 */
object DiscreetModeStore {
    const val MODE_AUTO = "auto"
    const val MODE_MANUAL_ON = "manual_on"
    const val MODE_MANUAL_OFF = "manual_off"

    private const val PREFS_NAME = "ultron_discreet_mode_prefs"
    private const val KEY_MODE = "mode"
    private const val KEY_TRUSTED_SSIDS = "trusted_ssids"

    data class DiscreetStatus(
        val mode: String,
        val effectiveSilent: Boolean,
        val headsetConnected: Boolean,
        val currentWifiSsid: String,
        val onTrustedWifi: Boolean,
        val trustedSsids: List<String>,
        val ringerSilent: Boolean = false,
    ) {
        fun toMap(): Map<String, Any> = mapOf(
            "mode" to mode,
            "effectiveSilent" to effectiveSilent,
            "headsetConnected" to headsetConnected,
            "currentWifiSsid" to currentWifiSsid,
            "onTrustedWifi" to onTrustedWifi,
            "trustedSsids" to trustedSsids,
            "ringerSilent" to ringerSilent,
        )
    }

    fun getMode(context: Context): String {
        val raw = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODE, MODE_AUTO)
            ?.trim()
            ?.lowercase()
        return when (raw) {
            MODE_MANUAL_ON, MODE_MANUAL_OFF, MODE_AUTO -> raw
            else -> MODE_AUTO
        }
    }

    fun setMode(context: Context, mode: String): String {
        val normalized = when (mode.trim().lowercase()) {
            MODE_MANUAL_ON -> MODE_MANUAL_ON
            MODE_MANUAL_OFF -> MODE_MANUAL_OFF
            else -> MODE_AUTO
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_MODE, normalized)
            .apply()
        return normalized
    }

    fun cycleMode(context: Context): String {
        val next = when (getMode(context)) {
            MODE_AUTO -> MODE_MANUAL_ON
            MODE_MANUAL_ON -> MODE_MANUAL_OFF
            else -> MODE_AUTO
        }
        return setMode(context, next)
    }

    fun getTrustedSsids(context: Context): List<String> {
        val raw = context
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_TRUSTED_SSIDS, null)
            .orEmpty()
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = normalizeSsid(arr.optString(i, ""))
                if (s.isNotEmpty()) list.add(s)
            }
            list
        }.getOrDefault(emptyList())
    }

    fun setTrustedSsids(context: Context, ssids: List<String>): List<String> {
        val cleaned = ArrayList<String>()
        val seen = HashSet<String>()
        for (item in ssids) {
            val s = normalizeSsid(item)
            if (s.isNotEmpty() && seen.add(s.lowercase())) {
                cleaned.add(s)
            }
        }
        val arr = JSONArray().apply { cleaned.forEach { put(it) } }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_TRUSTED_SSIDS, arr.toString())
            .apply()
        return cleaned
    }

    fun isHeadsetOrBluetoothAudioConnected(context: Context): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return runCatching {
            val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            outputs.any { device ->
                when (device.type) {
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET,
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> true
                    else -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && (
                        device.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                            device.type == AudioDeviceInfo.TYPE_BLE_SPEAKER
                        )
                }
            }
        }.getOrDefault(false)
    }

    @Suppress("DEPRECATION")
    fun getCurrentWifiSsid(context: Context): String {
        return runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return ""
            val caps = cm.getNetworkCapabilities(cm.activeNetwork)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                return ""
            }
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return ""
            normalizeSsid(wm.connectionInfo?.ssid)
        }.getOrDefault("")
    }

    fun isRingerSilentOrVibrate(context: Context): Boolean {
        val audio = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return false
        return runCatching {
            audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
        }.getOrDefault(false)
    }

    fun evaluate(context: Context): DiscreetStatus {
        val mode = getMode(context)
        val trusted = getTrustedSsids(context)
        val headset = isHeadsetOrBluetoothAudioConnected(context)
        val ringerSilent = isRingerSilentOrVibrate(context)
        val ssid = getCurrentWifiSsid(context)
        val onTrustedWifi = ssid.isNotEmpty() && trusted.any { it.equals(ssid, ignoreCase = true) }
        val effectiveSilent = when (mode) {
            MODE_MANUAL_ON -> true
            MODE_MANUAL_OFF -> false
            else -> ringerSilent || (!headset && !onTrustedWifi)
        }
        return DiscreetStatus(
            mode = mode,
            effectiveSilent = effectiveSilent,
            headsetConnected = headset,
            currentWifiSsid = ssid,
            onTrustedWifi = onTrustedWifi,
            trustedSsids = trusted,
            ringerSilent = ringerSilent,
        )
    }

    private fun normalizeSsid(raw: String?): String {
        var clean = (raw ?: "").trim()
        if (clean.length >= 2 && clean.startsWith("\"") && clean.endsWith("\"")) {
            clean = clean.substring(1, clean.length - 1).trim()
        }
        if (clean.equals("<unknown ssid>", ignoreCase = true)) return ""
        return clean
    }
}
