package com.xenonlm.app

import java.io.ByteArrayOutputStream
import java.util.zip.Inflater

/** Reads the text out of a PDF without any library: expands the compressed streams, follows fonts' Unicode maps, and rebuilds lines.
 *  Works for normal text PDFs. Scanned pages (pictures of text) have no text to read, and the caller says so. */
object Pdf {
    class Obj(val dict: String, val stream: ByteArray?)
    private val OBJ = Regex("(\\d+)\\s+(\\d+)\\s+obj\\b")

    private fun latin(b: ByteArray, from: Int = 0, to: Int = b.size) = String(b, from, to - from, Charsets.ISO_8859_1)
    private fun inflate(b: ByteArray): ByteArray? {
        val inf = Inflater(); inf.setInput(b); val out = ByteArrayOutputStream(b.size * 4); val buf = ByteArray(16384)
        return try { while (!inf.finished()) { val n = inf.inflate(buf); if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break; out.write(buf, 0, n) }; out.toByteArray() } catch (_: Throwable) { if (out.size() > 0) out.toByteArray() else null } finally { inf.end() }
    }

    private fun parse(data: ByteArray): HashMap<Int, Obj> {
        val s = latin(data); val objs = HashMap<Int, Obj>()
        val starts = OBJ.findAll(s).toList()
        for ((i, m) in starts.withIndex()) {
            val num = m.groupValues[1].toInt(); val bodyStart = m.range.last + 1; val end = if (i + 1 < starts.size) starts[i + 1].range.first else s.length
            val si = s.indexOf("stream", bodyStart).let { if (it in bodyStart until end) it else -1 }
            if (si < 0) { objs[num] = Obj(s.substring(bodyStart, end), null); continue }
            val dict = s.substring(bodyStart, si); var ds = si + 6; if (ds < s.length && s[ds] == '\r') ds++; if (ds < s.length && s[ds] == '\n') ds++
            var de = s.indexOf("endstream", ds).let { if (it < 0) end else it }; while (de > ds && (s[de - 1] == '\n' || s[de - 1] == '\r')) de--
            var raw: ByteArray? = data.copyOfRange(ds, Math.max(ds, de))
            if (dict.contains("/FlateDecode") || dict.contains("/Fl")) raw = inflate(raw!!)
            objs[num] = Obj(dict, raw)
        }
        // compressed object streams hold more objects (pages, fonts)
        for ((_, o) in HashMap(objs)) {
            if (o.stream == null || !o.dict.contains("/ObjStm")) continue
            val n = Regex("/N\\s+(\\d+)").find(o.dict)?.groupValues?.get(1)?.toInt() ?: continue; val first = Regex("/First\\s+(\\d+)").find(o.dict)?.groupValues?.get(1)?.toInt() ?: continue
            val t = latin(o.stream); val nums = Regex("\\d+").findAll(t.substring(0, Math.min(first, t.length))).map { it.value.toInt() }.toList()
            for (k in 0 until n) { if (k * 2 + 1 >= nums.size) break; val on = nums[k * 2]; val off = first + nums[k * 2 + 1]; val e = if (k + 1 < n && (k + 1) * 2 + 1 < nums.size) first + nums[(k + 1) * 2 + 1] else t.length; if (off in 0..t.length && e <= t.length && off <= e) objs.putIfAbsent(on, Obj(t.substring(off, e), null)) }
        }
        return objs
    }

    private fun ref(s: String, key: String): Int? = Regex("/$key\\s+(\\d+)\\s+\\d+\\s+R").find(s)?.groupValues?.get(1)?.toInt()
    private fun refs(s: String): List<Int> = Regex("(\\d+)\\s+\\d+\\s+R").findAll(s).map { it.groupValues[1].toInt() }.toList()
    private fun inlineDict(s: String, key: String): String? {
        val i = s.indexOf("/$key"); if (i < 0) return null; var p = s.indexOf("<<", i); val q = s.indexOf(">>", i); if (p < 0 || (q in 0 until p)) return null
        var depth = 0; var j = p
        while (j < s.length - 1) { if (s[j] == '<' && s[j + 1] == '<') { depth++; j += 2 } else if (s[j] == '>' && s[j + 1] == '>') { depth--; j += 2; if (depth == 0) return s.substring(p, j) } else j++ }
        return null
    }

