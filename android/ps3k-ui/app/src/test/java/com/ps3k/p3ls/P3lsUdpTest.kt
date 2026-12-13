package com.ps3k.p3ls

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import org.junit.Test
import org.junit.Assert.assertArrayEquals

class P3lsUdpTest {
    @Test
    fun replyIsVport0RpcnHeaderAddressAndBigEndianPort() {
        val r = P3lsUdp.reply(byteArrayOf(127, 0, 0, 1), 0x1234)
        assertArrayEquals(byteArrayOf(0, 0, 0, 127, 0, 0, 1, 0x12, 0x34), r)
    }

    @Test
    fun answersAPing() {
        val udp = P3lsUdp()
        val probe = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        // свободный порт вместо 3657, чтобы тест не зависел от занятости
        val free = DatagramSocket(0).use { it.localPort }
        udp.start(free)
        try {
            probe.soTimeout = 2000
            val ping = ByteArray(13).also { it[0] = 1 }
            probe.send(DatagramPacket(ping, ping.size, InetAddress.getByName("127.0.0.1"), free))
            val buf = ByteArray(64)
            val p = DatagramPacket(buf, buf.size)
            probe.receive(p)
            assertArrayEquals(P3lsUdp.reply(byteArrayOf(127, 0, 0, 1), probe.localPort), buf.copyOf(p.length))
        } finally { udp.stop(); probe.close() }
    }
}
