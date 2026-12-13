package com.ps3k.p3ls

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Локальные хранилища пользователя (TUS) и ответ на серверное (TSS). Ничего не уходит в сеть:
 * переменные и блоки данных лежат в одном файле на устройстве по ключу «игра / владелец / ячейка».
 * Серверного содержимого (TSS) нет, на него отвечаем «не найдено»; прав и лицензий это не касается.
 */
class P3lsTus(private val file: File?, private val now: () -> Long = { System.currentTimeMillis() * 1000L }) {
    private class Var(var value: Long, var date: Long, var author: String, var old: Long)
    private class Blob(var data: ByteArray, var info: ByteArray, var date: Long, var author: String)

    private val vars = HashMap<String, Var>()
    private val blobs = HashMap<String, Blob>()

    init { load() }

    private fun key(com: String, vuser: Boolean, owner: String, slot: Long) = "$com|${if (vuser) 'v' else 'u'}|$owner|$slot"

    private fun user(f: List<P3lsPb.Field>, session: String): Triple<Boolean, String, Boolean> {
        val u = P3lsPb.sub(f, 1)
        val v = u.firstOrNull { it.number == 1 }?.varint == 1L
        val n = P3lsPb.string(u, 2).ifEmpty { session }
        return Triple(v, n, true)
    }

    private fun lenPrefixed(msg: ByteArray): ByteArray {
        val b = ByteBuffer.allocate(1 + 4 + msg.size).order(ByteOrder.LITTLE_ENDIAN)
        b.put(P3lsProtocol.Err.NoError.toByte()); b.putInt(msg.size); b.put(msg)
        return b.array()
    }

    private fun varMsg(owner: String, v: Var?): ByteArray {
        val w = P3lsPb.Writer().string(1, owner)
        if (v != null) { w.bool(2, true).varint(3, v.date).string(4, v.author).varint(5, v.value).varint(6, v.old) }
        return w.toByteArray()
    }

    private fun statusMsg(owner: String, b: Blob?): ByteArray {
        val w = P3lsPb.Writer().string(1, owner)
        if (b != null) { w.bool(2, true).varint(3, b.date).string(4, b.author); if (b.info.isNotEmpty()) w.bytes(5, b.info) }
        return w.toByteArray()
    }

