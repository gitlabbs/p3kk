package com.ps3k.p3ls

import java.io.ByteArrayOutputStream

/** Минимальный protobuf (varint и байтовые поля), чего хватает сообщениям TUS. Без зависимостей, проверяется на JVM. */
object P3lsPb {
    class Field(val number: Int, val varint: Long, val bytes: ByteArray?)

    fun parse(data: ByteArray): List<Field>? {
        val out = ArrayList<Field>()
        var i = 0
        fun varint(): Long? {
            var shift = 0; var r = 0L
            while (i < data.size && shift < 64) {
                val b = data[i++].toInt() and 0xFF
                r = r or ((b and 0x7F).toLong() shl shift)
                if (b and 0x80 == 0) return r
                shift += 7
            }
            return null
        }
        while (i < data.size) {
            val key = varint() ?: return null
            val num = (key ushr 3).toInt()
            when ((key and 7).toInt()) {
                0 -> out.add(Field(num, varint() ?: return null, null))
                1 -> { if (i + 8 > data.size) return null; var v = 0L; for (k in 0 until 8) v = v or ((data[i + k].toLong() and 0xFF) shl (8 * k)); i += 8; out.add(Field(num, v, null)) }
                2 -> { val n = (varint() ?: return null).toInt(); if (n < 0 || i + n > data.size) return null; out.add(Field(num, 0, data.copyOfRange(i, i + n))); i += n }
                5 -> { if (i + 4 > data.size) return null; var v = 0L; for (k in 0 until 4) v = v or ((data[i + k].toLong() and 0xFF) shl (8 * k)); i += 4; out.add(Field(num, v, null)) }
                else -> return null
            }
        }
        return out
    }

    /** Числа в repeated-полях бывают и упакованными (байты из varint), и по одному. */
    fun longs(fields: List<Field>, number: Int): List<Long> {
        val r = ArrayList<Long>()
        for (f in fields) if (f.number == number) {
            val b = f.bytes
            if (b == null) r.add(f.varint) else {
                var i = 0
                while (i < b.size) {
                    var shift = 0; var v = 0L
                    while (i < b.size) { val x = b[i++].toInt() and 0xFF; v = v or ((x and 0x7F).toLong() shl shift); if (x and 0x80 == 0) break; shift += 7 }
                    r.add(v)
                }
            }
        }
        return r
    }

    fun string(fields: List<Field>, number: Int): String =
        fields.firstOrNull { it.number == number && it.bytes != null }?.bytes?.toString(Charsets.UTF_8) ?: ""

    fun bytes(fields: List<Field>, number: Int): ByteArray? = fields.firstOrNull { it.number == number && it.bytes != null }?.bytes

    fun sub(fields: List<Field>, number: Int): List<Field> = bytes(fields, number)?.let { parse(it) } ?: emptyList()

    fun subs(fields: List<Field>, number: Int): List<List<Field>> =
        fields.filter { it.number == number && it.bytes != null }.map { parse(it.bytes!!) ?: emptyList() }

    class Writer {
        private val o = ByteArrayOutputStream()
        private fun v(x: Long) { var n = x; while (true) { if (n and 0x7F.inv().toLong() == 0L) { o.write(n.toInt()); return }; o.write(((n and 0x7F) or 0x80).toInt()); n = n ushr 7 } }
        fun varint(number: Int, value: Long): Writer { v((number.toLong() shl 3)); v(value); return this }
        fun bool(number: Int, value: Boolean): Writer = if (value) varint(number, 1) else this
        fun bytes(number: Int, b: ByteArray): Writer { v((number.toLong() shl 3) or 2); v(b.size.toLong()); o.write(b); return this }
        fun string(number: Int, s: String): Writer = if (s.isEmpty()) this else bytes(number, s.toByteArray(Charsets.UTF_8))
        fun toByteArray(): ByteArray = o.toByteArray()
    }
}
