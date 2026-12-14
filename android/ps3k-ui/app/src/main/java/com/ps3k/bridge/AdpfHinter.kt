package com.ps3k.bridge

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.ps3k.bridge.core.PS3K

/**
 * Drives Android's PerformanceHintManager from the emulator's own frame timing.
 *
 * The point is to tell the scheduler what deadline we are actually trying to hit and how much
 * CPU the last frame really needed. Without a reported *period* the platform assumes a 60fps
 * target, so a 30fps-locked game looks permanently late and the governor boosts clocks for
 * nothing -- more heat, worse sustained performance, no extra frames.
 *
 * The session is created against the RSX thread's OS tid, because that is the thread whose
 * deadline actually matters; the tid is re-read each tick so a restart (which spawns a new RSX
 * thread) re-targets instead of hinting for a dead thread.
 *
 * API 31+. Below that this is inert, which is correct -- the API does not exist.
 */
object AdpfHinter {
    private var job: Job? = null
    private var session: PerformanceHintManager.Session? = null
    private var sessionTid: Int = 0

    private const val TICK_MS = 250L

    fun setEnabled(context: Context, enabled: Boolean) {
        if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            stop()
            return
        }

        if (job != null) return

        val manager = runCatching {
            context.getSystemService(PerformanceHintManager::class.java)
        }.getOrNull() ?: return

        job = CoroutineScope(Dispatchers.Default).launch {
            while (isActive) {
                runCatching { tick(manager) }
                delay(TICK_MS)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        runCatching { session?.close() }
        session = null
        sessionTid = 0
    }

    // Boost mode. The log of build 22 shows the six SPU threads runnable 90% of the time but
    // scheduled 50%: the limit is fast-core capacity, and a hint session on the RSX thread alone
    // (the old behaviour) asks the OS for nothing for them. So the session now covers every
    // emulation thread that matters (rsx::thread, the PPU threads, SPU[..]) and states a target
    // far below what a frame needs. The platform reads "always late" and raises clocks and keeps
    // the threads on the fast cores, which is the point; it costs heat, so the hint is dropped
    // when the game is paused (setEnabled(false) / stop()).
    private const val TARGET_NS = 8_000_000L
    private val names = HashMap<Int, Boolean>()

    private fun wantedTids(): IntArray {
        val dir = java.io.File("/proc/self/task").listFiles() ?: return IntArray(0)
        val out = ArrayList<Int>()
        val alive = HashSet<Int>()
        for (f in dir) {
            val tid = f.name.toIntOrNull() ?: continue
            alive.add(tid)
            val want = names.getOrPut(tid) {
                val comm = runCatching { java.io.File(f, "comm").readText().trim() }.getOrDefault("")
                comm.startsWith("PPU[") || comm.startsWith("SPU[") || comm == "rsx::thread"
            }
            if (want) out.add(tid)
        }
        names.keys.retainAll(alive)
        out.sort()
        return out.take(MAX_TIDS).toIntArray()
    }

    private const val MAX_TIDS = 12
    private var sessionTids: IntArray = IntArray(0)
    private var nextTryMs = 0L
    private var diagLogged = false
    private val niced = HashSet<Int>()

    private fun log(msg: String) = com.ps3k.log.Ps3kLog.i("Adpf", msg)

    /** One attempt; the exception text matters: build 24 only said "not created". */
    private fun tryCreate(manager: PerformanceHintManager, tids: IntArray, targetNs: Long): PerformanceHintManager.Session? =
        try {
            manager.createHintSession(tids, targetNs)
        } catch (e: Throwable) {
            log("createHintSession(${tids.size} потоков, ${targetNs / 1000} мкс): исключение ${e.javaClass.simpleName}: ${e.message}")
            null
        }

    private fun tick(manager: PerformanceHintManager) {
        // Wait for the game: the RSX thread exists only while one is running.
        if (PS3K.instance.getRsxThreadTid() == 0) return

        val tids = wantedTids()
        if (tids.isEmpty()) return

        // Thread priority is a second lever that does not depend on the hint service: the OS
        // keeps nice -8 threads ahead of the rest on the run queue. Logged with the read-back,
        // because an app may not be allowed to lower nice at all.
        for (tid in tids) {
            if (niced.add(tid)) {
                runCatching { android.os.Process.setThreadPriority(tid, -8) }
                if (niced.size <= 3 || niced.size == tids.size) {
                    log("приоритет tid $tid: запрошено -8, получено ${runCatching { android.os.Process.getThreadPriority(tid) }.getOrDefault(99)}")
                }
            }
        }

        val now = android.os.SystemClock.elapsedRealtime()
        if (session == null && now < nextTryMs) return

        if (!diagLogged) {
            diagLogged = true
            log("SDK ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL}, preferredUpdateRate=${runCatching { manager.preferredUpdateRateNanos }.getOrDefault(-1L)} нс")
        }

        if (session == null || !tids.contentEquals(sessionTids)) {
            runCatching { session?.close() }
            // All threads first, then the RSX thread alone with a 60 fps target: which of the three
            // the firmware accepts is itself worth knowing.
            val rsx = PS3K.instance.getRsxThreadTid()
            var s = tryCreate(manager, tids, TARGET_NS)
            var how = "все ${tids.size} потоков"
            if (s == null) { s = tryCreate(manager, intArrayOf(rsx), 16_666_666L); how = "только RSX" }
            session = s
            sessionTids = tids
            log("сессия подсказок: ${if (s != null) "создана ($how)" else "НЕ создана"}")
            if (s == null) {
                nextTryMs = now + 15_000L
                return
            }
            if (Build.VERSION.SDK_INT >= 35) {
                runCatching { s.setPreferPowerEfficiency(false) }
            }
        }

        // Report twice the target every tick: the OS keeps boosting while we are "late".
        runCatching { session?.reportActualWorkDuration(TARGET_NS * 2) }
    }
}
