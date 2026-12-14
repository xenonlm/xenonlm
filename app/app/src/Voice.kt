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
/** speech recorder: 16 kHz mono (exactly what the speech model wants) plus a live spectrum for the waveform */
class Recorder {
    companion object { const val RATE = 16000; const val MAX_SECS = 360; const val BARS = 27; const val HOP = 128 }
    private val spec = Spectrum(BARS)
    val levels: FloatArray get() = spec.levels
    @Volatile var running = false
    private var data = ByteArray(RATE * 2 * 8); @Volatile var size = 0; private set
    private val lock = Any(); private var rec: AudioRecord? = null; private var thread: Thread? = null
    var startedAt = 0L

    @Suppress("MissingPermission")
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, 4096)) } catch (_: Throwable) { return false }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        try { r.startRecording() } catch (_: Throwable) { r.release(); return false }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); return false }
        rec = r; running = true; startedAt = System.currentTimeMillis()
        thread = Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
            val hop = ShortArray(HOP); val bytes = ByteArray(HOP * 2)
            while (running) {
                var got = 0
                while (got < HOP && running) { val n = r.read(hop, got, HOP - got); if (n <= 0) break; got += n }
                if (got < HOP) { if (!running) break; continue }
                for (i in 0 until HOP) { val v = hop[i].toInt(); bytes[i * 2] = (v and 255).toByte(); bytes[i * 2 + 1] = (v shr 8).toByte() }
                append(bytes); spec.push(hop)
                if (size >= MAX_SECS * RATE * 2) break
            }
        }.also { it.isDaemon = true; it.start() }
        return true
    }
    private fun append(b: ByteArray) {
        synchronized(lock) {
            if (size + b.size > data.size) data = data.copyOf(Math.min(MAX_SECS * RATE * 2 + b.size, data.size * 2).coerceAtLeast(size + b.size))
            System.arraycopy(b, 0, data, size, b.size); size += b.size
        }
    }
    fun pcm(from: Int, to: Int = size): ByteArray = synchronized(lock) { data.copyOfRange(from.coerceIn(0, size), to.coerceIn(0, size)) }
    val seconds get() = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
    fun stop(): Int {
        running = false; try { thread?.join(400) } catch (_: Throwable) {}
        try { rec?.stop() } catch (_: Throwable) {}; try { rec?.release() } catch (_: Throwable) {}; rec = null
        return size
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
