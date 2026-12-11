package com.ps3k

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager

/**
 * Сколько PPU-модулей компилировать одновременно, пока телефоном пользуются.
 *
 * Фоновая сборка кэша не должна ни тормозить YouTube, ни быть убитой системой за память, ни греть
 * телефон в кармане. Ориентир по памяти: тяжёлое приложение (браузер, видео) съедает доступную
 * память, и это видно сразу, без особого разрешения на слежение за приложениями.
 *
 *  - экран выключен: до [Input.maxWorkers] потоков, если памяти хватает;
 *  - экран включён, памяти много (мессенджер, мелочи): 2 потока;
 *  - экран включён, памяти мало (видео, браузер): 1 поток;
 *  - критически мало памяти, сильный нагрев или почти сел аккумулятор: пауза.
 *
 * Модуль, который уже компилируется, не прерывается: смена вступает в силу по мере их завершения.
 */
object CompileThrottle {
    data class Input(
        val screenOn: Boolean,
        val availMb: Long,
        val lowMemory: Boolean,
        /** PowerManager.THERMAL_STATUS_*: 0 нет, 1 лёгкий, 2 умеренный, 3 сильный и выше. */
        val thermal: Int,
        val batteryPct: Int,
        val charging: Boolean,
        val maxWorkers: Int = 3,
    )

    data class Decision(val allowed: Int, val paused: Boolean, val reason: String)

    /** Чистое решение по замеру, без состояния: проверяется на JVM. */
    fun decide(i: Input): Decision {
        if (i.lowMemory || i.availMb < 700) return Decision(1, true, "мало памяти")
        if (i.thermal >= 3) return Decision(1, true, "телефон перегрет")
        if (i.batteryPct in 0..14 && !i.charging) return Decision(1, true, "низкий заряд")
        if (i.thermal == 2) return Decision(1, false, "телефон тёплый")

        val workers = if (!i.screenOn) {
            when {
                i.availMb >= 1400 -> i.maxWorkers
                i.availMb >= 1000 -> 2
                else -> 1
            }
        } else {
            if (i.availMb >= 2200) 2 else 1
        }
        return Decision(workers.coerceIn(1, i.maxWorkers), false, if (i.screenOn) "экран включён" else "экран выключен")
    }

    /**
     * Сглаживание: снижение применяется сразу (память кончается быстро), повышение только после
     * нескольких одинаковых замеров подряд, чтобы число потоков не прыгало туда-сюда.
     */
    class Governor(private val raiseAfter: Int = 3) {
        private var current: Decision? = null
        private var candidate: Decision? = null
        private var streak = 0

        fun next(input: Input): Decision {
            val wanted = decide(input)
            val now = current
            if (now == null || isLower(wanted, now)) {
                current = wanted
                candidate = null
                streak = 0
                return wanted
            }
            if (wanted.allowed == now.allowed && wanted.paused == now.paused) {
                candidate = null
                streak = 0
                return now.copy(reason = wanted.reason)
            }
            if (candidate?.allowed == wanted.allowed && candidate?.paused == wanted.paused) streak++ else {
                candidate = wanted
                streak = 1
            }
            if (streak >= raiseAfter) {
                current = wanted
                candidate = null
                streak = 0
                return wanted
            }
            return now
        }

        private fun isLower(a: Decision, b: Decision): Boolean =
            (a.paused && !b.paused) || (a.paused == b.paused && !a.paused && a.allowed < b.allowed)
    }

    /** Замер телефона сейчас. */
    fun sample(context: Context, maxWorkers: Int = 3): Input {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= 29) pm.currentThermalStatus else 0
        val battery: Intent? = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        return Input(
            screenOn = pm.isInteractive,
            availMb = mem.availMem shr 20,
            lowMemory = mem.lowMemory,
            thermal = thermal,
            batteryPct = if (level >= 0 && scale > 0) level * 100 / scale else -1,
            charging = charging,
            maxWorkers = maxWorkers,
        )
    }
}
