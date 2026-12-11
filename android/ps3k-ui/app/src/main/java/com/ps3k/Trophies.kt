package com.ps3k

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Trophy progress read straight from the emulator's own TROPUSR.DAT (the same file the core keeps,
 * layout from rpcs3/Loader/TROPUSR.h): a 0x30-byte header, then one 0x20-byte header per table,
 * and table 6 holds one 0x70-byte record per trophy with its unlock state at +0x14.
 *
 * A title's trophy set folder is named in its install folder (TROPDIR/NPWRxxxxx_00); the user's
 * progress lives in home/<user>/trophy/<that name>/TROPUSR.DAT. A game that was never started has
 * no progress file yet, which reads as "no data", not as 0 of N.
 */
object Trophies {
    data class Progress(val unlocked: Int, val total: Int)

    fun progress(serial: String?): Progress? = runCatching {
        val id = serial?.takeIf { it.isNotBlank() } ?: return null
        val installDir = Ps3Sfo.installDir(id) ?: return null
        val setName = File(installDir, "TROPDIR").listFiles()?.firstOrNull { it.isDirectory }?.name ?: return null
        val root = Ps3Sfo.storageRoot() ?: return null
        val trophyRoot = File(root, "config/dev_hdd0/home")
            .listFiles()?.filter { it.isDirectory }
            ?.map { File(it, "trophy/$setName/TROPUSR.DAT") }
            ?.firstOrNull { it.isFile } ?: return null
        parse(trophyRoot.readBytes())
    }.getOrNull()

    internal fun parse(bytes: ByteArray): Progress? {
        if (bytes.size < 0x30) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        if (b.getInt(0) != 0x818F54AD.toInt()) return null
        val tables = b.getInt(8)
        for (t in 0 until tables) {
            val h = 0x30 + t * 0x20
            if (h + 0x20 > bytes.size) return null
            val type = b.getInt(h)
            val count = b.getInt(h + 12)
            val offset = b.getLong(h + 16)
            if (type != 6 || count <= 0 || count > 10_000) continue
            var unlocked = 0
            for (i in 0 until count) {
                val at = (offset + i * 0x70L).toInt()
                if (at + 0x18 > bytes.size) break
                if (b.getInt(at + 0x14) != 0) unlocked++
            }
            return Progress(unlocked, count)
        }
        return null
    }

    /** "3 ч 20 мин", "45 мин", "" when never played. */
    fun playedRu(seconds: Long): String {
        if (seconds < 60L) return if (seconds > 0L) "меньше минуты" else ""
        val h = seconds / 3600L
        val m = (seconds % 3600L) / 60L
        return if (h > 0L) "$h ч $m мин" else "$m мин"
    }
}
