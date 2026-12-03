package com.viniciusnpaula.ultron_mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Rota fullscreen Android dedicada à cinemática cross-platform de fusão em 4 atos (`vision_fusion.html`).
 * Fecha automaticamente quando `window.UltronFusionBridge.onFusionComplete()` é acionado (~7.85s).
 */
class VisionFusionActivity : Activity() {
    companion object {
        const val ASSET_URL = "file:///android_asset/flutter_assets/assets/cinematics/vision_fusion.html"
    }

    private var webView: WebView? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var completed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.decorView.setBackgroundColor(Color.parseColor("#07090D"))

        val view = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#07090D"))
            settings.javaScriptEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            settings.cacheMode = WebSettings.LOAD_NO_CACHE
            addJavascriptInterface(FusionJsBridge(), "UltronFusionBridge")
            webViewClient = WebViewClient()
            loadUrl(ASSET_URL)
        }
        webView = view
        setContentView(view)

        // Fail-safe para encerrar suavemente mesmo se WebView atrasar (8.0s + margem)
        mainHandler.postDelayed({ finishFusion(Activity.RESULT_OK) }, 9800L)
    }

    private fun finishFusion(resultCode: Int) {
        if (completed) return
        completed = true
        mainHandler.removeCallbacksAndMessages(null)
        setResult(resultCode)
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(android.R.anim.fade_in, android.R.anim.fade_out)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        webView?.destroy()
        webView = null
        super.onDestroy()
    }

    private inner class FusionJsBridge {
        @JavascriptInterface
        fun onFusionComplete() {
            mainHandler.post { finishFusion(Activity.RESULT_OK) }
        }
    }
}
