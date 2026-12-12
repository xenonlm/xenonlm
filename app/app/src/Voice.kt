package com.xenonlm.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.ByteArrayOutputStream

/** runtime permission requests with a callback */
object Perm {
    private val waiting = HashMap<Int, (Boolean) -> Unit>(); private var next = 100
    fun has(a: Activity, p: String) = a.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun ask(a: Activity, p: String, cb: (Boolean) -> Unit) { if (has(a, p)) return cb(true); val c = next++; waiting[c] = cb; a.requestPermissions(arrayOf(p), c) }
    fun result(code: Int, ok: Boolean) { waiting.remove(code)?.invoke(ok) }
}

object Wav {
    fun encode(pcm: ByteArray, rate: Int = 16000): ByteArray {
        val n = pcm.size; val o = ByteArrayOutputStream(44 + n)
        fun i(v: Int) { o.write(v and 255); o.write((v shr 8) and 255); o.write((v shr 16) and 255); o.write((v shr 24) and 255) }
        fun s(v: Int) { o.write(v and 255); o.write((v shr 8) and 255) }
        o.write("RIFF".toByteArray()); i(36 + n); o.write("WAVEfmt ".toByteArray()); i(16); s(1); s(1); i(rate); i(rate * 2); s(2); s(16); o.write("data".toByteArray()); i(n); o.write(pcm)
        return o.toByteArray()
    }
}

/** how loud the room is: follows steady background (a fan, the AC) down quickly and up slowly, so constant noise reads as silence and only a voice stands out above it */
class Floor {
    var db = -60f; private set
    private var frames = 0
    fun level(buf: ShortArray, n: Int): Float { var s = 0.0; for (i in 0 until n) { val x = buf[i] / 32768.0; s += x * x }; return (10 * Math.log10(s / Math.max(1, n) + 1e-12)).toFloat() }
    /** feed one frame's level (dB); returns how far above the room it is */
    fun above(d: Float): Float {
        if (frames < 8) { db = if (frames == 0) d else db + (d - db) / (frames + 1); frames++ }
        else db = if (d < db) db + (d - db) * 0.25f else db + 0.015f                                    // about 0.5 dB a second upward
        db = db.coerceIn(-90f, -20f); return d - db
    }
}

/** speech recorder: 16 kHz mono (exactly what the speech model wants) plus a live spectrum for the waveform */
class Recorder {
    companion object { const val RATE = 16000; const val MAX_SECS = 360; const val BARS = 27 }
    @Volatile var levels = FloatArray(BARS)                 // 0..1 per bar, mirrored, written by the audio thread
    @Volatile var running = false
    private val pcm = ByteArrayOutputStream(); private var rec: AudioRecord? = null; private var thread: Thread? = null
    var startedAt = 0L

