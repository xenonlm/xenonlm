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

    /** r = 1 or -1; note is what went wrong (thumbs-down only). chat = the whole conversation as it is on screen. */
    fun save(title: String, chat: List<Msg>, m: Msg, r: Int, note: String) {
        val id = m.id ?: return; remember(id, r)
        val at = chat.indexOfFirst { it === m }.takeIf { it >= 0 } ?: chat.size - 1
        val msgs = if (r < 0) chat.filter { it.role == "user" || it.role == "assistant" } else chat.subList(Math.max(0, at - 1), at + 1)
        val j = JSONObject().put("rating", if (r > 0) "up" else "down").put("note", note.trim().take(1000)).put("chat", title.take(120))
            .put("reply_number", msgs.take(msgs.indexOfFirst { it === m } + 1).count { it.role == "assistant" })      // which reply in what is sent (not in the whole chat), so the reader can mark it
            .put("messages", JSONArray(msgs.map { JSONObject().put("role", it.role).put("text", it.content.take(20000)) }))
        io.execute { try { queue.appendText(j.toString() + "\n") } catch (_: Throwable) {}; flushNow() }
    }
    /** a take-back only changes the thumb on this phone; what was already sent stays with the developer */
    fun clear(m: Msg) { val id = m.id ?: return; remember(id, 0) }

    /** sends what is waiting, oldest first; whatever fails stays for next time */
    fun flush() = io.execute { flushNow() }
    private fun flushNow() {
        try {
            if (!queue.exists() || Session.token().isNullOrEmpty()) return
            val left = ArrayList<String>()
            for (line in queue.readLines()) { if (line.isBlank()) continue; if (left.isNotEmpty()) { left.add(line); continue }; try { Api.feedback(line) } catch (e: Throwable) { if (!permanent(e)) left.add(line) } }
            if (left.isEmpty()) queue.delete() else queue.writeText(left.joinToString("\n", postfix = "\n").takeLast(2_000_000))
        } catch (_: Throwable) {}
    }
    /** a rating the server refused for being malformed or too big will never be accepted: drop it instead of retrying forever */
    private fun permanent(e: Throwable): Boolean { val m = e.message ?: return false; return m.startsWith("ERR Too big") || m.startsWith("ERR Bad") }
}
