package com.xenonlm.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** In-app updates: asks xenonlm.com which version is newest, downloads the APK, checks it, and hands it to Android to install. */
class Updater(private val ctx: Context, private val emit: (JSONObject) -> Unit) {
    private var latestName = ""
    private var latestSha = ""
    private var latestSize = 0L
    @Volatile private var busy = false

    fun currentCode(): Long {
        val p = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else @Suppress("DEPRECATION") p.versionCode.toLong()
    }

    fun currentName(): String = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: ""

    private fun state(s: String, msg: String = "", progress: Int = -1): JSONObject {
        val j = JSONObject()
        j.put("state", s); j.put("message", msg); j.put("progress", progress)
        j.put("current", currentName()); j.put("latest", latestName)
        return j
    }

    fun check() {
        if (busy) return
        Thread {
            try {
                emit(state("checking"))
                val j = JSONObject(httpGet("https://xenonlm.com/app-version.json"))
                val code = j.getLong("versionCode")
                latestName = j.optString("versionName", "")
                latestSha = j.optString("sha256", "")
                latestSize = j.optLong("size", 0)
                emit(if (code > currentCode()) state("available") else state("uptodate"))
            } catch (e: Exception) {
                emit(state("error", L("Couldn't check for updates. Check your connection.")))
            }
        }.start()
    }

    fun install() {
        if (busy) return
        busy = true
        Thread {
            try {
                val file = File(ctx.cacheDir, "update.apk")
                download("https://xenonlm.com/xenonlm.apk", file)
                if (latestSha.isNotEmpty() && sha256(file) != latestSha.lowercase()) {
                    file.delete()
                    emit(state("error", L("The download didn't match. Try again.")))
                    return@Thread
                }
                emit(state("installing", L("Android will ask you to confirm.")))
                commit(file)
            } catch (e: Exception) {
                emit(state("error", L("The update failed. Check your connection and try again.")))
            } finally {
                busy = false
            }
        }.start()
    }

    private fun commit(file: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(ctx.packageName)
        val id = pi.createSession(params)
        val session = pi.openSession(id)
        try {
            file.inputStream().use { input ->
                session.openWrite("xenonlm", 0, file.length()).use { out ->
                    input.copyTo(out)
                    session.fsync(out)
                }
            }
            val i = Intent(ctx, InstallReceiver::class.java).setAction("com.xenonlm.app.INSTALL_DONE")
            val flags = if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_UPDATE_CURRENT
            val pending = PendingIntent.getBroadcast(ctx, id, i, flags)
            session.commit(pending.intentSender)
        } finally {
            session.close()
        }
    }

    private fun download(url: String, dest: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000
        c.readTimeout = 20000
        try {
            val total = if (c.contentLengthLong > 0) c.contentLengthLong else latestSize
            var done = 0L
            var last = -1
            c.inputStream.use { input ->
                dest.outputStream().use { out ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != last) { last = pct; emit(state("downloading", "", pct)) }
                        }
                    }
                }
            }
        } finally {
            c.disconnect()
        }
    }

    private fun httpGet(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.useCaches = false
        try {
            return c.inputStream.bufferedReader().readText()
        } finally {
            c.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
