package com.xenonlm.app

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** sign in / create account, same boxes as the website: 360 max, 28px wordmark, fields 52.8, buttons 49.25 / 47.25, items 10 apart */
class AuthScreen(ctx: Context, private val pf: Platform, private val onDone: () -> Unit) : FrameLayout(ctx) {
    private var signUp = false
    private val email = field(ctx, "Email").apply { inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS; setAutofillHints(View.AUTOFILL_HINT_EMAIL_ADDRESS); imeOptions = EditorInfo.IME_ACTION_NEXT }
    private val pwRow = passwordRow(ctx); private val pass = pwRow.second
    private val err = errorText(ctx); private val submit = button(ctx, "Sign in", "primary"); private val toggle = button(ctx, "Create an account", "text")
    private val links = LinearLayout(ctx); private val scroll = ScrollView(ctx); private val col = LinearLayout(ctx)
    private val insetsCb: () -> Unit = { pad() }
    init {
        setBackgroundColor(Color.BLACK); scroll.isFillViewport = true; scroll.overScrollMode = View.OVER_SCROLL_NEVER; scroll.isVerticalScrollBarEnabled = false
        col.orientation = LinearLayout.VERTICAL; col.gravity = Gravity.CENTER
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val mark = text(ctx, "XenonLM", 28f, Pal.TEXT, weight = 700, ls = -0.6f)
        card.addView(mark, lp(WRAP, WRAP).apply { bottomMargin = ctx.px(28f) })
        val form = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun gap(v: View, extraTop: Float = 0f) = lp(MATCH, WRAP).apply { topMargin = ctx.px((if (form.childCount == 0) 0f else 10f) + extraTop) }
        form.addView(email, gap(email)); form.addView(pwRow.first, gap(pwRow.first)); form.addView(err, gap(err))
        form.addView(submit, gap(submit, 6f))
        val priv = button(ctx, "Privacy policy", "text"); priv.setOnClickListener { pf.openUrl("${Cfg.SITE}/#privacy") }
        links.orientation = LinearLayout.HORIZONTAL; links.gravity = Gravity.CENTER; links.addView(toggle, lp(WRAP, WRAP)); links.addView(priv, lp(WRAP, WRAP).apply { leftMargin = ctx.px(4f) }); form.addView(links, gap(links))
        card.addView(form, lp(MATCH, WRAP))
        col.addView(card, LinearLayout.LayoutParams(Math.min(ctx.px(360f), ctx.resources.displayMetrics.widthPixels - ctx.px(40f)), WRAP))
        scroll.addView(col, FrameLayout.LayoutParams(MATCH, WRAP)); addView(scroll, LayoutParams(MATCH, MATCH))
        pass.imeOptions = EditorInfo.IME_ACTION_GO
        pass.setOnEditorActionListener { _, _, _ -> go(); true }
        submit.setOnClickListener { go() }
        toggle.setOnClickListener { signUp = !signUp; submit.text = if (signUp) "Create account" else "Sign in"; toggle.text = if (signUp) "I have an account" else "Create an account"; err.say(null) }
        pad(); Insets.listeners.add(insetsCb)
        // the entrance: the card rises (.6s), the wordmark (.55s), then the form items one after another (.08, .14, .2, .26, .32s)
        fun rise(v: View, dur: Long, delay: Long) { v.alpha = 0f; v.translationY = ctx.fdp(12f); v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(dur).setInterpolator(Motion.EASE).start() }
        rise(card, 600, 0); rise(mark, 550, 0)
        listOf<View>(email, pwRow.first, err, submit, links).forEachIndexed { i, v -> if (v !== err) rise(v, 550, 80L + i * 60L) }
    }
    override fun onDetachedFromWindow() { Insets.listeners.remove(insetsCb); super.onDetachedFromWindow() }
    private fun pad() { setPadding(Insets.left, Insets.top, Insets.right, Insets.bottomOrIme); col.setPadding(context.px(20f), context.px(24f), context.px(20f), context.px(24f)); col.minimumHeight = context.resources.displayMetrics.heightPixels - Insets.top - Insets.bottomOrIme }
    private fun go() {
        val e = email.text.toString().trim(); val p = pass.text.toString(); err.say(null)
        if (e.isEmpty() || !e.contains("@")) { err.say("Enter your email."); email.requestFocus(); return }
        if (p.length < 6) { err.say("Use a password with at least 6 characters."); return }
        submit.isEnabled = false; submit.alpha = 0.4f
        Bg.run({ if (signUp) Session.signUp(e, p) else Session.signIn(e, p) }) { r ->
            submit.isEnabled = true; submit.alpha = 1f
            r.onSuccess { onDone() }.onFailure { err.say(it.message ?: "Something went wrong.") }
        }
    }
}
