package com.ps3k.log

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log as AndroidLog
import java.io.File
import java.io.OutputStream
import java.io.PrintStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.LinkedBlockingQueue
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * PS3K logs. One writer thread, five channels, each in its own folder under
 * `<externalFilesDir>/logs/`:
 *
 *  - app    the Kotlin/Java side (everything that used to go to android.util.Log)
 *  - emu    the emulator core: stdout/stderr and its own messages
 *  - game   one file per game launch (`<serial>-<date>.log`), newest [GAME_KEEP] kept
 *  - ext    installed extensions: their output, downloads
 *  - crash  uncaught exceptions, one file each
 *
 * app, emu and ext rotate by size ([FILE_BYTES] per file, [FILE_KEEP] files); everything older
 * than [MAX_AGE_DAYS] days goes at start-up and the folder as a whole is held under [TOTAL_BYTES].
 * Every line also reaches logcat. [exportArchive] packs it all into Download/PS3K.
 */
object Ps3kLog {
    enum class Channel(val dir: String) { APP("app"), EMU("emu"), GAME("game"), EXT("ext"), CRASH("crash") }

    const val V = 2
    const val D = 3
    const val I = 4
    const val W = 5
    const val E = 6

    private const val FILE_BYTES = 1L shl 20
    private const val FILE_KEEP = 5
    private const val GAME_KEEP = 20
    private const val GAME_BYTES = 8L shl 20
    private const val MAX_AGE_DAYS = 14L
    private const val TOTAL_BYTES = 50L shl 20

    private class Entry(val channel: Channel, val level: Int, val tag: String, val msg: String, val time: Long)

    private val queue = LinkedBlockingQueue<Any>()
    private object Flush
    private class FlushMarker(val done: java.util.concurrent.CountDownLatch)

    @Volatile private var root: File? = null
    @Volatile private var minLevel = I
    @Volatile private var gameFile: File? = null
    @Volatile private var gameWritten = 0L
    @Volatile var gameContext: String = ""
        private set

