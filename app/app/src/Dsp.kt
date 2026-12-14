package com.xenonlm.app

class Floor(private val per: Int = 1) {
    var db = -60f; private set
    private var frames = 0
    fun level(buf: ShortArray, n: Int): Float { var s = 0.0; for (i in 0 until n) { val x = buf[i] / 32768.0; s += x * x }; return (10 * Math.log10(s / Math.max(1, n) + 1e-12)).toFloat() }
    /** feed one frame's level (dB); returns how far above the room it is */
    fun above(d: Float): Float {
        if (frames < 8 * per) { db = if (frames == 0) d else db + (d - db) / (frames + 1); frames++ }
        else db = if (d < db) db + (d - db) * (if (per == 1) 0.25f else 0.07f) else db + 0.015f / per                                    // about 0.5 dB a second upward
        db = db.coerceIn(-90f, -20f); return d - db
    }
}

class Spectrum(private val bars: Int, private val win: Int = 512) {
    private val lvA = FloatArray(bars); private val lvB = FloatArray(bars)
    @Volatile private var front = lvA
    val levels: FloatArray get() = front
    private val ring = ShortArray(win); private var pos = 0; private var filled = 0
    private val hann = FloatArray(win) { (0.5 - 0.5 * Math.cos(2 * Math.PI * it / (win - 1))).toFloat() }
    private val re = FloatArray(win); private val im = FloatArray(win); private val bins = FloatArray(win / 2)
    private val floor = Floor(4); private var gate = 0f; private val shown = FloatArray(bars); private val out = FloatArray(bars)
    fun push(hop: ShortArray, n: Int = hop.size) {
        for (i in 0 until n) { ring[pos] = hop[i]; pos = (pos + 1) % win }
        filled = Math.min(win, filled + n); if (filled < win) return
        var e = 0.0; for (i in 0 until n) { val x = hop[i] / 32768.0; e += x * x }
        gate = ((floor.above((10 * Math.log10(e / Math.max(1, n) + 1e-12)).toFloat()) - 6f) / 14f).coerceIn(0f, 1f)
        for (i in 0 until win) { re[i] = ring[(pos + i) % win] / 32768f * hann[i]; im[i] = 0f }
        fft(re, im); spectrum()
    }
    private fun spectrum() {
        val half = win / 2
        for (k in 0 until half) { val mag = Math.sqrt((re[k] * re[k] + im[k] * im[k]).toDouble()).toFloat() / win; val db = 20f * Math.log10((mag + 1e-9f).toDouble()).toFloat(); bins[k] = ((db + 80f) / 50f).coerceIn(0f, 1f) }
        val mid = (bars - 1) / 2f
        fun binOf(d: Float) = 1 + Math.floor(Math.pow((d / (mid + 1)).toDouble(), 1.5) * 30).toInt()
        for (i in 0 until bars) { val d = Math.round(Math.abs(i - mid)).toFloat(); val lo = binOf(d); val hi = Math.max(lo + 1, binOf(d + 1)); var sum = 0f; for (k in lo until hi) sum += bins[k]; out[i] = sum / (hi - lo) }
        for (i in 0 until bars) { val t = out[i] * gate; shown[i] += (t - shown[i]) * (if (t > shown[i]) 0.7f else 0.05f) }
        val back = if (front === lvA) lvB else lvA; System.arraycopy(shown, 0, back, 0, bars); front = back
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
}
