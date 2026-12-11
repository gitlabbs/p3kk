// SPDX-License-Identifier: GPL-3.0+
package com.ps3k.extensions

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import com.ps3k.log.Ps3kLog
import dalvik.system.DexClassLoader
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream

/**
 * Installs, loads and removes extensions.
 *
 * Layout under filesDir/extensions/<id>/: manifest.json, the dex named by the manifest and
 * whatever data files the archive carries. Persistent extension data lives apart, under
 * filesDir/extension-data/<id>/, so an update never wipes it.
 *
 * manifest.json: {"id":"store","name":"Name","version":"1.0","apiVersion":1,
 *   "entry":"pkg.EntryClass","dex":"classes.dex","title":"Rail label","config":{"k":"v"}}
 */
object ExtensionManager {
    const val API_VERSION = 1
    private const val MAX_TOTAL_BYTES = 300L * 1024 * 1024
    private val ID_RE = Regex("[a-z0-9][a-z0-9_-]{1,39}")

    class Manifest(
        val id: String, val name: String, val version: String, val title: String,
        val entry: String, val dex: String, val config: Map<String, String>,
    )

    /** One installed extension. [ext] is null when it is installed but did not load. */
    class Entry(val manifest: Manifest, val ext: Ps3kExtension?, val error: String?)

    /** Installed extensions, observable from Compose. */
    val entries = mutableStateListOf<Entry>()

    /** An update was unpacked and waits for the next start. */
    val pendingRestart = mutableStateListOf<String>()

    private lateinit var app: Context

    private fun root() = File(app.filesDir, "extensions")

    /** Called once from Application.onCreate. */
    fun init(context: Context) {
        app = context.applicationContext
        val root = root().apply { mkdirs() }
        // Finish updates that were waiting for a restart.
        root.listFiles()?.filter { it.isDirectory && it.name.endsWith(".new") }?.forEach { pending ->
            val target = File(root, pending.name.removeSuffix(".new"))
            runCatching {
                target.deleteRecursively()
                pending.renameTo(target)
            }.onFailure { Ps3kLog.ext("update swap failed for ${target.name}: ${it.message}") }
        }
        File(root, ".staging").deleteRecursively()
        root.listFiles()?.filter { it.isDirectory && !it.name.startsWith(".") }?.sortedBy { it.name }?.forEach { loadOne(it) }
    }

    private fun parseManifest(dir: File): Manifest? = runCatching {
        val j = JSONObject(File(dir, "manifest.json").readText())
        val cfg = HashMap<String, String>()
        j.optJSONObject("config")?.let { c -> c.keys().forEach { k -> cfg[k] = c.optString(k) } }
        val name = j.getString("name")
        Manifest(
            id = j.getString("id"), name = name, version = j.optString("version", "?"),
            title = j.optString("title", name), entry = j.getString("entry"),
            dex = j.optString("dex", "classes.dex"), config = cfg,
        ).takeIf { j.optInt("apiVersion", 0) == API_VERSION && ID_RE.matches(it.id) }
    }.getOrNull()

    private fun loadOne(dir: File) {
        val m = parseManifest(dir)
        if (m == null) {
            Ps3kLog.ext("skip ${dir.name}: bad manifest or api version")
            return
        }
        val marker = File(dir, ".loading")
        if (marker.exists()) {
            // The previous start died while this extension was loading: do not do it again.
            entries.add(Entry(m, null, "Прошлая загрузка завершилась сбоем. Переустановите или удалите расширение."))
            return
        }
        marker.writeText("1")
        try {
            val dex = File(dir, m.dex).apply { setReadOnly() } // Android 14+ refuses writable dex
            val loader = DexClassLoader(dex.absolutePath, null, null, ExtensionManager::class.java.classLoader)
            val ext = Class.forName(m.entry, true, loader).getDeclaredConstructor().newInstance() as Ps3kExtension
            ext.onLoad(HostImpl(m, dir))
            entries.add(Entry(m, ext, null))
            Ps3kLog.ext("loaded ${m.id} ${m.version}")
        } catch (t: Throwable) {
            Ps3kLog.ext("load ${m.id} failed: $t")
            entries.add(Entry(m, null, t.javaClass.simpleName + ": " + (t.message ?: "")))
        } finally {
            marker.delete()
        }
    }

