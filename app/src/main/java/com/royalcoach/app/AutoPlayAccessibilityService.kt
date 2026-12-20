package com.royalcoach.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

object AutoPlayControl {
    @Volatile var enabled: Boolean = false
    @Volatile var service: AutoPlayAccessibilityService? = null

    fun playCard(slot: Int, targetXPct: Int, targetYPct: Int): Boolean {
        if (!enabled || slot !in 0..3) return false
        return service?.tapCardAndPlace(slot, targetXPct, targetYPct) ?: false
    }
}

class AutoPlayAccessibilityService : AccessibilityService() {
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onServiceConnected() {
        super.onServiceConnected()
        AutoPlayControl.service = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    fun tapCardAndPlace(slot: Int, targetXPct: Int, targetYPct: Int): Boolean {
        if (!AutoPlayControl.enabled) return false
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val screenW = metrics.widthPixels.toFloat()
        val screenH = metrics.heightPixels.toFloat()

        // Four hand-card centers along the bottom edge.
        val cardX = screenW * (0.14f + slot * 0.24f)
        val cardY = screenH * 0.91f
        val targetX = screenW * (targetXPct.coerceIn(8, 92) / 100f)
        val targetY = screenH * (targetYPct.coerceIn(25, 78) / 100f)

        val path = Path().apply {
            moveTo(cardX, cardY)
            lineTo(cardX, cardY)
        }
        val select = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 90))
            .build()
        val accepted = dispatchGesture(select, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                if (!AutoPlayControl.enabled) return
                mainHandler.postDelayed({
                    val placePath = Path().apply {
                        moveTo(targetX, targetY)
                        lineTo(targetX, targetY)
                    }
                    val place = GestureDescription.Builder()
                        .addStroke(GestureDescription.StrokeDescription(placePath, 0, 90))
                        .build()
                    dispatchGesture(place, null, mainHandler)
                }, 220)
            }
        }, mainHandler)
        return accepted
    }

    override fun onDestroy() {
        if (AutoPlayControl.service === this) AutoPlayControl.service = null
        super.onDestroy()
    }
}
