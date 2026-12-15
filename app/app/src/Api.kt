package com.xenonlm.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class Chat(val id: String, var title: String, var status: String?, var updatedAt: String, var contextTokens: Int)
data class Msg(var id: Long?, val role: String, var content: String, var tokens: Int? = null, var tps: Double? = null, var search: JSONObject? = null, var thinkSecs: Double? = null, var open: Boolean? = null) {
    var lang: String? = null; var en: String? = null; var tl: String? = null; var shown: String? = null     // translation (on the phone only): language of a user message, its English copy; for a reply: the language to show it in, and the translated text
}

private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

object Api {
    // ------------------------------------------------------------ Supabase REST (user token, row-level security does the rest)
    private fun rest(method: String, path: String, body: JSONObject? = null, single: Boolean = false, returning: Boolean = false): Http.Res {
        val h = mutableMapOf("apikey" to Cfg.KEY, "Authorization" to "Bearer ${Session.token()}", "Content-Type" to "application/json")
        if (single) h["Accept"] = "application/vnd.pgrst.object+json"
        if (returning) h["Prefer"] = "return=representation"
        val r = Http.call(method, "${Cfg.SUPA}/rest/v1/$path", h, body?.toString()?.toByteArray())
        if (r.code !in 200..299) throw HttpErr(r.code, "request failed", r.body)
        return r
    }
    private fun chatOf(o: JSONObject) = Chat(o.getString("id"), o.optString("title", "New chat"), o.str("status"), o.optString("updated_at"), o.optInt("context_tokens", 0))
    private fun msgOf(o: JSONObject) = Msg(o.optLong("id"), o.getString("role"), o.optString("content"), if (o.isNull("tokens")) null else o.optInt("tokens"), if (o.isNull("tok_per_sec")) null else o.optDouble("tok_per_sec"), o.optJSONObject("search"))

    fun chats(): List<Chat> = JSONArray(rest("GET", "chats?select=id,title,status,updated_at,context_tokens&order=updated_at.desc&limit=300").body).objects().map(::chatOf)
    fun newChat(title: String, model: String): Chat = chatOf(JSONObject(rest("POST", "chats?select=id,title,status,updated_at,context_tokens", jsonOf("title" to title, "model" to model), single = true, returning = true).body))
    fun renameChat(id: String, title: String) { rest("PATCH", "chats?id=eq.${enc(id)}", jsonOf("title" to title)) }
    fun deleteChat(id: String) { rest("DELETE", "chats?id=eq.${enc(id)}") }
    fun deleteChats(ids: List<String>) { val ok = ids.filter { it.matches(Regex("[A-Za-z0-9-]{1,64}")) }; for (part in ok.chunked(40)) rest("DELETE", "chats?id=in.(${part.joinToString(",")})") }
    fun messages(chatId: String): List<Msg> = JSONArray(rest("GET", "messages?select=id,role,content,tokens,tok_per_sec,search&chat_id=eq.${enc(chatId)}&order=id.asc").body).objects().map(::msgOf)
    fun addUserMessage(chatId: String, content: String): Msg = msgOf(JSONObject(rest("POST", "messages?select=id,role,content", jsonOf("chat_id" to chatId, "role" to "user", "content" to content), single = true, returning = true).body))
    fun editMessage(id: Long, content: String) { rest("PATCH", "messages?id=eq.$id", jsonOf("content" to content)) }
    fun exportMessages(chatId: String): JSONArray = JSONArray(rest("GET", "messages?select=role,content,created_at&chat_id=eq.${enc(chatId)}&order=id.asc&limit=5000").body)
    fun reopenChat(chatId: String) { rest("PATCH", "chats?id=eq.${enc(chatId)}", jsonOf("status" to "active", "context_tokens" to 0)) }
    fun deleteAfter(chatId: String, id: Long) { rest("DELETE", "messages?chat_id=eq.${enc(chatId)}&id=gt.$id") }
    private fun user(method: String, body: JSONObject? = null): JSONObject {
        val h = mapOf("apikey" to Cfg.KEY, "Authorization" to "Bearer ${Session.token()}", "Content-Type" to "application/json")
        val r = Http.call(method, "${Cfg.SUPA}/auth/v1/user", h, body?.toString()?.toByteArray())
        if (r.code !in 200..299) throw HttpErr(r.code, "request failed", r.body)
        return JSONObject(r.body)
    }
    fun ageMin(): Int { val m = user("GET").optJSONObject("user_metadata") ?: return 0; return if (m.optBoolean("age_confirmed", false)) m.optInt("age_min", 0) else 0 }
    fun confirmAge(min: Int) { user("PUT", jsonOf("data" to AgeGate.meta(min))) }
    fun profile(): Pair<String, String?> {
        val uid = Session.userId ?: return L("You") to null
        val a = JSONArray(rest("GET", "profiles?select=display_name,avatar_path&id=eq.${enc(uid)}").body)
        return if (a.length() == 0) "You" to null else a.getJSONObject(0).let { it.optString("display_name", "You") to it.str("avatar_path") }
    }
    fun setName(name: String) { rest("PATCH", "profiles?id=eq.${enc(Session.userId ?: "")}", jsonOf("display_name" to name)) }
    fun setAvatar(path: String?) { rest("PATCH", "profiles?id=eq.${enc(Session.userId ?: "")}", jsonOf("avatar_path" to path)) }
    /** stores a picture in the avatars bucket under this account's folder */
    fun uploadAvatar(path: String, bytes: ByteArray, mime: String) {
        val r = Http.call("POST", "${Cfg.SUPA}/storage/v1/object/avatars/$path", mapOf("apikey" to Cfg.KEY, "Authorization" to "Bearer ${Session.token()}", "Content-Type" to mime, "Cache-Control" to "max-age=31536000"), bytes, 90000)
        if (r.code !in 200..299) throw HttpErr(r.code, "upload failed", r.body)
    }
    fun removeAvatar(path: String) { try { Http.call("DELETE", "${Cfg.SUPA}/storage/v1/object/avatars/$path", mapOf("apikey" to Cfg.KEY, "Authorization" to "Bearer ${Session.token()}")) } catch (_: Throwable) {} }
    fun cropGif(b64: String, x: Double, y: Double, size: Double): String = space("crop_avatar", Session.token(), b64, x, y, size, timeoutMs = 120000).getString(0)
    fun avatarUrl(path: String) = "${Cfg.SUPA}/storage/v1/object/public/avatars/$path"

