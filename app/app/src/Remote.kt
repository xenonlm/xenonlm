package com.xenonlm.app

import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

object Remote {
    @Volatile var conf: Conf = Conf.EMPTY; private set
    @Volatile private var code = 0L
    private var file: File? = null
    private var etag = ""
    @Volatile var changed: (() -> Unit)? = null

    fun init(ctx: Context) {
        val app = ctx.applicationContext
        code = try { val p = app.packageManager.getPackageInfo(app.packageName, 0); if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong() } catch (_: Throwable) { 0L }
        val f = File(app.filesDir, "rc.json"); file = f
        try {
            if (f.exists() && f.length() in 1..(Conf.MAX_BYTES * 2L)) {
                val j = JSONObject(f.readText())
                Conf.parse(j.optString("p", ""))?.let { conf = it; etag = j.optString("e", "") }
            }
        } catch (_: Throwable) { }
    }

    fun refresh(ctx: Context) {
        val app = ctx.applicationContext
        Bg.run({ fetch() }) { r -> if (r.getOrNull() == true) { Fonts.fetch(app); try { changed?.invoke() } catch (_: Throwable) { } } }
    }

    private fun fetch(): Boolean {
        val c = URL(Cfg.SITE + "/app-config.json").openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 6000; c.readTimeout = 6000; c.instanceFollowRedirects = false
            if (etag.isNotEmpty()) c.setRequestProperty("If-None-Match", etag)
            val status = c.responseCode
            if (status != 200) return false
            val body = c.inputStream.use { s ->
                val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192); var n = 0
                while (true) { val r = s.read(buf); if (r < 0) break; n += r; if (n > Conf.MAX_BYTES * 2) return false; out.write(buf, 0, r) }
                out.toString("UTF-8")
            }
            return accept(body, c.getHeaderField("ETag") ?: "")
        } catch (_: Throwable) { return false } finally { c.disconnect() }
    }

    fun accept(body: String, tag: String): Boolean {
        if (body.length > Conf.MAX_BYTES) return false
        val p = body
        val next = Conf.parse(p) ?: return false
        if (next.serial < conf.serial) return false
        val f = file ?: return false
        try {
            val tmp = File(f.parentFile, "rc.tmp")
            tmp.writeText(JSONObject().put("p", p).put("e", tag.take(200)).toString())
            if (!tmp.renameTo(f)) { tmp.delete(); return false }
        } catch (_: Throwable) { return false }
        etag = tag.take(200); conf = next
        return true
    }

    fun s(text: String): String = conf.strings[text] ?: text

    fun f(text: String, vararg args: Pair<String, Any>): String {
        var out = s(text)
        for ((k, v) in args) out = out.replace("{$k}", v.toString())
        return out
    }

    fun on(name: String, default: Boolean = true): Boolean {
        val fl = conf.flags[name] ?: return default
        if (fl.min > 0 && code < fl.min) return default
        if (fl.max > 0 && code > fl.max) return default
        return fl.on
    }

    fun inRange(min: Long, max: Long): Boolean = (min <= 0 || code >= min) && (max <= 0 || code <= max)

    fun actions(): List<RAct> = (conf.actions ?: Conf.ACT_IDS.map { RAct(it, "", 0, 0) }).filter { inRange(it.min, it.max) }

    fun tooOld(): Boolean = conf.minCode > 0 && code in 1 until conf.minCode
}

fun L(text: String): String = Remote.s(text)
