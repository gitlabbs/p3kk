package com.ps3k.p3ls

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Локальные таблицы рекордов (Score): один игрок, таблицы в файле на устройстве. Любая таблица
 * существует сразу (лимит 100 мест, по убыванию, обновление «только лучший»). Друзей и чужих
 * игроков нет: в таблице только записи этого устройства.
 */
class P3lsScores(private val file: File?, private val now: () -> Long = { System.currentTimeMillis() * 1000L }) {
    private class Entry(val npid: String, val pcId: Int, var score: Long, var comment: String, var data: ByteArray, var date: Long)

    private val boards = HashMap<String, MutableList<Entry>>()

    init { load() }

    private fun lenPrefixed(msg: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(5 + msg.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(0); b.putInt(msg.size); b.put(msg); return b.array()
    }

    private fun sorted(key: String): List<Entry> = (boards[key] ?: emptyList<Entry>()).sortedByDescending { it.score }

    /** Ответ с рангами. [pick] выбирает записи из отсортированного списка (с рангами от 1). */
    private fun rankResponse(list: List<Entry>, ranks: List<Int>, withComment: Boolean, withInfo: Boolean): ByteArray {
        val w = P3lsPb.Writer()
        for (r in ranks) {
            val e = list[r - 1]
            w.bytes(1, P3lsPb.Writer().string(1, e.npid).string(2, e.npid).varint(3, e.pcId.toLong() and 0xFFFFFFFFL)
                .varint(4, r.toLong()).varint(5, e.score).bool(6, e.data.isNotEmpty()).varint(7, e.date).toByteArray())
        }
        if (withComment) for (r in ranks) w.bytes(2, list[r - 1].comment.toByteArray(Charsets.UTF_8))
        if (withInfo) for (r in ranks) w.bytes(3, P3lsPb.Writer().bytes(1, ByteArray(0)).toByteArray())
        w.varint(4, if (list.isEmpty()) 0 else list.maxOf { it.date }).varint(5, list.size.toLong())
        return lenPrefixed(w.toByteArray())
    }

    fun handle(command: Int, body: ByteArray, session: String): ByteArray? {
        if (body.size < 12) return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val com = String(body, 0, 12, Charsets.US_ASCII)
        if (command == CMD_BOARD_INFOS) {
            return lenPrefixed(P3lsPb.Writer().varint(1, 100).varint(2, 0).varint(3, 0).varint(4, 10).varint(5, 6144).toByteArray())
        }
        if (body.size < 16) return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val n = ByteBuffer.wrap(body, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (n < 0 || 16 + n > body.size) return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val f = P3lsPb.parse(body.copyOfRange(16, 16 + n)) ?: return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        fun flag(num: Int) = f.firstOrNull { it.number == num && it.bytes == null }?.varint == 1L
        val board = P3lsPb.longs(f, 1).firstOrNull() ?: 0L
        val key = "$com|$board"
        return synchronized(this) {
            when (command) {
                CMD_RECORD -> {
                    val pc = P3lsPb.longs(f, 2).firstOrNull()?.toInt() ?: 0
                    val score = P3lsPb.longs(f, 3).firstOrNull() ?: 0L
                    val list = boards.getOrPut(key) { ArrayList() }
                    val cur = list.firstOrNull { it.npid == session && it.pcId == pc }
                    if (cur != null && score <= cur.score) return@synchronized P3lsProtocol.errorBody(ERR_SCORE_NOT_BEST)
                    val comment = P3lsPb.string(f, 4); val data = P3lsPb.bytes(f, 5) ?: ByteArray(0)
                    if (cur == null) list.add(Entry(session, pc, score, comment, data, now()))
                    else { cur.score = score; cur.comment = comment; if (data.isNotEmpty()) cur.data = data; cur.date = now() }
                    save()
                    val rank = sorted(key).indexOfFirst { it.npid == session && it.pcId == pc } + 1
                    ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(0).putInt(rank).array()
                }
                CMD_RECORD_DATA -> {
                    // После protobuf идёт u32 длина и сами данные игры.
                    val off = 16 + n
                    if (body.size < off + 4) return@synchronized P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
                    val dn = ByteBuffer.wrap(body, off, 4).order(ByteOrder.LITTLE_ENDIAN).int
                    if (dn < 0 || off + 4 + dn > body.size) return@synchronized P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
                    val pc = P3lsPb.longs(f, 2).firstOrNull()?.toInt() ?: 0
                    val e = boards[key]?.firstOrNull { it.npid == session && it.pcId == pc }
                    if (e == null) return@synchronized P3lsProtocol.errorBody(P3lsProtocol.Err.NotFound)
                    e.data = body.copyOfRange(off + 4, off + 4 + dn); save()
                    P3lsProtocol.errorBody(P3lsProtocol.Err.NoError)
                }
                CMD_GET_DATA -> {
                    val pc = P3lsPb.longs(f, 3).firstOrNull()?.toInt() ?: 0
                    val who = P3lsPb.string(f, 2).ifEmpty { session }
                    val e = boards[key]?.firstOrNull { it.npid == who && it.pcId == pc && it.data.isNotEmpty() }
                        ?: return@synchronized P3lsProtocol.errorBody(P3lsProtocol.Err.NotFound)
                    lenPrefixed(e.data)
                }
                CMD_RANGE -> {
                    val list = sorted(key)
                    val start = (P3lsPb.longs(f, 2).firstOrNull() ?: 1L).toInt().coerceAtLeast(1)
                    val num = (P3lsPb.longs(f, 3).firstOrNull() ?: 0L).toInt().coerceAtLeast(0)
                    val ranks = (start until minOf(start + num, list.size + 1)).toList()
                    rankResponse(list, ranks, flag(4), flag(5))
                }
                CMD_NPID -> {
                    val list = sorted(key)
                    val ranks = ArrayList<Int>()
                    for (u in P3lsPb.subs(f, 2)) {
                        val who = P3lsPb.string(u, 1).ifEmpty { session }; val pc = u.firstOrNull { it.number == 2 }?.varint?.toInt() ?: 0
                        val idx = list.indexOfFirst { it.npid == who && it.pcId == pc }
                        if (idx >= 0) ranks.add(idx + 1)
                    }
                    rankResponse(list, ranks, flag(3), flag(4))
                }
                CMD_FRIENDS -> {
                    val list = sorted(key)
                    val ranks = if (flag(2)) list.indices.filter { list[it].npid == session }.map { it + 1 } else emptyList()
                    rankResponse(list, ranks, flag(4), flag(5))
                }
                else -> null
            }
        }
    }

    private fun load() {
        val fl = file?.takeIf { it.isFile } ?: return
        runCatching {
            DataInputStream(fl.inputStream().buffered()).use { i ->
                repeat(i.readInt()) {
                    val k = i.readUTF(); val l = ArrayList<Entry>()
                    repeat(i.readInt()) {
                        l.add(Entry(i.readUTF(), i.readInt(), i.readLong(), i.readUTF(), ByteArray(i.readInt()).also { a -> i.readFully(a) }, i.readLong()))
                    }
                    boards[k] = l
                }
            }
        }.onFailure { boards.clear() }
    }

    private fun save() {
        val fl = file ?: return
        runCatching {
            val bo = ByteArrayOutputStream()
            DataOutputStream(bo).use { o ->
                o.writeInt(boards.size)
                for ((k, l) in boards) {
                    o.writeUTF(k); o.writeInt(l.size)
                    for (e in l) { o.writeUTF(e.npid); o.writeInt(e.pcId); o.writeLong(e.score); o.writeUTF(e.comment); o.writeInt(e.data.size); o.write(e.data); o.writeLong(e.date) }
                }
            }
            fl.parentFile?.mkdirs()
            val tmp = File(fl.path + ".tmp"); tmp.writeBytes(bo.toByteArray()); tmp.renameTo(fl)
        }
    }

    companion object {
        const val CMD_BOARD_INFOS = 30; const val CMD_RECORD = 31; const val CMD_RECORD_DATA = 32; const val CMD_GET_DATA = 33
        const val CMD_RANGE = 34; const val CMD_FRIENDS = 35; const val CMD_NPID = 36
        const val ERR_SCORE_NOT_BEST = 29
        fun handles(command: Int) = command in CMD_BOARD_INFOS..CMD_NPID
    }
}
