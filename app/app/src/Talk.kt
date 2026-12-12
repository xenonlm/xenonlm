package com.xenonlm.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject

/** the Live talk circle: an S1 halo that breathes with the voice, an S2 disc with a 1px edge, and a core that grows with whoever is talking.
 *  It eases toward each new level every frame, so it moves smoothly however unevenly the levels arrive. */
class Orb(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var target = 0f; private var lv = 0f
    var coreAlpha = 1f; set(v) { field = v; invalidate() }
    fun level(v: Float) { target = v.coerceIn(0f, 1f); postInvalidateOnAnimation() }
    override fun onDraw(c: Canvas) {
        lv += (target - lv) * 0.25f; if (Math.abs(target - lv) > 0.002f) postInvalidateOnAnimation() else lv = target
        val r = Math.min(width, height) / 2f; val cx = width / 2f; val cy = height / 2f; val sw = context.fdp(1f); val disc = r * 0.7f
        p.style = Paint.Style.FILL; p.color = Pal.S1; c.drawCircle(cx, cy, disc + (r - disc) * (0.25f + 0.75f * lv), p)
        p.color = Pal.S2; c.drawCircle(cx, cy, disc, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = Pal.LINE_HI; c.drawCircle(cx, cy, disc - sw / 2f, p)
        p.style = Paint.Style.FILL; p.color = Pal.LINE_HI; p.alpha = (255 * coreAlpha).toInt(); c.drawCircle(cx, cy, disc * (0.3f + 0.55f * lv), p); p.alpha = 255
    }
}

/** Live talk: it listens, notices by itself when you stop, turns that into text and asks Xenon in the open chat (so the talk is saved like any chat).
 *  His answer is spoken while he is still writing it: the first words play as soon as the first sentence exists. Then it listens again.
 *  Speak (or tap the circle) to interrupt him. Mute stops listening until you tap it again. */
class Talk(private val ctx: Context, private val ask: (String, Speaker, (Boolean) -> Unit) -> Unit, private val halt: () -> Unit, private val onEnd: () -> Unit) {
    private val page = Page("Live talk", scroll = false)
    private val orb = Orb(ctx)
    private val state = text(ctx, "", 12.5f, Pal.FAINT, weight = 650, ls = 0.6f).apply { gravity = Gravity.CENTER }
    private val caption = text(ctx, "", 18f, Pal.TEXT, lh = 1.45f).apply { gravity = Gravity.CENTER_HORIZONTAL; minLines = 5; maxLines = 5; ellipsize = TextUtils.TruncateAt.START }     // always five lines tall, so a new status never moves the circle
    private val muteBtn = roundIcon(ctx, "mic", 56, 24, Pal.TEXT, android.graphics.Color.TRANSPARENT, Pal.S1, 2f)
    private val muteLabel = text(ctx, "Mute", 12.5f, Pal.MUTED).apply { gravity = Gravity.CENTER }
    private var ear: VoiceGate? = null; private var voice: Speaker? = null; private var wait: ValueAnimator? = null
    private var turn = 0; private var closed = false; private var muted = false; private var said = ""

    fun open() {
        val box = FrameLayout(ctx); box.keepScreenOn = true
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(orb, LinearLayout.LayoutParams(ctx.px(232f), ctx.px(232f)))
        col.addView(state, lp(MATCH, WRAP).apply { topMargin = ctx.px(28f) })
        col.addView(caption, lp(MATCH, WRAP).apply { topMargin = ctx.px(10f) })
        box.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply { leftMargin = ctx.px(28f); rightMargin = ctx.px(28f); bottomMargin = ctx.px(96f) })
        val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        fun control(b: View, l: View) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; addView(b, LinearLayout.LayoutParams(ctx.px(56f), ctx.px(56f))); addView(l, lp(WRAP, WRAP).apply { topMargin = ctx.px(8f) }) }
        val endBtn = roundIcon(ctx, "x", 56, 24, Pal.DANGER, android.graphics.Color.TRANSPARENT, Pal.S1, 2f).apply { contentDescription = "End"; setOnClickListener { page.close() } }
        muteBtn.contentDescription = "Mute"; muteBtn.setOnClickListener { toggleMute() }
        bar.addView(control(muteBtn, muteLabel), lp(ctx.px(96f), WRAP)); bar.addView(control(endBtn, text(ctx, "End", 12.5f, Pal.MUTED)), lp(ctx.px(96f), WRAP).apply { leftMargin = ctx.px(40f) })
        box.addView(bar, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { bottomMargin = ctx.px(28f) })
        orb.isClickable = true; orb.setOnClickListener { if (voice != null) listen() }       // interrupt him (listen() ends his speech and his writing)
        page.fill(box); page.onClose = { shutDown() }; page.show()
        listen()
    }
    fun close() = page.close()

    /** a new state fades in (Change); words that grow while you speak or he talks swap at once, so they stay live */
    private fun show(st: String, words: String, his: Boolean = false) {
        val up = st.uppercase(); if (state.text.toString() != up) { state.text = up; state.alpha = 0f; state.animate().alpha(1f).setDuration(Motion.ARRIVE).setInterpolator(Motion.CURVE).start() }
        if (caption.text.toString() != words) { val fresh = caption.text.isEmpty() && words.isNotEmpty(); caption.text = words; if (fresh) { caption.alpha = 0f; caption.animate().alpha(1f).setDuration(Motion.CHANGE).start() } }
        caption.setTextColor(if (his) Pal.TEXT else Pal.MUTED); orb.contentDescription = st
    }
    private fun waiting(on: Boolean) { wait?.cancel(); wait = null; orb.coreAlpha = 1f; if (on) { orb.level(0f); wait = Motion.pulse { orb.coreAlpha = it } } }

    private fun listen(note: String = "") {
        if (closed) return; val my = ++turn; quiet(); waiting(false); orb.level(0f)
        if (muted) return show("Muted", note.ifEmpty { "Tap the mic when you want to talk" })
        show("Listening", note); said = ""
        lateinit var g: VoiceGate
        g = VoiceGate({ lv -> Bg.ui { if (my == turn) orb.level(lv) } }, { wav -> Bg.ui { if (my == turn) heard(wav) } }, { Bg.ui { if (my == turn && ear === g) startWords(g) } }, onPartial = { wav -> words(g, wav) })
        if (!g.start()) return show("Mic busy", "Another app is using the microphone")
        ear = g
    }
    /** your words appear while you speak: a snapshot of the turn so far is read about once a second. The next is asked for only when the last has come back,
     *  so a slow network gets fewer, never a pile. If they fail, the circle simply works without words. */
    private fun startWords(g: VoiceGate) { show("Listening", ""); caption.postDelayed({ if (ear === g) g.snap = true }, 700) }
    private fun words(g: VoiceGate, wav: ByteArray) {
        Bg.run({ val j = JSONObject(Api.transcribe(Base64.encodeToString(wav, Base64.NO_WRAP), "partial")); j.optString("text").trim() }) { r ->
            if (ear !== g || closed) return@run
            val t = r.getOrNull()
            if (!t.isNullOrEmpty()) { said = t; caption.text = t; caption.setTextColor(Pal.TEXT) }
            if (r.isSuccess) caption.postDelayed({ if (ear === g) g.snap = true }, 350)
        }
    }
    private fun heard(wav: ByteArray) {
        if (closed) return; ear = null; val my = ++turn; show("Transcribing", said); if (said.isNotEmpty()) caption.setTextColor(Pal.TEXT); waiting(true)
        Bg.run({ val j = JSONObject(Api.transcribe(Base64.encodeToString(wav, Base64.NO_WRAP), "dictation")); if (j.has("error")) throw Exception(j.getString("error")); j.optString("text").trim() }) { r ->
            if (my != turn || closed) return@run
            r.onFailure { listen(Fmt.friendly(it)) }.onSuccess { t ->
                if (t.isEmpty()) return@onSuccess listen("Didn't catch that. Say it again?")
                show("Answering", "“$t”")
                val sp = Speaker(ctx); voice = sp
                sp.onStart = { if (my == turn) { waiting(false); show("Speaking", "", his = true); if (!muted) bargeIn(sp) } }
                sp.onPart = { w -> if (my == turn) show("Speaking", w, his = true) }
                sp.onLevel = { lv -> if (my == turn) orb.level(lv) }
                sp.onEnd = { e -> if (voice === sp) { voice = null; if (my == turn) listen(e ?: "") } }
                ask(t, sp) { ok -> if (my == turn && !ok && voice === sp) { voice = null; sp.stop(); listen("Couldn't get a reply. Say it again?") } }
            }
        }
    }
    /** listens while he speaks: your voice (clearly louder than the room, for about 0.3 s) cuts him off and becomes your next turn */
    private fun bargeIn(sp: Speaker) {
        ear?.stop(); lateinit var g: VoiceGate
        g = VoiceGate({}, { wav -> Bg.ui { if (ear === g && !closed) { ear = null; heard(wav) } } }, { Bg.ui { if (ear === g && !closed && voice === sp) { cut(); said = ""; startWords(g) } } }, strict = true, onPartial = { wav -> words(g, wav) })
        if (g.start()) ear = g
    }
    private fun cut() { val sp = voice; voice = null; turn++; sp?.stop(); halt(); waiting(false); orb.level(0f); show("Listening", "") }
    private fun toggleMute() {
        muted = !muted; if (muted && voice != null) { ear?.stop(); ear = null }                  // muted: he is not interrupted by anything you say
        (muteBtn.tag as Ico).setIcon(if (muted) "mic-off" else "mic"); Motion.pop(muteBtn.tag as Ico); muteLabel.text = if (muted) "Unmute" else "Mute"; muteBtn.contentDescription = muteLabel.text
        if (voice == null) listen()                                                         // while he speaks it only changes what happens after
    }
    private fun quiet() { ear?.stop(); ear = null; voice?.let { voice = null; it.stop(); halt() } }
    private fun shutDown() { closed = true; turn++; quiet(); waiting(false); onEnd() }
}