    @Suppress("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 8192)) } catch (_: Throwable) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        rec = r; running = true; startedAt = System.currentTimeMillis(); r.startRecording()
        thread = Thread {
            val buf = ShortArray(512); val win = FloatArray(512) { (0.5 - 0.5 * Math.cos(2 * Math.PI * it / 511)).toFloat() }; val re = FloatArray(512); val im = FloatArray(512)
            while (running) {
                val n = r.read(buf, 0, 512); if (n <= 0) continue
                val bytes = ByteArray(n * 2); for (i in 0 until n) { bytes[i * 2] = (buf[i].toInt() and 255).toByte(); bytes[i * 2 + 1] = (buf[i].toInt() shr 8).toByte() }
                synchronized(pcm) { pcm.write(bytes) }
                if (n == 512) { gate = ((floor.above(floor.level(buf, n)) - 6f) / 14f).coerceIn(0f, 1f); for (i in 0 until 512) { re[i] = buf[i] / 32768f * win[i]; im[i] = 0f }; fft(re, im); spectrum(re, im) }
            }
        }.also { it.isDaemon = true; it.start() }
        return true
    }
    private val bins = FloatArray(256); private val floor = Floor(); private var gate = 0f; private val shown = FloatArray(BARS)
    /** bars: the voice's spectrum, scaled by how far the frame is above the room (6 dB = nothing, 20 dB = full), rising fast and falling gently */
    private fun spectrum(re: FloatArray, im: FloatArray) {
        for (k in 0 until 256) { val mag = Math.sqrt((re[k] * re[k] + im[k] * im[k]).toDouble()).toFloat() / 512f; val db = 20f * Math.log10((mag + 1e-9f).toDouble()).toFloat(); bins[k] = ((db + 80f) / 50f).coerceIn(0f, 1f) }
        val mid = (BARS - 1) / 2f; val out = FloatArray(BARS)
        fun binOf(d: Float) = 1 + Math.floor(Math.pow((d / (mid + 1)).toDouble(), 1.5) * 30).toInt()
        for (i in 0 until BARS) { val d = Math.round(Math.abs(i - mid)).toFloat(); val lo = binOf(d); val hi = Math.max(lo + 1, binOf(d + 1)); var sum = 0f; for (k in lo until hi) sum += bins[k]; out[i] = sum / (hi - lo) }
        for (i in 0 until BARS) { val t = out[i] * gate; shown[i] += (t - shown[i]) * (if (t > shown[i]) 0.55f else 0.18f) }
        levels = shown.copyOf()
    }
    private fun fft(re: FloatArray, im: FloatArray) {
        val n = re.size; var j = 0
        for (i in 1 until n) { var bit = n shr 1; while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }; j = j xor bit; if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u } }
        var len = 2
        while (len <= n) {
            val ang = -2 * Math.PI / len; val wr = Math.cos(ang).toFloat(); val wi = Math.sin(ang).toFloat()
            var i = 0
            while (i < n) { var cr = 1f; var ci = 0f; for (k in 0 until len / 2) { val a = i + k; val b = a + len / 2; val tr = re[b] * cr - im[b] * ci; val ti = re[b] * ci + im[b] * cr; re[b] = re[a] - tr; im[b] = im[a] - ti; re[a] += tr; im[a] += ti; val nr = cr * wr - ci * wi; ci = cr * wi + ci * wr; cr = nr }; i += len }
            len = len shl 1
        }
    }
    val seconds get() = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
    /** stops and returns a WAV (or null if nothing was captured) */
    fun stop(): ByteArray? {
        running = false; try { thread?.join(300) } catch (_: Throwable) {}
        try { rec?.stop() } catch (_: Throwable) {}; try { rec?.release() } catch (_: Throwable) {}; rec = null
        val b = trim(synchronized(pcm) { pcm.toByteArray() }); return if (b.size < RATE / 5) null else Wav.encode(b)
    }
    /** drops the quiet stretch before and after you speak (keeps 0.25 s around the voice): less audio to send and to read, so the text comes back sooner */
    private fun trim(b: ByteArray): ByteArray {
        val n = b.size / 2; if (n < RATE) return b
        fun amp(i: Int) = Math.abs((b[i * 2].toInt() and 255) or (b[i * 2 + 1].toInt() shl 8))
        val win = RATE / 50; var first = -1; var last = -1; var i = 0
        while (i + win <= n) { var m = 0; for (k in i until i + win step 4) m = Math.max(m, amp(k)); if (m > 700) { if (first < 0) first = i; last = i + win }; i += win }
        if (first < 0) return b
        val pad = RATE / 4; val s = Math.max(0, first - pad); val e = Math.min(n, last + pad)
        return if (e - s >= n - RATE / 4) b else b.copyOfRange(s * 2, e * 2)
    }
    fun cancel() { running = false; try { rec?.stop() } catch (_: Throwable) {}; try { rec?.release() } catch (_: Throwable) {}; rec = null }
}

/** Live talk's ear. It learns the room from the quietest fifth of the last 3 seconds (so an air conditioner or a fan counts as silence),
 *  starts a turn when the voice is 10 dB over that for about 0.1 s, and ends it by itself once the voice falls back for 0.65 s:
 *  "back" means under a line a third of the way from the room to how loud you were speaking, so a loud room or a soft voice both work.
 *  The turn comes back as a WAV with 0.3 s from just before the first word. Level (0..1) is for the circle. Callbacks come on the audio thread. */
