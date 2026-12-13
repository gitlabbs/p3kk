package com.ps3k.p3ls

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Сессионный тикет входа для локального режима: тот самый разбираемый ядром контейнер
 * (np_handler.cpp, ticket::parse), в котором лежат имя, возраст и служба. Подписи в нём нет:
 * блок подписи заполнен нулями, и для настоящего сервера он недействителен. Нужен только затем,
 * чтобы игра увидела «вошёл» и получила разбираемый тикет. Права на содержимое и проверки лицензий
 * он не выдаёт и не подделывает.
 */
object P3lsTicket {
    private fun node(out: ByteArrayOutputStream, id: Int, data: ByteArray) {
        out.write(id ushr 8); out.write(id and 0xFF)
        out.write(data.size ushr 8); out.write(data.size and 0xFF)
        out.write(data)
    }
    private fun be32(v: Long) = ByteBuffer.allocate(4).order(ByteOrder.BIG_ENDIAN).putInt(v.toInt()).array()
    private fun be64(v: Long) = ByteBuffer.allocate(8).order(ByteOrder.BIG_ENDIAN).putLong(v).array()
    private fun padded(s: String, n: Int): ByteArray = ByteArray(n).also { s.toByteArray(Charsets.UTF_8).copyInto(it, 0, 0, minOf(n - 1, s.toByteArray(Charsets.UTF_8).size)) }

    /** [serviceId] берётся из запроса, [issuedMs] и [accountId] — время и стабильный номер учётной записи. */
    fun build(onlineName: String, accountId: Long, serviceId: String, issuedMs: Long): ByteArray {
        val body = ByteArrayOutputStream()
        val inner = ByteArrayOutputStream()
        node(inner, 8, padded("P3LS", 20))            // serial
        node(inner, 1, be32(0x100))                   // issuer
        node(inner, 7, be64(issuedMs))                // issued
        node(inner, 7, be64(issuedMs + 10 * 60 * 1000L)) // expire
        node(inner, 2, be64(accountId))               // account id
        node(inner, 4, padded(onlineName, 0x20))      // online id
        node(inner, 8, "br\u0000\u0000".toByteArray(Charsets.ISO_8859_1)) // region
        node(inner, 4, "P3LS".toByteArray(Charsets.ISO_8859_1))            // domain
        node(inner, 8, padded(serviceId, 24))         // service id
        node(inner, 1, be32(0))                       // status
        node(inner, 7, be64(0))                       // status duration
        node(inner, 7, be64(0))                       // date of birth
        node(body, 0x3000, inner.toByteArray())
        val sig = ByteArrayOutputStream()
        node(sig, 8, ByteArray(16))                   // не подпись, а заполнитель
        node(body, 0x3002, sig.toByteArray())
        val rest = body.toByteArray()
        return ByteBuffer.allocate(8 + rest.size).order(ByteOrder.BIG_ENDIAN).putInt(0x21010000).putInt(rest.size).put(rest).array()
    }

    /** Из тела запроса RequestTicket: идентификатор службы (строка до нуля). */
    fun serviceId(body: ByteArray): String {
        val z = body.indexOf(0.toByte()).let { if (it < 0) body.size else it }
        return String(body, 0, z, Charsets.UTF_8)
    }
}
