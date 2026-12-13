package com.ps3k

import android.content.Context
import java.io.File

/**
 * Отметка «игра подготовлена» для кнопки «Подготовить игру». Ничего не запускает: подготовка идёт
 * только по нажатию, по одной игре. Отметка привязана к подписи EBOOT (размер:дата), поэтому
 * после обновления игры она сама пропадает.
 */
object PrepareMarks {
    private const val PREFS = "ps3k_prepared"

    private fun signature(eboot: File) = "${eboot.length()}:${eboot.lastModified()}"
    private fun serialOf(eboot: File): String? = eboot.parentFile?.parentFile?.name

    fun markDone(context: Context, ebootPath: String) {
        val f = File(ebootPath).takeIf { it.isFile } ?: return
        val serial = serialOf(f) ?: return
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(serial, signature(f)).apply()
    }

    fun isDone(context: Context, ebootPath: String): Boolean {
        val f = File(ebootPath).takeIf { it.isFile } ?: return false
        val serial = serialOf(f) ?: return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(serial, null) == signature(f)
    }
}
