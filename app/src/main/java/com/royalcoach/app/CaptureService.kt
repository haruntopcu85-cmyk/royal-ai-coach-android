package com.royalcoach.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.util.Locale
import kotlin.math.abs

class CaptureService : Service(), TextToSpeech.OnInitListener {
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var overlay: TextView? = null
    private var tts: TextToSpeech? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastFrameSignature = 0L
    private var lastChangeAt = 0L
    private var width = 0
    private var height = 0
    private var density = 1

    override fun onCreate() {
        super.onCreate()
        tts = TextToSpeech(this, this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        val notification = Notification.Builder(this, "royal_coach")
            .setContentTitle("Royal AI Coach aktif")
            .setContentText("Ekran değişimi izleniyor. Durdurmak için uygulamayı açın.")
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .build()
        startForeground(10, notification)

        val resultCode = intent.getIntExtra("resultCode", Activity.RESULT_CANCELED)
        val data = intent.getParcelableExtra<Intent>("projectionData")
        if (resultCode != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val metrics = resources.displayMetrics
            width = metrics.widthPixels
            height = metrics.heightPixels
            density = metrics.densityDpi
            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, data)
            projection?.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopSelf() }
            }, handler)
            imageReader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)
            virtualDisplay = projection?.createVirtualDisplay(
                "RoyalAICoach", width, height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface, null, handler
            )
            showOverlay()
            handler.post(captureLoop)
        } catch (e: Exception) {
            showMessage("Ekran yakalama başlatılamadı.")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    private val captureLoop = object : Runnable {
        override fun run() {
            val image = imageReader?.acquireLatestImage()
            if (image != null) {
                try {
                    val plane = image.planes[0]
                    val buffer = plane.buffer
                    val pixelStride = plane.pixelStride
                    val rowStride = plane.rowStride
                    val rowPadding = rowStride - pixelStride * width
                    val bitmap = android.graphics.Bitmap.createBitmap(
                        width + rowPadding / pixelStride, height,
                        android.graphics.Bitmap.Config.ARGB_8888)
                    bitmap.copyPixelsFromBuffer(buffer)
                    // Lightweight frame-change signature sampled from the frame.
                    var signature = 0L
                    val stepX = (width / 24).coerceAtLeast(1)
                    val stepY = (height / 24).coerceAtLeast(1)
                    for (y in 0 until height step stepY) {
                        for (x in 0 until width step stepX) {
                            signature = signature * 31 + bitmap.getPixel(x, y).toLong()
                        }
                    }
                    bitmap.recycle()
                    val now = System.currentTimeMillis()
                    if (lastFrameSignature != 0L && signature != lastFrameSignature &&
                        now - lastChangeAt > 1800) {
                        lastChangeAt = now
                        showMessage("Ekranda yeni hareket algılandı. Kartı tanıma özelliği sonraki sürümde eklenecek.")
                    }
                    lastFrameSignature = signature
                } catch (_: Exception) {
                    showMessage("Ekran karesi okunamadı.")
                } finally {
                    image.close()
                }
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            text = "Royal AI Coach\nEkran izleniyor…"
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xDD20242A.toInt())
            setPadding(18, 14, 18, 14)
        }
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.68f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 12; y = 150 }
        try {
            wm.addView(view, params)
            overlay = view
        } catch (_: Exception) {}
    }

    private fun showMessage(message: String) {
        overlay?.text = "Royal AI Coach\n$message"
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "coach_message")
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) tts?.language = Locale("tr", "TR")
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("royal_coach", "Royal AI Coach",
                NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try {
            val wm = getSystemService(WINDOW_SERVICE) as WindowManager
            overlay?.let { wm.removeView(it) }
        } catch (_: Exception) {}
        virtualDisplay?.release()
        imageReader?.close()
        projection?.stop()
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
