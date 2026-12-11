package com.xenonlm.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import org.json.JSONObject
import java.io.File

/** the Live talk circle: a quiet S1 disc with an S3 core that grows with the voice (yours while listening, his while speaking); it Waits while he thinks */
class Orb(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var lv = 0f
    fun level(v: Float) { if (Math.abs(v - lv) > 0.004f) { lv = v; invalidate() } }
    override fun onDraw(c: Canvas) {
        val r = Math.min(width, height) / 2f; val cx = width / 2f; val cy = height / 2f; val sw = context.fdp(1f)
        p.style = Paint.Style.FILL; p.color = Pal.S1; c.drawCircle(cx, cy, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = sw; p.color = Pal.LINE_HI; c.drawCircle(cx, cy, r - sw / 2f, p)
        p.style = Paint.Style.FILL; p.color = Pal.S3; c.drawCircle(cx, cy, r * (0.34f + 0.56f * lv), p)
    }
}

/** Live talk: listen until you pause, turn it into text, ask Xenon in the open chat (so the talk is saved like any chat),
 *  then speak his answer with the server's voice, a sentence or two at a time (the next one is fetched while this one plays), and listen again.
 *  The mic is off while he speaks; tap the circle to cut in, or to end your turn early. */
class Talk(private val ctx: Context, private val ask: (String, (String?) -> Unit) -> Unit, private val onEnd: () -> Unit) {
    private val page = Page("Live talk", scroll = false)
    private val orb = Orb(ctx)
    private val status = text(ctx, "", 17f, Pal.TEXT, weight = 600).apply { gravity = Gravity.CENTER }
    private val line = text(ctx, "", 14.5f, Pal.MUTED, lh = 1.45f).apply { gravity = Gravity.CENTER; maxLines = 4; ellipsize = TextUtils.TruncateAt.END }
    private var ear: VoiceGate? = null; private var player: MediaPlayer? = null; private var viz: Visualizer? = null; private var wait: ValueAnimator? = null
    private var turn = 0; private var closed = false; private var speaking = false; private var listening = false
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()

    fun open() {
        val box = FrameLayout(ctx); box.keepScreenOn = true
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        col.addView(orb, LinearLayout.LayoutParams(ctx.px(180f), ctx.px(180f)))
        col.addView(status, lp(MATCH, WRAP).apply { topMargin = ctx.px(32f) }); col.addView(line, lp(MATCH, WRAP).apply { topMargin = ctx.px(8f) })
        box.addView(col, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.CENTER).apply { leftMargin = ctx.px(32f); rightMargin = ctx.px(32f); bottomMargin = ctx.px(56f) })
        val end = button(ctx, "End"); end.setOnClickListener { page.close() }
        box.addView(end, FrameLayout.LayoutParams(ctx.px(160f), WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = ctx.px(28f) })
        orb.isClickable = true; orb.setOnClickListener { tapOrb() }
        page.fill(box); page.onClose = { shutDown() }; page.show()
        listen()
    }
    fun close() = page.close()

    private fun say(s: String, l: String) { status.text = s; line.text = l; orb.contentDescription = s }
    private fun waiting(on: Boolean) { wait?.cancel(); wait = null; orb.alpha = 1f; if (on) { orb.level(0f); wait = Motion.pulse { orb.alpha = it } } }

    private fun listen(note: String = "") {
        if (closed) return; val my = ++turn; stopVoice(); waiting(false); orb.level(0f); release()
        say("Listening", note.ifEmpty { "Talk whenever you're ready" })
        val g = VoiceGate({ lv -> Bg.ui { if (my == turn) orb.level(lv) } }, { wav -> Bg.ui { if (my == turn) heard(wav) } })
        if (!g.start()) { say("The microphone isn't free", "Close other apps that use it, then try again"); return }
        ear = g; listening = true
    }
    private fun heard(wav: ByteArray) {
        if (closed) return; listening = false; ear = null; val my = ++turn; say("Thinking", ""); waiting(true)
        Bg.run({ val j = JSONObject(Api.transcribe(Base64.encodeToString(wav, Base64.NO_WRAP), "dictation")); if (j.has("error")) throw Exception(j.getString("error")); j.optString("text").trim() }) { r ->
            if (my != turn || closed) return@run
            r.onFailure { listen(Fmt.friendly(it)) }.onSuccess { t ->
                if (t.isEmpty()) listen("Didn't catch that. Say it again?")
                else { line.text = "“$t”"; ask(t) { reply -> if (my == turn && !closed) answer(reply) } }
            }
        }
    }
    private fun answer(reply: String?) {
        if (reply == null) return listen("Couldn't get a reply. Say it again?")
        val parts = chunks(reply); if (parts.isEmpty()) return listen("His answer is in the chat")
        val my = ++turn; val files = arrayOfNulls<File>(parts.size); val ready = BooleanArray(parts.size); var err: String? = null; var next = 0
        lateinit var step: () -> Unit
        step = {
            if (my == turn && !closed && !speaking) {
                while (next < parts.size && ready[next] && files[next] == null) next++                       // a part that couldn't be voiced is skipped
                if (next >= parts.size) listen(err ?: "")
                else files[next]?.let { f -> speaking = true; waiting(false); say("Speaking", "Tap the circle to cut in"); play(f) { speaking = false; f.delete(); next++; step() } }
            }
        }
        Thread {
            for (i in parts.indices) {
                if (my != turn || closed) break
                var f: File? = null
                try { val j = JSONObject(Api.speak(parts[i])); if (j.has("error")) throw Exception(j.getString("error")); val a = j.optString("audio"); if (a.isNotEmpty()) f = File(ctx.cacheDir, "talk-$my-$i.ogg").also { it.writeBytes(Base64.decode(a, Base64.DEFAULT)) } }
                catch (e: Throwable) { err = Fmt.friendly(e) }
                Bg.ui { files[i] = f; ready[i] = true; if (my == turn) step() else f?.delete() }
            }
        }.apply { isDaemon = true }.start()
    }
    /** short first part (so he starts talking sooner), then up to ~260 characters per part, split at sentence ends */
    private fun chunks(t: String): List<String> {
        val clean = t.replace(Regex("```[\\s\\S]*?(```|$)"), " ").replace(Regex("\\s+"), " ").trim()
        val out = ArrayList<String>(); val cur = StringBuilder()
        for (s in clean.split(Regex("(?<=[.!?…])\\s+"))) {
            if (s.isBlank()) continue
            val limit = if (out.isEmpty()) 120 else 260
            if (cur.isNotEmpty() && cur.length + s.length + 1 > limit) { out.add(cur.toString()); cur.setLength(0) }
            if (cur.isNotEmpty()) cur.append(' '); cur.append(s.take(480))
        }
        if (cur.isNotEmpty()) out.add(cur.toString())
        return out.filter { p -> p.any { it.isLetterOrDigit() } }
    }

    private fun play(f: File, done: () -> Unit) {
        release(); val mp = MediaPlayer(); player = mp
        try {
            mp.setAudioAttributes(attrs); mp.setDataSource(f.path)
            mp.setOnCompletionListener { release(); done() }; mp.setOnErrorListener { _, _, _ -> release(); done(); true }
            mp.prepare(); audio.requestAudioFocus(focus); watch(mp.audioSessionId); mp.start()
        } catch (_: Throwable) { release(); done() }
    }
    /** the circle follows his voice: the loudness of what is playing, rising fast and falling gently; without the visualizer it Waits instead */
    private fun watch(session: Int) {
        try {
            val v = Visualizer(session); var shown = 0f
            v.captureSize = Visualizer.getCaptureSizeRange()[0]
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(x: Visualizer, w: ByteArray, rate: Int) {
                    var s = 0.0; for (b in w) { val a = ((b.toInt() and 255) - 128) / 128.0; s += a * a }
                    val t = (Math.sqrt(s / Math.max(1, w.size)).toFloat() * 4f).coerceIn(0f, 1f); shown += (t - shown) * (if (t > shown) 0.5f else 0.2f); orb.level(shown)
                }
                override fun onFftDataCapture(x: Visualizer, f: ByteArray, rate: Int) {}
            }, Visualizer.getMaxCaptureRate() / 2, true, false)
            v.enabled = true; viz = v
        } catch (_: Throwable) { viz = null; waiting(true) }
    }
    private fun release() {
        try { viz?.enabled = false } catch (_: Throwable) {}; try { viz?.release() } catch (_: Throwable) {}; viz = null
        val mp = player; player = null; if (mp != null) { try { mp.stop() } catch (_: Throwable) {}; mp.release() }
        audio.abandonAudioFocusRequest(focus)
    }
    private fun stopVoice() { ear?.stop(); ear = null; listening = false }

    private fun tapOrb() {
        when {
            speaking -> { speaking = false; listen() }                                     // cut in: stop him and listen
            listening -> ear?.finishNow = true                                             // done talking: send it now
        }
    }
    private fun shutDown() {
        closed = true; turn++; stopVoice(); release(); waiting(false)
        ctx.cacheDir.listFiles { f -> f.name.startsWith("talk-") }?.forEach { it.delete() }
        onEnd()
    }
}
