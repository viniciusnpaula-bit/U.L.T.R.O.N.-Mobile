package com.viniciusnpaula.ultron_mobile

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * Gerenciador central de Audio Focus com `AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK`
 * e contagem por tags nomeadas.
 *
 * Enquanto houver ao menos uma tag ativa (chime de ativação, captura de comando
 * após wake-word, fala do U.L.T.R.O.N. em 1º/2º plano ou Gemini Live), apps de
 * música (Spotify, YouTube Music, etc.) reduzem o volume automaticamente e
 * restauram assim que a última tag é liberada.
 */
object AudioFocusDucker {
    private val lock = Any()
    private val activeTags = LinkedHashSet<String>()
    private var focusRequest: AudioFocusRequest? = null
    private var focusHeld: Boolean = false

    private val legacyListener = AudioManager.OnAudioFocusChangeListener { _ -> }

    fun acquire(context: Context?, tag: String) {
        val appCtx = context?.applicationContext ?: return
        synchronized(lock) {
            val wasEmpty = activeTags.isEmpty()
            activeTags.add(tag)
            if (!wasEmpty && focusHeld) return
            requestDuckFocusLocked(appCtx)
        }
    }

    fun release(context: Context?, tag: String) {
        val appCtx = context?.applicationContext ?: return
        synchronized(lock) {
            activeTags.remove(tag)
            if (activeTags.isEmpty() && focusHeld) {
                abandonDuckFocusLocked(appCtx)
            }
        }
    }

    fun releaseTags(context: Context?, vararg tags: String) {
        val appCtx = context?.applicationContext ?: return
        synchronized(lock) {
            for (tag in tags) {
                activeTags.remove(tag)
            }
            if (activeTags.isEmpty() && focusHeld) {
                abandonDuckFocusLocked(appCtx)
            }
        }
    }

    private fun requestDuckFocusLocked(appCtx: Context) {
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            val res = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val attrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .setWillPauseWhenDucked(false)
                    .setOnAudioFocusChangeListener(legacyListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    legacyListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK,
                )
            }
            focusHeld = (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        } catch (_: Throwable) {
            focusHeld = false
        }
    }

    private fun abandonDuckFocusLocked(appCtx: Context) {
        val am = appCtx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { req ->
                    am.abandonAudioFocusRequest(req)
                }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(legacyListener)
            }
        } catch (_: Throwable) {
        } finally {
            focusHeld = false
        }
    }
}