    private val stamp = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue() = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)
    }
    private val sizes = HashMap<Channel, Long>()
    private val writers = HashMap<Channel, java.io.Writer>()

    /** Set once, as early as the application object. Before it, lines go to logcat only. */
    fun init(context: Context) {
        if (root != null) return
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "logs")
        Channel.values().forEach { File(dir, it.dir).mkdirs() }
        root = dir
        prune(dir)
        Thread({ loop() }, "ps3k-log").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }.start()
        installStreams()
        installCrashHandler(context.applicationContext)
        i("Ps3kLog", "log started: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
    }

    fun setVerbose(on: Boolean) { minLevel = if (on) V else I }

    // ---- the android.util.Log surface, so existing calls move over unchanged ----
    @JvmStatic fun v(tag: String, msg: String): Int = put(Channel.APP, V, tag, msg)
    @JvmStatic fun d(tag: String, msg: String): Int = put(Channel.APP, D, tag, msg)
    @JvmStatic fun i(tag: String, msg: String): Int = put(Channel.APP, I, tag, msg)
    @JvmStatic fun w(tag: String, msg: String): Int = put(Channel.APP, W, tag, msg)
    @JvmStatic fun e(tag: String, msg: String): Int = put(Channel.APP, E, tag, msg)
    @JvmStatic fun d(tag: String, msg: String, tr: Throwable?): Int = put(Channel.APP, D, tag, withTrace(msg, tr))
    @JvmStatic fun i(tag: String, msg: String, tr: Throwable?): Int = put(Channel.APP, I, tag, withTrace(msg, tr))
    @JvmStatic fun w(tag: String, msg: String, tr: Throwable?): Int = put(Channel.APP, W, tag, withTrace(msg, tr))
    @JvmStatic fun w(tag: String, tr: Throwable?): Int = put(Channel.APP, W, tag, withTrace("", tr))
    @JvmStatic fun e(tag: String, msg: String, tr: Throwable?): Int = put(Channel.APP, E, tag, withTrace(msg, tr))
    @JvmStatic fun getStackTraceString(tr: Throwable?): String = AndroidLog.getStackTraceString(tr)

    // ---- channels ----
    @JvmStatic fun emu(msg: String) { put(Channel.EMU, I, "core", msg) }
    @JvmStatic fun ext(msg: String) { put(Channel.EXT, I, "ext", msg) }
    @JvmStatic fun ext(level: Int, tag: String, msg: String) { put(Channel.EXT, level, tag, msg) }

    /** A game launch begins: its lines go to a file of their own until [endGame]. */
    fun startGame(serial: String, title: String, settingsSummary: String = "") {
        val dir = root ?: return
        endGame()
        val name = serial.ifBlank { "unknown" }.replace(Regex("[^A-Za-z0-9_.-]"), "_")
        val file = File(File(dir, Channel.GAME.dir), "$name-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.log")
        gameWritten = 0L
        gameFile = file
        gameContext = "$title / $serial"
        put(Channel.GAME, I, "game", "launch: $title ($serial)")
        if (settingsSummary.isNotBlank()) put(Channel.GAME, I, "game", settingsSummary)
        pruneGames(File(dir, Channel.GAME.dir))
    }

    fun endGame() {
        if (gameFile != null) put(Channel.GAME, I, "game", "end of session")
        flush()
        gameFile = null
        gameContext = ""
    }

    /** Waits for everything queued so far to reach disk (bounded, for the crash and export paths). */
    fun flush(timeoutMs: Long = 1500) {
        if (root == null) return
        val latch = java.util.concurrent.CountDownLatch(1)
        queue.offer(FlushMarker(latch))
        runCatching { latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) }
    }

    /**
     * Packs every channel, plus a device summary, into Download/PS3K/ps3k-logs-<date>.zip.
     * MediaStore needs no permission for a file the app creates. Returns the file's Uri, or null.
     */
    fun exportArchive(context: Context): Uri? {
        val dir = root ?: return null
        flush()
        return runCatching {
            val name = "ps3k-logs-${SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())}.zip"
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "application/zip")
                put(MediaStore.Downloads.RELATIVE_PATH, "Download/PS3K")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            resolver.openOutputStream(uri)?.use { out ->
                ZipOutputStream(out.buffered()).use { zip ->
                    zip.putNextEntry(ZipEntry("device.txt"))
                    zip.write(deviceSummary(context).toByteArray())
                    zip.closeEntry()
                    dir.walkTopDown().filter { it.isFile }.forEach { f ->
                        zip.putNextEntry(ZipEntry(f.relativeTo(dir).path))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                    // The RPCS3 core writes its own log (PS3K.log and rotated copies) into the compile-cache
                    // folder, which may be Download/PS3K/cache. That is where game and emulator messages
                    // really are, so the newest few go into the archive under core/.
                    coreLogs(context).forEach { f ->
                        zip.putNextEntry(ZipEntry("core/" + f.name))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
                }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
            i("Ps3kLog", "archive saved: Download/PS3K/$name")
            uri
        }.onFailure { e("Ps3kLog", "archive failed", it) }.getOrNull()
    }

    private fun coreLogs(context: Context): List<File> {
        val dirs = listOfNotNull(
            runCatching { android.system.Os.getenv("PS3K_CACHE_DIR") }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { File(it) },
            context.getExternalFilesDir(null)?.let { File(it, "cache") },
        )
        return dirs.flatMap { d ->
            d.listFiles { f -> f.isFile && f.length() in 1..(40L shl 20) && f.name.startsWith("PS3K") &&
                (f.name.contains(".log") || f.name.endsWith(".txt")) }?.toList().orEmpty()
        }.sortedByDescending { it.lastModified() }.take(4)
    }

    private fun deviceSummary(context: Context): String = buildString {
        val v = runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
        appendLine("PS3K ${v?.versionName} (${v?.longVersionCode})")
        appendLine("device=${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE})")
        appendLine("soc=${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        appendLine("android=${Build.VERSION.RELEASE} sdk=${Build.VERSION.SDK_INT}")
        appendLine("abi=${Build.SUPPORTED_ABIS.joinToString()}")
        appendLine("time=${Date()}")
    }

    // ---- internals ----
    private fun withTrace(msg: String, tr: Throwable?) =
        if (tr == null) msg else msg + (if (msg.isEmpty()) "" else "\n") + AndroidLog.getStackTraceString(tr)

    private fun put(channel: Channel, level: Int, tag: String, msg: String): Int {
        AndroidLog.println(level, "PS3K/$tag", msg)
        if (level >= minLevel && root != null) queue.offer(Entry(channel, level, tag, msg, System.currentTimeMillis()))
        return 0
    }

    private fun loop() {
        var lastFlush = System.currentTimeMillis()
        while (true) {
            val item = try { queue.poll(1000, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { return }
            runCatching {
                when (item) {
                    is Entry -> write(item)
                    is FlushMarker -> { writers.values.forEach { it.flush() }; item.done.countDown() }
                }
            }
            val now = System.currentTimeMillis()
            if (item == null || now - lastFlush > 1000) {
                runCatching { writers.values.forEach { it.flush() } }
                lastFlush = now
            }
        }
    }

    private fun levelChar(l: Int) = when (l) { V -> 'V'; D -> 'D'; I -> 'I'; W -> 'W'; else -> 'E' }

    private fun write(e: Entry) {
        val dir = root ?: return
        val line = "${stamp.get()!!.format(Date(e.time))} ${levelChar(e.level)}/${e.channel.dir}/${e.tag}: ${e.msg}\n"
        when (e.channel) {
            Channel.GAME -> {
                val f = gameFile ?: return
                if (gameWritten > GAME_BYTES) return
                gameWritten += line.length
                f.appendText(line)
            }
            Channel.CRASH -> File(File(dir, "crash"), "crash-${e.time}.txt").appendText(line)
            else -> {
                val folder = File(dir, e.channel.dir)
                var size = sizes[e.channel] ?: File(folder, "${e.channel.dir}.log").length()
                if (size + line.length > FILE_BYTES) {
                    writers.remove(e.channel)?.close()
                    rotate(folder, e.channel.dir)
                    size = 0
                }
                val w = writers.getOrPut(e.channel) { File(folder, "${e.channel.dir}.log").bufferedWriter() }
                w.write(line)
                sizes[e.channel] = size + line.length
            }
        }
    }

    /** app.log -> app.1.log -> … -> app.<keep-1>.log; the oldest is dropped. */
    private fun rotate(folder: File, base: String) {
        File(folder, "$base.${FILE_KEEP - 1}.log").delete()
        for (n in FILE_KEEP - 2 downTo 1) File(folder, "$base.$n.log").renameTo(File(folder, "$base.${n + 1}.log"))
        File(folder, "$base.log").renameTo(File(folder, "$base.1.log"))
    }

    private fun prune(dir: File) {
        val cutoff = System.currentTimeMillis() - MAX_AGE_DAYS * 86_400_000L
        dir.walkTopDown().filter { it.isFile && it.lastModified() < cutoff }.forEach { it.delete() }
        pruneGames(File(dir, Channel.GAME.dir))
        var files = dir.walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toMutableList()
        var total = files.sumOf { it.length() }
        while (total > TOTAL_BYTES && files.isNotEmpty()) { val f = files.removeAt(0); total -= f.length(); f.delete() }
    }

    private fun pruneGames(folder: File) {
        folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(GAME_KEEP)?.forEach { it.delete() }
    }

    /** stdout/stderr of the process (native Console output among it) go to the emu channel too. */
    private fun installStreams() {
        runCatching {
            System.setOut(PrintStream(LineTee(System.out, "stdout", I), true))
            System.setErr(PrintStream(LineTee(System.err, "stderr", W), true))
        }
    }

    private class LineTee(private val original: PrintStream, private val tag: String, private val level: Int) : OutputStream() {
        private val buf = StringBuilder()
        override fun write(b: Int) {
            original.write(b)
            if (b == '\n'.code) emit() else if (b != '\r'.code) buf.append(b.toChar())
        }
        override fun write(b: ByteArray, off: Int, len: Int) {
            original.write(b, off, len)
            val s = String(b, off, len, Charsets.UTF_8)
            for (c in s) if (c == '\n') emit() else if (c != '\r') buf.append(c)
        }
        override fun flush() = original.flush()
        private fun emit() {
            if (buf.isNotEmpty()) {
                // Straight to the queue: put() would echo into logcat, which stdout already reaches.
                if (root != null) queue.offer(Entry(Channel.EMU, level, tag, buf.toString(), System.currentTimeMillis()))
                buf.setLength(0)
            }
        }
    }

    /** Newest crash report the user has not dismissed yet, or null. */
    fun unseenCrash(): File? {
        val dir = File(root ?: return null, "crash")
        return dir.listFiles { f -> f.name.startsWith("crash-") && f.name.endsWith(".txt") }
            ?.filter { !File(it.path + ".seen").exists() }
            ?.maxByOrNull { it.name }
    }

    /** Hide the banner for every crash report that exists now. */
    fun markCrashesSeen() {
        val dir = File(root ?: return, "crash")
        dir.listFiles { f -> f.name.endsWith(".txt") }?.forEach { runCatching { File(it.path + ".seen").createNewFile() } }
    }

    private fun installCrashHandler(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                put(Channel.CRASH, E, "crash",
                    "thread=${thread.name} game=${gameContext.ifBlank { "-" }}\n" + AndroidLog.getStackTraceString(throwable))
                flush(2000)
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
