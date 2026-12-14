package com.xenonlm.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.zip.ZipInputStream

object Stt {
    private const val URL_ZIP = "https://alphacephei.com/vosk/models/vosk-model-small-en-us-0.15.zip"
    private const val SHA = "30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498"
    private const val ZIP_BYTES = 41205931L
    private const val MAX_UNZIPPED = 96L * 1024 * 1024
    const val SIZE_MB = 41
    private val main = Handler(Looper.getMainLooper())
    private val lock = Any()
    private var model: org.vosk.Model? = null; private var users = 0; private var dropAt = 0L
    @Volatile var downloading = false; private set

    private fun root(ctx: Context) = File(ctx.filesDir, "stt")
    private fun dir(ctx: Context) = File(root(ctx), "en")
    fun ready(ctx: Context): Boolean = File(dir(ctx), "ok").isFile

    fun download(ctx: Context, progress: (Float) -> Unit): Unit {
        if (ready(ctx)) return
        downloading = true
        val base = root(ctx); val zip = File(base, "dl.zip"); val tmp = File(base, "tmp")
        try {
            base.mkdirs(); zip.delete(); tmp.deleteRecursively()
            val c = URL(URL_ZIP).openConnection() as HttpURLConnection
            c.connectTimeout = 15000; c.readTimeout = 30000; c.instanceFollowRedirects = true; c.setRequestProperty("User-Agent", "XenonLM")
            try {
                if (c.responseCode != 200) throw Exception("Couldn't download the speech model")
                val md = MessageDigest.getInstance("SHA-256"); var got = 0L; val buf = ByteArray(64 * 1024); var lastP = -1
                c.inputStream.use { inp -> FileOutputStream(zip).use { out ->
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        got += n; if (got > ZIP_BYTES) throw Exception("The speech model download looks wrong")
                        md.update(buf, 0, n); out.write(buf, 0, n)
                        val p = (got * 100 / ZIP_BYTES).toInt(); if (p != lastP) { lastP = p; val f = got.toFloat() / ZIP_BYTES; main.post { progress(f * 0.92f) } }
                    }
                } }
                if (got != ZIP_BYTES || md.digest().joinToString("") { "%02x".format(it) } != SHA) throw Exception("The speech model download looks wrong")
            } finally { c.disconnect() }
            unzip(zip, tmp); main.post { progress(1f) }
            File(tmp, "ok").writeText("vosk-model-small-en-us-0.15")
            val d = dir(ctx); d.deleteRecursively(); if (!tmp.renameTo(d)) throw Exception("Couldn't set up the speech model")
        } catch (e: java.io.IOException) { throw Exception("Couldn't download the speech model. Check your connection") }
        finally { zip.delete(); tmp.deleteRecursively(); downloading = false }
    }
    private fun unzip(zip: File, to: File) {
        val top = to.canonicalFile; var total = 0L; val buf = ByteArray(64 * 1024)
        ZipInputStream(zip.inputStream().buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val rel = e.name.substringAfter('/', "")
                if (rel.isEmpty() || rel.startsWith("/") || rel.contains("..") || rel.contains('\\')) continue
                val f = File(top, rel).canonicalFile
                if (!f.path.startsWith(top.path + File.separator)) continue
                if (e.isDirectory) { f.mkdirs(); continue }
                f.parentFile?.mkdirs()
                FileOutputStream(f).use { out -> while (true) { val n = z.read(buf); if (n < 0) break; total += n; if (total > MAX_UNZIPPED) throw Exception("The speech model looks wrong"); out.write(buf, 0, n) } }
            }
        }
        if (!File(top, "am/final.mdl").isFile) throw Exception("The speech model looks wrong")
    }

    fun take(ctx: Context): org.vosk.Model = synchronized(lock) {
        users++; dropAt = 0L
        model ?: try { org.vosk.LibVosk.setLogLevel(org.vosk.LogLevel.WARNINGS); org.vosk.Model(dir(ctx).path) } catch (e: Throwable) { users--; File(dir(ctx), "ok").delete(); throw Exception("The speech model needs to download again") }.also { model = it }
    }
    fun give() {
        synchronized(lock) { users = Math.max(0, users - 1); if (users > 0) return; dropAt = System.currentTimeMillis() + 60_000L }
        main.postDelayed({ synchronized(lock) { if (users == 0 && dropAt != 0L && System.currentTimeMillis() >= dropAt) { model?.close(); model = null; dropAt = 0L } } }, 60_500L)
    }

    fun tidy(raw: String): String {
        var t = raw.trim().replace(Regex("\\s+"), " "); if (t.isEmpty()) return t
        t = t.replace(Regex("\\bi\\b"), "I").replace(Regex("\\bi'(m|ll|d|ve)\\b")) { "I'" + it.groupValues[1] }
        return t.substring(0, 1).uppercase() + t.substring(1)
    }
    private fun said(json: String): String = try { JSONObject(json).optString("text") } catch (_: Throwable) { "" }

    fun transcribe(ctx: Context, pcm: ByteArray, onPart: ((Float) -> Unit)? = null): String {
        val m = take(ctx)
        try {
            val r = org.vosk.Recognizer(m, Recorder.RATE.toFloat()); val sb = StringBuilder(); val step = 8000; var i = 0; var lastP = -1
            try {
                while (i < pcm.size) {
                    val n = Math.min(step, pcm.size - i); val chunk = if (i == 0 && n == pcm.size) pcm else pcm.copyOfRange(i, i + n)
                    if (r.acceptWaveForm(chunk, n)) sb.append(' ').append(said(r.result))
                    i += n; val p = (i * 100L / pcm.size).toInt(); if (onPart != null && p != lastP) { lastP = p; val f = i.toFloat() / pcm.size; main.post { onPart(f) } }
                }
                sb.append(' ').append(said(r.finalResult))
            } finally { r.close() }
            return tidy(sb.toString())
        } finally { give() }
    }
}

