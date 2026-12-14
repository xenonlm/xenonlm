package com.xenonlm.app

import android.animation.ValueAnimator
import android.content.Context
import android.view.View
import android.widget.LinearLayout
import java.math.BigDecimal
import java.math.MathContext
import java.util.Locale

class Cmd(val name: String, val icon: String, val hint: String, val takesArg: Boolean)

object Commands {
    val all = listOf(
        Cmd("rename", "cmd-rename", "Rename this chat", true),
        Cmd("export", "cmd-export", "Save this chat as a JSONL file", false),
        Cmd("clear", "cmd-clear", "Remove every message, keep the chat", false),
        Cmd("temp", "cmd-temp", "Temperature for this chat, 0 to 1.5", true),
        Cmd("calc", "cmd-calc", "Work out math, like 12*(3+4)", true))

    fun parse(t: String): Pair<Cmd, String>? {
        if (!t.startsWith("/")) return null
        val body = t.substring(1); val name = body.takeWhile { !it.isWhitespace() }.lowercase(Locale.US)
        val c = all.firstOrNull { it.name == name } ?: return null
        return c to body.substring(name.length).trim()
    }
    fun matches(t: String): List<Cmd> {
        if (!t.startsWith("/") || t.length > 300 || t.contains('\n')) return emptyList()
        val body = t.substring(1); val name = body.takeWhile { !it.isWhitespace() }.lowercase(Locale.US)
        return if (name.length < body.length) all.filter { it.name == name } else all.filter { it.name.startsWith(name) }
    }

    private fun key(chat: String?) = "temp:" + (chat ?: "new")
    fun temp(chat: String?): Double? = Prefs.str(key(chat))?.toDoubleOrNull()?.takeIf { it in 0.0..1.5 }
    fun setTemp(chat: String?, v: Double?) = Prefs.set(key(chat), v?.let { String.format(Locale.US, "%.2f", it) })
    fun adopt(chat: String) { val v = temp(null) ?: return; setTemp(chat, v); setTemp(null, null) }
    fun forget(chat: String) = setTemp(chat, null)
    fun readTemp(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() && it in 0.0..1.5 }
    fun label(v: Double) = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.').ifEmpty { "0" }
}

object Calc {
    class Bad(msg: String) : Exception(msg)
    fun eval(src: String): Double = P(src.replace('×', '*').replace('÷', '/').replace('−', '-').filterNot { it.isWhitespace() }).parse()
    fun format(v: Double): String {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return v.toLong().toString()
        val bd = BigDecimal(v).round(MathContext(12)).stripTrailingZeros()
        return if (Math.abs(v) >= 1e-6 && Math.abs(v) < 1e15) bd.toPlainString() else bd.toString()
    }
    private class P(val s: String) {
        var i = 0; var depth = 0
        fun parse(): Double {
            if (s.isEmpty()) throw Bad("Type some math after /calc, like /calc 12*(3+4)")
            if (s.length > 200) throw Bad("That's too long to work out")
            val v = expr()
            if (i != s.length) throw Bad("Couldn't read “" + s.substring(i).take(12) + "”")
            if (v.isNaN() || v.isInfinite()) throw Bad("That has no finite answer")
            return v
        }
        fun peek(): Char = if (i < s.length) s[i] else '\u0000'
        fun expr(): Double { var v = term(); while (true) { when (peek()) { '+' -> { i++; v += term() }; '-' -> { i++; v -= term() }; else -> return v } } }
        fun term(): Double {
            var v = unary()
            while (true) {
                when (peek()) {
                    '*' -> { i++; v *= unary() }
                    '/' -> { i++; val d = unary(); if (d == 0.0) throw Bad("Can't divide by zero"); v /= d }
                    '%' -> { i++; val d = unary(); if (d == 0.0) throw Bad("Can't divide by zero"); v %= d }
                    else -> return v
                }
            }
        }
        fun unary(): Double { nest(); try { return when (peek()) { '-' -> { i++; -unary() }; '+' -> { i++; unary() }; else -> power() } } finally { depth-- } }
        fun power(): Double { val b = atom(); if (peek() == '^') { i++; return Math.pow(b, unary()) }; return b }
        fun nest() { if (++depth > 60) throw Bad("That's nested too deeply") }
        fun atom(): Double {
            val c = peek()
            if (c == '(') { i++; val v = expr(); if (peek() != ')') throw Bad("A bracket isn't closed"); i++; return v }
            if (c.isDigit() || c == '.') {
                val st = i; while (peek().isDigit() || peek() == '.') i++
                return s.substring(st, i).toDoubleOrNull() ?: throw Bad("Couldn't read the number “" + s.substring(st, i) + "”")
            }
            if (c.isLetter()) {
                val st = i; while (peek().isLetter()) i++; val name = s.substring(st, i).lowercase(Locale.US)
                when (name) { "pi" -> return Math.PI; "e" -> return Math.E }
                if (peek() != '(') throw Bad("Unknown name “$name”")
                i++; val a = expr(); if (peek() != ')') throw Bad("A bracket isn't closed"); i++
                return when (name) {
                    "sqrt" -> { if (a < 0) throw Bad("Can't take the square root of a negative number"); Math.sqrt(a) }
                    "abs" -> Math.abs(a); "sin" -> Math.sin(a); "cos" -> Math.cos(a); "tan" -> Math.tan(a)
                    "ln" -> { if (a <= 0) throw Bad("ln needs a number above zero"); Math.log(a) }
                    "log" -> { if (a <= 0) throw Bad("log needs a number above zero"); Math.log10(a) }
                    "round" -> Math.rint(a); "floor" -> Math.floor(a); "ceil" -> Math.ceil(a)
                    else -> throw Bad("Unknown function “$name”")
                }
            }
            throw Bad(if (c == '\u0000') "The math ends too early" else "Couldn't read “$c”")
        }
    }
}

