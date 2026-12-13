package com.ps3k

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
import com.ps3k.bridge.core.PS3K
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Помощники фоновой подготовки игры (оптимизация батареи, флаг готовности). */
object BackgroundCompile {
    /** Включена ли для приложения оптимизация батареи (тогда Samsung может усыпить фоновую подготовку). */
    fun batteryRestricted(context: Context): Boolean = runCatching {
        val pm = context.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        pm.isIgnoringBatteryOptimizations(context.packageName).not()
    }.getOrDefault(false)

    /** Открывает системный список приложений без ограничений батареи (разрешение в манифесте не нужно). */
    fun openBatterySettings(context: Context) {
        runCatching {
            context.startActivity(
                Intent(android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    /**
     * Игра готова, пока приложение свёрнуто: кадры в фоне не рисуются (поверхности нет), поэтому о
     * конце подготовки сообщает слежение в активности по состоянию компиляции ядра.
     */
    @Volatile var gameReady = false
}

/**
 * Держит процесс живым, пока игра компилирует кэш при первом запуске (PPU-модули, шейдеры), и
 * показывает ход в уведомлении. Можно свернуть приложение и заняться другим: по окончании придёт
 * уведомление «Игра готова». Сама ничего не компилирует: компиляцию ведёт ядро, служба только
 * опрашивает его состояние.
 */
class CompileService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE) ?: "игра"
        ensureChannels(this)
        runCatching {
            startForeground(ONGOING_ID, build(this, title, "Подготовка…", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure { stopSelf(); return START_NOT_STICKY }

        com.ps3k.log.Ps3kLog.i("Prep", "служба подготовки запущена: $title")
        job?.cancel()
        BackgroundCompile.gameReady = false
        job = scope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            var idle = 0
            while (true) {
                delay(2000)
                val frames = runCatching { PS3K.instance.getBootFrames() }.getOrDefault(0)
                if (frames >= 5 || BackgroundCompile.gameReady) {
                    com.ps3k.log.Ps3kLog.i("Prep", "игра готова (frames=$frames, gameReady=${BackgroundCompile.gameReady})")
                    nm.notify(DONE_ID, build(this@CompileService, title, "Игра готова — можно играть", -1, ongoing = false))
                    break
                }
                val state = runCatching { PS3K.instance.getPlayCompileState() }.getOrDefault(0)
                val done = (state and 0xffff) - 1
                val total = (state ushr 16) and 0x7fff
                // игру закрыли, не дождавшись: службе нечего держать
                if (com.ps3k.runtime.MainActivityRuntime.eState.value == EmuState.STOPPED && ++idle > 15) break
                if (com.ps3k.runtime.MainActivityRuntime.eState.value != EmuState.STOPPED) idle = 0
                val text = if (total > 0) "Компиляция модулей: $done из $total" else "Сборка кэша…"
                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else -1
                runCatching { nm.notify(ONGOING_ID, build(this@CompileService, title, text, pct)) }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "ps3k-compile"
        private const val DONE_CHANNEL = "ps3k-compile-done"
        private const val ONGOING_ID = 7501
        private const val DONE_ID = 7502
        private const val EXTRA_TITLE = "title"

        private fun ensureChannels(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Подготовка игры", NotificationManager.IMPORTANCE_LOW))
            if (nm.getNotificationChannel(DONE_CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(DONE_CHANNEL, "Игра готова", NotificationManager.IMPORTANCE_DEFAULT))
        }

        private fun build(context: Context, title: String, text: String, pct: Int, ongoing: Boolean = true): Notification {
            val open = PendingIntent.getActivity(
                context, 0,
                (context.packageManager.getLaunchIntentForPackage(context.packageName) ?: Intent())
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            return NotificationCompat.Builder(context, if (ongoing) CHANNEL else DONE_CHANNEL)
                .setSmallIcon(R.drawable.ic_ps3k_notification)
                .setContentTitle("PS3K · $title")
                .setContentText(text)
                .setContentIntent(open)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setAutoCancel(!ongoing)
                .apply {
                    if (ongoing) {
                        if (pct in 0..100) setProgress(100, pct, false) else setProgress(0, 0, true)
                    }
                }
                .build()
        }

        /** Запускает слежение за компиляцией игры; повторный вызов перезапускает его. */
        fun start(context: Context, title: String) {
            val app = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(app, Intent(app, CompileService::class.java).putExtra(EXTRA_TITLE, title))
            }
        }
    }
}
