package com.ps3k.p3ls

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class P3lsServerTest {
    private fun serverContext(): SSLContext? = runCatching {
        val dir = java.nio.file.Files.createTempDirectory("p3ls").toFile()
        val ks = File(dir, "k.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").path
        val rc = ProcessBuilder(keytool, "-genkeypair", "-alias", "p3ls", "-keyalg", "RSA", "-keysize", "2048",
            "-dname", "CN=127.0.0.1", "-validity", "30", "-storetype", "PKCS12", "-keystore", ks.path,
            "-storepass", "changeit", "-keypass", "changeit").redirectErrorStream(true).start().also { it.inputStream.readBytes() }.waitFor()
        if (rc != 0) return null
        val store = KeyStore.getInstance("PKCS12").apply { ks.inputStream().use { load(it, "changeit".toCharArray()) } }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, "changeit".toCharArray()) }
        SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, SecureRandom()) }
    }.getOrNull()

    // The core's client does not verify the certificate either (SSL_VERIFY_NONE).
    private fun trustAllClient(): SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(object : X509TrustManager {
            override fun checkClientTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun checkServerTrusted(c: Array<X509Certificate>?, a: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }), SecureRandom())
    }

    @Test fun handshakeThenLoginTimeAndTerminate() {
        val ctx = serverContext()
        assumeTrue("keytool unavailable", ctx != null)
        val server = P3lsServer(ctx!!)
        val port = server.start(0)
        try {
            val s = trustAllClient().socketFactory.createSocket("127.0.0.1", port) as javax.net.ssl.SSLSocket
            s.enabledProtocols = arrayOf("TLSv1.2"); s.soTimeout = 5000
            val input = s.inputStream; val out = s.outputStream

            val info = P3lsProtocol.read(input)!!
            assertEquals(P3lsProtocol.PacketType.ServerInfo.id, info.type)
            assertEquals(34, ByteBuffer.wrap(info.body).order(ByteOrder.LITTLE_ENDIAN).int)

            out.write(P3lsProtocol.encode(P3lsProtocol.PacketType.Request, P3lsProtocol.Cmd.Login, 5, "Player\u0000pw\u0000\u0000".toByteArray()))
            val login = P3lsProtocol.read(input)!!
            assertEquals(P3lsProtocol.PacketType.Reply.id, login.type); assertEquals(5L, login.id)
            assertEquals(0, login.body[0].toInt())
            assertEquals("Player", String(login.body, 1, 6))

            out.write(P3lsProtocol.encode(P3lsProtocol.PacketType.Request, P3lsProtocol.Cmd.GetNetworkTime, 6, ByteArray(0)))
            val t = P3lsProtocol.read(input)!!
            assertEquals(9, t.body.size)
            val micros = ByteBuffer.wrap(t.body, 1, 8).order(ByteOrder.LITTLE_ENDIAN).long
            assertTrue(Math.abs(micros / 1000 - System.currentTimeMillis()) < 5000)

            out.write(P3lsProtocol.encode(P3lsProtocol.PacketType.Request, 3, 7, ByteArray(0)))
            assertEquals(P3lsProtocol.Err.Unsupported, P3lsProtocol.read(input)!!.body[0].toInt())

            out.write(P3lsProtocol.encode(P3lsProtocol.PacketType.Request, P3lsProtocol.Cmd.Terminate, 8, ByteArray(0)))
            assertEquals(0, P3lsProtocol.read(input)!!.body[0].toInt())
            assertNull(P3lsProtocol.read(input))
            s.close()
        } finally { server.stop() }
    }

    @Test fun handlersWithoutASocket() {
        val h = P3lsHandlers { 1_000L }
        val t = h.handle(P3lsProtocol.Packet(0, P3lsProtocol.Cmd.GetNetworkTime, 1, ByteArray(0)))!!
        assertEquals(1_000_000L, ByteBuffer.wrap(t, 1, 8).order(ByteOrder.LITTLE_ENDIAN).long)
        assertEquals(P3lsProtocol.Err.Malformed, h.handle(P3lsProtocol.Packet(0, P3lsProtocol.Cmd.Login, 1, "x".toByteArray()))!![0].toInt())
        assertNull(h.handle(P3lsProtocol.Packet(1, P3lsProtocol.Cmd.Login, 1, ByteArray(0))))
        val sync = h.handle(P3lsProtocol.Packet(0, P3lsProtocol.Cmd.SyncTrophies, 1, ByteArray(0)))!!
        assertEquals(5, sync.size)
        // The core asserts NoError on ResetState; anything else aborts the emulator.
        for (c in listOf(P3lsProtocol.Cmd.ResetState, P3lsProtocol.Cmd.UnlockTrophy, P3lsProtocol.Cmd.DeleteTrophies, P3lsProtocol.Cmd.SetPresence))
            assertEquals(P3lsProtocol.Err.NoError, h.handle(P3lsProtocol.Packet(0, c, 1, ByteArray(0)))!![0].toInt())
    }
}
