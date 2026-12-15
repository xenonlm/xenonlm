package com.xenonlm.app

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

class Tick(ctx: Context, label: CharSequence) : LinearLayout(ctx) {
    var checked = false; private set
    var onChange: ((Boolean) -> Unit)? = null
    private val boxV = FrameLayout(ctx)
    private val mark = Ico(ctx, "check", 14, 2.2f, Pal.INK)
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true
        setPadding(0, ctx.px(6f), 0, ctx.px(6f)); contentDescription = label
        boxV.addView(mark, FrameLayout.LayoutParams(ctx.px(14f), ctx.px(14f), Gravity.CENTER))
        addView(boxV, LayoutParams(ctx.px(22f), ctx.px(22f)))
        addView(text(ctx, label, 15f, Pal.TEXT, lh = 1.4f), LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.px(12f) })
        paint(); setOnClickListener { checked = !checked; paint(); if (checked) Motion.pop(mark); onChange?.invoke(checked) }
    }
    private fun paint() {
        boxV.background = box(if (checked) Pal.TEXT else Color.TRANSPARENT, 7f, context, if (checked) Pal.TEXT else Pal.LINE_HI)
        mark.visibility = if (checked) View.VISIBLE else View.INVISIBLE
        isSelected = checked
    }
}

object AgeGate {
    @Volatile var ok = false; private set
    private var sheet: Sheet? = null
    private fun mark(): String = "${Remote.conf.age.min}:${(Session.userId ?: "").hashCode().toString(16)}"
    fun label(): String = Remote.f(Remote.conf.age.text, "age" to Remote.conf.age.min)

    fun meta(min: Int): JSONObject = jsonOf("age_confirmed" to true, "age_min" to min, "age_confirmed_at" to java.time.Instant.now().toString())

    fun check(pf: Platform) {
        val a = Remote.conf.age
        if (!a.on || !Session.signedIn) { ok = true; return }
        if (Prefs.str("age_ok") == mark()) { ok = true; return }
        ok = false
        Bg.run({ Api.ageMin() }) { r ->
            val e = r.exceptionOrNull()
            when {
                e != null -> Toaster.show(Fmt.friendly(e))
                r.getOrThrow() >= a.min -> { ok = true; Prefs.set("age_ok", mark()) }
                else -> ask(pf)
            }
        }
    }

    private fun confirm(done: (Throwable?) -> Unit) {
        val min = Remote.conf.age.min
        Bg.run({ Api.confirmAge(min) }) { r ->
            if (r.isSuccess) { ok = true; Prefs.set("age_ok", mark()) }
            done.invoke(r.exceptionOrNull())
        }
    }

    fun ask(pf: Platform) {
        if (ok || sheet != null) return
        val ctx = Host.act; val s = Sheet(); s.locked = true; sheet = s
        s.title(L("Confirm your age"), withClose = false)
        s.add(text(ctx, Remote.f("XenonLM is for people aged {age} and over.", "age" to Remote.conf.age.min), 15f, Pal.MUTED, lh = 1.5f))
        val t = Tick(ctx, label()); s.add(t, -4f)
        val err = errorText(ctx); s.add(err, -6f)
        val go = button(ctx, L("Continue"), "primary"); go.alpha = 0.4f; go.isEnabled = false
        t.onChange = { c -> go.isEnabled = c; go.alpha = if (c) 1f else 0.4f; err.say(null) }
        val out = button(ctx, L("Sign out"), "text")
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        row.addView(go, LinearLayout.LayoutParams(MATCH, WRAP)); row.addView(out, LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.px(6f) })
        s.add(row, 2f)
        go.setOnClickListener {
            if (!t.checked) return@setOnClickListener
            go.isEnabled = false; go.alpha = 0.4f
            confirm { e -> if (e == null) { sheet = null; s.locked = false; s.close() } else { go.isEnabled = true; go.alpha = 1f; err.say(Fmt.friendly(e)) } }
        }
        out.setOnClickListener { sheet = null; s.locked = false; s.close { Session.signOut(); Prefs.drop("age_ok"); pf.signedOut() } }
        s.show()
    }

    fun reset() { ok = false; sheet = null; Prefs.drop("age_ok") }
}