    /** Тело запроса: идентификатор игры (12 байт), u32 длина, protobuf. Ответ: код ошибки + u32 длина + protobuf, либо один байт. */
    fun handle(command: Int, body: ByteArray, session: String): ByteArray? {
        if (command == P3lsProtocol.Cmd.GetTss) return P3lsProtocol.errorBody(P3lsProtocol.Err.NotFound)
        if (body.size < 16) return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val com = String(body, 0, 12, Charsets.US_ASCII)
        val n = ByteBuffer.wrap(body, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (n < 0 || 16 + n > body.size) return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val f = P3lsPb.parse(body.copyOfRange(16, 16 + n)) ?: return P3lsProtocol.errorBody(P3lsProtocol.Err.Malformed)
        val ok = P3lsProtocol.errorBody(P3lsProtocol.Err.NoError)
        val author = session
        val reply: ByteArray = synchronized(this) {
            when (command) {
                CMD_SET_VARS -> {
                    val (vu, owner, _) = user(f, session)
                    val slots = P3lsPb.longs(f, 2); val values = P3lsPb.longs(f, 3)
                    for (i in slots.indices) {
                        val k = key(com, vu, owner, slots[i]); val old = vars[k]
                        vars[k] = Var(values.getOrElse(i) { 0 }, now(), author, old?.value ?: 0)
                    }
                    save(); ok
                }
                CMD_GET_VARS -> {
                    val (vu, owner, _) = user(f, session)
                    val w = P3lsPb.Writer()
                    for (s in P3lsPb.longs(f, 2)) w.bytes(1, varMsg(owner, vars[key(com, vu, owner, s)]))
                    lenPrefixed(w.toByteArray())
                }
                CMD_GET_USER_VARS -> {
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    val w = P3lsPb.Writer()
                    for (u in P3lsPb.subs(f, 1)) {
                        val vu = u.firstOrNull { it.number == 1 }?.varint == 1L
                        val owner = P3lsPb.string(u, 2).ifEmpty { session }
                        w.bytes(1, varMsg(owner, vars[key(com, vu, owner, slot)]))
                    }
                    lenPrefixed(w.toByteArray())
                }
                CMD_FRIENDS_VARS, CMD_FRIENDS_STATUS -> lenPrefixed(ByteArray(0)) // друзей нет
                CMD_ADD_GET -> {
                    val (vu, owner, _) = user(f, session)
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    val add = P3lsPb.longs(f, 3).firstOrNull() ?: 0L
                    val k = key(com, vu, owner, slot); val old = vars[k]
                    val nv = Var((old?.value ?: 0) + add, now(), author, old?.value ?: 0)
                    vars[k] = nv; save(); lenPrefixed(varMsg(owner, nv))
                }
                CMD_TRY_SET -> {
                    val (vu, owner, _) = user(f, session)
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    val ope = P3lsPb.longs(f, 3).firstOrNull() ?: 0L
                    val value = P3lsPb.longs(f, 4).firstOrNull() ?: 0L
                    val cmp = P3lsPb.longs(f, 7).firstOrNull()
                    val k = key(com, vu, owner, slot); val cur = vars[k]
                    val base = cmp ?: cur?.value ?: value
                    // Сравнение «новое относительно текущего»: 1 =, 2 !=, 3 >, 4 >=, 5 <, 6 <=
                    val pass = cur == null || when (ope) {
                        1L -> value == base; 2L -> value != base; 3L -> value > base
                        4L -> value >= base; 5L -> value < base; 6L -> value <= base; else -> true
                    }
                    if (pass) { vars[k] = Var(value, now(), author, cur?.value ?: 0); save() }
                    lenPrefixed(varMsg(owner, vars[k]))
                }
                CMD_DEL_VARS -> {
                    val (vu, owner, _) = user(f, session)
                    for (s in P3lsPb.longs(f, 2)) vars.remove(key(com, vu, owner, s))
                    save(); ok
                }
                CMD_SET_DATA -> {
                    val (vu, owner, _) = user(f, session)
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    blobs[key(com, vu, owner, slot)] = Blob(P3lsPb.bytes(f, 3) ?: ByteArray(0), P3lsPb.bytes(f, 4) ?: ByteArray(0), now(), author)
                    save(); ok
                }
                CMD_GET_DATA -> {
                    val (vu, owner, _) = user(f, session)
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    val b = blobs[key(com, vu, owner, slot)]
                    val w = P3lsPb.Writer().bytes(1, statusMsg(owner, b))
                    if (b != null) w.bytes(2, b.data)
                    lenPrefixed(w.toByteArray())
                }
                CMD_GET_STATUS -> {
                    val (vu, owner, _) = user(f, session)
                    val w = P3lsPb.Writer()
                    for (s in P3lsPb.longs(f, 2)) w.bytes(1, statusMsg(owner, blobs[key(com, vu, owner, s)]))
                    lenPrefixed(w.toByteArray())
                }
                CMD_GET_USER_STATUS -> {
                    val slot = P3lsPb.longs(f, 2).firstOrNull() ?: 0L
                    val w = P3lsPb.Writer()
                    for (u in P3lsPb.subs(f, 1)) {
                        val vu = u.firstOrNull { it.number == 1 }?.varint == 1L
                        val owner = P3lsPb.string(u, 2).ifEmpty { session }
                        w.bytes(1, statusMsg(owner, blobs[key(com, vu, owner, slot)]))
                    }
                    lenPrefixed(w.toByteArray())
                }
                CMD_DEL_DATA -> {
                    val (vu, owner, _) = user(f, session)
                    for (s in P3lsPb.longs(f, 2)) blobs.remove(key(com, vu, owner, s))
                    save(); ok
                }
                else -> return null
            }
        }
        return reply
    }

    private fun load() {
        val fl = file?.takeIf { it.isFile } ?: return
        runCatching {
            DataInputStream(fl.inputStream().buffered()).use { i ->
                repeat(i.readInt()) { vars[i.readUTF()] = Var(i.readLong(), i.readLong(), i.readUTF(), i.readLong()) }
                repeat(i.readInt()) {
                    val k = i.readUTF(); val d = ByteArray(i.readInt()).also { a -> i.readFully(a) }
                    val inf = ByteArray(i.readInt()).also { a -> i.readFully(a) }
                    blobs[k] = Blob(d, inf, i.readLong(), i.readUTF())
                }
            }
        }.onFailure { vars.clear(); blobs.clear() }
    }

    private fun save() {
        val fl = file ?: return
        runCatching {
            val bo = ByteArrayOutputStream()
            DataOutputStream(bo).use { o ->
                o.writeInt(vars.size); for ((k, v) in vars) { o.writeUTF(k); o.writeLong(v.value); o.writeLong(v.date); o.writeUTF(v.author); o.writeLong(v.old) }
                o.writeInt(blobs.size)
                for ((k, b) in blobs) { o.writeUTF(k); o.writeInt(b.data.size); o.write(b.data); o.writeInt(b.info.size); o.write(b.info); o.writeLong(b.date); o.writeUTF(b.author) }
            }
            fl.parentFile?.mkdirs()
            val tmp = File(fl.path + ".tmp"); tmp.writeBytes(bo.toByteArray()); tmp.renameTo(fl)
        }
    }

    companion object {
        const val CMD_SET_VARS = 38; const val CMD_GET_VARS = 39; const val CMD_GET_USER_VARS = 40; const val CMD_FRIENDS_VARS = 41
        const val CMD_ADD_GET = 42; const val CMD_TRY_SET = 43; const val CMD_DEL_VARS = 44; const val CMD_SET_DATA = 45
        const val CMD_GET_DATA = 46; const val CMD_GET_STATUS = 47; const val CMD_GET_USER_STATUS = 48; const val CMD_FRIENDS_STATUS = 49
        const val CMD_DEL_DATA = 50
        fun handles(command: Int) = command in CMD_SET_VARS..CMD_DEL_DATA || command == P3lsProtocol.Cmd.GetTss
    }
}
