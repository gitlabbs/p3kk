package com.ps3k.p3ls

import android.content.Context
import com.ps3k.bridge.core.PS3K
import com.ps3k.log.Ps3kLog
import java.io.File

/**
 * Owner of the one local server and of the «Режим сети» switch. Off by default. When on, the next
 * game start brings the server up on loopback, points the core's RPCN client at it (rpcn.yml) and
 * sets the PSN status to RPCN; real RPCN stays unreachable. Safe to call from any thread.
 */
object P3ls {
    private const val PREFS = "ps3k_p3ls"
    private const val KEY = "enabled"

    @Volatile private var server: P3lsServer? = null
    @Volatile private var udp: P3lsUdp? = null
    @Volatile private var wanted = false

    /** The port to hand the core as `RPCN Host = 127.0.0.1:<port>`, or -1 when not running. */
    val port: Int get() = server?.port ?: -1

    fun init(context: Context) {
        wanted = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)
    }

    fun enabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, false)

    fun setEnabled(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, value).apply()
        wanted = value
        if (!value) stop()
    }

    /**
     * Called while the core's settings are written. Returns true when the core should use PSN status
     * RPCN because the local server is up and rpcn.yml points at it; false leaves the status as it was.
     */
    fun prepareForGame(): Boolean {
        if (!wanted) return false
        return runCatching {
            val p = start()
            writeRpcnConfig(p)
            true
        }.getOrElse { Ps3kLog.i("P3LS", "не запустился: ${it.message}"); false }
    }

    private fun writeRpcnConfig(port: Int) {
        val f = File(PS3K.rootDirectory + "config/rpcn.yml")
        f.parentFile?.mkdirs()
        // Только то, что нужно клиенту: локальный адрес и вымышленный вход. Настоящих учётных данных тут нет.
        f.writeText(
            "Version: 2\nHost: 127.0.0.1:$port\nNPID: player\nPassword: p3ls\nToken: p3ls\n",
        )
    }

    @Synchronized
    fun start(): Int {
        server?.let { return it.port }
        val tus = P3lsTus(File(PS3K.rootDirectory + "config/p3ls/tus.bin"))
        val s = P3lsServer(P3lsTls.context(), tus, P3lsScores(File(PS3K.rootDirectory + "config/p3ls/scores.bin"))) { Ps3kLog.i("P3LS", it) }
        val p = s.start(0)
        server = s
        udp = P3lsUdp { Ps3kLog.i("P3LS", it) }.also { it.start() }
        return p
    }

    @Synchronized
    fun stop() {
        server?.stop()
        server = null
        udp?.stop()
        udp = null
    }
}