class VoiceGate(private val onLevel: (Float) -> Unit, private val onUtterance: (ByteArray) -> Unit, private val onVoice: () -> Unit = {}, private val strict: Boolean = false, private val onPartial: ((ByteArray) -> Unit)? = null) {
    @Volatile private var running = false
    /** set it to get one snapshot of the turn so far (the last 12 s at most) through onPartial, for live words on screen. It clears itself, so snapshots never pile up. */
    @Volatile var snap = false
    @Suppress("MissingPermission")
    fun start(): Boolean {
        val rate = Recorder.RATE; val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // strict = listening while he speaks: the echo-cancelling source, and a louder, longer voice is needed before he is cut off
        val r = try { AudioRecord(if (strict) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 8192)) } catch (_: Throwable) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        val margin = if (strict) 18f else 10f; val need = if (strict) 9 else 3
        running = true; try { r.startRecording() } catch (_: Throwable) { r.release(); running = false; return false }
        Thread {
            val buf = ShortArray(512); val pre = ArrayDeque<ByteArray>(); val out = ByteArrayOutputStream()
            val hist = FloatArray(94); val sorted = FloatArray(94); var hn = 0; var room = -60f
            var smooth = 1e-7; var loud = 0; var quiet = 0; var voiced = 0; var talking = false; var speech = -40f; var shown = 0f; var frame = 0
            val maxFrames = 30 * rate / 512
            try {
                while (running) {
                    val n = r.read(buf, 0, 512); if (n <= 0) continue
                    val bytes = ByteArray(n * 2); var pow = 0.0
                    for (i in 0 until n) { val x = buf[i]; bytes[i * 2] = (x.toInt() and 255).toByte(); bytes[i * 2 + 1] = (x.toInt() shr 8).toByte(); val f = x / 32768.0; pow += f * f }
                    pow /= Math.max(1, n); smooth = smooth * 0.6 + pow * 0.4
                    val d = (10 * Math.log10(pow + 1e-12)).toFloat(); val sm = (10 * Math.log10(smooth + 1e-12)).toFloat()
                    hist[hn % 94] = d; hn++
                    if (frame % 4 == 0) { val k = Math.min(hn, 94); System.arraycopy(hist, 0, sorted, 0, k); java.util.Arrays.sort(sorted, 0, k); room = sorted[(k * 0.2f).toInt()].coerceIn(-90f, -25f) }
                    val t = ((sm - room - 4f) / 26f).coerceIn(0f, 1f); shown += (t - shown) * (if (t > shown) 0.5f else 0.15f); if (frame++ % 2 == 0) onLevel(shown)
                    if (!talking) {
                        pre.addLast(bytes); if (pre.size > (if (strict) 16 else 10)) pre.removeFirst()
                        loud = if (sm > room + margin && sm > (if (strict) -45f else -55f) && hn > 8) loud + 1 else 0
                        if (loud >= need) { talking = true; quiet = 0; voiced = 0; speech = sm; out.reset(); for (p in pre) out.write(p); pre.clear(); onVoice() }
                    } else {
                        out.write(bytes); voiced++
                        if (snap && onPartial != null && voiced % 4 == 0) { snap = false; val all = out.toByteArray(); val keep = 12 * rate * 2; onPartial.invoke(Wav.encode(if (all.size > keep) all.copyOfRange(all.size - keep, all.size) else all)) }
                        if (sm > room + 10f) speech = speech * 0.9f + sm * 0.1f
                        val line = room + Math.max(6f, 0.35f * (speech - room))
                        quiet = if (sm < line) quiet + 1 else 0
                        if (quiet >= 20 || voiced >= maxFrames) {
                            talking = false; loud = 0
                            if (voiced - quiet >= 8) { running = false; onUtterance(Wav.encode(out.toByteArray())) }      // a quarter second of voice at least, or it was a cough
                        }
                    }
                }
            } finally { try { r.stop() } catch (_: Throwable) {}; r.release() }
        }.apply { isDaemon = true }.start()
        return true
    }
    fun stop() { running = false }
}
