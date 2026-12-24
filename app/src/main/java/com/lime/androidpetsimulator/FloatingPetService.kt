package com.lime.androidpetsimulator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.media.AudioManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.TextView
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView
import android.widget.FrameLayout

class FloatingPetService : Service() {
    companion object {
        const val EXTRA_IMAGE_DATA = "pet_image_data"
        const val EXTRA_RIG_DATA = "pet_rig_data"
        private const val CHANNEL_ID = "floating_pet"
        private const val NOTIFICATION_ID = 42
    }

    private lateinit var windowManager: WindowManager
    private var petView: FrameLayout? = null
    private var menuView: LinearLayout? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var movement: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val notification = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Pet is roaming")
                .setContentText("Your floating pet is active. Open the app to manage it.")
                .setSmallIcon(android.R.drawable.ic_menu_myplaces)
                .setOngoing(true).build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this).setContentTitle("Pet is roaming")
                .setContentText("Your floating pet is active.")
                .setSmallIcon(android.R.drawable.ic_menu_myplaces).build()
        }
        startForeground(NOTIFICATION_ID, notification)
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val rigData = intent?.getStringExtra(EXTRA_RIG_DATA)
        val dataUrl = intent?.getStringExtra(EXTRA_IMAGE_DATA)
        if (!rigData.isNullOrBlank()) {
            try {
                val rig = org.json.JSONObject(rigData)
                val base = decodeImage(rig.getString("base")) ?: throw IllegalArgumentException()
                val parts = rig.optJSONArray("layers") ?: org.json.JSONArray()
                val decoded = mutableListOf<Bitmap>()
                for (i in 0 until parts.length()) {
                    val part = parts.getJSONObject(i)
                    decodeImage(part.getString("image"))?.let { decoded.add(it) }
                }
                mainHandler.post { showRigOverlay(base, decoded) }
            } catch (_: Exception) { stopSelf() }
        } else if (!dataUrl.isNullOrBlank()) {
            try {
                val encoded = dataUrl.substringAfter(";base64,", "")
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) mainHandler.post { showOverlay(bitmap) } else stopSelf()
            } catch (_: Exception) { stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun decodeImage(dataUrl: String): Bitmap? {
        val encoded = dataUrl.substringAfter(";base64,", "")
        if (encoded.isBlank()) return null
        val bytes = Base64.decode(encoded, Base64.DEFAULT)
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun showRigOverlay(base: Bitmap, parts: List<Bitmap>) {
        val root = FrameLayout(this)
        val baseImage = ImageView(this).apply { setImageBitmap(base); scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(baseImage, FrameLayout.LayoutParams(-1, -1))
        parts.forEachIndexed { index, bitmap ->
            val partView = ImageView(this).apply {
                setImageBitmap(bitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                tag = index
            }
            root.addView(partView, FrameLayout.LayoutParams(-1, -1))
        }
        showOverlay(root)
    }

    private fun showOverlay(bitmap: Bitmap) {
        val root = FrameLayout(this)
        val image = ImageView(this).apply { setImageBitmap(bitmap); scaleType = ImageView.ScaleType.FIT_CENTER }
        root.addView(image, FrameLayout.LayoutParams(-1, -1))
        showOverlay(root)
    }

    private fun showOverlay(image: FrameLayout) {
        menuView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }; menuView = null
        petView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        movement?.let { mainHandler.removeCallbacks(it) }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            dp(112), dp(112), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(24); y = dp(180) }

        val screen = Point()
        @Suppress("DEPRECATION")
        windowManager.defaultDisplay.getRealSize(screen)
        val maxX = (screen.x - params.width).coerceAtLeast(0)
        val maxY = (screen.y - params.height).coerceAtLeast(0)
        var phase = 0
        var phaseStart = android.os.SystemClock.uptimeMillis()
        var direction = 1
        var dragging = false
        var resumeAt = 0L
        var anchorX = params.x
        var anchorY = params.y
        val animator = object : Runnable {
            override fun run() {
                if (petView !== image) return
                val now = android.os.SystemClock.uptimeMillis()
                if (!dragging && now >= resumeAt) {
                    val elapsed = now - phaseStart
                    if (elapsed > 4500L) {
                        phase = (phase + 1) % 3
                        phaseStart = now
                        anchorX = params.x
                        anchorY = params.y
                    }
                    val t = (now - phaseStart) / 1000f
                    image.pivotX = image.width / 2f
                    image.pivotY = image.height.toFloat()
                    for (partIndex in 1 until image.childCount) {
                        val part = image.getChildAt(partIndex)
                        part.pivotX = image.width / 2f
                        part.pivotY = image.height * 0.72f
                        part.rotation = kotlin.math.sin(t * 9f + partIndex * 1.7f) * if (phase == 0) 24f else 10f
                    }
                    when (phase) {
                        0 -> {
                            params.x += direction * dp(2)
                            if (params.x >= maxX || params.x <= 0) direction = -direction
                            params.x = params.x.coerceIn(0, maxX)
                            image.scaleX = direction.toFloat()
                            image.scaleY = 1f
                            image.rotation = kotlin.math.sin(t * 12f) * 5f
                        }
                        1 -> {
                            image.scaleX = 1f + kotlin.math.sin(t * 8f) * 0.12f
                            image.scaleY = 1f - kotlin.math.sin(t * 8f) * 0.12f
                            image.rotation = kotlin.math.sin(t * 5f) * 22f
                            params.y = (anchorY + kotlin.math.sin(t * 8f) * dp(12)).toInt().coerceIn(0,maxY)
                        }
                        else -> {
                            params.x = if (anchorX < maxX / 2) 0 else maxX
                            params.y = (anchorY - t * dp(65)).toInt().coerceIn(0,maxY)
                            image.scaleX = 1f
                            image.scaleY = 1f
                            image.rotation = if (params.x == 0) 8f else -8f
                        }
                    }
                    try { windowManager.updateViewLayout(image, params) } catch (_: Exception) {}
                }
                mainHandler.postDelayed(this, 33L)
            }
        }
        movement = animator
        var downX = 0
        var downY = 0
        var touchX = 0f
        var touchY = 0f
        var didMove = false
        image.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    dragging = true
                    downX = params.x; downY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    didMove = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (kotlin.math.abs(event.rawX - touchX) > dp(7) || kotlin.math.abs(event.rawY - touchY) > dp(7)) didMove = true
                    params.x = (downX + (event.rawX - touchX).toInt()).coerceIn(0,maxX)
                    params.y = (downY + (event.rawY - touchY).toInt()).coerceIn(0,maxY)
                    try { windowManager.updateViewLayout(image, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    if (!didMove && event.action == MotionEvent.ACTION_UP) toggleActionMenu(image, params)
                    phase = 0
                    phaseStart = android.os.SystemClock.uptimeMillis()
                    resumeAt = phaseStart + 1500L
                    true
                }
                else -> true
            }
        }
        try { windowManager.addView(image, params); petView = image; mainHandler.post(animator) } catch (_: Exception) { stopSelf() }
    }


    private fun toggleActionMenu(image: FrameLayout, petParams: WindowManager.LayoutParams) {
        menuView?.let {
            try { windowManager.removeView(it) } catch (_: Exception) {}
            menuView = null
            return
        }
        val menu = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.rgb(25, 31, 29))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.rgb(95, 220, 135))
            }
        }
        fun addAction(label: String, action: () -> Unit) {
            val item = TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                setOnClickListener { action() }
            }
            menu.addView(item, LinearLayout.LayoutParams(dp(150), dp(44)))
        }
        addAction("Volume +") {
            (getSystemService(AUDIO_SERVICE) as AudioManager).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
        }
        addAction("Volume −") {
            (getSystemService(AUDIO_SERVICE) as AudioManager).adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
        }
        addAction("Chat with pet") { openPetApp("chat") }
        addAction("Talk to pet") { openPetApp("talk") }
        addAction("Close") {
            menuView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
            menuView = null
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE
        val menuParams = WindowManager.LayoutParams(
            dp(170), WindowManager.LayoutParams.WRAP_CONTENT, type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (petParams.x + dp(112)).coerceAtLeast(0)
            y = petParams.y.coerceAtLeast(0)
        }
        try {
            windowManager.addView(menu, menuParams)
            menuView = menu
        } catch (_: Exception) { menuView = null }
    }

    private fun openPetApp(action: String) {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        launch.putExtra("pet_action", action)
        startActivity(launch)
        menuView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        menuView = null
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Floating pet", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        movement?.let { mainHandler.removeCallbacks(it) }
        movement = null
        menuView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        menuView = null
        petView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        petView = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