class Dictation(private val ctx: Context) {
    val rec = Recorder()
    @Volatile private var live = false; private var worker: Thread? = null
    private val sb = StringBuilder(); @Volatile private var fed = 0; @Volatile private var failed: String? = null
    private val main = Handler(Looper.getMainLooper()); private var said = ""
    var onText: ((String) -> Unit)? = null
    val seconds get() = rec.seconds
    val startedAt get() = rec.startedAt

    fun start(): Boolean {
        if (!rec.start()) return false
        live = true
        worker = Thread {
            try {
                val m = Stt.take(ctx)
                try {
                    val k = org.vosk.Recognizer(m, Recorder.RATE.toFloat())
                    try {
                        while (true) {
                            val end = rec.size
                            if (end - fed >= 3200 || (!live && end > fed)) {
                                val b = rec.pcm(fed, end); fed = end
                                val part = if (k.acceptWaveForm(b, b.size)) { sb.append(' ').append(JSONObject(k.result).optString("text")); "" } else JSONObject(k.partialResult).optString("partial")
                                if (live) show(sb.toString() + " " + part)
                            } else if (!live) break else Thread.sleep(40)
                        }
                        sb.append(' ').append(JSONObject(k.finalResult).optString("text"))
                    } finally { k.close() }
                } finally { Stt.give() }
            } catch (e: InterruptedException) { } catch (e: Throwable) { failed = e.message ?: "Couldn't turn that into text" }
        }.also { it.isDaemon = true; it.priority = Thread.NORM_PRIORITY - 1; it.start() }
        return true
    }
    private fun show(raw: String) {
        val t = Stt.tidy(raw); if (t == said) return; said = t
        main.post { if (live) onText?.invoke(t) }
    }
    fun finish(): String {
        rec.stop(); live = false
        try { worker?.join(20_000) } catch (_: Throwable) {}
        failed?.let { throw Exception(it) }
        return Stt.tidy(sb.toString())
    }
    fun cancel() { rec.stop(); live = false; worker?.interrupt() }
}
