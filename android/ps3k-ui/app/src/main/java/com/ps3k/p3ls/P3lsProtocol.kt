package com.ps3k.p3ls

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * The wire format of the RPCN client in the core (rpcs3/Emu/NP/rpcn_client.cpp, protocol version 34).
 * Pure bytes in and out: no sockets and no Android, so it can be tested on a plain JVM.
 *
 * Every packet: type u8, command u16, total size u32 (header included), packet id u64, then the body.
 * All integers are little-endian. Strings in bodies are NUL-terminated.
 */
object P3lsProtocol {
    const val VERSION = 34
    const val HEADER_SIZE = 15

    /** Largest packet accepted from a client; the real ones are a few kilobytes. */
    const val MAX_PACKET = 1 shl 20

    enum class PacketType(val id: Int) { Request(0), Reply(1), Notification(2), ServerInfo(3) }

    /** ErrorType in rpcn_types.h; only the values this server answers with. */
    object Err {
        const val NoError = 0
        const val Malformed = 1
        const val Invalid = 2
        const val NotFound = 26
        const val Unsupported = 33
    }

    /** CommandType in rpcn_types.h, in the order the core numbers them. */
    object Cmd {
        const val Login = 0
        const val Terminate = 1
        const val ResetState = 7
        const val GetServerList = 12
        const val GetWorldList = 13
        const val RequestTicket = 28
        const val GetNetworkTime = 37
        const val SetPresence = 51
        const val UnlockTrophy = 63
        const val SyncTrophies = 64
        const val DeleteTrophies = 65
        const val GetTss = 66
    }

    class Packet(val type: Int, val command: Int, val id: Long, val body: ByteArray)

    private fun le(size: Int): ByteBuffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    fun encode(type: PacketType, command: Int, id: Long, body: ByteArray): ByteArray {
        val b = le(HEADER_SIZE + body.size)
        b.put(type.id.toByte())
        b.putShort(command.toShort())
        b.putInt(HEADER_SIZE + body.size)
        b.putLong(id)
        b.put(body)
        return b.array()
    }

    /** The first thing the client waits for after the TLS handshake: our protocol version. */
    fun serverInfo(): ByteArray = encode(PacketType.ServerInfo, 0, 0, le(4).putInt(VERSION).array())

    fun reply(command: Int, id: Long, body: ByteArray): ByteArray = encode(PacketType.Reply, command, id, body)

    /** Reads one packet; null on a clean end of stream before the first byte. Throws on a bad size. */
    fun read(input: InputStream): Packet? {
        val head = ByteArray(HEADER_SIZE)
        var n = 0
        while (n < HEADER_SIZE) {
            val r = input.read(head, n, HEADER_SIZE - n)
            if (r < 0) {
                if (n == 0) return null
                throw java.io.EOFException("short header")
            }
            n += r
        }
        val b = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        val type = b.get().toInt() and 0xFF
        val command = b.short.toInt() and 0xFFFF
        val size = b.int
        val id = b.long
        if (size < HEADER_SIZE || size > MAX_PACKET) throw java.io.IOException("bad packet size $size")
        val body = ByteArray(size - HEADER_SIZE)
        var m = 0
        while (m < body.size) {
            val r = input.read(body, m, body.size - m)
            if (r < 0) throw java.io.EOFException("short body")
            m += r
        }
        return Packet(type, command, id, body)
    }

    /** The three NUL-terminated strings of a Login request: npid, password, token. Null if malformed. */
    fun parseLogin(body: ByteArray): Triple<String, String, String>? {
        val parts = ArrayList<String>(3)
        var start = 0
        for (i in body.indices) {
            if (body[i] == 0.toByte()) {
                parts.add(String(body, start, i - start, Charsets.UTF_8))
                start = i + 1
            }
        }
        return if (parts.size == 3 && start == body.size) Triple(parts[0], parts[1], parts[2]) else null
    }

    /**
     * Reply body for a successful Login: error byte, online name, avatar url (the client rejects an
     * empty one, so there is always something), user id s64, then four lists (friends, requests sent,
     * requests received, blocked) as u32 counts, all empty: a single-player server has no friends.
     */
    fun loginOk(onlineName: String, userId: Long, avatarUrl: String = "http://127.0.0.1/avatar.png"): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(Err.NoError)
        out.write(onlineName.toByteArray(Charsets.UTF_8)); out.write(0)
        out.write(avatarUrl.toByteArray(Charsets.UTF_8)); out.write(0)
        out.write(le(8).putLong(userId).array())
        repeat(4) { out.write(le(4).putInt(0).array()) }
        return out.toByteArray()
    }

    /** A bare error reply: one byte. The core reads its first byte and stops on anything but NoError. */
    fun errorBody(code: Int): ByteArray = byteArrayOf(code.toByte())
}
