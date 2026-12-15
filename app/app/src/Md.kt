package com.xenonlm.app

import android.graphics.Canvas
import android.graphics.RectF
import android.graphics.Paint
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.BackgroundColorSpan
import android.text.style.ClickableSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import org.json.JSONObject
import java.util.Calendar

/** the message text rules, same as the website: <think> blocks, **bold**, `code`, ``` blocks, and "Sources:" links */
object Md {
    class Parts(val think: String, val answer: String, val done: Boolean)
    private val THINK = Regex("^\\s*<think>(.*?)(</think>|$)(.*)$", RegexOption.DOT_MATCHES_ALL)
    private val V1 = Regex("^(Let me |I split |I need |I compare |First, |The numbers |One of those |Distance |Each |Multiplication |Brackets |Division |\\d+% |You told me |That is not right|\\d+ x \\d+|In the ones place)")
    private val ANSWER = Regex("(^|\\s)Answer:\\s")
    fun split(t: String, live: Boolean): Parts {
        THINK.find(t)?.let { m -> return Parts(m.groupValues[1].trim(), m.groupValues[3].trim(), m.groupValues[2] == "</think>") }
        ANSWER.find(t)?.let { m ->
            if (m.range.first > 0) { val th = t.substring(0, m.range.first).trim(); val ans = t.substring(m.range.first).replace(Regex("^\\s*Answer:\\s*"), "").trim(); if (th.split(Regex("\\s+")).size >= 6) return Parts(th, ans, true) }
        }
        if (live && V1.containsMatchIn(t.trim())) return Parts(t.trim(), "", false)
        return Parts("", t, true)
    }
    fun answerOf(t: String): String = split(t, false).answer.ifEmpty { t }

    private val TOKENS = Regex("```([\\w+-]*)\\n?([\\s\\S]*?)(?:```|$)|`([^`\\n]+)`|\\*\\*([^*\\n]+)\\*\\*|(?<![\\w*])\\*(?![\\s*])([^*\\n]{1,400}?)(?<!\\s)\\*(?![\\w*])")
    fun color(name: String): Int = when (name) { "muted" -> Pal.MUTED; "faint" -> Pal.FAINT; else -> Pal.TEXT }
    private val SOURCES = Regex("(?im)^(Sources?:\\s*)(.+)$")
    private val DOMAIN = Regex("[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")

    fun sourceList(search: JSONObject?): List<JSONObject> {
        search ?: return emptyList(); val res = search.optJSONArray("results") ?: return emptyList(); val srcs = search.optJSONArray("sources")
        val set = HashSet<String>(); if (srcs != null) for (i in 0 until srcs.length()) set.add(srcs.optString(i))
        return (0 until res.length()).map { res.getJSONObject(it) }.filter { set.contains(it.optString("domain")) }
    }

    sealed class Seg { class Text(val text: SpannableStringBuilder) : Seg(); class Code(val code: String, val lang: String = "") : Seg() }

