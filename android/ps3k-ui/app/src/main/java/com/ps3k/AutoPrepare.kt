package com.ps3k

import android.content.Context
import com.ps3k.bridge.core.PS3K
import com.ps3k.data.library.LibraryInvalidations
import com.ps3k.data.library.ParamSfo
import com.ps3k.runtime.MainActivityRuntime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * Подготовка игр сразу после установки, без нажатия «Подготовить игру».
 *
 * Без неё первый запуск тяжёлой игры собирает кэш PPU/SPU на глазах у человека (DOA5 Last Round:
 * около 18 минут при первом старте). Здесь то же самое делает фоновая служба ([CompileService],
 * режим «только кэш»), как только игра появилась в памяти эмулятора: из магазина, из установщика
 * пакетов или после обновления игры.
 *
 * Правила:
 *  - по одной игре за раз, пока идёт подготовка, запуск игры заблокирован ([BackgroundCompile.active]);
 *  - ничего не делаем, пока запущена игра (компиляция посреди игры обрывает её);
 *  - нагрев, заряд и память решает [CompileThrottle] внутри службы (пауза, число потоков);
 *  - готовая подготовка запоминается по размеру и дате EBOOT: обновление игры меняет EBOOT и
 *    подготовка повторяется; неудача не повторяется до следующей смены EBOOT или запуска приложения.
 */
object AutoPrepare {
    private const val PREFS = "ps3k_autoprepare"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INFLIGHT = "inflight"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false

    /** Серийные номера, чья подготовка не удалась в этом запуске приложения (повторять в нём не надо). */
    private val failedThisRun = HashSet<String>()

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun enabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, value).apply()
        if (value) scope.launch { runQueue(context.applicationContext) }
    }

    /** Подписывается на изменения библиотеки (установка, удаление). Вызывается один раз при старте приложения. */
    fun start(context: Context) {
        if (started) return
        started = true
        val app = context.applicationContext
        // Предыдущий запуск оборвался посреди автоподготовки (падение, убийство процесса): выключаем её
        // и больше сами не стартуем, пока человек не включит снова. Иначе падение повторялось бы
        // на каждом запуске приложения через 30 секунд после старта.
        val p = prefs(app)
        p.getString(KEY_INFLIGHT, null)?.let { serial ->
            p.edit().remove(KEY_INFLIGHT).putBoolean(KEY_ENABLED, false).commit()
            com.ps3k.log.Ps3kLog.w("AutoPrepare", "прошлый запуск оборвался при подготовке $serial: автоподготовка выключена")
        }
        scope.launch {
            // Не мешаем запуску приложения: первая проверка через полминуты.
            delay(30_000)
            LibraryInvalidations.count.collect { runQueue(app) }
        }
    }

    /** Подпись EBOOT: после обновления игры она меняется, и кэш нужен заново. */
    private fun signature(eboot: File): String = "${eboot.length()}:${eboot.lastModified()}"

    private fun installedGames(): List<Pair<String, File>> {
        val root = File(PS3K.rootDirectory, "config/dev_hdd0/game")
        val dirs = runCatching { root.listFiles() }.getOrNull() ?: return emptyList()
        return dirs.filter { it.isDirectory }
            .mapNotNull { dir -> File(dir, "USRDIR/EBOOT.BIN").takeIf { it.isFile }?.let { dir.name to it } }
    }

    private fun titleOf(serial: String, eboot: File): String {
        val sfo = File(eboot.parentFile?.parentFile, "PARAM.SFO")
        return runCatching { ParamSfo.string(sfo, "TITLE") }.getOrNull()?.takeIf { it.isNotBlank() } ?: serial
    }

    private fun gameRunning(): Boolean {
        val s = MainActivityRuntime.eState.value
        return s == EmuState.RUNNING || s == EmuState.PAUSED
    }

    /** Не запускаем службу, если она тут же встала бы на паузу: перегрев или низкий заряд без зарядки. */
    private fun deviceBusy(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
        val thermal = if (android.os.Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus ?: 0 else 0
        if (thermal >= android.os.PowerManager.THERMAL_STATUS_SEVERE) return true
        val intent = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = intent?.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING || status == android.os.BatteryManager.BATTERY_STATUS_FULL
        val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
        return pct in 0..14 && !charging
    }

    private suspend fun runQueue(context: Context) {
        if (!enabled(context)) return
        val prefs = prefs(context)
        for ((serial, eboot) in installedGames()) {
            if (!enabled(context)) return
            val sig = signature(eboot)
            if (prefs.getString("done_$serial", null) == sig) continue
            if (serial in failedThisRun) continue

            // Ждём, пока можно: ни другой подготовки, ни запущенной игры.
            while (BackgroundCompile.active.value != null || gameRunning() || deviceBusy(context)) {
                delay(10_000)
                if (!enabled(context)) return
            }

            val title = titleOf(serial, eboot)
            val result = CompletableDeferred<Boolean>()
            BackgroundCompile.finishedHook = { path, ok -> if (path == eboot.path) result.complete(ok) }
            try {
                prefs.edit().putString(KEY_INFLIGHT, serial).commit()
                CompileService.startCompileOnly(context, title, eboot.path)
                // Служба не поднялась (запрет фонового запуска и т.п.): не ждём вечно.
                val begun = withTimeoutOrNull(60_000) {
                    while (BackgroundCompile.active.value == null && !result.isCompleted) delay(500)
                    true
                }
                if (begun == null) {
                    failedThisRun += serial
                    continue
                }
                val ok = result.await()
                if (ok) prefs.edit().putString("done_$serial", sig).apply() else failedThisRun += serial
            } finally {
                BackgroundCompile.finishedHook = null
                prefs.edit().remove(KEY_INFLIGHT).commit()
            }
        }
    }
}
