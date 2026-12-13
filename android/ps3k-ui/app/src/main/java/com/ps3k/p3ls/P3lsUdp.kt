package com.ps3k.p3ls

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketException

/**
 * The UDP "signaling" echo the RPCN client expects next to the TCP server (port 3657 of the same
 * host). After login the core pings it and waits up to ten seconds for the address the server saw;
 * without an answer it gives up on PSN and freezes the game for those ten seconds. The reply is the
 * core's vport-0 header (u16 0, subset 0 = RPCN) plus four address bytes and the big-endian port.
 */
class P3lsUdp(private val log: (String) -> Unit = {}) {
    @Volatile private var socket: DatagramSocket? = null
    private var thread: Thread? = null

    fun start(port: Int = PORT) {
        val s = try {
            DatagramSocket(port, InetAddress.getByName("127.0.0.1"))
        } catch (e: SocketException) {
            log("UDP $port не открылся: ${e.message}")
            return
        }
        socket = s
        thread = Thread({
            val buf = ByteArray(512)
            while (!s.isClosed) {
                try {
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    if (p.length >= 1 && buf[0] == 1.toByte()) {
                        val reply = reply(p.address.address, p.port)
                        s.send(DatagramPacket(reply, reply.size, p.address, p.port))
                    }
                } catch (_: Exception) {
                    if (s.isClosed) break
                }
            }
        }, "p3ls-udp").also { it.isDaemon = true; it.start() }
        log("UDP слушает 127.0.0.1:$port")
    }

    fun stop() {
        socket?.close()
        socket = null
    }

    companion object {
        const val PORT = 3657

        /** vport 0 (u16 LE), subset 0 = RPCN, address as four bytes, port big-endian. */
        fun reply(addr: ByteArray, port: Int): ByteArray {
            val ip = if (addr.size == 4) addr else byteArrayOf(127, 0, 0, 1)
            return byteArrayOf(0, 0, 0, ip[0], ip[1], ip[2], ip[3], (port shr 8).toByte(), port.toByte())
        }
    }
}
