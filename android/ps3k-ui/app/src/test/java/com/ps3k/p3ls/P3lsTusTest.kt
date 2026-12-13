package com.ps3k.p3ls

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class P3lsTusTest {
    private fun req(msg: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(16 + msg.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("NPWR00000_00".toByteArray()); b.putInt(msg.size); b.put(msg); return b.array()
    }
    private fun user() = P3lsPb.Writer().string(2, "me").toByteArray()
    private fun payload(r: ByteArray): List<P3lsPb.Field> {
        assertEquals(0, r[0].toInt())
        val n = ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return P3lsPb.parse(r.copyOfRange(5, 5 + n))!!
    }

    @Test fun variableRoundTripAndAdd() {
        val t = P3lsTus(null) { 7L }
        val set = P3lsPb.Writer().bytes(1, user()).varint(2, 3).varint(3, 40).toByteArray()
        assertArrayEquals(byteArrayOf(0), t.handle(P3lsTus.CMD_SET_VARS, req(set), "me"))
        val get = P3lsPb.Writer().bytes(1, user()).varint(2, 3).varint(2, 4).toByteArray()
        val vars = P3lsPb.subs(payload(t.handle(P3lsTus.CMD_GET_VARS, req(get), "me")!!), 1)
        assertEquals(2, vars.size)
        assertEquals(40L, vars[0].first { it.number == 5 }.varint)
        assertTrue(vars[1].none { it.number == 2 })
        val add = P3lsPb.Writer().bytes(1, user()).varint(2, 3).varint(3, 2).toByteArray()
        val r = payload(t.handle(P3lsTus.CMD_ADD_GET, req(add), "me")!!)
        assertEquals(42L, r.first { it.number == 5 }.varint)
        assertEquals(40L, r.first { it.number == 6 }.varint)
    }

    @Test fun dataRoundTripAndTss() {
        val t = P3lsTus(null)
        val set = P3lsPb.Writer().bytes(1, user()).varint(2, 1).bytes(3, byteArrayOf(1, 2, 3)).toByteArray()
        t.handle(P3lsTus.CMD_SET_DATA, req(set), "me")
        val get = P3lsPb.Writer().bytes(1, user()).varint(2, 1).toByteArray()
        val r = payload(t.handle(P3lsTus.CMD_GET_DATA, req(get), "me")!!)
        assertArrayEquals(byteArrayOf(1, 2, 3), P3lsPb.bytes(r, 2))
        assertEquals(P3lsProtocol.Err.NotFound, t.handle(P3lsProtocol.Cmd.GetTss, ByteArray(24), "me")!![0].toInt())
    }

    @Test fun persists() {
        val f = java.io.File.createTempFile("tus", ".bin")
        P3lsTus(f).handle(P3lsTus.CMD_SET_VARS, req(P3lsPb.Writer().bytes(1, user()).varint(2, 9).varint(3, 5).toByteArray()), "me")
        val v = P3lsPb.subs(payload(P3lsTus(f).handle(P3lsTus.CMD_GET_VARS, req(P3lsPb.Writer().bytes(1, user()).varint(2, 9).toByteArray()), "me")!!), 1)
        assertEquals(5L, v[0].first { it.number == 5 }.varint)
    }
}