    // ------------------------------------------------------------ the Space: Gradio-style calls (positional parameters, answer arrives as one event)
    fun space(name: String, vararg params: Any?, timeoutMs: Int = 60000, base: String = Cfg.SPACE): JSONArray {
        val h = mapOf("Content-Type" to "application/json")
        val start = Http.call("POST", "$base/gradio_api/call/$name", h, JSONObject().put("data", JSONArray(params.toList())).toString().toByteArray(), 20000)
        if (start.code != 200) throw HttpErr(start.code, "call failed", start.body)
        val id = JSONObject(start.body).getString("event_id")
        var event = ""; var out: JSONArray? = null; var err: String? = null
        Http.stream0("$base/gradio_api/call/$name/$id", timeoutMs) { l ->
            if (l.startsWith("event:")) { event = l.substring(6).trim(); true }
            else if (l.startsWith("data:")) {
                val d = l.substring(5).trim()
                if (event == "complete") { out = JSONArray(d); false } else if (event == "error") { err = d; false } else true
            } else true
        }
        err?.let { throw HttpErr(500, "the server returned an error", it) }
        return out ?: throw HttpErr(504, "no answer")
    }
    fun models(): JSONArray = JSONArray(space("models").getString(0))
    fun stop(chatId: String?, base: String = Cfg.SPACE) { space("stop", Session.token(), chatId ?: "", base = base) }
    fun checkLink(url: String): Boolean = space("check_link", Session.token(), url, timeoutMs = 25000).getString(0).trim() == "OK"
    /** one rating to the private feedback store (the server rebuilds and size-checks it); throws unless it was saved */
    fun feedback(payload: String): String { val r = space("feedback", Session.token(), payload, timeoutMs = 30000).getString(0); if (r != "OK" && !r.startsWith("OK ")) throw Exception(r); return r.removePrefix("OK").trim() }
    fun feedbackRetract(names: List<String>) { val r = space("feedback_retract", Session.token(), JSONArray(names).toString(), timeoutMs = 30000).getString(0); if (r != "OK") throw Exception(r) }
    /** ids of the chats with a message that contains the text (the database does the matching, only on your own rows: row-level security). Wildcard characters in what you typed are removed. */
    fun searchChats(q: String): Set<String> {
        val s = q.replace(Regex("[*%_\\\\,()\"]"), " ").trim().take(60); if (s.length < 2) return emptySet()
        val a = JSONArray(rest("GET", "messages?select=chat_id&content=ilike.*${enc(s)}*&order=id.desc&limit=300").body); val out = HashSet<String>()
        for (i in 0 until a.length()) out.add(a.getJSONObject(i).getString("chat_id")); return out
    }
    fun deleteAccount(password: String): String = space("delete_account", Session.token(), password, timeoutMs = 60000).getString(0)

    // ------------------------------------------------------------ the chat stream (server-sent events over a plain POST)
    /** blocks; onEvent gets each event object (t = delta | status | done | saved | stopped | full | error); return false to stop reading */
    fun chat(chatId: String, regenerate: Boolean, model: String, temperature: Double, topP: Double, maxReply: Int, web: Boolean, history: String, space: String? = null, thinking: String? = null, onEvent: (JSONObject) -> Boolean) {
        val body = jsonOf("access_token" to Session.token(), "chat_id" to chatId, "regenerate" to regenerate, "model" to model, "temperature" to temperature, "top_p" to topP, "max_reply" to maxReply, "web" to web, "history" to history).also { if (thinking != null) it.put("thinking", thinking); it.put("now", Ctx.now()); it.put("tz", java.util.TimeZone.getDefault().id); it.put("place", Ctx.place) }.toString().toByteArray()
        Http.stream("${space ?: Cfg.SPACE}/api/chat", mapOf("Content-Type" to "text/plain", "Accept" to "text/event-stream", "Accept-Encoding" to "identity", "Cache-Control" to "no-cache"), body) { line ->
            if (line.startsWith("data:")) { val o = try { JSONObject(line.substring(5).trim()) } catch (_: Throwable) { null }; if (o != null) onEvent(o) else true } else true
        }
    }
}

/** what the model gets to know about the moment: local time in the shape it was trained on, and an approximate place (country, city) from our own worker */
object Ctx {
    @Volatile var place = ""
    fun now(): String = java.text.SimpleDateFormat("EEE dd MMM yyyy, hh:mm a", java.util.Locale.US).format(java.util.Date())
    fun load() { Bg.run({ val r = Http.call("GET", "${Cfg.SITE}/geo", mapOf("Cache-Control" to "no-store")); if (r.code != 200) null else JSONObject(r.body) }) { res ->
        val g = res.getOrNull() ?: return@run; val cc = g.optString("country", ""); if (cc.isEmpty() || cc == "null") return@run
        val name = java.util.Locale("", cc).getDisplayCountry(java.util.Locale.ENGLISH).ifEmpty { cc }; val city = g.optString("city", "").let { if (it == "null") "" else it }
        place = if (city.isNotEmpty()) "$city, $name" else name } }
}