class CmdPalette(ctx: Context, private val pick: (Cmd) -> Unit) : LinearLayout(ctx) {
    private var shown: List<Cmd> = emptyList(); private var anim: ValueAnimator? = null; var open = false; private set
    init { orientation = VERTICAL; background = box(Pal.S1, 16f, ctx, Pal.LINE_HI); setPadding(ctx.px(6f), ctx.px(6f), ctx.px(6f), ctx.px(6f)); visibility = View.GONE; elevation = ctx.fdp(6f) }
    private fun row(c: Cmd): View {
        val ctx = context
        val r = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(ctx.px(12f), ctx.px(9f), ctx.px(12f), ctx.px(9f)); isClickable = true; isFocusable = true; contentDescription = "/" + c.name + ", " + c.hint }
        r.addView(Ico(ctx, c.icon, 19, 1.8f, Pal.TEXT), LayoutParams(ctx.px(19f), ctx.px(19f)).apply { rightMargin = ctx.px(12f) })
        val col = LinearLayout(ctx).apply { orientation = VERTICAL }
        col.addView(text(ctx, "/" + c.name, 15f, Pal.TEXT, weight = 600, lh = 1.35f)); col.addView(text(ctx, c.hint, 12.5f, Pal.MUTED, lh = 1.35f))
        r.addView(col, LayoutParams(0, WRAP, 1f)); r.pressFx(); r.setOnClickListener { pick(c) }
        return r
    }
    fun update(list: List<Cmd>) {
        if (list.isEmpty()) return hide()
        if (open && list == shown) return
        val from = if (open) height else 0
        val fresh = list.filter { it !in shown || !open }
        removeAllViews(); for (c in list) addView(row(c), LayoutParams(MATCH, WRAP)); shown = list
        val w = (parent as? View)?.width ?: width
        measure(MeasureSpec.makeMeasureSpec(Math.max(1, w), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val to = measuredHeight; val wasOpen = open; open = true; visibility = View.VISIBLE
        for (k in 0 until childCount) { val v = getChildAt(k); if (shown[k] in fresh) Motion.arrive(v, if (wasOpen) 0L else 40L + k * 30L) }
        grow(from, to, if (wasOpen) 1f else 0f) { layoutParams.height = WRAP; requestLayout() }
    }
    fun hide() {
        if (!open) return; open = false; shown = emptyList()
        grow(height, 0, 1f) { visibility = View.GONE; removeAllViews(); layoutParams.height = WRAP; requestLayout() }
    }
    private fun grow(from: Int, to: Int, a0: Float, end: () -> Unit) {
        anim?.cancel(); layoutParams.height = from; alpha = a0; requestLayout()
        val closing = to == 0
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = if (closing) Motion.CHANGE + 40 else Motion.MOVE; interpolator = Motion.CURVE
            addUpdateListener { v -> val f = v.animatedValue as Float; layoutParams.height = (from + (to - from) * f).toInt(); alpha = if (closing) 1f - f else a0 + (1f - a0) * f; requestLayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(x: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(x: android.animation.Animator) { if (!cancelled) end() }
            })
            start()
        }
    }
}
