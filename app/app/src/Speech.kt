package com.xenonlm.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.audiofx.Visualizer
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue

/** Reads Xenon's words aloud with the server voice. Text can arrive while he is still writing: it is cut at sentence ends
 *  (the first piece as early as a clause, so he starts talking sooner), each piece is fetched while the one before plays, and played in order.
 *  Code is never read. All callbacks come on the main thread. Create one per reading; stop() ends it for good. */
class Speaker(private val ctx: Context) {
    var onStart: () -> Unit = {}                 // the first sound
    var onPart: (String) -> Unit = {}            // the words now playing (for captions)
    var onLevel: (Float) -> Unit = {}            // how loud he is right now, 0..1
    var onEnd: (String?) -> Unit = {}            // all played (null) or why it could not be (a short message)
    private val todo = LinkedBlockingQueue<String>()
    private val parts = ArrayList<String>(); private val files = ArrayList<File?>()
    private var taken = 0; private var last = false; private var next = 0; private var playing = false; private var stopped = false; private var started = false; private var ended = false
    private var err: String? = null; private var player: MediaPlayer? = null; private var viz: Visualizer? = null; private var shown = 0f
    private val tag = "say-${System.nanoTime()}"
    private val audio = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val attrs = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()

    init {
        Thread {
            var i = 0
            while (true) {
                val t = try { todo.take() } catch (_: InterruptedException) { break }
                if (t == END || stopped) break
                var f: File? = null; var e: String? = null
                try { val j = JSONObject(Api.speak(t)); if (j.has("error")) throw Exception(j.getString("error")); val a = j.optString("audio"); if (a.isNotEmpty()) f = File(ctx.cacheDir, "$tag-${i++}.ogg").also { it.writeBytes(Base64.decode(a, Base64.DEFAULT)) } }
                catch (x: Throwable) { e = Fmt.friendly(x) }
                Bg.ui { if (stopped) f?.delete() else { if (e != null) err = e; files.add(f); step() } }
            }
        }.apply { isDaemon = true; name = "speaker" }.start()
    }

    /** full = everything he has written so far (it only grows); done = nothing more will come */
    fun feed(full: String, done: Boolean) {
        if (stopped || last) return
        val t = speakable(full)
        while (taken < t.length) {
            val rest = t.substring(taken); val cut = cutAt(rest, parts.size, done); if (cut <= 0) break
            val piece = rest.substring(0, cut).trim(); taken += cut
            if (piece.any { it.isLetterOrDigit() }) { parts.add(piece); todo.offer(piece) }
        }
        if (done) { last = true; todo.offer(END); step() }
    }
    fun stop() {
        if (stopped) return; stopped = true; todo.clear(); todo.offer(END); release()
        ctx.cacheDir.listFiles { f -> f.name.startsWith(tag) }?.forEach { it.delete() }
    }

    private fun step() {
        if (stopped || playing || ended) return
        while (next < files.size && files[next] == null) next++                                 // a piece that could not be voiced is skipped
        if (next < files.size) { val f = files[next]!!; onPart(parts[next]); play(f) }
        else if (last && files.size == parts.size) { ended = true; release(); onEnd(if (!started) err ?: "Nothing to read aloud" else null) }
    }
    private fun play(f: File) {
        playing = true; val mp = MediaPlayer(); player = mp
        val after = { if (player === mp) { player = null; try { mp.release() } catch (_: Throwable) {} }; f.delete(); playing = false; next++; step() }
        try {
            mp.setAudioAttributes(attrs); mp.setDataSource(f.path)
            mp.setOnCompletionListener { after() }; mp.setOnErrorListener { _, _, _ -> after(); true }
            mp.prepare()
            if (!started) { started = true; audio.requestAudioFocus(focus); onStart() }
            watch(mp.audioSessionId); mp.start()
        } catch (_: Throwable) { after() }
    }
    /** loudness of what is playing, for the circle: rises fast, falls gently. Without a visualizer the level just stays put. */
    private fun watch(session: Int) {
        try { viz?.release() } catch (_: Throwable) {}; viz = null
        try {
            val v = Visualizer(session); v.captureSize = Visualizer.getCaptureSizeRange()[0]
            v.setDataCaptureListener(object : Visualizer.OnDataCaptureListener {
                override fun onWaveFormDataCapture(x: Visualizer, w: ByteArray, rate: Int) {
                    var s = 0.0; for (b in w) { val a = ((b.toInt() and 255) - 128) / 128.0; s += a * a }
                    val t = (Math.sqrt(s / Math.max(1, w.size)).toFloat() * 4f).coerceIn(0f, 1f); shown += (t - shown) * (if (t > shown) 0.5f else 0.2f); onLevel(shown)
                }
                override fun onFftDataCapture(x: Visualizer, f: ByteArray, rate: Int) {}
            }, Visualizer.getMaxCaptureRate() / 2, true, false)
            v.enabled = true; viz = v
        } catch (_: Throwable) { viz = null; onLevel(0.5f) }
    }
    private fun release() {
        try { viz?.enabled = false } catch (_: Throwable) {}; try { viz?.release() } catch (_: Throwable) {}; viz = null
        val mp = player; player = null; if (mp != null) { try { mp.stop() } catch (_: Throwable) {}; try { mp.release() } catch (_: Throwable) {} }
        audio.abandonAudioFocusRequest(focus)
    }

    companion object {
        private const val END = "\u0000"
        private val CODE = Regex("```[\\s\\S]*?(```|$)")
        /** code blocks drop out (an unfinished one hides everything after it until it closes, so what was already cut never shifts) */
        fun speakable(t: String) = CODE.replace(t, " ")
        /** where the next piece ends, or 0 to wait for more. Pieces grow as the reply goes on (a clause, then ~100, ~170, ~240 characters): each one takes a moment to be voiced
         *  while the one before it plays, so small ones first keep the voice from stopping between sentences. */
        private fun cutAt(s: String, n: Int, done: Boolean): Int {
            val ends = Regex("[.!?…]+[\"')\\]]*(\\s|$)|\\n\\s*\\n").findAll(s).map { it.range.last + 1 }.filter { it < s.length || done }.toList()
            if (n == 0) {
                val clause = Regex("[,;:](\\s)").findAll(s).map { it.range.last + 1 }.firstOrNull { it >= 18 }
                val c = listOfNotNull(clause, ends.firstOrNull()).minOrNull()
                if (c != null) return c
                if (s.length >= 56) { val sp = s.lastIndexOf(' ', 48); if (sp > 24) return sp + 1 }        // no punctuation yet: start at a word break rather than wait
            } else if (ends.isNotEmpty()) {
                val cap = when (n) { 1 -> 110; 2 -> 170; else -> 240 }
                var best = ends[0]; for (e in ends) { if (e <= cap) best = e else break }
                return if (!done && best < 24 && s.length <= cap) 0 else best                              // a very short sentence waits to travel with the next one
            }
            if (s.length > 280) { val sp = s.lastIndexOf(' ', 240); return if (sp > 60) sp + 1 else 240 }      // a very long run-on: cut at a space
            return if (done) s.length else 0
        }
    }
}
