package com.example.careq

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var toggleButton: Button
    private var isActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(48, 48, 48, 48)
        }

        statusText = TextView(this).apply {
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 32)
        }

        toggleButton = Button(this).apply {
            setOnClickListener {
                if (isActive) {
                    stopEqService()
                } else {
                    startEqService()
                }
            }
        }

        layout.addView(statusText)
        layout.addView(toggleButton)
        setContentView(layout)

        // Otomatis menyalakan EQ begitu aplikasi dibuka
        startEqService()
    }

    private fun startEqService() {
        val intent = Intent(this, EqForegroundService::class.java).apply {
            action = EqForegroundService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
        isActive = true
        updateUi()
    }

    private fun stopEqService() {
        val intent = Intent(this, EqForegroundService::class.java).apply {
            action = EqForegroundService.ACTION_STOP
        }
        startService(intent)
        isActive = false
        updateUi()
    }

    private fun updateUi() {
        if (isActive) {
            statusText.text = "Status EQ: MENYALA (33-Band Active)"
            toggleButton.text = "Matikan EQ"
        } else {
            statusText.text = "Status EQ: MATI (Normal)"
            toggleButton.text = "Nyalakan EQ"
        }
    }
}
