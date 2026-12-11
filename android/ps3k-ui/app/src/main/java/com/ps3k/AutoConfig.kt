package com.ps3k

import android.app.ActivityManager
import android.content.Context
import com.ps3k.config.ConfigStore
import com.ps3k.log.Ps3kLog

/**
 * One-time automatic tuning. Runs when the first-launch wizard ends and picks the PS3 core
 * settings that suit this phone, from what the phone reports: RAM, cores, SoC. After that the
 * profile belongs to the user; [reapply] is for the "pick again" button only.
 *
 * Levers are the ones that matter on a phone and are safe for every game:
 *  - parallel PPU LLVM compiles are bounded by RAM (each holds a whole module; too many run a
 *    small device out of memory during precompilation);
 *  - the multithreaded RSX thread stays off: with it on, a queued submit was never flushed by the
 *    offloader and the RSX thread spun forever in fence::wait_flush (freeze, seen in PS3 system apps);
 *  - resolution scale stays at native, MSAA off, shader mode async: the Exynos/Xclipse and
 *    Adreno drivers do not reward anything heavier.
 */
object AutoConfig {
    private const val KEY_LLVM4 = "llvmThreads4Done"
    private const val KEY_DONE = "autoConfigDone2" // v2: multithreaded RSX is off (queued submits stalled the RSX thread)

    data class Profile(val llvmThreads: Int, val ppuThreads: Int, val multithreadedRsx: Boolean, val tier: String)

    fun choose(context: Context): Profile {
        val ramMb = runCatching {
            val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val mi = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
            mi.totalMem / (1024 * 1024)
        }.getOrDefault(8192L)
        val cores = DeviceTier.coreCount()
        val llvm = when {
            ramMb >= 15_000 -> 4
            ramMb >= 11_000 -> 3
            ramMb >= 7_000 && cores >= 8 -> 4
            else -> 2
        }
        val tier = when {
            ramMb >= 11_000 && cores >= 8 -> "высокий"
            ramMb >= 7_000 && cores >= 8 -> "средний"
            else -> "базовый"
        }
        return Profile(llvmThreads = llvm, ppuThreads = 2, multithreadedRsx = false, tier = tier)
    }

    private fun apply(context: Context): Profile {
        val p = choose(context)
        val base = ConfigStore.loadGlobal()
        ConfigStore.saveGlobal(
            base.copy(
                ps3 = base.ps3.copy(
                    llvmThreads = p.llvmThreads,
                    ppuThreads = p.ppuThreads,
                    multithreadedRsx = p.multithreadedRsx,
                    resolutionScale = 100,
                    msaaMode = 0,
                    shaderMode = 1,
                ),
            ),
        )
        Ps3kLog.i("PS3K-Auto", "autoconfig: soc=${DeviceTier.socIdentity()} tier=${p.tier} llvmThreads=${p.llvmThreads} mtRsx=${p.multithreadedRsx}")
        return p
    }

    /** Called once when the setup wizard finishes. Does nothing on later calls. */
    fun runOnce(context: Context) {
        val prefs = com.ps3k.runtime.MainActivityRuntime.prefs
        // Один раз для уже настроенных установок: на 8 ядрах и ≥7 ГБ компиляция идёт на 4 потоках
        // (X2 + A710), а не на 2. Ползунок «Потоки LLVM» остаётся за пользователем.
        if (!prefs.getBoolean(KEY_LLVM4, false)) {
            prefs.edit().putBoolean(KEY_LLVM4, true).apply()
            runCatching {
                val am = context.getSystemService(ActivityManager::class.java)
                val ram = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem / (1024 * 1024)
                if (DeviceTier.coreCount() >= 8 && ram >= 7_000) {
                    val base = ConfigStore.loadGlobal()
                    if (base.ps3.llvmThreads in 1..3) {
                        ConfigStore.saveGlobal(base.copy(ps3 = base.ps3.copy(llvmThreads = 4)))
                        Ps3kLog.i("PS3K-Auto", "llvmThreads ${base.ps3.llvmThreads} -> 4")
                    }
                }
            }
        }
        if (prefs.getBoolean(KEY_DONE, false)) return
        runCatching { apply(context) }
            .onFailure { Ps3kLog.i("PS3K-Auto", "autoconfig failed: ${it.message}") }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
    }

    /** The user pressed "Подобрать заново". */
    fun reapply(context: Context): Profile = apply(context)
}
