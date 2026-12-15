package com.xenonlm.app

import android.os.Handler
import android.os.Looper
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.languageid.LanguageIdentification
import com.google.mlkit.nl.languageid.LanguageIdentificationOptions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions

/** On-device translation (Google ML Kit). The model only reads and writes English: messages in another language are translated here on the phone, nothing is sent to any server. All callbacks run on the main thread. */
object Tr {
    private class Lru<V>(val max: Int) : LinkedHashMap<String, V>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, V>?) = size > max }
    private val langCache = Lru<String>(300); private val enCache = Lru<String>(100); private val outCache = Lru<String>(100)
    private val ident by lazy { LanguageIdentification.getClient(LanguageIdentificationOptions.Builder().setConfidenceThreshold(0.5f).build()) }
    private val translators = HashMap<String, Translator>()
    private val main = Handler(Looper.getMainLooper())

    fun supported(l: String?): Boolean = l != null && (l == "en" || TranslateLanguage.fromLanguageTag(l) != null)
    private fun letters(t: String): Pair<Int, Int> {                                 // (all letters, Latin letters)
        var all = 0; var latin = 0; var i = 0
        while (i < t.length) { val cp = t.codePointAt(i); i += Character.charCount(cp); if (Character.isLetter(cp)) { all++; if (Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN) latin++ } }
        return all to latin
    }
    private fun scriptGuess(t: String): String? {
        var i = 0
        while (i < t.length) { val cp = t.codePointAt(i); i += Character.charCount(cp)
            when (Character.UnicodeScript.of(cp)) {
                Character.UnicodeScript.ARABIC -> return "ar"; Character.UnicodeScript.CYRILLIC -> return "ru"; Character.UnicodeScript.HAN -> return "zh"
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> return "ja"; Character.UnicodeScript.HANGUL -> return "ko"; Character.UnicodeScript.DEVANAGARI -> return "hi"
                else -> {}
            } }
        return null
    }
    /** "en", a language code, or "und" (could not tell). Latin-script text is only called non-English when the detector is sure: short words like "lol" are ambiguous. */
    fun detect(text: String, cb: (String) -> Unit) {
        langCache[text]?.let { return cb(it) }
        val (all, latin) = letters(text); if (all < 2) return cb("en")
        val nonLatin = latin * 2 < all
        val done = { l: String -> langCache[text] = l; cb(l) }
        if (nonLatin && scriptGuess(text) == "ar") return done("ar")                   // Arabic script is always Arabic: the detector confuses it with Persian/Urdu on typos and very short words
        val guess = { if (nonLatin) (scriptGuess(text) ?: "und") else "en" }
        try {
            ident.identifyPossibleLanguages(text.take(500)).addOnSuccessListener { list ->
                val top = list.firstOrNull(); val tag = top?.languageTag
                done(when {
                    tag == null || tag == "und" -> guess()
                    nonLatin -> tag
                    tag == "en" || !supported(tag) -> "en"
                    top.confidence >= 0.85f && all >= 12 -> tag
                    else -> "en"
                })
            }.addOnFailureListener { done(guess()) }
        } catch (_: Throwable) { done(guess()) }
    }
    private fun translate(text: String, src: String, tgt: String, cb: (String?) -> Unit) {
        val s = TranslateLanguage.fromLanguageTag(src); val t = TranslateLanguage.fromLanguageTag(tgt)
        if (s == null || t == null || text.isBlank()) return cb(null)
        try {
            val c = translators.getOrPut("$s>$t") { Translation.getClient(TranslatorOptions.Builder().setSourceLanguage(s).setTargetLanguage(t).build()) }
            val slow = Runnable { Toaster.show(L("Getting the translation ready (one time)…")) }; main.postDelayed(slow, 1500)
            c.downloadModelIfNeeded(DownloadConditions.Builder().build())
                .addOnSuccessListener { c.translate(text).addOnSuccessListener { main.removeCallbacks(slow); cb(it) }.addOnFailureListener { main.removeCallbacks(slow); cb(null) } }
                .addOnFailureListener { main.removeCallbacks(slow); Toaster.show(L("Couldn't get the translation. Check your connection.")); cb(null) }
        } catch (_: Throwable) { cb(null) }
    }
    fun toEnglish(text: String, lang: String, cb: (String?) -> Unit) { enCache["$lang|$text"]?.let { return cb(it) }; translate(text, lang, "en") { r -> if (r != null) enCache["$lang|$text"] = r; cb(r) } }
    fun fromEnglish(text: String, lang: String, cb: (String?) -> Unit) { outCache["$lang|$text"]?.let { return cb(it) }; translate(text, "en", lang) { r -> if (r != null) outCache["$lang|$text"] = r; cb(r) } }

    /** a message that carries a file keeps the file text as it is; only the words the person typed are translated */
    private fun parts(c: String): Pair<String, String> { val k = "[End of file]\n\n"; val i = c.lastIndexOf(k); return if (i >= 0 && c.startsWith("[File: ")) c.substring(0, i + k.length) to c.substring(i + k.length) else "" to c }
    fun body(c: String) = parts(c).second

    /** before a reply is asked for: every user message gets its language and an English copy (m.en), which is what the model reads */
    fun prepare(msgs: List<Msg>, done: () -> Unit) {
        val todo = msgs.filter { it.role == "user" && it.en == null && it.content.isNotBlank() }
        fun next(i: Int) {
            if (i >= todo.size) return done()
            val m = todo[i]; val (pre, txt) = parts(m.content)
            detect(txt) { l ->
                m.lang = l
                if (l == "en" || !supported(l)) { m.en = m.content; next(i + 1) }
                else toEnglish(txt, l) { en -> m.en = if (en != null) pre + en else m.content; next(i + 1) }
            }
        }
        next(0)
    }
    /** the language the next reply should be shown in (null = English) */
    fun target(msgs: List<Msg>): String? = msgs.lastOrNull { it.role == "user" }?.lang?.takeIf { it != "en" && supported(it) }

    /** after a chat is opened: give recent replies their translation (messages are stored in English) */
    fun refresh(msgs: List<Msg>, onChange: () -> Unit) {
        val list = msgs.takeLast(12).toList()
        fun step(i: Int, lang: String?) {
            if (i >= list.size) return
            val m = list[i]
            if (m.role == "user") detect(body(m.content)) { l -> m.lang = l; step(i + 1, l) }
            else if (m.role == "assistant" && lang != null && lang != "en" && supported(lang) && m.shown == null && m.content.isNotBlank()) {
                val ans = Md.split(m.content, false).answer
                if (ans.isEmpty()) step(i + 1, lang) else fromEnglish(ans, lang) { t -> if (t != null) { m.shown = t; onChange() }; step(i + 1, lang) }
            } else step(i + 1, lang)
        }
        step(0, null)
    }
}
