package com.lime.androidpetsimulator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.webChromeClient = WebChromeClient()
        webView.webViewClient = WebViewClient()
        webView.addJavascriptInterface(PetBridge(), "AndroidPet")
        webView.loadUrl("https://headless-tahqjqfhdlv-cgpsneti-1408.wix-site-host.com")
    }

    inner class PetBridge {
        @JavascriptInterface
        fun requestOverlayPermission() {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                    startActivity(intent)
                } else {
                    Toast.makeText(this@MainActivity, "Overlay permission is already enabled", Toast.LENGTH_SHORT).show()
                }
            }
        }

        @JavascriptInterface
        fun showPet(imageUrl: String) {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    requestOverlayPermission()
                    Toast.makeText(this@MainActivity, "Allow Display over other apps, then tap Show Pet again.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                if (!imageUrl.startsWith("https://")) {
                    Toast.makeText(this@MainActivity, "Please use a secure HTTPS pet image URL.", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                val intent = Intent(this@MainActivity, FloatingPetService::class.java)
                    .putExtra(FloatingPetService.EXTRA_IMAGE_URL, imageUrl)
                startForegroundService(intent)
            }
        }

        @JavascriptInterface
        fun hidePet() {
            stopService(Intent(this@MainActivity, FloatingPetService::class.java))
        }
    }
}