    /** splits an answer into paragraphs (one text view) and ``` blocks (bordered cards) */
    fun render(text: String, search: JSONObject?, caret: Boolean, onSource: (JSONObject) -> Unit): List<Seg> {
        val out = ArrayList<Seg>(); var sb = SpannableStringBuilder(); var last = 0
        fun flush() { if (sb.isNotEmpty()) out.add(Seg.Text(sb)); sb = SpannableStringBuilder() }
        val r = Remote.conf.md
        fun tint(s: Int, name: String) { if (name != "text") sb.setSpan(ForegroundColorSpan(color(name)), s, sb.length, 0) }
        for (m in TOKENS.findAll(text)) {
            val ok = when { m.groups[2] != null -> r.blocks; m.groups[3] != null -> r.code; m.groups[4] != null -> r.bold; else -> r.italic }
            if (!ok) continue
            sb.append(text, last, m.range.first); val s = sb.length
            when {
                m.groups[2] != null -> { flush(); out.add(Seg.Code(m.groupValues[2].trimEnd('\n'), m.groupValues[1].lowercase())) }
                m.groups[3] != null -> { sb.append(m.groupValues[3]); if (m.groupValues[3].length <= 26) sb.setSpan(InlineCodeSpan(), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) else { sb.setSpan(FaceSpan(Fonts.code(), r.codeSize), s, sb.length, 0); sb.setSpan(BackgroundColorSpan(Pal.S2), s, sb.length, 0) }; tint(s, r.codeColor) }
                m.groups[4] != null -> { sb.append(m.groupValues[4]); sb.setSpan(StyleSpan(Typeface.BOLD), s, sb.length, 0); tint(s, r.boldColor) }
                else -> { sb.append(m.groupValues[5]); sb.setSpan(StyleSpan(Typeface.ITALIC), s, sb.length, 0); tint(s, r.italicColor) }
            }
            last = m.range.last + 1
        }
        sb.append(text, last, text.length)
        val list = if (r.sources) sourceList(search) else emptyList(); val line = color(r.linkColor)
        if (list.isNotEmpty()) SOURCES.findAll(sb).lastOrNull()?.let { m ->
            val base = m.groups[2]!!.range.first
            for (d in DOMAIN.findAll(m.groupValues[2])) {
                val r = list.firstOrNull { it.optString("domain").equals(d.value, true) } ?: continue
                val a2 = base + d.range.first; val b2 = base + d.range.last + 1
                sb.setSpan(SrcSpan(line), a2, b2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                sb.setSpan(object : ClickableSpan() { override fun onClick(w: View) { onSource(r) }; override fun updateDrawState(ds: TextPaint) { } }, a2, b2, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
        if (caret) { val s = sb.length; sb.append('\u00A0'); sb.setSpan(CaretSpan(), s, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        flush(); if (out.isEmpty()) out.add(Seg.Text(SpannableStringBuilder()))
        return out
    }
}

/** `inline code`: monospace at .92em, a rounded S2 box with 7px sides and 7px corners, no effect on the line height (like the page) */
class InlineCodeSpan : ReplacementSpan() {
    private fun cp(paint: Paint): Paint = Paint(paint).apply { typeface = Fonts.code(); textSize = paint.textSize * Remote.conf.md.codeSize }
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = (cp(paint).measureText(text, start, end) + 14f * Host.act.resources.displayMetrics.density).toInt()
    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val d = Host.act.resources.displayMetrics.density; val p = cp(paint); val w = p.measureText(text, start, end) + 14f * d
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.S2 }; val fm = p.fontMetrics
        c.drawRoundRect(RectF(x, y + fm.ascent - d, x + w, y + fm.descent + d), 7f * d, 7f * d, bg)
        p.color = paint.color; c.drawText(text!!, start, end, x + 7f * d, y.toFloat(), p)
    }
}

/** a source link: the text with an underline 3px under the baseline in the faint colour (a.src) */
class SrcSpan(private val line: Int) : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = paint.measureText(text, start, end).toInt()
    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val d = Host.act.resources.displayMetrics.density; c.drawText(text!!, start, end, x, y.toFloat(), paint)
        val u = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = line }; val w = paint.measureText(text, start, end); c.drawRect(x, y + 3f * d, x + w, y + 3f * d + Math.max(1f, paint.textSize * 0.065f), u)
    }
}

/** the beating dot at the end of the text while a reply is being written */
class CaretSpan : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int = (12f * Host.act.resources.displayMetrics.density).toInt()     // 4px margin + 8px dot
    override fun draw(c: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val d = Host.act.resources.displayMetrics.density; val p = Paint(Paint.ANTI_ALIAS_FLAG); p.color = Pal.TEXT
        p.alpha = (255 * Caret.level).toInt(); c.drawCircle(x + 8f * d, y - paint.textSize * 0.265f, 4f * d, p)          // Wait: the dot pulses, it never changes size
    }
}
object Caret { var level = 1f }

object Fmt {
    val FILE_RE = Regex("^\\[File: ([^\\]\\n]{1,200})]\\n([\\s\\S]*?)\\n\\[End of file](?:\\n\\n)?")
    fun shortTitle(t: String): String { val s = t.replace(Regex("\\s+"), " ").trim(); return if (s.length > 48) s.substring(0, 47) + "…" else s.ifEmpty { L("New chat") } }
    private fun parseIso(iso: String): Long = try { val f = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US); f.timeZone = java.util.TimeZone.getTimeZone("UTC"); f.parse(iso.substring(0, 19))!!.time } catch (_: Throwable) { System.currentTimeMillis() }
    /** Today, Yesterday, "3 days ago", "Last week", "2 weeks ago", then the month */
    fun group(iso: String): String {
        val t = parseIso(iso); fun day(ms: Long): Long { val c = Calendar.getInstance(); c.timeInMillis = ms; c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); return c.timeInMillis }
        val n = Math.round((day(System.currentTimeMillis()) - day(t)) / 86400000.0).toInt()
        if (n <= 0) return L("Today"); if (n == 1) return L("Yesterday"); if (n < 7) return Remote.f("{n} days ago", "n" to n); if (n < 14) return L("Last week"); if (n < 31) return Remote.f("{n} weeks ago", "n" to n / 7)
        val now = Calendar.getInstance(); val d = Calendar.getInstance(); d.timeInMillis = t
        val f = if (d.get(Calendar.YEAR) == now.get(Calendar.YEAR)) java.text.SimpleDateFormat("MMMM", java.util.Locale.US) else java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.US)
        return f.format(java.util.Date(t))
    }
    fun friendly(e: Throwable): String {
        val m = e.message ?: ""
        return when {
            e is HttpErr && e.body.contains("quota", true) || m.contains("quota", true) -> L("You've used today's free GPU time. Try again later.")
            e is java.io.IOException || m.contains("timed out", true) || m.contains("Unable to resolve", true) -> L("Lost the connection. Tap retry.")
            e is AuthErr -> m
            m.isNotBlank() && e !is HttpErr -> m
            else -> L("Something went wrong.")
        }
    }
    fun tokens(n: Int): String = String.format(java.util.Locale.US, "%,d", n)
}
