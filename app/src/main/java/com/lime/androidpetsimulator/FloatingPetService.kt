package com.lime.androidpetsimulator

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Base64
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import android.widget.ImageView

class FloatingPetService : Service() {
    companion object {
        const val EXTRA_IMAGE_DATA = "pet_image_data"
        private const val CHANNEL_ID = "floating_pet"
        private const val NOTIFICATION_ID = 42
    }

    private lateinit var windowManager: WindowManager
    private var petView: ImageView? = null
    private val mainHandler = Handler(Looper.getMainLooper())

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
        val dataUrl = intent?.getStringExtra(EXTRA_IMAGE_DATA)
        if (!dataUrl.isNullOrBlank()) {
            try {
                val encoded = dataUrl.substringAfter(";base64,", "")
                val bytes = Base64.decode(encoded, Base64.DEFAULT)
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                if (bitmap != null) mainHandler.post { showOverlay(bitmap) } else stopSelf()
            } catch (_: Exception) { stopSelf() }
        }
        return START_NOT_STICKY
    }

    private fun showOverlay(bitmap: Bitmap) {
        petView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        val image = ImageView(this).apply {
            setImageBitmap(bitmap)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            contentDescription = "Floating pet. Drag to move."
        }
        val type = if (Build.VERSION.SDK_INT >= 26)
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else @Suppress("DEPRECATION") WindowManager.LayoutParams.TYPE_PHONE

        val params = WindowManager.LayoutParams(
            dp(112), dp(112), type,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = dp(24); y = dp(180) }

        var downX = 0
        var downY = 0
        var touchX = 0f
        var touchY = 0f
        image.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    downX = params.x; downY = params.y
                    touchX = event.rawX; touchY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    params.x = downX + (event.rawX - touchX).toInt()
                    params.y = downY + (event.rawY - touchY).toInt()
                    try { windowManager.updateViewLayout(image, params) } catch (_: Exception) {}
                    true
                }
                else -> true
            }
        }
        try { windowManager.addView(image, params); petView = image } catch (_: Exception) { stopSelf() }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Floating pet", NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        petView?.let { try { windowManager.removeView(it) } catch (_: Exception) {} }
        petView = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
