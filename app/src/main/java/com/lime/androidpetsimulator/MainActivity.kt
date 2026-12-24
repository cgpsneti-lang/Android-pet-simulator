package com.lime.androidpetsimulator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private val trustedHost = "headless-tahqjqfhdlv-cgpsneti-1408.wix-site-host.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = false
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return uri.scheme != "https" || uri.host != trustedHost
            }
        }
        webView.addJavascriptInterface(PetBridge(), "AndroidPet")
        webView.loadUrl("https://$trustedHost")
    }

    inner class PetBridge {
        @JavascriptInterface
        fun hasOverlayPermission(): Boolean = Settings.canDrawOverlays(this@MainActivity)

        @JavascriptInterface
        fun requestOverlayPermission() {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                } else {
                    Toast.makeText(this@MainActivity, "Overlay permission is already enabled", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun showPetDataUrl(dataUrl: String) {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    requestOverlayPermission()
                    Toast.makeText(this@MainActivity, "Allow Display over other apps, then tap Show floating pet again.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (!dataUrl.startsWith("data:image/") || !dataUrl.contains(";base64,") || dataUrl.length > 12_000_000) {
                    Toast.makeText(this@MainActivity, "Choose a valid image smaller than 8 MB.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = Intent(this@MainActivity, FloatingPetService::class.java)
                    .putExtra(FloatingPetService.EXTRA_IMAGE_DATA, dataUrl)
                startForegroundService(intent)
            }
        }

        @JavascriptInterface
        fun hidePet() {
            stopService(Intent(this@MainActivity, FloatingPetService::class.java))
        }
    }
}
