package com.xenonlm.app

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.provider.FontRequest
import android.provider.FontsContract
import android.text.TextPaint
import android.text.style.MetricAffectingSpan
import java.io.File
import java.util.concurrent.ConcurrentHashMap

object Fonts {
    private val SYS = setOf("sans-serif", "sans-serif-light", "sans-serif-medium", "sans-serif-condensed", "sans-serif-smallcaps", "serif", "monospace", "serif-monospace", "casual", "cursive")
    private const val MAX_FILE = 1_500_000L
    private val base = ConcurrentHashMap<String, Typeface>()
    private val made = ConcurrentHashMap<String, Typeface>()
    private var dir: File? = null

    private fun fileOf(s: FontSpec): String = s.family.lowercase().replace(Regex("[^a-z0-9]"), "_") + "_" + s.weight + ".ttf"

    fun init(ctx: Context) {
        val d = File(ctx.applicationContext.filesDir, "fonts"); dir = d
        base.clear(); made.clear()
        for ((role, s) in Remote.conf.fonts) {
            val tf = if (s.family in SYS) Typeface.create(s.family, Typeface.NORMAL) else File(d, fileOf(s)).takeIf { it.isFile }?.let { f -> try { Typeface.createFromFile(f) } catch (_: Throwable) { null } }
            if (tf != null) base[role] = tf
        }
    }

    fun fetch(ctx: Context) {
        val app = ctx.applicationContext; val d = dir ?: return
        val want = Remote.conf.fonts.values.filter { it.family !in SYS }
        Bg.stream { synchronized(this) {
            d.mkdirs()
            val keep = want.map { fileOf(it) }.toSet()
            d.listFiles()?.forEach { if (it.name !in keep) it.delete() }
            for (s in want) {
                val f = File(d, fileOf(s)); if (f.isFile) continue
                try {
                    val q = "name=" + s.family + "&weight=" + s.weight
                    val r = FontsContract.fetchFonts(app, null, FontRequest("com.google.android.gms.fonts", "com.google.android.gms", q))
                    if (r.statusCode != FontsContract.FontFamilyResult.STATUS_OK) continue
                    val info = r.fonts.firstOrNull { it.resultCode == FontsContract.Columns.RESULT_CODE_OK } ?: continue
                    app.contentResolver.openFileDescriptor(info.uri, "r")?.use { pfd ->
                        if (pfd.statSize !in 1..MAX_FILE) return@use
                        val tmp = File(d, f.name + ".tmp")
                        java.io.FileInputStream(pfd.fileDescriptor).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                        if (tmp.length() in 1..MAX_FILE && try { Typeface.createFromFile(tmp); true } catch (_: Throwable) { false }) tmp.renameTo(f) else tmp.delete()
                    }
                } catch (_: Throwable) { }
            }
        } }
    }

    private fun weighted(tf: Typeface, w: Int): Typeface =
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(tf, w, false) else Typeface.create(tf, if (w >= 600) Typeface.BOLD else Typeface.NORMAL)

    fun ui(w: Int): Typeface {
        val b = base["ui"] ?: return when { w >= 600 -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD); w >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL); else -> Typeface.DEFAULT }
        return made.getOrPut("ui$w") { weighted(b, w) }
    }

    fun reply(): Typeface {
        val s = Remote.conf.fonts["reply"]; val b = base["reply"]
        if (b == null) return if (s != null && s.weight != 400) made.getOrPut("r") { weighted(Typeface.DEFAULT, s.weight) } else ui(400)
        return made.getOrPut("r") { weighted(b, s?.weight ?: 400) }
    }
    fun replySize(d: Float): Float = Remote.conf.fonts["reply"]?.size?.takeIf { it > 0f } ?: d

    fun code(): Typeface = base["code"]?.let { b -> made.getOrPut("c") { weighted(b, Remote.conf.fonts["code"]?.weight ?: 400) } } ?: Typeface.MONOSPACE
    fun codeSize(d: Float): Float = Remote.conf.fonts["code"]?.size?.takeIf { it > 0f } ?: d
}

class FaceSpan(private val tf: Typeface, private val scale: Float = 1f) : MetricAffectingSpan() {
    private fun on(p: Paint) { p.typeface = tf; if (scale != 1f) p.textSize = p.textSize * scale }
    override fun updateDrawState(p: TextPaint) = on(p)
    override fun updateMeasureState(p: TextPaint) = on(p)
}
