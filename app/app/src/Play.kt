package com.xenonlm.app

import android.content.Context
import android.graphics.Color
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient

/** HTML pages Xenon writes: find them in an answer, name them after their <title>, play them in a locked-down WebView, or save them to Downloads. */
object Play {
    private val BLOCK = Regex("```html\\n([\\s\\S]*?)(?:```|$)", RegexOption.IGNORE_CASE)
    private val TITLE = Regex("<title>([^<]{1,60})</title>", RegexOption.IGNORE_CASE)
    fun htmlOf(answer: String): String? = BLOCK.find(answer)?.groupValues?.get(1)?.trimEnd()?.takeIf { it.contains("<") }
    private var warmed = false
    /** load the WebView engine once, quietly, when the first HTML card shows up, so the first Preview opens fast (cold start is 1-2 s) */
    fun warm(ctx: Context) { if (warmed) return; warmed = true; android.os.Looper.myQueue().addIdleHandler { try { WebView(ctx).destroy() } catch (e: Exception) {}; false } }
    fun isHtml(lang: String, code: String) = lang == "html" || code.trimStart().startsWith("<!DOCTYPE", true) || code.trimStart().startsWith("<html", true)
    fun nameOf(code: String): String {
        val t = TITLE.find(code)?.groupValues?.get(1)?.trim().orEmpty()
        val slug = t.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40)
        return (slug.ifEmpty { "page" }) + ".html"
    }
    fun save(ctx: Context, code: String, name: String = nameOf(code)) {
        try {
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                val cv = android.content.ContentValues().apply { put(android.provider.MediaStore.Downloads.DISPLAY_NAME, name); put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/html") }
                val uri = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: throw IllegalStateException("no uri")
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(code.toByteArray()) }
                Toaster.show(Remote.f("Saved to Downloads: {name}", "name" to name))
            } else { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("code", code)); Toaster.show(Remote.f("Copied. Paste it into {name}", "name" to name)) }
        } catch (e: Exception) { Toaster.show(L("Couldn't save the file")) }
    }
    /** the preview: a full page under a top bar (back, the page's <title>, save). JavaScript on (games need it), but no file or content access,
     *  no bridge to the app, no navigation away. Back closes it and frees the WebView. */
    fun open(ctx: Context, code: String) {
        val title = TITLE.find(code)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() } ?: L("Preview")
        val pg = Page(title, scroll = false); pg.action("download", L("Save to Downloads")) { save(ctx, code) }
        val web = WebView(ctx)
        web.settings.apply {
            javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false; databaseEnabled = false
            setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false; mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; setGeolocationEnabled(false)
        }
        web.setBackgroundColor(Color.WHITE)                                         // pages assume a white canvas unless they paint their own
        web.webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true }   // no leaving the game
        web.loadDataWithBaseURL("about:blank", code, "text/html", "utf-8", null)
        pg.fill(web); pg.onClose = { web.stopLoading(); web.destroy() }; pg.show()
    }
}
