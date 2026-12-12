package com.ps3k.p3ls

import com.ps3k.log.Ps3kLog

/**
 * Owner of the one local server. Off by default and not reachable from any screen yet: the switch
 * that would call [start] is a later stage. Safe to call from any thread.
 */
object P3ls {
    @Volatile private var server: P3lsServer? = null

    /** The port to hand the core as `RPCN Host = 127.0.0.1:<port>`, or -1 when not running. */
    val port: Int get() = server?.port ?: -1

    @Synchronized
    fun start(): Int {
        server?.let { return it.port }
        val s = P3lsServer(P3lsTls.context()) { Ps3kLog.i("P3LS", it) }
        val p = s.start(0)
        server = s
        return p
    }

    @Synchronized
    fun stop() {
        server?.stop()
        server = null
    }
}
