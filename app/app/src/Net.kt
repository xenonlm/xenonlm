package com.xenonlm.app

import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Public endpoints. The Supabase key below is the *publishable* client key (the website ships the same one); secrets never belong in the app. */
object Cfg {
    const val SUPA = "https://vcbqvwgjkjxekfvbrfpr.supabase.co"
    const val KEY = "sb_publishable_TJDm9QsTr_8f23Nf_b9WEw_IsSzV71e"
    const val SPACE = "https://haythamuwu-nano.hf.space"
    const val SITE = "https://xenonlm.com"
    const val KOFI = "https://ko-fi.com/haytham_idk"
}

class HttpErr(val code: Int, message: String, val body: String = "") : Exception(message)

/** Background work off the main thread, results back on it. One small pool for requests, one for long streams. */
object Bg {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)
    private val streams = Executors.newCachedThreadPool()
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit): Runnable {
        val cancelled = booleanArrayOf(false)
        pool.execute { val r = try { Result.success(work()) } catch (e: Throwable) { Result.failure(e) }; main.post { if (!cancelled[0]) done(r) } }
        return Runnable { cancelled[0] = true }
    }
    fun stream(work: () -> Unit) { streams.execute { try { work() } catch (_: Throwable) {} } }
    fun ui(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }
    fun later(ms: Long, block: () -> Unit) { main.postDelayed(block, ms) }
}

object Http {
    data class Res(val code: Int, val body: String)

    fun call(method: String, url: String, headers: Map<String, String> = emptyMap(), body: ByteArray? = null, timeoutMs: Int = 20000): Res {
        if (method == "PATCH") return raw(method, url, headers, body, timeoutMs)            // Android's built-in client may refuse PATCH
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method; c.connectTimeout = 12000; c.readTimeout = timeoutMs; c.instanceFollowRedirects = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            if (body != null) { c.doOutput = true; c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) } }
            val code = c.responseCode
            val s = (if (code >= 400) c.errorStream else c.inputStream)?.use { it.readBytes().toString(Charsets.UTF_8) } ?: ""
            return Res(code, s)
        } finally { c.disconnect() }
    }

    /** a plain HTTPS/1.1 request over a checked TLS socket (only used for PATCH) */
    private fun raw(method: String, url: String, headers: Map<String, String>, body: ByteArray?, timeoutMs: Int): Res {
        val u = URL(url); require(u.protocol == "https"); val port = if (u.port > 0) u.port else 443
        val sock = (javax.net.ssl.SSLSocketFactory.getDefault() as javax.net.ssl.SSLSocketFactory).createSocket(u.host, port) as javax.net.ssl.SSLSocket
        try {
            sock.soTimeout = timeoutMs
            val sp = sock.sslParameters; sp.endpointIdentificationAlgorithm = "HTTPS"; sock.sslParameters = sp          // the TLS layer itself checks the certificate matches the host
            sock.startHandshake()
            if (android.os.Build.VERSION.SDK_INT > 0 && !javax.net.ssl.HttpsURLConnection.getDefaultHostnameVerifier().verify(u.host, sock.session)) throw java.io.IOException("certificate does not match the server")
            val path = (if (u.path.isEmpty()) "/" else u.path) + (if (u.query != null) "?" + u.query else "")
            val head = StringBuilder("$method $path HTTP/1.1\r\nHost: ${u.host}\r\nConnection: close\r\nAccept-Encoding: identity\r\n")
            headers.forEach { (k, v) -> head.append(k).append(": ").append(v).append("\r\n") }
            if (body != null) head.append("Content-Length: ${body.size}\r\n"); head.append("\r\n")
            val out = sock.getOutputStream(); out.write(head.toString().toByteArray(Charsets.ISO_8859_1)); if (body != null) out.write(body); out.flush()
            val inp = java.io.BufferedInputStream(sock.getInputStream())
            fun line(): String { val b = ByteArrayOutputStream(); while (true) { val c = inp.read(); if (c < 0 || c == '\n'.code) break; if (c != '\r'.code) b.write(c) }; return b.toString("ISO-8859-1") }
            val status = line().split(" ").getOrNull(1)?.toIntOrNull() ?: throw java.io.IOException("bad response")
            var chunked = false; var len = -1
            while (true) { val l = line(); if (l.isEmpty()) break; val i = l.indexOf(':'); if (i > 0) { val k = l.substring(0, i).trim().lowercase(); val v = l.substring(i + 1).trim(); if (k == "transfer-encoding" && v.contains("chunked", true)) chunked = true; if (k == "content-length") len = v.toIntOrNull() ?: -1 } }
            val data = ByteArrayOutputStream()
            if (chunked) { while (true) { val n = line().substringBefore(';').trim().toIntOrNull(16) ?: break; if (n == 0) break; val buf = ByteArray(n); var got = 0; while (got < n) { val r = inp.read(buf, got, n - got); if (r < 0) break; got += r }; data.write(buf, 0, got); line() } }
            else if (len >= 0) { val buf = ByteArray(len); var got = 0; while (got < len) { val r = inp.read(buf, got, len - got); if (r < 0) break; got += r }; data.write(buf, 0, got) }
            else data.write(inp.readBytes())
            return Res(status, data.toString("UTF-8"))
        } finally { try { sock.close() } catch (_: Throwable) {} }
    }

    /** GET that streams lines (used for the Gradio result event) */
    fun stream0(url: String, timeoutMs: Int, onLine: (String) -> Boolean) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 12000; c.readTimeout = timeoutMs; c.instanceFollowRedirects = false
            if (c.responseCode >= 400) throw HttpErr(c.responseCode, "stream failed")
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r -> while (true) { val l = r.readLine() ?: break; if (!onLine(l)) break } }
        } finally { c.disconnect() }
    }

    /** Reads a text/event-stream or newline stream; onLine returns false to stop. */
    fun stream(url: String, headers: Map<String, String>, body: ByteArray, connect: (HttpURLConnection) -> Unit = {}, onLine: (String) -> Boolean) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"; c.connectTimeout = 12000; c.readTimeout = 120000; c.doOutput = true; c.instanceFollowRedirects = false
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.setFixedLengthStreamingMode(body.size); c.outputStream.use { it.write(body) }
            connect(c)
            if (c.responseCode >= 400) throw HttpErr(c.responseCode, "stream failed", c.errorStream?.use { it.readBytes().toString(Charsets.UTF_8) } ?: "")
            c.inputStream.bufferedReader(Charsets.UTF_8).use { r -> while (true) { val l = r.readLine() ?: break; if (!onLine(l)) break } }
        } finally { c.disconnect() }
    }
}

fun jsonOf(vararg pairs: Pair<String, Any?>): JSONObject { val o = JSONObject(); pairs.forEach { (k, v) -> o.put(k, v ?: JSONObject.NULL) }; return o }
fun JSONObject.str(k: String): String? = if (isNull(k)) null else optString(k)
fun JSONArray.objects(): List<JSONObject> = (0 until length()).map { getJSONObject(it) }
fun ByteArrayOutputStream.b64(): String = android.util.Base64.encodeToString(toByteArray(), android.util.Base64.NO_WRAP)
