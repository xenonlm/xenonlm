package com.xenonlm.app

import org.json.JSONArray
import org.json.JSONObject

class Flag(val on: Boolean, val min: Long, val max: Long)
class Banner(val id: String, val text: String, val url: String)
class RCmd(val name: String, val hint: String, val action: String, val text: String)
class RLink(val label: String, val url: String)
class RAct(val id: String, val label: String, val min: Long, val max: Long)
class Note(val on: Boolean, val text: String, val all: Boolean)
class MdRules(val bold: Boolean, val italic: Boolean, val code: Boolean, val blocks: Boolean, val sources: Boolean, val boldColor: String, val italicColor: String, val codeColor: String, val linkColor: String, val codeSize: Float)
class FontSpec(val family: String, val size: Float, val weight: Int)
class Age(val on: Boolean, val min: Int, val text: String)
class Run(val text: String, val bold: Boolean, val italic: Boolean, val url: String)

class Conf(
    val serial: Long,
    val strings: Map<String, String>,
    val flags: Map<String, Flag>,
    val minCode: Long,
    val minText: String,
    val banner: Banner?,
    val commands: List<RCmd>?,
    val links: List<RLink>,
    val actions: List<RAct>?,
    val note: Note,
    val md: MdRules,
    val fonts: Map<String, FontSpec>,
    val age: Age
) {
    companion object {
        val ACT_IDS = listOf("stats", "copy", "up", "down", "redo", "download")
        val NOTE = Note(true, "Xenon will get things wrong. Check what it says.", false)
        val MD = MdRules(true, true, true, true, true, "text", "text", "text", "faint", 0.92f)
        val AGE = Age(true, 18, "I'm {age} or older")
        val COLORS = setOf("text", "muted", "faint")
        val ROLES = setOf("reply", "ui", "code")
        private val FAMILY = Regex("^[A-Za-z0-9][A-Za-z0-9 -]{0,39}$")
        val EMPTY = Conf(0, emptyMap(), emptyMap(), 0, "", null, null, emptyList(), null, NOTE, MD, emptyMap(), AGE)
        private val HOSTS = setOf("xenonlm.com", "www.xenonlm.com", "ko-fi.com")
        private val FLAG = Regex("^[a-z_]{1,32}$")
        private val ID = Regex("^[a-z0-9-]{1,32}$")
        private val CMD = Regex("^[a-z]{1,16}$")
        private val HOLE = Regex("\\{[a-z]{1,12}\\}")
        private val ACTIONS = setOf("export", "clear", "help", "prompt", "link")
        const val MAX_BYTES = 65536

        fun safeUrl(u: String): Boolean {
            if (u.length > 300 || !u.startsWith("https://")) return false
            val host = u.substring(8).substringBefore('/').substringBefore('?').substringBefore('#')
            return host in HOSTS && u.none { it.isWhitespace() || it == '"' || it == '<' || it == '>' || it == '\\' }
        }

        fun plain(s: String, max: Int, lines: Boolean = false): Boolean =
            s.isNotBlank() && s.length <= max && s.none { (it < ' ' && !(lines && it == '\n')) || it == '\u007f' || it in '‪'..'‮' || it in '⁦'..'⁩' }

        private fun holes(s: String): Set<String> = HOLE.findAll(s).map { it.value }.toSet()

        fun parse(payload: String): Conf? = try {
            if (payload.length > MAX_BYTES) null else read(JSONObject(payload))
        } catch (_: Throwable) { null }

        private fun read(j: JSONObject): Conf? {
            if (j.optInt("v", -1) != 1) return null
            val serial = j.optLong("serial", -1); if (serial <= 0) return null

            val strings = HashMap<String, String>()
            j.optJSONObject("strings")?.let { o ->
                val it = o.keys(); var n = 0
                while (it.hasNext() && n < 600) {
                    val k = it.next(); val v = o.opt(k) as? String ?: continue
                    if (plain(k, 400, true) && plain(v, 600, true) && holes(k) == holes(v)) { strings[k] = v; n++ }
                }
            }

            val flags = HashMap<String, Flag>()
            j.optJSONObject("flags")?.let { o ->
                val it = o.keys()
                while (it.hasNext() && flags.size < 64) {
                    val k = it.next(); val f = o.optJSONObject(k) ?: continue
                    if (!FLAG.matches(k) || f.opt("on") !is Boolean) continue
                    val min = f.optLong("min", 0); val max = f.optLong("max", 0)
                    if (min < 0 || max < 0) continue
                    flags[k] = Flag(f.getBoolean("on"), min, max)
                }
            }

            var minCode = 0L; var minText = ""
            j.optJSONObject("min")?.let { m ->
                val c = m.optLong("code", 0); val t = m.optString("text", "")
                if (c > 0 && plain(t, 300, true)) { minCode = c; minText = t }
            }

            val banner = j.optJSONObject("banner")?.let { b ->
                val id = b.optString("id", ""); val t = b.optString("text", ""); val u = b.optString("url", "")
                if (ID.matches(id) && plain(t, 300) && (u.isEmpty() || safeUrl(u))) Banner(id, t, u) else null
            }

            val commands = j.optJSONArray("commands")?.let { a -> cmds(a) }

            val links = ArrayList<RLink>()
            j.optJSONArray("links")?.let { a ->
                for (i in 0 until minOf(a.length(), 6)) {
                    val o = a.optJSONObject(i) ?: continue
                    val l = o.optString("label", ""); val u = o.optString("url", "")
                    if (plain(l, 40) && safeUrl(u)) links.add(RLink(l, u))
                }
            }

            val reply = j.optJSONObject("reply")
            val actions = reply?.optJSONArray("actions")?.let { a -> acts(a) }
            val note = reply?.optJSONObject("note")?.let { n ->
                val on = n.opt("on") as? Boolean ?: true; val t = n.optString("text", NOTE.text); val all = n.optString("where", "last") == "all"
                if (plain(t, 300)) Note(on, t, all) else null
            } ?: NOTE

            val md = j.optJSONObject("md")?.let { m ->
                fun b(k: String, d: Boolean) = m.opt(k) as? Boolean ?: d
                val st = m.optJSONObject("styles")
                fun col(k: String, d: String): String { val v = st?.optJSONObject(k)?.optString("color", d) ?: d; return if (v in COLORS) v else d }
                val size = st?.optJSONObject("code")?.optDouble("size", MD.codeSize.toDouble())?.toFloat() ?: MD.codeSize
                MdRules(b("bold", MD.bold), b("italic", MD.italic), b("code", MD.code), b("blocks", MD.blocks), b("sources", MD.sources),
                    col("bold", MD.boldColor), col("italic", MD.italicColor), col("code", MD.codeColor), col("link", MD.linkColor),
                    if (size.isNaN() || size < 0.8f || size > 1.2f) MD.codeSize else size)
            } ?: MD

            val fonts = HashMap<String, FontSpec>()
            j.optJSONObject("fonts")?.let { o ->
                for (role in ROLES) {
                    val f = o.optJSONObject(role) ?: continue
                    val fam = f.optString("family", ""); if (!FAMILY.matches(fam)) continue
                    val lo = if (role == "code") 11.0 else 13.0; val hi = if (role == "code") 18.0 else 20.0
                    val size = f.optDouble("size", 0.0).let { if (role == "ui" || it.isNaN() || it < lo || it > hi) 0f else it.toFloat() }
                    val w = f.optInt("weight", 400).let { if (role == "ui" || it < 300 || it > 700) 400 else it / 100 * 100 }
                    fonts[role] = FontSpec(fam, size, w)
                }
            }

            val age = j.optJSONObject("age")?.let { a ->
                val min = a.optInt("min", AGE.min); val t = a.optString("text", AGE.text)
                if (min in 13..21 && plain(t, 120)) Age(a.opt("on") as? Boolean ?: true, min, t) else null
            } ?: AGE

            return Conf(serial, strings, flags, minCode, minText, banner, commands, links, actions, note, md, fonts, age)
        }

        private fun acts(a: JSONArray): List<RAct> {
            val out = ArrayList<RAct>()
            for (i in 0 until minOf(a.length(), 12)) {
                val o = a.optJSONObject(i) ?: continue
                val id = o.optString("id", ""); val label = o.optString("label", "")
                if (id !in ACT_IDS || out.any { it.id == id } || o.opt("on") == false) continue
                if (label.isNotEmpty() && !plain(label, 40)) continue
                val min = o.optLong("min", 0); val max = o.optLong("max", 0); if (min < 0 || max < 0) continue
                out.add(RAct(id, label, min, max))
            }
            return out
        }

        private val RICH = Regex("\\*\\*([^*\\n]{1,300})\\*\\*|(?<![\\w*])\\*(?![\\s*])([^*\\n]{1,300}?)(?<!\\s)\\*(?![\\w*])|\\[([^\\]\\n]{1,80})\\]\\(([^)\\s]{1,300})\\)")

        fun rich(t: String): List<Run> {
            val out = ArrayList<Run>(); var last = 0
            for (m in RICH.findAll(t)) {
                if (m.range.first > last) out.add(Run(t.substring(last, m.range.first), false, false, ""))
                when {
                    m.groups[1] != null -> out.add(Run(m.groupValues[1], true, false, ""))
                    m.groups[2] != null -> out.add(Run(m.groupValues[2], false, true, ""))
                    else -> { val u = m.groupValues[4]; out.add(Run(m.groupValues[3], false, false, if (safeUrl(u)) u else "")) }
                }
                last = m.range.last + 1
            }
            if (last < t.length) out.add(Run(t.substring(last), false, false, ""))
            return out
        }

        private fun cmds(a: JSONArray): List<RCmd> {
            val out = ArrayList<RCmd>(); val seen = HashSet<String>()
            for (i in 0 until minOf(a.length(), 20)) {
                val o = a.optJSONObject(i) ?: continue
                val name = o.optString("name", ""); val hint = o.optString("hint", ""); val act = o.optString("action", ""); val t = o.optString("text", "")
                if (!CMD.matches(name) || !seen.add(name) || !plain(hint, 80) || act !in ACTIONS) continue
                if (act == "prompt" && (!plain(t, 2000, true) || t.trimStart().startsWith("/"))) continue
                if (act == "link" && !safeUrl(t)) continue
                out.add(RCmd(name, hint, act, if (act == "prompt" || act == "link") t else ""))
            }
            if (out.none { it.action == "help" }) out.add(RCmd("help", "Show what each command does", "help", ""))
            return out
        }
    }
}
