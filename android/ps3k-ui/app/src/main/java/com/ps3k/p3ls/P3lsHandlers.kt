package com.ps3k.p3ls

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What the local server answers, one request at a time. Pure: a packet in, a reply body out (or null
 * for "send nothing"), so the answers can be tested without a socket. Stage 1 covers the commands
 * a single-player session sends on its own; everything else is refused with Unsupported.
 */
class P3lsHandlers(private val now: () -> Long = { System.currentTimeMillis() }, private val tus: P3lsTus = P3lsTus(null), private val scores: P3lsScores = P3lsScores(null)) {
    /** The name given at Login, kept for the session. */
    var npid: String? = null
        private set

    /** Reply body for [p], or null when the client expects no reply. */
    fun handle(p: P3lsProtocol.Packet): ByteArray? {
        if (p.type != P3lsProtocol.PacketType.Request.id) return null
        return when (p.command) {
            P3lsProtocol.Cmd.Login -> login(p.body)
            P3lsProtocol.Cmd.Terminate -> P3lsProtocol.errorBody(P3lsProtocol.Err.NoError)
            P3lsProtocol.Cmd.GetNetworkTime -> {
                // Microseconds since the Unix epoch: np_handler subtracts its own local timestamp.
                val b = ByteBuffer.allocate(9).order(ByteOrder.LITTLE_ENDIAN)
                b.put(P3lsProtocol.Err.NoError.toByte()); b.putLong(now() * 1000L)
                b.array()
            }
            // ResetState: the core does ensure(reply[0] == NoError) on it, so refusing it would abort the emulator.
            P3lsProtocol.Cmd.SetPresence, P3lsProtocol.Cmd.ResetState,
            P3lsProtocol.Cmd.UnlockTrophy, P3lsProtocol.Cmd.DeleteTrophies -> P3lsProtocol.errorBody(P3lsProtocol.Err.NoError)
            // No trophies on the "server": an empty list tells the core to keep its own.
            P3lsProtocol.Cmd.SyncTrophies ->
                ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(P3lsProtocol.Err.NoError.toByte()).putInt(0).array()
            P3lsProtocol.Cmd.RequestTicket -> {
                // Ответ: код ошибки, u32 длина, сам тикет.
                val t = P3lsTicket.build(npid ?: "player", ((npid ?: "player").hashCode().toLong() and 0x7FFFFFFFL) + 1L,
                    P3lsTicket.serviceId(p.body), now())
                ByteBuffer.allocate(5 + t.size).order(ByteOrder.LITTLE_ENDIAN).put(P3lsProtocol.Err.NoError.toByte()).putInt(t.size).put(t).array()
            }
            else -> if (P3lsScores.handles(p.command)) scores.handle(p.command, p.body, npid ?: "player")
                ?: P3lsProtocol.errorBody(P3lsProtocol.Err.Unsupported)
            else if (P3lsTus.handles(p.command)) tus.handle(p.command, p.body, npid ?: "player")
                ?: P3lsProtocol.errorBody(P3lsProtocol.Err.Unsupported)
            else P3lsProtocol.errorBody(P3lsProtocol.Err.Unsupported)
        }
    }

    private fun login(body: ByteArray): ByteArray {
        val creds = P3lsProtocol.parseLogin(body)
            ?: return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        npid = creds.first
        // Any name and password are accepted; the id is stable per name so saves keyed on it stay put.
        val id = (creds.first.hashCode().toLong() and 0x7FFFFFFFL) + 1L
        return P3lsProtocol.loginOk(creds.first, id)
    }
}
