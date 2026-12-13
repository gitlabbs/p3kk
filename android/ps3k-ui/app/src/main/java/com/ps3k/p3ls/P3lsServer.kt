package com.ps3k.p3ls

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket

/**
 * The local stand-in for an RPCN server: TLS on the loopback, one thread per client (there is one,
 * the core), answering through [P3lsHandlers]. The caller supplies the [SSLContext] so the same
 * class runs on a plain JVM in tests and on Android with a generated certificate. Nothing starts
 * until [start], and nothing outside the device can reach it: the socket is bound to 127.0.0.1.
 */
class P3lsServer(private val tls: SSLContext, private val tus: P3lsTus = P3lsTus(null), private val scores: P3lsScores = P3lsScores(null), private val log: (String) -> Unit = {}) {
    @Volatile private var server: ServerSocket? = null
    private val clients = CopyOnWriteArrayList<Socket>()

    /** Starts listening and returns the port (a free one when [port] is 0). */
    @Synchronized
    fun start(port: Int = 0): Int {
        server?.let { return it.localPort }
        val s = tls.serverSocketFactory.createServerSocket(port, 4, InetAddress.getByName("127.0.0.1")) as SSLServerSocket
        // wolfSSL in the core speaks TLS 1.2 only.
        s.enabledProtocols = s.supportedProtocols.filter { it == "TLSv1.2" }.toTypedArray().ifEmpty { s.enabledProtocols }
        server = s
        Thread({ acceptLoop(s) }, "p3ls-accept").apply { isDaemon = true; start() }
        log("P3LS: listening on 127.0.0.1:${s.localPort}")
        return s.localPort
    }

    @Synchronized
    fun stop() {
        runCatching { server?.close() }
        server = null
        clients.forEach { runCatching { it.close() } }
        clients.clear()
    }

    val port: Int get() = server?.localPort ?: -1

    private fun acceptLoop(s: ServerSocket) {
        while (!s.isClosed) {
            val c = try { s.accept() } catch (_: IOException) { return }
            clients.add(c)
            Thread({ serve(c) }, "p3ls-client").apply { isDaemon = true; start() }
        }
    }

    private fun serve(c: Socket) {
        try {
            c.soTimeout = 0
            val input = c.getInputStream()
            val out = c.getOutputStream()
            val handlers = P3lsHandlers(tus = tus, scores = scores)
            out.write(P3lsProtocol.serverInfo()); out.flush()
            while (true) {
                val p = P3lsProtocol.read(input) ?: break
                val body = handlers.handle(p)
                if (body != null) { out.write(P3lsProtocol.reply(p.command, p.id, body)); out.flush() }
                if (p.command == P3lsProtocol.Cmd.Terminate) break
            }
        } catch (e: IOException) {
            log("P3LS: client dropped: ${e.message}")
        } finally {
            runCatching { c.close() }
            clients.remove(c)
        }
    }
}
