package com.syspulse.testhud

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView
import java.io.File

/**
 * Standalone, transparent text overlay used only during SysPulse test sessions.
 * It reads /sdcard/Download/Sys-main/test-status.txt every 500 ms and shows the
 * current test step. This APK is NOT part of the SysPulse app.
 */
class TestHudService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var windowManager: WindowManager? = null
    private var textView: TextView? = null
    private var lastText = ""
    private val statusFile = File("/sdcard/Download/Sys-main/test-status.txt")

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val text = intent?.getStringExtra("text") ?: return
            lastText = text
            textView?.text = text
        }
    }

    private val updateTask = object : Runnable {
        override fun run() {
            val text = runCatching {
                if (statusFile.exists()) statusFile.readText().trim() else "SysPulse Test HUD ready"
            }.getOrDefault("Waiting for status text...")
            if (text != lastText) {
                lastText = text
                textView?.text = text
            }
            handler.postDelayed(this, 500L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        startNotification()
        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return
        }
        val wm = getSystemService(WINDOW_SERVICE) as? WindowManager
        if (wm == null) {
            stopSelf()
            return
        }
        windowManager = wm

        val view = TextView(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setTextColor(Color.WHITE)
            textSize = 13f
            setPadding(16, 12, 16, 12)
            text = "SysPulse Test HUD ready"
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 36
            y = 880
        }
        if (runCatching { wm.addView(view, params) }.isFailure) {
            stopSelf()
            return
        }
        textView = view
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(statusReceiver, IntentFilter("com.syspulse.testhud.SET_TEXT"), Context.RECEIVER_EXPORTED)
            } else {
                registerReceiver(statusReceiver, IntentFilter("com.syspulse.testhud.SET_TEXT"))
            }
        }
        handler.post(updateTask)
    }

    private fun startNotification() {
        val channelId = "syspulse_test_hud"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching {
                getSystemService(NotificationManager::class.java).createNotificationChannel(
                    NotificationChannel(channelId, "SysPulse Test HUD", NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, channelId)
                .setContentTitle("SysPulse Test HUD")
                .setContentText("Showing live test status")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setOngoing(true)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("SysPulse Test HUD")
                .setContentText("Showing live test status")
                .setSmallIcon(android.R.drawable.ic_menu_info_details)
                .setOngoing(true)
                .build()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            runCatching {
                startForeground(77, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            }.onFailure { stopSelf() }
        } else {
            runCatching { startForeground(77, notification) }.onFailure { stopSelf() }
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(updateTask)
        runCatching { unregisterReceiver(statusReceiver) }
        textView?.let { view -> windowManager?.let { runCatching { it.removeView(view) } } }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
