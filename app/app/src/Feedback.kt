package com.xenonlm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Thumbs up / down on replies. A rating goes to the developer's private feedback store (nobody else can read it; the server checks and rebuilds every field).
 *  A thumbs-down carries the whole chat and what went wrong; a thumbs-up carries just the reply and the question before it.
 *  If the phone is offline the rating waits in a small file in the app's private storage and is sent the next time the app is open. */
object Feedback {
    private lateinit var queue: File
    private val io = Executors.newSingleThreadExecutor()
    private val marks = LinkedHashMap<Long, Int>()          // message number -> 1 (up) or -1 (down); only the latest 300 are remembered

    fun init(c: Context) {
        queue = File(c.applicationContext.filesDir, "feedback-waiting.jsonl")
        Prefs.str("rated")?.split(',')?.forEach { p -> val k = p.split(':'); if (k.size == 2) marks[k[0].toLongOrNull() ?: return@forEach] = k[1].toIntOrNull() ?: return@forEach }
    }
    @JvmField var justRated: Long? = null                        // the thumb just tapped gets a small pop when its row is redrawn
    fun rating(id: Long?): Int = if (id == null) 0 else marks[id] ?: 0
    private fun remember(id: Long, r: Int) {
        marks.remove(id); if (r != 0) marks[id] = r; while (marks.size > 300) marks.remove(marks.keys.first())
        Prefs.set("rated", marks.entries.joinToString(",") { "${it.key}:${it.value}" })
    }

    /** r = 1 or -1; note is what went wrong (thumbs-down only). chat = the whole conversation as it is on screen. A rating that replaces an earlier one takes the earlier one back first. */
    fun save(chatId: String?, title: String, chat: List<Msg>, m: Msg, r: Int, note: String) {
        val id = m.id ?: return; val had = rating(id) != 0; remember(id, r)
        val at = chat.indexOfFirst { it === m }.takeIf { it >= 0 } ?: chat.size - 1
        val msgs = if (r < 0) chat.filter { it.role == "user" || it.role == "assistant" } else chat.subList(Math.max(0, at - 1), at + 1)
        val j = JSONObject().put("rating", if (r > 0) "up" else "down").put("note", note.trim().take(1000)).put("chat", title.take(120))
            .put("reply_number", msgs.take(msgs.indexOfFirst { it === m } + 1).count { it.role == "assistant" })
            .put("messages", JSONArray(msgs.map { JSONObject().put("role", it.role).put("text", it.content.take(20000)) }))
            .put("_m", id).put("_c", chatId ?: "")
        io.execute { if (had) takeBack { mid, _ -> mid == id }; try { queue.appendText(j.toString() + "\n") } catch (_: Throwable) {}; flushNow() }
    }
    /** the same thumb again: the rating is taken back here and on the server */
    fun clear(m: Msg) { val id = m.id ?: return; remember(id, 0); io.execute { takeBack { mid, _ -> mid == id }; flushNow() } }
    /** the reply is gone (regenerated): so is its rating */
    fun forgetMsg(m: Msg) { val id = m.id ?: return; if (marks.containsKey(id)) clear(m) }
    /** an edit removed every message after `id` in this chat */
    fun forgetAfter(chatId: String, id: Long) { marks.keys.filter { it > id }.forEach { remember(it, 0) }; io.execute { takeBack { mid, c -> c == chatId && mid > id }; flushNow() } }
    /** the whole chat was deleted */
    fun forgetChat(chatId: String) { io.execute { takeBack { _, c -> c == chatId }; flushNow() } }

    private val sent = LinkedHashMap<Long, Pair<String, String>>()
    private var sentLoaded = false
    private fun loadSent() {
        if (sentLoaded) return; sentLoaded = true
        try { val a = JSONArray(Prefs.str("fbsent") ?: "[]"); for (i in 0 until a.length()) { val o = a.getJSONObject(i); sent[o.getLong("m")] = o.getString("c") to o.getString("n") } } catch (_: Throwable) {}
    }
    private fun saveSent() { while (sent.size > 300) sent.remove(sent.keys.first()); Prefs.set("fbsent", JSONArray(sent.map { JSONObject().put("m", it.key).put("c", it.value.first).put("n", it.value.second) }).toString()) }
    private fun drops(): MutableList<String> = try { val a = JSONArray(Prefs.str("fbdrop") ?: "[]"); MutableList(a.length()) { a.getString(it) } } catch (_: Throwable) { ArrayList() }
    private fun setDrops(d: List<String>) = Prefs.set("fbdrop", JSONArray(d.takeLast(200)).toString())
    /** runs on io: a rating not sent yet is dropped from the queue; one already sent is queued for removal on the server */
    private fun takeBack(match: (Long, String) -> Boolean) {
        loadSent()
        try {
            if (queue.exists()) {
                val keep = queue.readLines().filter { l -> l.isNotBlank() && !(try { val o = JSONObject(l); o.has("_m") && match(o.getLong("_m"), o.optString("_c")) } catch (_: Throwable) { false }) }
                if (keep.isEmpty()) queue.delete() else queue.writeText(keep.joinToString("\n", postfix = "\n"))
            }
        } catch (_: Throwable) {}
        val gone = sent.filter { match(it.key, it.value.first) }; if (gone.isEmpty()) return
        gone.keys.forEach { sent.remove(it) }; saveSent(); setDrops(drops() + gone.values.map { it.second })
    }

    /** sends what is waiting, oldest first; whatever fails stays for next time */
    fun flush() = io.execute { flushNow() }
    private fun flushNow() {
        try {
            if (Session.token().isNullOrEmpty()) return
            loadSent()
            if (queue.exists()) {
                val left = ArrayList<String>()
                for (line in queue.readLines()) {
                    if (line.isBlank()) continue; if (left.isNotEmpty()) { left.add(line); continue }
                    try {
                        val o = JSONObject(line); val mid = if (o.has("_m")) o.getLong("_m") else null; val c = o.optString("_c"); o.remove("_m"); o.remove("_c")
                        val name = Api.feedback(o.toString())
                        if (mid != null && name.isNotEmpty()) { sent.remove(mid); sent[mid] = c to name; saveSent() }
                    } catch (e: Throwable) { if (!permanent(e)) left.add(line) }
                }
                if (left.isEmpty()) queue.delete() else queue.writeText(left.joinToString("\n", postfix = "\n").takeLast(2_000_000))
            }
            val d = drops()
            if (d.isNotEmpty()) { try { d.chunked(50).forEach { Api.feedbackRetract(it) }; setDrops(emptyList()) } catch (e: Throwable) { if (e.message?.startsWith("ERR Bad") == true) setDrops(emptyList()) } }
        } catch (_: Throwable) {}
    }
    /** a rating the server refused for being malformed or too big will never be accepted: drop it instead of retrying forever */
    private fun permanent(e: Throwable): Boolean { val m = e.message ?: return false; return m.startsWith("ERR Too big") || m.startsWith("ERR Bad") }
}
