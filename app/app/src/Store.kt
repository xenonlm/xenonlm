package com.xenonlm.app

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** small settings (search on, chosen model, notifications, last activity) */
object Prefs {
    private lateinit var sp: SharedPreferences
    fun init(c: Context) { sp = c.applicationContext.getSharedPreferences("xenon_prefs", Context.MODE_PRIVATE) }
    fun bool(k: String, d: Boolean = false) = sp.getBoolean(k, d)
    fun str(k: String): String? = sp.getString(k, null)
    fun long(k: String, d: Long = 0) = sp.getLong(k, d)
    fun set(k: String, v: Boolean) { sp.edit().putBoolean(k, v).apply() }
    fun set(k: String, v: String?) { sp.edit().putString(k, v).apply() }
    fun set(k: String, v: Long) { sp.edit().putLong(k, v).apply() }
    fun drop(vararg k: String) { val e = sp.edit(); for (x in k) e.remove(x); e.apply() }
    fun has(k: String) = sp.contains(k)
    fun dropPrefix(p: String) { val ks = sp.all.keys.filter { it.startsWith(p) }; if (ks.isNotEmpty()) drop(*ks.toTypedArray()) }
}

/** what the phone remembers per account so the app opens instantly: chat list, messages, drafts, where you were */
object Cache {
    private lateinit var dir: File
    private val io = Executors.newSingleThreadExecutor()
    fun init(c: Context) { dir = File(c.applicationContext.filesDir, "cache").also { it.mkdirs() } }
    private fun f(name: String): File { val u = (Session.userId ?: "anon").replace(Regex("[^A-Za-z0-9-]"), ""); return File(File(dir, u).also { it.mkdirs() }, name.replace(Regex("[^A-Za-z0-9._-]"), "_")) }
    private fun read(name: String): String? = try { f(name).takeIf { it.exists() }?.readText() } catch (_: Throwable) { null }
    private fun write(name: String, s: String?) { val file = f(name); io.execute { try { if (s == null) file.delete() else file.writeText(s) } catch (_: Throwable) {} } }

    fun chats(): List<Chat>? = read("chats.json")?.let { s -> try { JSONArray(s).objects().map { Chat(it.getString("id"), it.optString("title"), it.str("status"), it.optString("updated_at"), it.optInt("ct")) } } catch (_: Throwable) { null } }
    fun saveChats(l: List<Chat>) { write("chats.json", JSONArray(l.map { jsonOf("id" to it.id, "title" to it.title, "status" to it.status, "updated_at" to it.updatedAt, "ct" to it.contextTokens) }).toString()) }
    fun messages(id: String): List<Msg>? = read("m-$id.json")?.let { s -> try { JSONArray(s).objects().map { Msg(it.optLong("id"), it.getString("role"), it.optString("content"), if (it.isNull("tk")) null else it.optInt("tk"), if (it.isNull("tps")) null else it.optDouble("tps"), it.optJSONObject("search"), if (it.isNull("ts")) null else it.optDouble("ts")) } } catch (_: Throwable) { null } }
    fun saveMessages(id: String, l: List<Msg>) { val snap = l.filter { it.id != null }.takeLast(200).map { it.copy() }; val file = f("m-$id.json"); io.execute { try { file.writeText(JSONArray(snap.map { jsonOf("id" to it.id, "role" to it.role, "content" to it.content, "tk" to it.tokens, "tps" to it.tps, "search" to it.search, "ts" to it.thinkSecs) }).toString()) } catch (_: Throwable) {} } }
    /** ids of the cached chats whose messages contain the text (case-insensitive; the 60 newest chats at most, one file read at a time) */
    fun mentions(ids: List<String>, q: String): Set<String> {
        val out = HashSet<String>(); val n = q.trim().lowercase(); if (n.length < 2) return out
        for (id in ids.take(60)) { val s = read("m-$id.json") ?: continue; if (s.lowercase().contains(n)) out.add(id) }
        return out
    }
    fun forgetChat(id: String) { write("m-$id.json", null); write("d-$id.txt", null) }
    fun draft(id: String?): String = read("d-${id ?: "new"}.txt") ?: ""
    fun saveDraft(id: String?, s: String) { write("d-${id ?: "new"}.txt", s.ifEmpty { null }) }
    fun profile(): Pair<String, String?>? = read("profile.json")?.let { try { JSONObject(it).let { j -> j.optString("n", "You") to j.str("a") } } catch (_: Throwable) { null } }
    fun saveProfile(n: String, a: String?) { write("profile.json", jsonOf("n" to n, "a" to a).toString()) }
    fun wipeUser() { io.execute { try { f("x").parentFile?.deleteRecursively() } catch (_: Throwable) {} } }
}


/** everything the chat screen shows, in one place */
object App {
    var chats = ArrayList<Chat>(); var chatsLoaded = false
    var chatId: String? = null
    var messages = ArrayList<Msg>()
    var busy = false; @Volatile var generating = false; var stopping = false; var full = false
    var name = L("You"); var avatarPath: String? = null
    var editing: Msg? = null; var editPrefix = ""
    var models: JSONObject? = null
    fun chat(id: String?) = chats.firstOrNull { it.id == id }
    fun webOn() = webAvail && Remote.on("search", false) && Prefs.bool("web", false)
    var webAvail = Prefs.bool("webAvail", true)
    var webLeft = 0                    // about how many web searches are left this month (server: models "search_left")
    var spaceBase: String? = null      // the Space of the model picked in the composer (null = the default Space)
    fun touch() { Prefs.set("active", System.currentTimeMillis()) }
}