    /** code -> text, from a font's ToUnicode map */
    private fun cmap(bytes: ByteArray): Pair<HashMap<Int, String>, Int> {
        val t = latin(bytes); val m = HashMap<Int, String>(); var width = 1
        fun hex(h: String): String { val b = h.trim().chunked(4).map { it.padEnd(4, '0').toInt(16).toChar() }; return String(b.toCharArray()) }
        Regex("begincodespacerange(.*?)endcodespacerange", RegexOption.DOT_MATCHES_ALL).find(t)?.let { r -> Regex("<([0-9A-Fa-f]+)>").find(r.groupValues[1])?.let { width = Math.max(1, it.groupValues[1].length / 2) } }
        for (blk in Regex("beginbfchar(.*?)endbfchar", RegexOption.DOT_MATCHES_ALL).findAll(t)) for (e in Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>").findAll(blk.groupValues[1])) { m[e.groupValues[1].toInt(16)] = hex(e.groupValues[2]); width = Math.max(width, e.groupValues[1].length / 2) }
        for (blk in Regex("beginbfrange(.*?)endbfrange", RegexOption.DOT_MATCHES_ALL).findAll(t)) {
            for (e in Regex("<([0-9A-Fa-f]+)>\\s*<([0-9A-Fa-f]+)>\\s*(<[0-9A-Fa-f]+>|\\[[^\\]]*])").findAll(blk.groupValues[1])) {
                val lo = e.groupValues[1].toInt(16); val hi = e.groupValues[2].toInt(16); val d = e.groupValues[3]; width = Math.max(width, e.groupValues[1].length / 2)
                if (d.startsWith("[")) { Regex("<([0-9A-Fa-f]+)>").findAll(d).forEachIndexed { k, x -> if (lo + k <= hi) m[lo + k] = hex(x.groupValues[1]) } }
                else { val base = d.trim('<', '>'); val start = base.toInt(16); val digits = base.length; for (c in lo..Math.min(hi, lo + 65535)) m[c] = hex((start + (c - lo)).toString(16).padStart(digits, '0')) }
            }
        }
        return m to width
    }

    private class Font(val map: HashMap<Int, String>?, val width: Int)

    private fun decode(raw: ByteArray, f: Font?, out: StringBuilder) {
        if (f?.map != null && f.map.isNotEmpty()) {
            var i = 0; val w = f.width
            while (i + w <= raw.size) { var c = 0; for (k in 0 until w) c = (c shl 8) or (raw[i + k].toInt() and 255); out.append(f.map[c] ?: if (w == 1 && c in 32..126) c.toChar().toString() else ""); i += w }
        } else for (b in raw) { val c = b.toInt() and 255; if (c in 32..126 || c >= 160) out.append(c.toChar()) else if (c == 10 || c == 13) out.append(' ') }
    }

    private fun content(cs: String, fonts: Map<String, Font>): String {
        val out = StringBuilder(); var font: Font? = null; var i = 0; val n = cs.length
        val stack = ArrayList<Any>()                                  // operands: String literals (ByteArray), Number, Name
        fun lit(): ByteArray {                                       // reads a (...) string at cs[i] == '('
            val b = ByteArrayOutputStream(); var depth = 0
            while (i < n) {
                val c = cs[i]
                if (c == '\\' && i + 1 < n) { i++; when (val d = cs[i]) { 'n' -> b.write(10); 'r' -> b.write(13); 't' -> b.write(9); 'b' -> b.write(8); 'f' -> b.write(12); in '0'..'7' -> { var v = d - '0'; var k = 0; while (k < 2 && i + 1 < n && cs[i + 1] in '0'..'7') { i++; v = v * 8 + (cs[i] - '0'); k++ }; b.write(v and 255) }; '\r', '\n' -> {}; else -> b.write(d.code) }; i++; continue }
                if (c == '(') { depth++; if (depth > 1) b.write(c.code) } else if (c == ')') { depth--; if (depth == 0) { i++; break } else b.write(c.code) } else b.write(c.code)
                i++
            }
            return b.toByteArray()
        }
        fun hexs(): ByteArray { val j = cs.indexOf('>', i); val h = cs.substring(i + 1, if (j < 0) n else j).filter { !it.isWhitespace() }; i = if (j < 0) n else j + 1; val b = ByteArrayOutputStream(); var k = 0; while (k < h.length) { b.write(h.substring(k, Math.min(k + 2, h.length)).padEnd(2, '0').toInt(16)); k += 2 }; return b.toByteArray() }
        fun nl() { if (out.isNotEmpty() && out.last() != '\n') out.append('\n') }
        fun space() { if (out.isNotEmpty() && out.last() != ' ' && out.last() != '\n') out.append(' ') }
        while (i < n) {
            val c = cs[i]
            when {
                c.isWhitespace() -> i++
                c == '(' -> stack.add(lit())
                c == '<' && i + 1 < n && cs[i + 1] != '<' -> stack.add(hexs())
                c == '<' || c == '>' -> i += 2
                c == '[' -> { stack.add("["); i++ }
                c == ']' -> { val arr = ArrayList<Any>(); while (stack.isNotEmpty()) { val x = stack.removeAt(stack.size - 1); if (x == "[") break; arr.add(0, x) }; stack.add(arr); i++ }
                c == '/' -> { var j = i + 1; while (j < n && !cs[j].isWhitespace() && cs[j] !in "/[]()<>") j++; stack.add("/" + cs.substring(i + 1, j)); i = j }
                c == '%' -> { while (i < n && cs[i] != '\n' && cs[i] != '\r') i++ }
                c.isDigit() || c == '-' || c == '+' || c == '.' -> { var j = i + 1; while (j < n && (cs[j].isDigit() || cs[j] == '.')) j++; stack.add(cs.substring(i, j).toDoubleOrNull() ?: 0.0); i = j }
                else -> {
                    var j = i; while (j < n && !cs[j].isWhitespace() && cs[j] !in "/[]()<>%") j++; val op = cs.substring(i, j); i = Math.max(j, i + 1)
                    when (op) {
                        "Tf" -> { val nm = stack.getOrNull(stack.size - 2) as? String; font = nm?.let { fonts[it.removePrefix("/")] } }
                        "Tj" -> (stack.lastOrNull() as? ByteArray)?.let { decode(it, font, out) }
                        "'" , "\"" -> { nl(); (stack.lastOrNull() as? ByteArray)?.let { decode(it, font, out) } }
                        "TJ" -> (stack.lastOrNull() as? List<*>)?.forEach { e -> if (e is ByteArray) decode(e, font, out) else if (e is Double && e < -250) space() }
                        "Td", "TD" -> { val ty = (stack.lastOrNull() as? Double) ?: 0.0; if (Math.abs(ty) > 0.5) nl() else space() }
                        "T*", "ET" -> nl()
                        "Tm" -> nl()
                    }
                    stack.clear()
                }
            }
        }
        return out.toString()
    }

    /** the text of the file, or throws a short message */
    fun text(data: ByteArray, maxPages: Int = 60): String {
        val objs = parse(data)
        val pages = objs.entries.filter { Regex("/Type\\s*/Page\\b(?!s)").containsMatchIn(it.value.dict) }.sortedBy { it.key }
        if (pages.isEmpty()) throw Exception("Couldn't read this PDF")
        fun fontsFor(dict: String): Map<String, Font> {
            var d: String? = dict; val fonts = HashMap<String, Font>(); var hops = 0
            while (d != null && hops++ < 6) {
                val res = inlineDict(d, "Resources") ?: ref(d, "Resources")?.let { objs[it]?.dict }
                val fd = res?.let { inlineDict(it, "Font") ?: ref(it, "Font")?.let { r -> objs[r]?.dict } }
                if (fd != null) {
                    for (e in Regex("/([^\\s/<>\\[\\]()]+)\\s+(\\d+)\\s+\\d+\\s+R").findAll(fd)) {
                        val fo = objs[e.groupValues[2].toInt()] ?: continue; val tu = ref(fo.dict, "ToUnicode")?.let { objs[it]?.stream }
                        fonts[e.groupValues[1]] = if (tu != null) cmap(tu).let { Font(it.first, it.second) } else Font(null, 1)
                    }
                    break
                }
                d = ref(d, "Parent")?.let { objs[it]?.dict }
            }
            return fonts
        }
        val all = StringBuilder()
        for ((_, page) in pages.take(maxPages)) {
            val fonts = fontsFor(page.dict)
            val cont = Regex("/Contents\\s*(\\[[^\\]]*]|\\d+\\s+\\d+\\s+R)").find(page.dict)?.groupValues?.get(1) ?: continue
            val sb = StringBuilder()
            for (r in refs(cont)) objs[r]?.stream?.let { sb.append(content(latin(it), fonts)).append('\n') }
            val t = sb.toString().replace(Regex("[ \\t]+\\n"), "\n").replace(Regex("\\n{3,}"), "\n\n").trim()
            if (t.isNotEmpty()) all.append(t).append("\n\n")
        }
        val out = all.toString().trim()
        val letters = out.count { it.isLetterOrDigit() }
        if (out.isEmpty() || letters < out.length * 0.4) throw Exception("No readable text in this PDF (a scan or a picture of text?)")
        return out
    }
}
