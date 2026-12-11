package com.ps3k

import java.io.ByteArrayInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** Trophy type. [points] are the PS3 trophy points: bronze 15, silver 30, gold 90, platinum 180. */
enum class TrophyGrade(val points: Int) { Platinum(180), Gold(90), Silver(30), Bronze(15) }

/** One trophy of a game: what the game says about it (TROPCONF.SFM) joined with the player's state (TROPUSR.DAT). */
data class TrophyEntry(
    val id: Int,
    val grade: TrophyGrade,
    val hidden: Boolean,
    val name: String,
    val detail: String,
    val unlocked: Boolean,
    /** When it was earned, Unix milliseconds. Null when the file has no usable time. */
    val unlockedAtMs: Long?,
    /** TROPnnn.PNG next to the data, or null when the file is not there. */
    val icon: File?,
) {
    /** A hidden trophy that is still locked must not give away its name or text. */
    val spoilerHidden: Boolean get() = hidden && !unlocked
}

data class TrophySet(val title: String, val detail: String, val trophies: List<TrophyEntry>, val dir: File?) {
    val total: Int get() = trophies.size
    val unlocked: Int get() = trophies.count { it.unlocked }
    val points: Int get() = trophies.filter { it.unlocked }.sumOf { it.grade.points }
    val totalPoints: Int get() = trophies.sumOf { it.grade.points }
    val percent: Int get() = if (total == 0) 0 else unlocked * 100 / total
    fun count(grade: TrophyGrade, onlyUnlocked: Boolean = true) =
        trophies.count { it.grade == grade && (!onlyUnlocked || it.unlocked) }
}

/**
 * Reads a game's full trophy list from the two files the core keeps in
 * `dev_hdd0/home/<user>/trophy/<NPWR set>/`: TROPCONF.SFM (names, texts, type, hidden flag; XML)
 * and TROPUSR.DAT (state and time per trophy; layout of rpcs3/Loader/TROPUSR.h), plus TROPnnn.PNG icons.
 *
 * The parsers work on bytes and text only, so they run in plain JVM tests.
 */
object TrophyData {
    internal data class UsrRecord(val id: Int, val unlocked: Boolean, val tick: Long)
    internal data class UsrGrade(val id: Int, val grade: TrophyGrade?)
    internal data class Usr(val records: List<UsrRecord>, val grades: List<UsrGrade>)
    internal data class ConfTrophy(val id: Int, val grade: TrophyGrade?, val hidden: Boolean, val name: String, val detail: String)
    internal data class Conf(val title: String, val detail: String, val trophies: List<ConfTrophy>)

    private const val USR_MAGIC = 0x818F54AD.toInt()
    private const val DEFAULT_STRIDE = 0x70
    // CellRtcTick counts microseconds from 0001-01-01; this is the tick of 1970-01-01.
    private const val UNIX_EPOCH_TICK = 62_135_596_800_000_000L
    // Anything outside 2006..2100 is not a real unlock time (the PS3 came out in 2006).
    private const val MIN_UNIX_MS = 1_136_073_600_000L
    private const val MAX_UNIX_MS = 4_102_444_800_000L

    internal fun gradeFromUsr(value: Int): TrophyGrade? = when (value) {
        1 -> TrophyGrade.Platinum
        2 -> TrophyGrade.Gold
        3 -> TrophyGrade.Silver
        4 -> TrophyGrade.Bronze
        else -> null
    }

    internal fun gradeFromConf(type: String): TrophyGrade? = when (type.trim().uppercase().firstOrNull()) {
        'P' -> TrophyGrade.Platinum
        'G' -> TrophyGrade.Gold
        'S' -> TrophyGrade.Silver
        'B' -> TrophyGrade.Bronze
        else -> null
    }

    /** CellRtcTick to Unix milliseconds; null when the number is not a plausible date. */
    internal fun tickToUnixMs(tick: Long): Long? {
        if (tick <= 0L) return null
        val ms = (tick - UNIX_EPOCH_TICK) / 1000L
        return ms.takeIf { it in MIN_UNIX_MS..MAX_UNIX_MS }
    }

