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
                if (n == 512) { for (i in 0 until 512) { re[i] = buf[i] / 32768f * win[i]; im[i] = 0f }; fft(re, im); spectrum(re, im) }
            }
        }.also { it.isDaemon = true; it.start() }
        return true
    }
    private val bins = FloatArray(256)
    private fun spectrum(re: FloatArray, im: FloatArray) {
        for (k in 0 until 256) { val mag = Math.sqrt((re[k] * re[k] + im[k] * im[k]).toDouble()).toFloat() / 512f; val db = 20f * Math.log10((mag + 1e-9f).toDouble()).toFloat(); bins[k] = ((db + 100f) / 70f).coerceIn(0f, 1f) }
        val mid = (BARS - 1) / 2f; val out = FloatArray(BARS)
        fun binOf(d: Float) = 1 + Math.floor(Math.pow((d / (mid + 1)).toDouble(), 1.5) * 30).toInt()
        for (i in 0 until BARS) { val d = Math.round(Math.abs(i - mid)).toFloat(); val lo = binOf(d); val hi = Math.max(lo + 1, binOf(d + 1)); var sum = 0f; for (k in lo until hi) sum += bins[k]; out[i] = sum / (hi - lo) }
        levels = out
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
