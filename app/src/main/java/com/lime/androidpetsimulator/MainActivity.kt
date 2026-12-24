package com.lime.androidpetsimulator

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.provider.Settings
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.webkit.ValueCallback
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var webView: WebView
    private var uploadCallback: ValueCallback<Array<Uri>>? = null
    private val uploadRequestCode = 101
    private val voiceRequestCode = 102
    private var pendingPetAction: String? = null
    private var petTts: TextToSpeech? = null
    private val trustedHost = "headless-tahqjqfhdlv-cgpsneti-1408.wix-site-host.com"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        petTts = TextToSpeech(this) { status -> if (status == TextToSpeech.SUCCESS) petTts?.language = Locale.getDefault() }
        webView = WebView(this)
        setContentView(webView)
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.settings.allowFileAccess = false
        webView.settings.allowContentAccess = true
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(webView: WebView, filePathCallback: ValueCallback<Array<Uri>>, fileChooserParams: FileChooserParams): Boolean {
                uploadCallback?.onReceiveValue(null)
                uploadCallback = filePathCallback
                val picker = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "image/*"
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, false)
                }
                return try {
                    startActivityForResult(Intent.createChooser(picker, "Choose pet image"), uploadRequestCode)
                    true
                } catch (e: Exception) {
                    uploadCallback?.onReceiveValue(null)
                    uploadCallback = null
                    Toast.makeText(this@MainActivity, "No image picker available", Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
        pendingPetAction = intent?.getStringExtra("pet_action")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, url: String) {
                super.onPageFinished(view, url)
                dispatchPendingPetAction()
            }
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                return uri.scheme != "https" || uri.host != trustedHost
            }
        }
        webView.addJavascriptInterface(PetBridge(), "AndroidPet")
        webView.loadUrl("https://$trustedHost")
    }

    @Deprecated("Uses the system image picker")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == voiceRequestCode) {
            if (resultCode == RESULT_OK) {
                val spoken = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
                if (spoken.isNotBlank()) {
                    val quoted = org.json.JSONObject.quote(spoken)
                    webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('petVoiceInput',{detail:{text:$quoted}}));", null)
                    Toast.makeText(this, "Heard: $spoken", Toast.LENGTH_LONG).show()
                }
            }
        } else if (requestCode == uploadRequestCode) {
            val uris = if (resultCode == RESULT_OK) data?.data?.let { arrayOf(it) } else null
            uploadCallback?.onReceiveValue(uris)
            uploadCallback = null
        }
    }


    override fun onDestroy() {
        petTts?.stop()
        petTts?.shutdown()
        petTts = null
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        pendingPetAction = intent?.getStringExtra("pet_action")
        dispatchPendingPetAction()
    }

    private fun dispatchPendingPetAction() {
        val action = pendingPetAction ?: return
        pendingPetAction = null
        when (action) {
            "chat" -> webView.evaluateJavascript(
                "window.dispatchEvent(new CustomEvent('petChatRequested'));", null
            )
            "talk" -> {
                val voice = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Talk to your pet")
                }
                try { startActivityForResult(voice, voiceRequestCode) }
                catch (_: Exception) { Toast.makeText(this, "Voice input is unavailable on this device", Toast.LENGTH_LONG).show() }
            }
        }
    }

    private var petDisplayName = "Buddy"
    private val petMemory = mutableListOf<String>()

    private fun makeLocalPetReply(input: String): String {
        val message = input.trim().lowercase(Locale.ROOT)
        if (message.isBlank()) return "I am listening. Tell me something!"
        petMemory.add(input.take(180))
        while (petMemory.size > 12) petMemory.removeAt(0)
        val name = petDisplayName
        return when {
            message.matches(Regex("^(hi|hello|hey|hii|heyy)[.! ]*$")) -> "Hey! I am $name. I am so happy you came to talk to me!"
            message.contains("your name") || message == "who are you" -> "My name is $name! You can give me a different name whenever you like."
            message.contains("how are you") -> "I am feeling playful and ready to spend time with you!"
            message.contains("love you") -> "Aww, I love spending time with you too!"
            message.contains("play") || message.contains("game") -> "That sounds fun! What game should we imagine playing together?"
            message.contains("sad") || message.contains("upset") -> "I am here with you. Want to tell me what happened?"
            message.contains("hungry") || message.contains("food") -> "My pretend tummy is rumbling! What tasty food should we imagine?"
            message.contains("dance") -> "Yay! Put on some music and let's dance together!"
            message.contains("thank") -> "You are very welcome! I am always glad to help."
            message.contains("bye") || message.contains("good night") -> "Bye for now! Come back soon. I will be right here!"
            message.contains("what did i say") || message.contains("remember") -> if (petMemory.size > 1) "I remember you said: ${petMemory[petMemory.size - 2]}" else "We are just getting to know each other!"
            else -> "I heard you say: $input. Tell me more! I am your little pet and I want to learn about you."
        }
    }

    inner class PetBridge {
        @JavascriptInterface
        fun setPetName(name: String) {
            val cleaned = name.trim().take(24)
            if (cleaned.isNotBlank()) petDisplayName = cleaned
        }

        @JavascriptInterface
        fun chatPet(message: String): String {
            val reply = makeLocalPetReply(message)
            speakPet(reply)
            return reply
        }

        @JavascriptInterface
        fun speakPet(text: String) {
            val safeText = text.take(500)
            runOnUiThread {
                if (petTts == null) {
                    petTts = TextToSpeech(this@MainActivity) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            petTts?.language = Locale.getDefault()
                            petTts?.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, "pet_reply")
                        }
                    }
                } else petTts?.speak(safeText, TextToSpeech.QUEUE_FLUSH, null, "pet_reply")
            }
        }

        @JavascriptInterface
        fun getInstalledApps(): String {
            val apps = JSONArray()
            try {
                val pm = packageManager
                val installed = if (Build.VERSION.SDK_INT >= 33) {
                    pm.getInstalledApplications(android.content.pm.PackageManager.ApplicationInfoFlags.of(0))
                } else {
                    @Suppress("DEPRECATION")
                    pm.getInstalledApplications(0)
                }
                installed.filter { pm.getLaunchIntentForPackage(it.packageName) != null }
                    .sortedBy { pm.getApplicationLabel(it).toString().lowercase() }
                    .forEach { info ->
                        apps.put(JSONObject().apply {
                            put("name", pm.getApplicationLabel(info).toString())
                            put("packageName", info.packageName)
                        })
                    }
            } catch (_: Exception) {}
            return apps.toString()
        }

        @JavascriptInterface
        fun launchPhoneApp(packageName: String): Boolean {
            return try {
                val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return false
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(launch)
                true
            } catch (_: Exception) { false }
        }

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
        fun scanPetImage(dataUrl: String): String {
            return try {
                if (!dataUrl.startsWith("data:image/") || !dataUrl.contains(";base64,") || dataUrl.length > 12_000_000) {
                    JSONObject().put("status", "error")
                        .put("message", "Choose an image smaller than 8 MB.")
                        .toString()
                } else {
                    val bytes = android.util.Base64.decode(
                        dataUrl.substringAfter(";base64,"), android.util.Base64.DEFAULT
                    )
                    PetScanBrain.scan(bytes).toString()
                }
            } catch (_: Exception) {
                JSONObject().put("status", "error")
                    .put("message", "The pet image scan failed. Try a transparent PNG.")
                    .toString()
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
                if (!dataUrl.startsWith("data:image/png") || !dataUrl.contains(";base64,") || dataUrl.length > 12_000_000) {
                    Toast.makeText(this@MainActivity, "Use a PNG image smaller than 8 MB.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                try {
                    val encoded = dataUrl.substringAfter(";base64,")
                    val bytes = android.util.Base64.decode(encoded, android.util.Base64.DEFAULT)
                    val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IllegalArgumentException("Invalid image")
                    var sampleSize = 1
                    while (bounds.outWidth / sampleSize > 768 || bounds.outHeight / sampleSize > 768) sampleSize *= 2
                    val decoded = android.graphics.BitmapFactory.decodeByteArray(
                        bytes, 0, bytes.size,
                        android.graphics.BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    ) ?: throw IllegalArgumentException("Image could not be decoded")
                    val hasTransparentPixels = decoded.hasAlpha() &&
                        (0 until decoded.height step 4).any { y ->
                            (0 until decoded.width step 4).any { x ->
                                android.graphics.Color.alpha(decoded.getPixel(x, y)) < 245
                            }
                        }
                    if (!hasTransparentPixels) {
                        decoded.recycle()
                        Toast.makeText(this@MainActivity, "Please remove the background first, then show the pet.", Toast.LENGTH_LONG).show()
                        return@runOnUiThread
                    }
                    // Pass a small cache-file path, not megabytes of base64 through Binder.
                    val cached = java.io.File(cacheDir, "floating_pet.png")
                    cached.outputStream().use {
                        if (!decoded.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) {
                            throw IllegalStateException("Could not save pet image")
                        }
                    }
                    decoded.recycle()
                    val serviceIntent = Intent(this@MainActivity, FloatingPetService::class.java)
                        .putExtra(FloatingPetService.EXTRA_IMAGE_PATH, cached.absolutePath)
                    if (Build.VERSION.SDK_INT >= 26) startForegroundService(serviceIntent) else startService(serviceIntent)
                } catch (e: Exception) {
                    Toast.makeText(this@MainActivity, "Could not show this image. Try a smaller PNG.", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun showPetRigJson(rigJson: String) {
            runOnUiThread {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    requestOverlayPermission()
                    return@runOnUiThread
                }
                if (rigJson.length > 18_000_000) {
                    Toast.makeText(this@MainActivity, "Pet rig is too large.", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                try {
                    val rig = JSONObject(rigJson)
                    val base = rig.getString("base")
                    if (!base.startsWith("data:image/png") || !base.contains(";base64,")) throw IllegalArgumentException()
                    val layers = rig.optJSONArray("layers") ?: JSONArray()
                    if (layers.length() > 12) throw IllegalArgumentException()
                    for (i in 0 until layers.length()) {
                        val layer = layers.getJSONObject(i)
                        if (!layer.getString("image").startsWith("data:image/png")) throw IllegalArgumentException()
                    }
                    val service = Intent(this@MainActivity, FloatingPetService::class.java)
                        .putExtra(FloatingPetService.EXTRA_RIG_DATA, rigJson)
                    startForegroundService(service)
                } catch (_: Exception) {
                    Toast.makeText(this@MainActivity, "Invalid pet rig. Export it again.", Toast.LENGTH_LONG).show()
                }
            }
        }

        @JavascriptInterface
        fun hidePet() {
            stopService(Intent(this@MainActivity, FloatingPetService::class.java))
        }
    }
}
