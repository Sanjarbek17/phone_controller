package com.example.controller_phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import android.util.Log

/**
 * Foreground service of type `mediaProjection`. On Android 14+ a media-projection foreground
 * service must be running (started after the user grants capture consent) before
 * `createVirtualDisplay` is called — so this service owns the projection lifecycle and drives
 * [LocalHostManager].
 */
class ScreenShareService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            LocalHostManager.stop()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            startForegroundInternal()
        } catch (e: Exception) {
            LocalHostManager.setError("FGS start failed: ${e.javaClass.simpleName}: ${e.message}")
            Log.e(TAG, "startForeground failed: ${e.message}", e)
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent?.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent?.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode == 0 || data == null) {
            LocalHostManager.setError("missing projection token")
            Log.e(TAG, "missing projection token; stopping")
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection: MediaProjection? = mpm.getMediaProjection(resultCode, data)
            if (projection == null) {
                LocalHostManager.setError("getMediaProjection returned null")
                Log.e(TAG, "getMediaProjection returned null")
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }
            val port = LocalHostManager.start(applicationContext, projection)
            if (port <= 0) {
                Log.e(TAG, "LocalHostManager.start failed: ${LocalHostManager.getLastError()}")
                stopForegroundCompat()
                stopSelf()
            }
        } catch (e: Exception) {
            LocalHostManager.setError("${e.javaClass.simpleName}: ${e.message}")
            Log.e(TAG, "onStartCommand failed: ${e.message}", e)
            stopForegroundCompat()
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startForegroundInternal() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Local Screen Share",
                NotificationManager.IMPORTANCE_LOW,
            )
            manager.createNotificationChannel(channel)
        }
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
            .setContentTitle("Sharing screen")
            .setContentText("This phone is being shared on the local network.")
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    override fun onDestroy() {
        LocalHostManager.stop()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "ScreenShareService"
        private const val CHANNEL_ID = "local_screen_share"
        private const val NOTIFICATION_ID = 991
        const val ACTION_STOP = "com.example.controller_phone.STOP_SCREEN_SHARE"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
    }
}
