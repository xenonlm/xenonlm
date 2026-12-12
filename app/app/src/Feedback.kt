package com.xenonlm.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/** Thumbs up / down on replies. Every rating is appended to one file in the app's private storage (no other app can open it, nothing is uploaded).
 *  A thumbs-down keeps the whole chat and what went wrong; a thumbs-up keeps just the reply and the question before it.
 *  The file is capped at 1.5 MB (the oldest lines go first) so it stays light on older phones. */
object Feedback {
    private const val CAP = 1_500_000L
    private lateinit var file: File
    private val io = Executors.newSingleThreadExecutor()
    private val marks = LinkedHashMap<Long, Int>()          // message number -> 1 (up) or -1 (down); only the latest 300 are remembered

    fun init(c: Context) {
        file = File(c.applicationContext.filesDir, "feedback.jsonl")
        Prefs.str("rated")?.split(',')?.forEach { p -> val k = p.split(':'); if (k.size == 2) marks[k[0].toLongOrNull() ?: return@forEach] = k[1].toIntOrNull() ?: return@forEach }
    }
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
        val j = JSONObject().put("time", java.time.Instant.now().toString()).put("rating", if (r > 0) "up" else "down").put("note", note.trim().take(1000)).put("chat", title)
            .put("reply_number", chat.take(at + 1).count { it.role == "assistant" })
            .put("messages", JSONArray(msgs.map { JSONObject().put("role", it.role).put("text", it.content.take(20000)) }))
        append(j.toString())
    }
    fun clear(m: Msg) { val id = m.id ?: return; remember(id, 0); append(JSONObject().put("time", java.time.Instant.now().toString()).put("rating", "removed").put("reply_number", 0).toString()) }

    private fun append(line: String) = io.execute {
        try {
            if (file.exists() && file.length() > CAP) { val keep = file.readLines().let { it.subList(it.size / 2, it.size) }; file.writeText(keep.joinToString("\n", postfix = "\n")) }
            file.appendText(line + "\n")
        } catch (_: Throwable) {}
    }
    /** how many ratings are saved, and the most recent part of the file as text (for sharing; the last 300 KB at most so the share sheet stays fast) */
    fun count(): Int = try { if (file.exists()) file.useLines { s -> s.count { it.contains("\"rating\":\"down\"") || it.contains("\"rating\":\"up\"") } } else 0 } catch (_: Throwable) { 0 }
    fun export(): String = try { if (!file.exists()) "" else file.readText().let { if (it.length > 300_000) it.substring(it.length - 300_000).substringAfter('\n') else it } } catch (_: Throwable) { "" }
}
