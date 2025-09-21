package com.pankaj.captioncast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.IBinder
import android.util.Log
import android.view.LayoutInflater
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat

class OverlayService : Service() {

    private var windowManager: WindowManager? = null
    private var floatingView: LinearLayout? = null
    private var captionTextView: TextView? = null

    private val captionReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == ACTION_UPDATE_CAPTION) {
                val caption = intent.getStringExtra(EXTRA_CAPTION_TEXT) ?: ""
                captionTextView?.text = caption
                Log.d("OverlayService", "Received caption: $caption")
            }
        }
    }

    companion object {
        const val ACTION_UPDATE_CAPTION = "com.pankaj.captioncast.UPDATE_CAPTION"
        const val EXTRA_CAPTION_TEXT = "extra_caption_text"
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.d("OverlayService", "onCreate called")
        try {
            // Create notification channel
            val channelId = "OverlayServiceChannel"
            val channel = NotificationChannel(
                channelId,
                "Overlay Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val notificationManager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)

            // Start foreground service
            val notification: Notification = NotificationCompat.Builder(this, channelId)
                .setContentTitle("CaptionCast Overlay")
                .setContentText("Displaying captions")
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .build()
            startForeground(2, notification)

            // Initialize overlay
            windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
            val inflater = getSystemService(LAYOUT_INFLATER_SERVICE) as LayoutInflater
            floatingView = inflater.inflate(R.layout.overlay_layout, null) as LinearLayout
            captionTextView = floatingView?.findViewById(R.id.caption_text_view)
            captionTextView?.text = "Waiting for captions..."
            Log.d("OverlayService", "Layout inflated, initial text set")

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                android.graphics.PixelFormat.TRANSLUCENT
            ).apply {
                gravity = android.view.Gravity.TOP
            }
            windowManager?.addView(floatingView, params)
            Log.d("OverlayService", "Floating view added successfully at TOP")

            // Register broadcast receiver
            registerReceiver(captionReceiver, IntentFilter(ACTION_UPDATE_CAPTION),
                RECEIVER_NOT_EXPORTED
            )
            Log.d("OverlayService", "Broadcast receiver registered with action: $ACTION_UPDATE_CAPTION")
        } catch (e: Exception) {
            Log.e("OverlayService", "Failed to create overlay: ${e.message}")
            stopSelf()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.d("OverlayService", "onStartCommand called with startId=$startId")
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        try {
            windowManager?.removeView(floatingView)
            Log.d("OverlayService", "Floating view removed")
            unregisterReceiver(captionReceiver)
            Log.d("OverlayService", "Broadcast receiver unregistered")
        } catch (e: Exception) {
            Log.e("OverlayService", "Failed to destroy overlay: ${e.message}")
        }
        Log.d("OverlayService", "Overlay service destroyed")
        stopForeground(true)
    }
}