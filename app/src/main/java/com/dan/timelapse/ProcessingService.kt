package com.dan.timelapse

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the process alive (foreground service) while frames are processed.
 * The processing itself still runs in the app, this service only shows the notification.
 */
class ProcessingService : Service() {
    companion object {
        private const val CHANNEL_ID = "processing"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_MESSAGE = "message"
        private const val TAG = "ProcessingService"

        fun start(context: Context, message: String) {
            try {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, ProcessingService::class.java).putExtra(EXTRA_MESSAGE, message)
                ) ?: throw IllegalStateException("Processing service not found")
            } catch (e: SecurityException) {
                reportStartFailure(context, e)
            } catch (e: IllegalStateException) {
                reportStartFailure(context, e)
            }
        }

        private fun reportStartFailure(context: Context, error: Exception) {
            Log.e(TAG, "Failed to start foreground processing service", error)
            Toast.makeText(context, R.string.processing_service_failed, Toast.LENGTH_LONG).show()
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, ProcessingService::class.java))
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val message = intent?.getStringExtra(EXTRA_MESSAGE) ?: getString(R.string.app_name)
        val serviceType = if (Build.VERSION.SDK_INT >= 35)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
        else
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC

        try {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, buildNotification(message), serviceType)
        } catch (e: SecurityException) {
            reportStartFailure(this, e)
            stopSelf()
        } catch (e: IllegalStateException) {
            reportStartFailure(this, e)
            stopSelf()
        } catch (e: IllegalArgumentException) {
            reportStartFailure(this, e)
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun buildNotification(message: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.processing_channel), NotificationManager.IMPORTANCE_LOW)
        )

        val openApp = android.app.PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            android.app.PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(message)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(0, 0, true)
            .setContentIntent(openApp)
            .build()
    }
}
