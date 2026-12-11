package com.ps3k.ui.trophies

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.MediaStore
import com.ps3k.TrophyGrade
import com.ps3k.TrophySet
import com.ps3k.i18n.I18n

/**
 * The showcase card: one PNG with the game, the progress ring, the four counters and the points,
 * drawn with plain android.graphics so it needs no view tree. Made only when the button is pressed.
 */
object TrophyShowcase {
    private const val W = 1080
    private const val H = 640

    fun render(title: String, set: TrophySet, played: String): Bitmap {
        val bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(0xFF000000.toInt())
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        p.style = Paint.Style.STROKE; p.strokeWidth = 3f; p.color = 0x55CFE0FF
        c.drawRoundRect(RectF(12f, 12f, W - 12f, H - 12f), 40f, 40f, p)

        // ring
        val box = RectF(70f, 150f, 370f, 450f)
        p.strokeWidth = 30f; p.color = 0x1AFFFFFF
        c.drawArc(box, 0f, 360f, false, p)
        p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = 52f; p.color = 0x38CFE0FF
        c.drawArc(box, -90f, set.percent * 3.6f, false, p)
        p.strokeWidth = 30f; p.color = 0xFFCFE0FF.toInt()
        c.drawArc(box, -90f, set.percent * 3.6f, false, p)
        p.style = Paint.Style.FILL
        p.color = 0xFFFFFFFF.toInt(); p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 86f
        c.drawText("${set.percent}%", box.centerX(), box.centerY() + 30f, p)

        // text
        p.textAlign = Paint.Align.LEFT
        p.textSize = 52f
        c.drawText(ellipsize(title, p, W - 460f), 430f, 140f, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 34f; p.color = 0xFFB8C4DA.toInt()
        c.drawText(I18n.get("trophies.of").format(set.unlocked, set.total) + "  ·  " + I18n.get("trophies.points").format(set.points, set.totalPoints), 430f, 200f, p)
        if (played.isNotEmpty()) c.drawText(I18n.get("trophies.played").format(played), 430f, 248f, p)

        // counters
        var x = 430f
        TrophyGrade.values().forEach { g ->
            val col = when (g) {
                TrophyGrade.Platinum -> 0xFFCFE0FF.toInt()
                TrophyGrade.Gold -> 0xFFFFD27A.toInt()
                TrophyGrade.Silver -> 0xFFD8DEE9.toInt()
                TrophyGrade.Bronze -> 0xFFE0A878.toInt()
            }
            p.color = col and 0x00FFFFFF or 0x38000000
            c.drawCircle(x + 36f, 350f, 36f, p)
            p.color = col; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 36f; p.textAlign = Paint.Align.CENTER
            c.drawText(g.name.first().toString(), x + 36f, 363f, p)
            p.color = 0xFFFFFFFF.toInt(); p.textSize = 54f; p.textAlign = Paint.Align.LEFT
            c.drawText(set.count(g).toString(), x + 88f, 369f, p)
            x += 156f
        }

        p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 30f; p.color = 0x99FFFFFF.toInt(); p.textAlign = Paint.Align.RIGHT
        c.drawText("PS3K", W - 60f, H - 50f, p)
        return bmp
    }

    private fun ellipsize(s: String, p: Paint, maxW: Float): String {
        if (p.measureText(s) <= maxW) return s
        var n = s.length
        while (n > 1 && p.measureText(s, 0, n) + p.measureText("…") > maxW) n--
        return s.substring(0, n) + "…"
    }

    /** Saves to Download/PS3K/<name>.png through MediaStore; false when the system refuses. */
    fun save(context: Context, bmp: Bitmap, name: String): Boolean = runCatching {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/PS3K")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: return false
        values.clear(); values.put(MediaStore.Downloads.IS_PENDING, 0)
        resolver.update(uri, values, null, null)
        true
    }.getOrDefault(false)
}
