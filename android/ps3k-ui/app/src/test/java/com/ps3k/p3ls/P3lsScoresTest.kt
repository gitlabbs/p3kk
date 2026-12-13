package com.ps3k.p3ls

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class P3lsScoresTest {
    private fun req(msg: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(16 + msg.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put("NPWR00000_00".toByteArray()); b.putInt(msg.size); b.put(msg); return b.array()
    }
    private fun payload(r: ByteArray): List<P3lsPb.Field> {
        assertEquals(0, r[0].toInt())
        val n = ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
        return P3lsPb.parse(r.copyOfRange(5, 5 + n))!!
    }
    private fun record(s: P3lsScores, score: Long) =
        s.handle(P3lsScores.CMD_RECORD, req(P3lsPb.Writer().varint(1, 1).varint(2, 0).varint(3, score).toByteArray()), "me")!!

    @Test fun recordKeepsBestAndRanks() {
        val s = P3lsScores(null) { 9L }
        val r = record(s, 100)
        assertEquals(0, r[0].toInt()); assertEquals(1, ByteBuffer.wrap(r, 1, 4).order(ByteOrder.LITTLE_ENDIAN).int)
        assertEquals(P3lsScores.ERR_SCORE_NOT_BEST, record(s, 50)[0].toInt())
        assertEquals(0, record(s, 200)[0].toInt())
        val range = payload(s.handle(P3lsScores.CMD_RANGE, req(P3lsPb.Writer().varint(1, 1).varint(2, 1).varint(3, 10).toByteArray()), "me")!!)
        val ranks = P3lsPb.subs(range, 1)
        assertEquals(1, ranks.size)
        assertEquals(200L, ranks[0].first { it.number == 5 }.varint)
        assertEquals(1L, range.first { it.number == 5 }.varint)
    }

    @Test fun boardInfosAlwaysAnswer() {
        val b = payload(P3lsScores(null).handle(P3lsScores.CMD_BOARD_INFOS, ByteArray(16), "me")!!)
        assertEquals(100L, b.first { it.number == 1 }.varint)
    }
}
