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
