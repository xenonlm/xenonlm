package com.xenonlm.app

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.ViewGroup
import android.view.Window
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout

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
                Toaster.show("Saved to Downloads: $name")
            } else { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("code", code)); Toaster.show("Copied. Paste it into $name") }
        } catch (e: Exception) { Toaster.show("Couldn't save the file") }
    }
    /** preview card like the site's: "Preview" + close, the page in a rounded box. JavaScript on (games need it), but no file or content access,
     *  no bridge to the app, no navigation away. Back or the X closes it; download is in the message row. */
    fun open(ctx: Context, code: String) {
        val d = Dialog(ctx); d.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = box(Pal.S1, 26f, ctx, Pal.LINE); setPadding(ctx.px(18f), ctx.px(12f), ctx.px(18f), ctx.px(18f)) }
        val head = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }
        head.addView(text(ctx, "Preview", 20f, Pal.TEXT, bold = true), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = ctx.px(4f) })
        head.addView(actButton(ctx, "x", "Close") { _, _ -> d.dismiss() })
        val web = WebView(ctx)
        web.settings.apply {
            javaScriptEnabled = true; allowFileAccess = false; allowContentAccess = false; domStorageEnabled = false; databaseEnabled = false
            setSupportMultipleWindows(false); javaScriptCanOpenWindowsAutomatically = false; mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW; setGeolocationEnabled(false)
        }
        web.setBackgroundColor(Color.WHITE)
        web.webViewClient = object : WebViewClient() { override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true }   // no leaving the game
        web.loadDataWithBaseURL("about:blank", code, "text/html", "utf-8", null)
        val clip = FrameLayout(ctx).apply {                                        // rounded corners with no rim: clip the page itself
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: android.view.View, o: android.graphics.Outline) { o.setRoundRect(0, 0, v.width, v.height, ctx.fdp(18f)) } }
            clipToOutline = true; addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        card.addView(head, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = ctx.px(12f) })
        card.addView(clip, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (ctx.resources.displayMetrics.heightPixels * 0.7).toInt()))
        d.setContentView(card); d.setCancelable(true); d.setOnDismissListener { web.destroy() }
        d.window?.apply { setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)); setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); decorView.setPadding(ctx.px(16f), 0, ctx.px(16f), 0) }
        d.show()
    }
}
