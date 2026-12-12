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
import androidx.compose.runtime.mutableStateOf
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.ps3k.bridge.core.PS3K
import com.ps3k.bridge.core.ProgressRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Название игры, чей кэш собирается в фоне (без запуска игры); null, когда ничего не собирается. */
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

    val active = mutableStateOf<String?>(null)

    /** Вызывается по окончании подготовки без запуска игры: (путь к EBOOT, успешно ли). Ставит [AutoPrepare]. */
    @Volatile var finishedHook: ((String, Boolean) -> Unit)? = null

    /** Путь к EBOOT.BIN установленной игры во внутреннем хранилище; null для образа или content://. */
    fun ebootFor(game: GameInfo): String? {
        val path = game.uri.path ?: return null
        if (game.uri.scheme != null && game.uri.scheme != "file") return null
        val f = java.io.File(path)
        return when {
            f.isFile && f.name.equals("EBOOT.BIN", ignoreCase = true) -> f.path
            f.isDirectory -> listOf("PS3_GAME/USRDIR/EBOOT.BIN", "USRDIR/EBOOT.BIN")
                .map { java.io.File(f, it) }.firstOrNull { it.isFile }?.path
            else -> null
        }
    }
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
        val eboot = intent?.getStringExtra(EXTRA_EBOOT)
        ensureChannels(this)
        runCatching {
            startForeground(ONGOING_ID, build(this, title, "Подготовка…", -1), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        }.onFailure { stopSelf(); return START_NOT_STICKY }

        job?.cancel()
        if (eboot != null) {
            job = scope.launch { runCompileOnly(title, eboot) }
            return START_NOT_STICKY
        }
        job = scope.launch {
            val nm = getSystemService(NotificationManager::class.java)
            var idle = 0
            while (true) {
                delay(2000)
                val frames = runCatching { PS3K.instance.getBootFrames() }.getOrDefault(0)
                if (frames >= 5) {
                    nm.notify(DONE_ID, build(this@CompileService, title, "Игра готова — можно играть", -1, ongoing = false))
                    break
                }
                val state = runCatching { PS3K.instance.getPlayCompileState() }.getOrDefault(0)
                val done = (state and 0xffff) - 1
                val total = (state ushr 16) and 0x7fff
                // игру закрыли, не дождавшись: службе нечего держать
                if (state == 0 && frames == 0 && ++idle > 90) break
                if (state != 0) idle = 0
                val text = if (total > 0) "Компиляция модулей: $done из $total" else "Сборка кэша…"
                val pct = if (total > 0) (done * 100 / total).coerceIn(0, 100) else -1
                runCatching { nm.notify(ONGOING_ID, build(this@CompileService, title, text, pct)) }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /**
     * Сборка кэша без запуска игры. Ядро ведёт её само (очередь компиляции), служба держит процесс,
     * показывает ход и раз в 2 секунды подстраивает число потоков под телефон ([CompileThrottle]),
     * чтобы фон не мешал тому, чем занят человек. Игру на это время запускать нельзя: запуск
     * посреди компиляции обрывает её, поэтому библиотека ждёт [BackgroundCompile.active].
     */
    private suspend fun runCompileOnly(title: String, eboot: String) {
        val nm = getSystemService(NotificationManager::class.java)
        val fileRe = Regex("""file (\d+) of (\d+)""")
        val secondsRe = Regex("""\((\d+)s remaining\)""")
        // Written on the main thread by the progress callback, read here.
        class Run { @Volatile var finished = false; @Volatile var failed: String? = null; @Volatile var file = 0; @Volatile var total = 0; @Volatile var seconds = -1 }
        val st = Run()

        BackgroundCompile.active.value = title
        var succeeded = false
        try {
            val id = ProgressRepository.create(applicationContext, "Подготовка $title", silent = true) { u ->
                val msg = u.message
                if (msg != null) {
                    fileRe.find(msg)?.groupValues?.let { st.file = it[1].toIntOrNull() ?: st.file; st.total = it[2].toIntOrNull() ?: st.total }
                    secondsRe.find(msg)?.groupValues?.get(1)?.toIntOrNull()?.let { st.seconds = it }
                }
                if (u.isFailed()) st.failed = u.message ?: "ошибка"
                if (u.isFinished()) st.finished = true
            }
            val queued = runCatching { PS3K.instance.compileGame(eboot, id) }.getOrDefault(false)
            if (!queued) {
                nm.notify(DONE_ID, build(this, title, "Не удалось начать подготовку", -1, ongoing = false))
                return
            }

            val governor = CompileThrottle.Governor()
            while (!st.finished) {
                val d = governor.next(CompileThrottle.sample(this))
                runCatching { PS3K.instance.setCompileWorkers(d.allowed, d.paused) }
                val file = st.file
                val total = st.total
                val head = when {
                    total > 0 -> "Модуль $file из $total" + if (st.seconds >= 0) ", осталось ~${(st.seconds + 59) / 60} мин" else ""
                    else -> "Анализ игры…"
                }
                val tail = if (d.paused) "пауза: ${d.reason}" else "${d.allowed} поток., ${d.reason}"
                val pct = if (total > 0) (file * 100 / total).coerceIn(0, 100) else -1
                runCatching { nm.notify(ONGOING_ID, build(this, title, "$head · $tail", pct)) }
                delay(2000)
            }
            runCatching { PS3K.instance.setCompileWorkers(0, false) }
            val err = st.failed
            succeeded = err == null
            nm.notify(
                DONE_ID,
                build(this, title, if (err == null) "Игра подготовлена — первый запуск будет быстрым" else "Подготовка прервана: $err", -1, ongoing = false),
            )
        } finally {
            runCatching { PS3K.instance.setCompileWorkers(0, false) }
            BackgroundCompile.active.value = null
            runCatching { BackgroundCompile.finishedHook?.invoke(eboot, succeeded) }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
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
        private const val EXTRA_EBOOT = "eboot"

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

        /** Собрать кэш игры в фоне, не запуская её. [eboot] см. [BackgroundCompile.ebootFor]. */
        fun startCompileOnly(context: Context, title: String, eboot: String) {
            val app = context.applicationContext
            runCatching {
                ContextCompat.startForegroundService(
                    app,
                    Intent(app, CompileService::class.java).putExtra(EXTRA_TITLE, title).putExtra(EXTRA_EBOOT, eboot),
                )
            }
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
