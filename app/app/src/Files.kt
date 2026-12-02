package com.xenonlm.app

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** decodes any audio file the phone can play (mp3, m4a, ogg, flac...) to 16 kHz mono 16-bit, the form the speech model wants */
object AudioDecode {
    fun toWav16k(file: File, maxSecs: Int = 360): ByteArray {
        val ex = MediaExtractor(); ex.setDataSource(file.path)
        var track = -1; var fmt: MediaFormat? = null
        for (i in 0 until ex.trackCount) { val f = ex.getTrackFormat(i); if ((f.getString(MediaFormat.KEY_MIME) ?: "").startsWith("audio/")) { track = i; fmt = f; break } }
        if (track < 0 || fmt == null) { ex.release(); throw Exception("Couldn't read that audio") }
        ex.selectTrack(track)
        if (fmt.containsKey(MediaFormat.KEY_DURATION) && fmt.getLong(MediaFormat.KEY_DURATION) > maxSecs * 1_000_000L) { ex.release(); throw Exception("That audio is too long (max 6 minutes)") }
        val codec = MediaCodec.createDecoderByType(fmt.getString(MediaFormat.KEY_MIME)!!); codec.configure(fmt, null, null, 0); codec.start()
        val out = ByteArrayOutputStream(); val info = MediaCodec.BufferInfo()
        var rate = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE); var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var inDone = false; var outDone = false; var prev = 0f; var frac = 0.0; var total = 0L
        try {
            while (!outDone) {
                if (!inDone) { val ii = codec.dequeueInputBuffer(10000); if (ii >= 0) { val b = codec.getInputBuffer(ii)!!; val n = ex.readSampleData(b, 0); if (n < 0) { codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inDone = true } else { codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0); ex.advance() } } }
                val oi = codec.dequeueOutputBuffer(info, 10000)
                if (oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { val f = codec.outputFormat; rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE); ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }
                else if (oi >= 0) {
                    val b = codec.getOutputBuffer(oi)!!; b.position(info.offset); b.limit(info.offset + info.size); val sb = b.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val frames = sb.remaining() / Math.max(1, ch); val mono = FloatArray(frames)
                    for (k in 0 until frames) { var s = 0f; for (c in 0 until ch) s += sb.get(k * ch + c); mono[k] = s / ch / 32768f }
                    total += frames; if (total > maxSecs.toLong() * rate) throw Exception("That audio is too long (max 6 minutes)")
                    val step = rate / 16000.0
                    while (true) {
                        val i = Math.floor(frac).toInt(); if (i + 1 >= frames) break
                        val t = (frac - i).toFloat(); val a = if (i < 0) prev else mono[i]; val v = (a + (mono[i + 1] - a) * t).coerceIn(-1f, 1f)
                        val s = (v * 32767).toInt(); out.write(s and 255); out.write((s shr 8) and 255); frac += step
                    }
                    if (frames > 0) { prev = mono[frames - 1]; frac -= frames }
                    codec.releaseOutputBuffer(oi, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outDone = true
                }
            }
        } finally { try { codec.stop() } catch (_: Throwable) {}; codec.release(); ex.release() }
        return Wav.encode(out.toByteArray())
    }
}

object Files {
    val OK_EXT = Regex(".*\\.(txt|md|markdown|csv|tsv|json|jsonl|xml|html?|log|ya?ml|ini|toml|srt|vtt|pdf)$", RegexOption.IGNORE_CASE)
    val AUDIO_EXT = Regex(".*\\.(mp3|wav|m4a|aac|ogg|oga|opus|flac|weba|webm)$", RegexOption.IGNORE_CASE)
    val ACCEPT = arrayOf(".txt", ".md", ".markdown", ".csv", ".tsv", ".json", ".jsonl", ".xml", ".html", ".htm", ".log", ".yaml", ".yml", ".ini", ".toml", ".srt", ".vtt", ".pdf", ".mp3", ".wav", ".m4a", ".aac", ".ogg", ".oga", ".opus", ".flac", ".weba", "text/plain", "text/markdown", "text/csv", "application/pdf", "application/json", "audio/*")
    const val MAX_TEXT = 2 * 1024 * 1024; const val MAX_AUDIO = 40 * 1024 * 1024

    /** blocking (call from Bg). Throws a short, readable message. */
    fun read(f: File, chatId: String?, used: Int): Attached {
        val name = f.name; val audio = AUDIO_EXT.matches(name)
        if (!audio && !OK_EXT.matches(name)) throw Exception("Xenon reads text, Markdown, CSV, JSON, PDF and audio files")
        if (f.length() > (if (audio) MAX_AUDIO else MAX_TEXT)) throw Exception("That file is too big (max ${if (audio) 40 else 2} MB)")
        var text = when {
            audio -> { val wav = AudioDecode.toWav16k(f); val b64 = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP); val r = JSONObject(Api.transcribe(b64, "file")); if (r.has("error")) throw Exception(r.getString("error")); r.optString("text") }
            name.endsWith(".pdf", true) -> Pdf.text(f.readBytes())
            else -> String(f.readBytes(), Charsets.UTF_8)
        }
        text = text.replace("\r\n", "\n").replace("\u0000", "").trim()
        if (text.isEmpty()) throw Exception(if (audio) "No words found in this audio (music without singing?)" else "No readable text in this file")
        if (!audio && text.count { it == '�' } > text.length * 0.02) throw Exception("This doesn't look like a text file")
        val r = Api.countTokens(chatId, text, used); if (r.has("error")) throw Exception(r.getString("error"))
        val tokens = r.getInt("tokens"); val allowed = r.getInt("allowed")
        return Attached(name.take(120), text, tokens, tokens <= allowed, allowed)
    }
}