    /** Every trophy's state (table 6) and the grade the file itself records (table 4). Null: not a TROPUSR.DAT. */
    internal fun parseUsr(bytes: ByteArray): Usr? {
        if (bytes.size < 0x30) return null
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        if (b.getInt(0) != USR_MAGIC) return null
        val tables = b.getInt(8)
        if (tables < 0 || tables > 64) return null
        val records = ArrayList<UsrRecord>()
        val grades = ArrayList<UsrGrade>()
        for (t in 0 until tables) {
            val h = 0x30 + t * 0x20
            if (h + 0x20 > bytes.size) break
            val type = b.getInt(h)
            val count = b.getInt(h + 12)
            val offset = b.getLong(h + 16)
            if ((type != 4 && type != 6) || count <= 0 || count > 10_000) continue
            if (offset < 0 || offset > bytes.size) continue
            // A record starts with a 0x10-byte header whose second word is the size of the rest.
            val first = offset.toInt()
            val rest = if (first + 8 <= bytes.size) b.getInt(first + 4) else 0
            val stride = if (rest in 0x10..0x200) 0x10 + rest else DEFAULT_STRIDE
            for (i in 0 until count) {
                val at = first + i * stride
                if (at + 0x18 > bytes.size) break
                val id = b.getInt(at + 0x10)
                if (type == 6) {
                    val tick = if (at + 0x28 <= bytes.size) b.getLong(at + 0x20) else 0L
                    records += UsrRecord(id, b.getInt(at + 0x14) != 0, tick)
                } else {
                    grades += UsrGrade(id, gradeFromUsr(b.getInt(at + 0x14)))
                }
            }
        }
        if (records.isEmpty()) return null
        return Usr(records, grades)
    }

    /** TROPCONF.SFM: title, text and the list of `<trophy id ttype hidden pid>` with `<name>` and `<detail>`. */
    internal fun parseConf(xml: ByteArray): Conf? = runCatching {
        val factory = DocumentBuilderFactory.newInstance()
        // The file comes from a game package: no DOCTYPE, so no entity tricks. Not every parser knows the flag.
        runCatching { factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        val doc = factory.newDocumentBuilder().parse(ByteArrayInputStream(xml))
        val root = doc.documentElement ?: return null
        fun text(parent: Element, tag: String): String {
            val list = parent.getElementsByTagName(tag)
            return if (list.length > 0) list.item(0).textContent?.trim().orEmpty() else ""
        }
        val trophies = ArrayList<ConfTrophy>()
        val nodes = root.getElementsByTagName("trophy")
        for (i in 0 until nodes.length) {
            val e = nodes.item(i) as? Element ?: continue
            val id = e.getAttribute("id").trim().toIntOrNull() ?: continue
            trophies += ConfTrophy(
                id = id,
                grade = gradeFromConf(e.getAttribute("ttype")),
                hidden = e.getAttribute("hidden").trim().startsWith("y", ignoreCase = true),
                name = text(e, "name"),
                detail = text(e, "detail"),
            )
        }
        if (trophies.isEmpty()) return null
        Conf(text(root, "title-name"), text(root, "title-detail"), trophies)
    }.getOrNull()

    /** Join the game's description with the player's state. The icon lookup is injected so tests need no files. */
    internal fun merge(conf: Conf, usr: Usr?, icon: (Int) -> File?): List<TrophyEntry> {
        val state = usr?.records?.associateBy { it.id } ?: emptyMap()
        val fileGrade = usr?.grades?.associate { it.id to it.grade } ?: emptyMap()
        return conf.trophies.mapNotNull { c ->
            val grade = c.grade ?: fileGrade[c.id] ?: return@mapNotNull null
            val s = state[c.id]
            val unlocked = s?.unlocked == true
            TrophyEntry(
                id = c.id,
                grade = grade,
                hidden = c.hidden,
                name = c.name,
                detail = c.detail,
                unlocked = unlocked,
                unlockedAtMs = if (unlocked) tickToUnixMs(s?.tick ?: 0L) else null,
                icon = icon(c.id),
            )
        }.sortedBy { it.id }
    }

    /** The folder with this game's TROPCONF.SFM and TROPUSR.DAT, or null when the game has no trophy data yet. */
    fun trophyDir(serial: String?): File? = runCatching {
        val id = serial?.takeIf { it.isNotBlank() } ?: return null
        val installDir = Ps3Sfo.installDir(id) ?: return null
        val setName = File(installDir, "TROPDIR").listFiles()?.firstOrNull { it.isDirectory }?.name ?: return null
        val root = Ps3Sfo.storageRoot() ?: return null
        File(root, "config/dev_hdd0/home").listFiles()?.filter { it.isDirectory }
            ?.map { File(it, "trophy/$setName") }
            ?.firstOrNull { File(it, "TROPCONF.SFM").isFile }
    }.getOrNull()

    /** Full list for a game. Null: the game was never started (the core writes these files on first run) or has no trophies. */
    fun load(serial: String?): TrophySet? = runCatching {
        val dir = trophyDir(serial) ?: return null
        val conf = parseConf(File(dir, "TROPCONF.SFM").readBytes()) ?: return null
        val usrFile = File(dir, "TROPUSR.DAT")
        val usr = if (usrFile.isFile) parseUsr(usrFile.readBytes()) else null
        val list = merge(conf, usr) { id ->
            File(dir, "TROP%03d.PNG".format(id)).takeIf { it.isFile }
        }
        if (list.isEmpty()) null else TrophySet(conf.title, conf.detail, list, dir)
    }.getOrNull()
}
