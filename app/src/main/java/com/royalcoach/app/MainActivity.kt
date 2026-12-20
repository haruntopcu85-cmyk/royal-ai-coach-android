package com.royalcoach.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private val captureRequest = 4102
    private lateinit var autoPlayCheck: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28, 36, 28, 28)
        }
        root.addView(TextView(this).apply {
            text = "Royal AI Coach\nOtomatik oyun prototipi"
            textSize = 24f
        })
        root.addView(TextView(this).apply {
            text = "Deneysel özellik: Gemini ekranı analiz eder ve kart seçip arenaya dokunmayı dener. Yanlış hamle yapabilir; oyun hesabına yaptırım riski vardır. Önce erişilebilirlik iznini aç. Otomatik mod varsayılan olarak kapalıdır."
            textSize = 15f
            setPadding(0, 18, 0, 18)
        })
        root.addView(Button(this).apply {
            text = "Otomatik dokunma iznini aç"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        })
        autoPlayCheck = CheckBox(this).apply {
            text = "Tam otomatik kart oynatma (deneysel)"
            isChecked = false
            setPadding(0, 12, 0, 12)
        }
        root.addView(autoPlayCheck)
        root.addView(Button(this).apply {
            text = "Yüzen pencere iznini ver"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                }
            }
        })
        root.addView(Button(this).apply {
            text = "Analizi / otomatik modu başlat"
            setOnClickListener {
                if (!Settings.canDrawOverlays(this@MainActivity)) {
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")))
                    return@setOnClickListener
                }
                AutoPlayControl.enabled = autoPlayCheck.isChecked
                if (AutoPlayControl.enabled && AutoPlayControl.service == null) {
                    AutoPlayControl.enabled = false
                    autoPlayCheck.isChecked = false
                    android.widget.Toast.makeText(this@MainActivity,
                        "Önce erişilebilirlik ayarlarından Royal AI Coach hizmetini etkinleştir.",
                        android.widget.Toast.LENGTH_LONG).show()
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    return@setOnClickListener
                }
                val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                startActivityForResult(manager.createScreenCaptureIntent(), captureRequest)
            }
        })
        root.addView(Button(this).apply {
            text = "Analizi ve otomatik modu durdur"
            setOnClickListener {
                AutoPlayControl.enabled = false
                stopService(Intent(this@MainActivity, CaptureService::class.java))
            }
        })
        setContentView(root, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    @Deprecated("Android activity result callback used for compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == captureRequest && resultCode == RESULT_OK && data != null) {
            val serviceIntent = Intent(this, CaptureService::class.java).apply {
                putExtra("resultCode", resultCode)
                putExtra("projectionData", data)
            }
            startForegroundService(serviceIntent)
            finish()
        }
    }
}
