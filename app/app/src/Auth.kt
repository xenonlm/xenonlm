package com.xenonlm.app

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** sign in / create account, same boxes as the website: 360 max, centred 30px wordmark, fields 52.8, buttons 49.25 / 47.25, items 10 apart */
class AuthScreen(ctx: Context, private val pf: Platform, private val onDone: () -> Unit) : FrameLayout(ctx) {
    private var signUp = false
    private val email = field(ctx, L("Email")).apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS); imeOptions = EditorInfo.IME_ACTION_NEXT }
    private val pwRow = passwordRow(ctx); private val pass = pwRow.second
    private val adult = Tick(ctx, AgeGate.label()).apply { visibility = View.GONE }
    private val forgot = text(ctx, L("Forgot password?"), 13.5f, Pal.MUTED, weight = 550).apply { gravity = Gravity.END; isClickable = true; isFocusable = true; setPadding(ctx.px(2f), ctx.px(2f), ctx.px(2f), ctx.px(4f)); visibility = if (Remote.on("forgot_password", false)) View.VISIBLE else View.GONE }
    private val note = text(ctx, "", 14f, Pal.MUTED).apply { visibility = View.GONE; setLineSpacing(0f, 1.1f) }
    private val err = errorText(ctx); private val submit = button(ctx, L("Sign in"), "primary"); private val toggle = button(ctx, L("Create an account"), "text")
    private val links = LinearLayout(ctx); private val scroll = ScrollView(ctx); private val col = LinearLayout(ctx)
    private val insetsCb: () -> Unit = { pad() }
    init {
        setBackgroundColor(Pal.BG); scroll.isFillViewport = true; scroll.overScrollMode = View.OVER_SCROLL_NEVER; scroll.isVerticalScrollBarEnabled = false
        col.orientation = LinearLayout.VERTICAL; col.gravity = Gravity.CENTER
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val mark = text(ctx, L("XenonLM"), 30f, Pal.TEXT, weight = 700, ls = -0.5f).apply { gravity = Gravity.CENTER }
        card.addView(mark, lp(MATCH, WRAP).apply { bottomMargin = ctx.px(28f) })
        val form = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun gap(v: View, extraTop: Float = 0f) = lp(MATCH, WRAP).apply { topMargin = ctx.px((if (form.childCount == 0) 0f else 10f) + extraTop) }
        form.addView(email, gap(email)); form.addView(pwRow.first, gap(pwRow.first)); form.addView(forgot, lp(WRAP, WRAP).apply { gravity = Gravity.END; topMargin = ctx.px(6f) }); form.addView(adult, gap(adult)); form.addView(err, gap(err)); form.addView(note, gap(note))
        form.addView(submit, gap(submit, 6f))
        val priv = button(ctx, L("Privacy policy"), "text"); priv.setOnClickListener { Dialogs.privacy() }
        links.orientation = LinearLayout.HORIZONTAL; links.gravity = Gravity.CENTER; links.addView(toggle, lp(WRAP, WRAP)); links.addView(priv, lp(WRAP, WRAP).apply { leftMargin = ctx.px(4f) }); form.addView(links, gap(links))
        card.addView(form, lp(MATCH, WRAP))
        col.addView(card, LinearLayout.LayoutParams(Math.min(ctx.px(360f), ctx.resources.displayMetrics.widthPixels - ctx.px(40f)), WRAP))
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP)); addView(scroll, LayoutParams(MATCH, MATCH))
        pass.imeOptions = EditorInfo.IME_ACTION_GO
        pass.setOnEditorActionListener { _, _, _ -> go(); true }
        submit.setOnClickListener { go() }
        toggle.setOnClickListener { signUp = !signUp; submit.text = if (signUp) L("Create account") else L("Sign in"); toggle.text = if (signUp) L("I have an account") else L("Create an account"); adult.visibility = if (signUp && Remote.conf.age.on) View.VISIBLE else View.GONE; forgot.visibility = if (!signUp && Remote.on("forgot_password", false)) View.VISIBLE else View.GONE; err.say(null); note.say(null) }
        forgot.setOnClickListener { reset() }
        pad(); Insets.listeners.add(insetsCb)
    }
    override fun onDetachedFromWindow() { Insets.listeners.remove(insetsCb); super.onDetachedFromWindow() }
    private fun pad() { setPadding(Insets.left, Insets.top, Insets.right, Insets.bottomOrIme); col.setPadding(context.px(20f), context.px(24f), context.px(20f), context.px(24f)); col.minimumHeight = context.resources.displayMetrics.heightPixels - Insets.top - Insets.bottomOrIme }
    private fun reset() {
        if (!Remote.on("forgot_password", false)) return
        val e = email.text.toString().trim(); err.say(null); note.say(null)
        if (!EMAIL.matches(e)) { err.say(L("Enter your email first.")); email.requestFocus(); return }
        val wait = (Prefs.long("forgot_at") + GAP - System.currentTimeMillis()) / 1000
        if (wait in 1L..60L) { note.say(Remote.f("A link was just sent. You can ask again in {s}s.", "s" to wait)); return }
        forgot.isEnabled = false; forgot.alpha = 0.4f
        Bg.run({ Session.recover(e) }) { r ->
            forgot.postDelayed({ forgot.isEnabled = true; forgot.alpha = 1f }, 1500)
            if (r.getOrDefault(false)) { Prefs.set("forgot_at", System.currentTimeMillis()); note.say(L("If an account exists for that email, we sent a link to reset the password. Set the new one there, then sign in here.")) }
            else err.say(L("Can't reach Xenon. Check your connection."))
        }
    }
    private fun go() {
        val e = email.text.toString().trim(); val p = pass.text.toString(); err.say(null); note.say(null)
        if (e.isEmpty() || !e.contains("@")) { err.say(L("Enter your email.")); email.requestFocus(); return }
        if (p.length < 6) { err.say(L("Use a password with at least 6 characters.")); return }
        if (signUp && Remote.conf.age.on) { if (!adult.checked) { err.say(Remote.f("You need to be {age} or older to use XenonLM.", "age" to Remote.conf.age.min)); return } }
        val meta = if (signUp && Remote.conf.age.on) AgeGate.meta(Remote.conf.age.min) else null
        submit.isEnabled = false; submit.alpha = 0.4f
        Bg.run({ if (signUp) Session.signUp(e, p, meta) else Session.signIn(e, p) }) { r ->
            submit.isEnabled = true; submit.alpha = 1f
            r.onSuccess { onDone() }.onFailure { err.say(it.message ?: L("Something went wrong.")) }
        }
    }
    private companion object {
        val EMAIL = Regex("^[^\\s@]{1,64}@[^\\s@]{1,190}\\.[^\\s@]{2,63}$")
        const val GAP = 60_000L
    }
}