    /** Unpacks the zip behind [uri]. Returns null on success or a message for the user. */
    fun install(context: Context, uri: Uri): String? {
        val root = root().apply { mkdirs() }
        val staging = File(root, ".staging")
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            var total = 0L
            val input = context.contentResolver.openInputStream(uri) ?: return "Не удалось открыть файл."
            ZipInputStream(input.buffered()).use { zip ->
                val canon = staging.canonicalPath + File.separator
                var e = zip.nextEntry
                while (e != null) {
                    if (!e.isDirectory) {
                        val out = File(staging, e.name.replace('\\', '/'))
                        if (!out.canonicalPath.startsWith(canon)) return "Небезопасный путь в архиве: ${e.name}"
                        out.parentFile?.mkdirs()
                        out.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            while (true) {
                                val n = zip.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_TOTAL_BYTES) return "Архив слишком большой."
                                o.write(buf, 0, n)
                            }
                        }
                    }
                    e = zip.nextEntry
                }
            }
            val m = parseManifest(staging)
                ?: return "Это не расширение PS3K или версия API не поддерживается (нужна $API_VERSION)."
            if (!File(staging, m.dex).isFile) return "В архиве нет файла ${m.dex}."
            File(staging, m.dex).setReadOnly()
            val alive = entries.any { it.manifest.id == m.id }
            return if (alive) {
                val pending = File(root, "${m.id}.new")
                pending.deleteRecursively()
                if (!staging.renameTo(pending)) return "Не удалось сохранить обновление."
                if (m.id !in pendingRestart) pendingRestart.add(m.id)
                "Обновление распаковано. Перезапустите приложение, чтобы применить."
            } else {
                val target = File(root, m.id)
                target.deleteRecursively()
                if (!staging.renameTo(target)) return "Не удалось установить расширение."
                loadOne(target)
                null
            }
        } catch (t: Throwable) {
            Ps3kLog.ext("install failed: $t")
            return "Ошибка установки: ${t.message ?: t.javaClass.simpleName}"
        } finally {
            staging.deleteRecursively()
        }
    }

    /** Deletes the files. A loaded extension stays active until the app restarts. Data is kept
     *  unless [withData]. Returns true when it needs a restart to disappear completely. */
    fun remove(id: String, withData: Boolean): Boolean {
        val loaded = entries.firstOrNull { it.manifest.id == id }
        File(root(), id).deleteRecursively()
        File(root(), "$id.new").deleteRecursively()
        if (withData) File(app.filesDir, "extension-data/$id").deleteRecursively()
        pendingRestart.remove(id)
        if (loaded != null) entries.remove(loaded)
        return loaded?.ext != null
    }

    fun gameDeleted(serial: String) =
        entries.forEach { e -> e.ext?.let { runCatching { it.onGameDeleted(serial) } } }

    internal fun pauseRequested() =
        entries.forEach { e -> e.ext?.let { runCatching { it.onPauseRequested() } } }

    /** Loaded extensions that have a screen, for the library rail. */
    fun screens(): List<Entry> = entries.filter { e -> e.ext != null && runCatching { e.ext.hasScreen() }.getOrDefault(false) }

    private class HostImpl(private val m: Manifest, override val packageDir: File) : ExtensionHost {
        override val context: Context get() = app
        override val dataDir: File = File(app.filesDir, "extension-data/${m.id}").apply { mkdirs() }
        override val config: Map<String, String> = m.config
        override fun showProgress(text: String, percent: Int, pausable: Boolean) =
            ExtensionService.show(app, m.title, text, percent, pausable)
        override fun finishProgress(doneText: String?) = ExtensionService.finish(app, m.title, doneText)
        override fun notifyDone(text: String, key: Int) = ExtensionService.notifyDone(app, m.title, text, key)
    }
}
