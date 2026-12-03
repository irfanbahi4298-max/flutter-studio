package com.example.core

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.MainActivity
import com.example.R

class IdeExecutionService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): IdeExecutionService = this@IdeExecutionService
    }

    private val binder = LocalBinder()
    private var activeTaskTitle: String = "IDE Engine Ready"

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        promoteToForeground()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_UPDATE_TASK) {
            activeTaskTitle = intent.getStringExtra(EXTRA_TASK_TITLE) ?: activeTaskTitle
        }

        // Always promote to foreground before stopping or returning so startForegroundService()
        // contracts on Android 8-16 are always satisfied without ForegroundServiceDidNotStartInTimeException.
        promoteToForeground()

        if (intent?.action == ACTION_STOP || pendingStop) {
            pendingStop = false
            isForegroundStarted = false
            try {
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            } catch (_: Throwable) {
            }
            stopSelf()
            return START_NOT_STICKY
        }

        return START_STICKY
    }

    override fun onDestroy() {
        isForegroundStarted = false
        pendingStop = false
        super.onDestroy()
    }

    fun updateTaskNotification(title: String) {
        try {
            activeTaskTitle = title
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            manager.notify(NOTIFICATION_ID, buildNotification(title))
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to update foreground notification", t)
        }
    }

    private fun promoteToForeground() {
        try {
            createNotificationChannel()
            val notification = buildNotification(activeTaskTitle)
            val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            } else {
                0
            }
            try {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)
                isForegroundStarted = true
            } catch (t: Throwable) {
                Log.w(TAG, "Typed startForeground failed; retrying untyped startForeground", t)
                startForeground(NOTIFICATION_ID, notification)
                isForegroundStarted = true
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to promote IdeExecutionService to foreground", t)
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(statusText)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createNotificationChannel() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Flutter Studio Background Engine",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Keeps SDK downloads, Flutter builds, and live run sessions active."
                }
                val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                manager?.createNotificationChannel(channel)
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to create notification channel", t)
        }
    }

    companion object {
        private const val TAG = "IdeExecutionService"
        private const val CHANNEL_ID = "flutter_studio_execution"
        private const val NOTIFICATION_ID = 4096
        const val ACTION_UPDATE_TASK = "com.example.core.ACTION_UPDATE_TASK"
        const val ACTION_STOP = "com.example.core.ACTION_STOP"
        const val EXTRA_TASK_TITLE = "extra_task_title"

        @Volatile
        private var isForegroundStarted: Boolean = false

        @Volatile
        private var pendingStop: Boolean = false

        fun startOrUpdate(context: Context, taskTitle: String) {
            val appContext = context.applicationContext
            pendingStop = false
            val intent = Intent(appContext, IdeExecutionService::class.java).apply {
                action = ACTION_UPDATE_TASK
                putExtra(EXTRA_TASK_TITLE, taskTitle)
            }
            try {
                // Use startService when app is in foreground (onStartCommand immediately calls startForeground)
                // to avoid Android's async startForegroundService watchdog race on rapid finish/error.
                appContext.startService(intent)
            } catch (e: IllegalStateException) {
                // App is backgrounded on Android 8+: promote via startForegroundService safely
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        appContext.startForegroundService(intent)
                    }
                } catch (fgEx: ForegroundServiceStartNotAllowedException) {
                    Log.w(TAG, "Foreground service start blocked by OS policy; continuing task in coroutine", fgEx)
                } catch (secEx: SecurityException) {
                    Log.w(TAG, "Foreground service permission denied; continuing task in coroutine", secEx)
                } catch (t: Throwable) {
                    Log.w(TAG, "Foreground service fallback failed; continuing task in coroutine", t)
                }
            } catch (e: SecurityException) {
                Log.w(TAG, "Service permission denied; continuing task in coroutine", e)
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected error starting IdeExecutionService", t)
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            pendingStop = true
            if (!isForegroundStarted) {
                return
            }
            try {
                val stopIntent = Intent(appContext, IdeExecutionService::class.java).apply {
                    action = ACTION_STOP
                }
                appContext.startService(stopIntent)
            } catch (_: IllegalStateException) {
                try {
                    appContext.stopService(Intent(appContext, IdeExecutionService::class.java))
                } catch (_: Throwable) {
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Failed to stop IdeExecutionService cleanly", t)
            }
        }
    }
}
