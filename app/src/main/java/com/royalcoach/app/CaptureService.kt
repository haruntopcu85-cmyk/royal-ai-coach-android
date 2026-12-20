package com.royalcoach.app

import android.app.*
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Base64
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

class CaptureService : Service() {
    companion object {
        private const val WORKER_URL = "https://royal-ai-coach-v3.haruntopcu85.workers.dev"
        private const val ANALYSIS_COOLDOWN_MS = 3000L
    }

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var overlay: TextView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val networkExecutor = Executors.newSingleThreadExecutor()
    @Volatile private var analysisInProgress = false
    private var lastFrameSignature = Long.MIN_VALUE
    private var lastAnalysisAt = 0L
    private var width = 0
    private var height = 0
    private var density = 1

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        val notification = Notification.Builder(this, "royal_coach")
            .setContentTitle("Royal AI Coach aktif")
            .setContentText("Oyun ekranı aralıklarla AI analizi için gönderiliyor.")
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
            showMessage("Ekran izleniyor; değişiklik bekleniyor…")
            handler.post(captureLoop)
        } catch (_: Exception) {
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
                    val signature = frameSignature(image)
                    val now = SystemClock.elapsedRealtime()
                    if (signature != lastFrameSignature &&
                        now - lastAnalysisAt >= ANALYSIS_COOLDOWN_MS &&
                        !analysisInProgress
                    ) {
                        lastFrameSignature = signature
                        lastAnalysisAt = now
                        val jpeg = imageToJpeg(image)
                        if (jpeg != null) {
                            analysisInProgress = true
                            showMessage("Ekran AI tarafından analiz ediliyor…")
                            sendForAnalysis(jpeg)
                        }
                    }
                } catch (_: Exception) {
                    showMessage("Ekran görüntüsü hazırlanamadı.")
                } finally {
                    image.close()
                }
            }
            handler.postDelayed(this, 1000)
        }
    }

    private fun frameSignature(image: Image): Long {
        val buffer = image.planes[0].buffer
        val limit = buffer.limit()
        if (limit <= 0) return 0L
        var hash = 1125899906842597L
        for (i in 0 until 32) {
            val index = ((limit - 1).toLong() * i / 31L).toInt()
            hash = hash * 31 + (buffer.get(index).toInt() and 0xff)
        }
        return hash
    }

    private fun imageToJpeg(image: Image): ByteArray? {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val rowStride = plane.rowStride
        val pixelStride = plane.pixelStride
        val pixels = IntArray(width * height)
        for (y in 0 until height) {
            val rowStart = y * rowStride
            for (x in 0 until width) {
                val offset = rowStart + x * pixelStride
                val r = buffer.get(offset).toInt() and 0xff
                val g = buffer.get(offset + 1).toInt() and 0xff
                val b = buffer.get(offset + 2).toInt() and 0xff
                val a = buffer.get(offset + 3).toInt() and 0xff
                pixels[y * width + x] = (a shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bitmap = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
        val targetWidth = minOf(width, 640)
        val targetHeight = maxOf(1, height * targetWidth / width)
        val scaled = if (targetWidth != width) Bitmap.createScaledBitmap(bitmap, targetWidth, targetHeight, true) else bitmap
        val output = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 45, output)
        if (scaled !== bitmap) scaled.recycle()
        bitmap.recycle()
        return output.toByteArray()
    }

    private fun sendForAnalysis(jpeg: ByteArray) {
        networkExecutor.execute {
            var connection: HttpURLConnection? = null
            try {
                val base64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
                val payload = JSONObject()
                    .put("imageBase64", base64)
                    .put("mimeType", "image/jpeg")
                connection = (URL(WORKER_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 15000
                    readTimeout = 45000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val stream = if (status in 200..299) connection.inputStream else connection.errorStream
                val responseText = stream.bufferedReader().use { it.readText() }
                val response = JSONObject(responseText)
                if (status in 200..299 && (response.has("answer") || response.has("advice"))) {
                    val answer = response.optString("answer", response.optString("advice", ""))
                    handler.post {
                        if (!AutoPlayControl.enabled) {
                            showMessage("Sessiz analiz: otomatik mod kapalı")
                        } else {
                            try {
                                val clean = answer.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
                                val action = JSONObject(clean)
                                if (action.optString("action") == "play") {
                                    val slot = action.optInt("card_slot", -1)
                                    val x = action.optInt("target_x_pct", -1)
                                    val y = action.optInt("target_y_pct", -1)
                                    val sent = AutoPlayControl.playCard(slot, x, y)
                                    showMessage(if (sent) "Hamle uygulanıyor…" else "Dokunma izni / hizmeti gerekli")
                                } else {
                                    showMessage("BEKLE")
                                }
                            } catch (_: Exception) {
                                showMessage("Güvenli hamle belirlenemedi: BEKLE")
                            }
                        }
                    }
                } else {
                    val error = response.optString("error", "Sunucu hatası")
                    val details = response.optString("details", "")
                    val apiStatus = response.optInt("status", status)
                    val message = if (details.isNotBlank()) {
                        "$error (Gemini HTTP $apiStatus): $details"
                    } else {
                        "$error (HTTP $status)"
                    }
                    handler.post { showMessage(message) }
                }
            } catch (_: Exception) {
                handler.post { showMessage("Sunucuya bağlanılamadı. İnternetini kontrol et.") }
            } finally {
                connection?.disconnect()
                analysisInProgress = false
            }
        }
    }

    private fun showOverlay() {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val view = TextView(this).apply {
            text = "Hazırlanıyor…"
            textSize = 12f
            maxLines = 2
            setTextColor(0xFFFFFFFF.toInt())
            setBackgroundColor(0xDD20242A.toInt())
            setPadding(9, 7, 9, 7)
        }
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.44f).toInt(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 8; y = 170 }
        try {
            wm.addView(view, params)
            overlay = view
        } catch (_: Exception) {}
    }

    private fun showMessage(message: String) {
        handler.post { overlay?.text = message }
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
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?) = null
}
