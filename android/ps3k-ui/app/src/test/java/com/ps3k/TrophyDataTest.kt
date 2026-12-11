package com.ps3k

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class TrophyDataTest {
    // CellRtcTick of 2026-12-07 12:00:00 UTC: Unix seconds 1796644800 -> tick in microseconds
    private val tick20261207 = (1_796_644_800L * 1000L * 1000L) + 62_135_596_800_000_000L

    /** A TROPUSR.DAT with table 4 (grades) and table 6 (states), laid out as rpcs3/Loader/TROPUSR.h. */
    private fun usr(states: List<Triple<Int, Boolean, Long>>, grades: List<Pair<Int, Int>>): ByteArray {
        val t4 = 0x30 + 2 * 0x20
        val t6 = t4 + grades.size * 0x60
        val buf = ByteBuffer.allocate(t6 + states.size * 0x70).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0, 0x818F54AD.toInt()); buf.putInt(8, 2)
        fun header(i: Int, type: Int, size: Int, count: Int, offset: Int) {
            val h = 0x30 + i * 0x20
            buf.putInt(h, type); buf.putInt(h + 4, size); buf.putInt(h + 8, 1); buf.putInt(h + 12, count)
            buf.putLong(h + 16, offset.toLong())
        }
        header(0, 4, 0x50, grades.size, t4)
        header(1, 6, 0x60, states.size, t6)
        grades.forEachIndexed { i, (id, g) ->
            val at = t4 + i * 0x60
            buf.putInt(at, 4); buf.putInt(at + 4, 0x50); buf.putInt(at + 8, i)
            buf.putInt(at + 0x10, id); buf.putInt(at + 0x14, g); buf.putInt(at + 0x18, -1)
        }
        states.forEachIndexed { i, (id, un, tick) ->
            val at = t6 + i * 0x70
            buf.putInt(at, 6); buf.putInt(at + 4, 0x60); buf.putInt(at + 8, i)
            buf.putInt(at + 0x10, id); buf.putInt(at + 0x14, if (un) 1 else 0)
            buf.putLong(at + 0x20, tick); buf.putLong(at + 0x28, tick)
        }
        return buf.array()
    }

    private val conf = """<?xml version="1.0" encoding="utf-8"?>
        <trophyconf version="1.1">
          <title-name>Test Game</title-name>
          <title-detail>Trophies of the test game</title-detail>
          <trophy id="000" hidden="no" ttype="P" pid="-1"><name>All done</name><detail>Get every trophy</detail></trophy>
          <trophy id="001" hidden="no" ttype="B" pid="0"><name>First step</name><detail>Start the game</detail></trophy>
          <trophy id="002" hidden="yes" ttype="G" pid="0"><name>Secret</name><detail>Find the secret</detail></trophy>
        </trophyconf>""".toByteArray()

    @Test fun parsesConf() {
        val c = TrophyData.parseConf(conf)
        assertNotNull(c)
        assertEquals("Test Game", c!!.title)
        assertEquals(3, c.trophies.size)
        assertEquals(TrophyGrade.Platinum, c.trophies[0].grade)
        assertEquals(TrophyGrade.Gold, c.trophies[2].grade)
        assertTrue(c.trophies[2].hidden)
        assertFalse(c.trophies[1].hidden)
        assertEquals("Start the game", c.trophies[1].detail)
    }

    @Test fun refusesDoctype() {
        val evil = """<?xml version="1.0"?><!DOCTYPE x [<!ENTITY a "boom">]><trophyconf><trophy id="0" ttype="B"><name>&a;</name></trophy></trophyconf>"""
        assertNull(TrophyData.parseConf(evil.toByteArray()))
    }

    @Test fun parsesUsr() {
        val u = TrophyData.parseUsr(usr(listOf(Triple(0, false, 0L), Triple(1, true, tick20261207), Triple(2, false, 0L)), listOf(0 to 1, 1 to 4, 2 to 2)))
        assertNotNull(u)
        assertEquals(3, u!!.records.size)
        assertTrue(u.records[1].unlocked)
        assertEquals(tick20261207, u.records[1].tick)
        assertEquals(TrophyGrade.Bronze, u.grades.first { it.id == 1 }.grade)
    }

    @Test fun badMagicIsNull() {
        val bytes = usr(listOf(Triple(0, true, 0L)), listOf(0 to 4)); bytes[0] = 0
        assertNull(TrophyData.parseUsr(bytes))
        assertNull(TrophyData.parseUsr(ByteArray(10)))
    }

    @Test fun tickToUnix() {
        assertEquals(1_796_644_800_000L, TrophyData.tickToUnixMs(tick20261207))
        assertNull(TrophyData.tickToUnixMs(0))
        assertNull(TrophyData.tickToUnixMs(123456L))
    }

    @Test fun mergeAndTotals() {
        val u = TrophyData.parseUsr(usr(listOf(Triple(0, false, 0L), Triple(1, true, tick20261207), Triple(2, false, 0L)), listOf(0 to 1, 1 to 4, 2 to 2)))
        val list = TrophyData.merge(TrophyData.parseConf(conf)!!, u) { null }
        val set = TrophySet("Test Game", "", list, null)
        assertEquals(3, set.total)
        assertEquals(1, set.unlocked)
        assertEquals(15, set.points)
        assertEquals(180 + 15 + 90, set.totalPoints)
        assertEquals(33, set.percent)
        assertEquals(1_796_644_800_000L, list[1].unlockedAtMs)
        assertNull(list[2].unlockedAtMs)
        assertTrue(list[2].spoilerHidden)
        assertFalse(list[1].spoilerHidden)
    }

    @Test fun neverStartedHasNoStates() {
        val list = TrophyData.merge(TrophyData.parseConf(conf)!!, null) { null }
        assertEquals(3, list.size)
        assertTrue(list.none { it.unlocked })
    }
}
