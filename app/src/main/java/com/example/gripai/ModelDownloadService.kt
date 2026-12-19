package com.example.gripai

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import com.example.MainActivity
import com.example.R

/**
 * Foreground service that keeps the app process alive while an on-device model is
 * downloading, so the transfer can continue when the app is in the background.
 * It only shows download progress; the actual download stays in OnDeviceModelManager.
 */
class ModelDownloadService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureDownloadChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildModelDownloadNotification(
            context = this,
            text = "جاري تحميل النموذج...",
            progressPct = -1
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "grip_model_download"
        private const val NOTIFICATION_ID = 4701

        fun start(context: Context) {
            val intent = Intent(context, ModelDownloadService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ModelDownloadService::class.java))
        }

        fun updateProgress(context: Context, progressPct: Int, modelLabel: String) {
            val pct = progressPct.coerceIn(0, 100)
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            ensureDownloadChannel(context)
            val text = "$modelLabel — $pct%"
            manager.notify(
                NOTIFICATION_ID,
                buildModelDownloadNotification(context, text, pct)
            )
        }

        private fun ensureDownloadChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            if (manager.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "تنزيل النماذج",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "إشعار تقدّم تحميل نموذج الذكاء الاصطناعي على الجهاز"
            }
            manager.createNotificationChannel(channel)
        }

        @Suppress("DEPRECATION")
        private fun buildModelDownloadNotification(
            context: Context,
            text: String,
            progressPct: Int
        ): Notification {
            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val pendingIntent = PendingIntent.getActivity(
                context,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                Notification.Builder(context, CHANNEL_ID)
            } else {
                Notification.Builder(context)
            }
            builder
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("تنزيل نموذج الذكاء الاصطناعي")
                .setContentText(text)
                .setContentIntent(pendingIntent)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
            if (progressPct in 0..100) {
                builder.setProgress(100, progressPct, false)
            } else {
                builder.setProgress(0, 0, true)
            }
            return builder.build()
        }
    }
}
