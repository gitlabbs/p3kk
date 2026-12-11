// SPDX-License-Identifier: GPL-3.0+
package com.ps3k.extensions

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ps3k.R

/**
 * Keeps the process alive while an extension reports a long job (downloads and the like) and
 * shows its progress. It does no work itself: the extension keeps its own queue.
 */
class ExtensionService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE) {
            ExtensionManager.pauseRequested()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "PS3K"
        val text = intent?.getStringExtra(EXTRA_TEXT) ?: ""
        val pct = intent?.getIntExtra(EXTRA_PCT, -1) ?: -1
        val pausable = intent?.getBooleanExtra(EXTRA_PAUSABLE, false) ?: false
        ensureChannels(this)
        runCatching {
            startForeground(NOTIFICATION_ID, build(this, title, text, true, pct, pausable), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure { stopSelf() }
        running = true
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ps3k-ext"
        private const val DONE_CHANNEL = "ps3k-ext-done"
        private const val NOTIFICATION_ID = 7301
        private const val DONE_ID = 7302
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_TEXT = "text"
        private const val EXTRA_PCT = "pct"
        private const val EXTRA_PAUSABLE = "pausable"
        private const val ACTION_PAUSE = "com.ps3k.extensions.PAUSE"

        @Volatile private var running = false

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Задачи расширений", NotificationManager.IMPORTANCE_LOW))
            if (nm.getNotificationChannel(DONE_CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Задача завершена", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun build(context: Context, title: String, text: String, ongoing: Boolean, pct: Int, pausable: Boolean): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent())
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, if (ongoing) CHANNEL else DONE_CHANNEL)
                .setSmallIcon(R.drawable.ic_ps3k_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setAutoCancel(!ongoing)
                .apply {
                    if (ongoing) {
                        if (pct in 0..100) setProgress(100, pct, false) else setProgress(0, 0, true)
                        if (pausable) addAction(
                            0, "Пауза",
                            PendingIntent.getService(
                                context, 1,
                                Intent(context, ExtensionService::class.java).setAction(ACTION_PAUSE),
                                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                            ),
                        )
                    }
                }
                .build()
        }

        fun show(context: Context, title: String, text: String, pct: Int, pausable: Boolean) {
            val app = context.applicationContext
            ensureChannels(app)
            if (running) {
                runCatching {
                    app.getSystemService(NotificationManager::class.java)
                        .notify(NOTIFICATION_ID, build(app, title, text, true, pct, pausable))
                }
            } else {
                runCatching {
                    ContextCompat.startForegroundService(
                        app,
                        Intent(app, ExtensionService::class.java)
                            .putExtra(EXTRA_TITLE, title).putExtra(EXTRA_TEXT, text)
                            .putExtra(EXTRA_PCT, pct).putExtra(EXTRA_PAUSABLE, pausable),
                    )
                }
            }
        }

        fun notifyDone(context: Context, title: String, text: String, key: Int) {
            val app = context.applicationContext
            ensureChannels(app)
            runCatching {
                app.getSystemService(NotificationManager::class.java)
                    .notify(7400 + (key and 0xFFF), build(app, title, text, false, -1, false))
            }
        }

        fun finish(context: Context, title: String, doneText: String?) {
            val app = context.applicationContext
            if (running) app.stopService(Intent(app, ExtensionService::class.java))
            if (doneText != null) {
                ensureChannels(app)
                runCatching {
                    app.getSystemService(NotificationManager::class.java)
                        .notify(DONE_ID, build(app, title, doneText, false, -1, false))
                }
            }
        }
    }
}
