package com.xenonlm.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONObject

/** a password box with the show/hide eye: the input leaves 50px on the right, the 36px eye sits 6px from the edge */
fun passwordRow(ctx: Context, hint: String = "Password"): Pair<FrameLayout, CssEdit> {
    val f = field(ctx, hint, password = true); f.setPadding(ctx.px(17f), ctx.px(14f), ctx.px(51f), ctx.px(14f))
    val row = FrameLayout(ctx); row.addView(f, FrameLayout.LayoutParams(MATCH, WRAP))
    val eye = roundIcon(ctx, "eye", 36, 19, Pal.MUTED, Color.TRANSPARENT); var show = false
    eye.setOnClickListener { show = !show; (eye.tag as Ico).setIcon(if (show) "eye-off" else "eye"); (eye.tag as Ico).tint = if (show) Pal.TEXT else Pal.MUTED; val sel = f.selectionEnd
        f.inputType = if (show) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD; f.setSelection(Math.max(0, sel)) }
    row.addView(eye, FrameLayout.LayoutParams(ctx.px(36f), ctx.px(36f), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = ctx.px(6f) })
    return row to f
}

fun errorText(ctx: Context) = text(ctx, "", 14f, Pal.DANGER).apply { visibility = View.GONE }
fun TextView.say(msg: String?) { if (msg.isNullOrEmpty()) { visibility = View.GONE; text = "" } else { text = msg; visibility = View.VISIBLE } }
/** .set-h: 12.5px, weight 650, 0.4px spacing, capitals */
fun sectionHead(ctx: Context, t: String) = text(ctx, t.uppercase(), 12.5f, Pal.FAINT, weight = 650, ls = 0.4f)

/** the website's range input: a 4px track (S3) and a 20px thumb in the text colour (it does not grow while held, like the page); the view is 20px tall with 8px negative margins so the layout is the page's 4px */
class SliderView(ctx: Context, private val min: Float, private val max: Float) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); var value = min; var onChange: (Float) -> Unit = {}
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.px(20f))
    fun set(v: Float) { value = v.coerceIn(min, max); invalidate() }
    override fun onDraw(c: Canvas) {
        val tr = context.fdp(10f); val cy = height / 2f; val th = context.fdp(2f)
        p.color = Pal.S3; c.drawRoundRect(RectF(0f, cy - th, width.toFloat(), cy + th), th, th, p)
        val x = tr + (width - 2 * tr) * (value - min) / (max - min); p.color = Pal.TEXT; c.drawCircle(x, cy, tr, p)
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true); val tr = context.fdp(10f)
        val v = min + ((e.x - tr) / (width - 2 * tr)).coerceIn(0f, 1f) * (max - min); value = v; invalidate(); onChange(v); return true
    }
}

object Dialogs {
    // ---------------------------------------------------------------- password check (sign out, delete account): a bottom sheet on phones
    fun passwordGate(title: String, info: String, yes: String, danger: Boolean, action: (String) -> String?, done: (Boolean) -> Unit) {
        val ctx = Host.act; val s = Sheet(360, bottom = true); var ok = false
        s.add(text(ctx, title, 19f, Pal.TEXT, weight = 700, ls = -0.2f))
        s.add(text(ctx, info, 16f, Pal.MUTED))
        val (row, pw) = passwordRow(ctx); s.add(row); val err = errorText(ctx); s.add(err)
        val btns = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val no = button(ctx, "Cancel", "ghost"); val go = button(ctx, yes, if (danger) "danger" else "primary")
        pw.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_GO; pw.setOnEditorActionListener { _, _, _ -> go.performClick(); true }
        for (b in listOf(go, no)) b.setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f))
        btns.addView(go, lp(MATCH, WRAP)); btns.addView(no, lp(MATCH, WRAP).apply { topMargin = ctx.px(10f) }); s.add(btns)
        no.setOnClickListener { s.close() }
        go.setOnClickListener {
            val v = pw.text.toString(); if (v.isEmpty()) { pw.requestFocus(); return@setOnClickListener }
            go.isEnabled = false; go.alpha = 0.4f; err.say(null)
            Bg.run({ action(v) }) { r -> go.isEnabled = true; go.alpha = 1f; val m = r.getOrElse { Fmt.friendly(it) }; if (m != null) { err.say(m); pw.selectAll() } else { ok = true; s.close() } }
        }
        s.onClose = { done(ok) }; s.show(); pw.post { pw.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(pw, 0) }
    }

    // ---------------------------------------------------------------- feedback: what went wrong with a reply (sent privately to the developer)
    fun dislike(done: (String) -> Unit) {
        val ctx = Host.act; val s = Sheet(360, bottom = true); var ok = false; var note = ""
        s.title("What went wrong?")
        s.add(text(ctx, "Sent privately to the developer with this whole chat, so the problem can be fixed. Nobody else can see it.", 14f, Pal.MUTED, lh = 1.45f))
        val et = field(ctx, "Wrong answer, off topic, too long…", multiline = true); et.filters = arrayOf(android.text.InputFilter.LengthFilter(1000)); et.minHeight = ctx.px(104f); et.gravity = Gravity.TOP; s.add(et)
        val save = button(ctx, "Save", "primary"); val no = button(ctx, "Cancel", "ghost")
        for (b in listOf(save, no)) b.setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f))
        s.add(save); s.add(no, -6f)
        no.setOnClickListener { s.close() }
        save.setOnClickListener { note = et.text.toString(); ok = true; s.close() }
        s.onClose = { if (ok) done(note) }; s.show(); et.post { et.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(et, 0) }
    }
    fun rename(current: String, done: (String) -> Unit) {
        val ctx = Host.act; val s = Sheet(360, bottom = true)
        s.title("Rename chat")
        val et = field(ctx, "Chat name").apply { setText(current); filters = arrayOf(android.text.InputFilter.LengthFilter(80)); setSelectAllOnFocus(true); imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE }
        s.add(et)
        val save = button(ctx, "Save", "primary").apply { setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f)) }; s.add(save)
        val go = { val t = et.text.toString().trim().replace(Regex("\\s+"), " ").take(80); if (t.isNotEmpty()) { s.close(); if (t != current) done(t) } }
        save.setOnClickListener { go() }; et.setOnEditorActionListener { _, _, _ -> go(); true }
        s.show(); Motion.arrive(et, 60L); Motion.arrive(save, 110L)
        et.post { et.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(et, 0) }
    }
    fun confirm(title: String, info: String, yes: String, done: () -> Unit) {
        val ctx = Host.act; val s = Sheet(360, bottom = true)
        s.title(title); s.add(text(ctx, info, 14.5f, Pal.MUTED, lh = 1.45f))
        val go = button(ctx, yes, "danger"); val no = button(ctx, "Cancel", "ghost")
        for (b in listOf(go, no)) b.setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f))
        s.add(go, 4f); s.add(no, -6f)
        no.setOnClickListener { s.close() }; go.setOnClickListener { s.close(); done() }
        s.show(); Motion.arrive(go, 70L); Motion.arrive(no, 110L)
    }
    fun temperature(current: Double?, done: (Double?) -> Unit) {
        val ctx = Host.act; val s = Sheet(360, bottom = true)
        s.title("Temperature")
        s.add(text(ctx, "Lower is steadier, higher is more varied. Only this chat uses it.", 14.5f, Pal.MUTED, lh = 1.45f))
        var v = current ?: 0.3
        val big = text(ctx, Commands.label(v), 34f, Pal.TEXT, weight = 650).apply { gravity = Gravity.CENTER }
        val tag = text(ctx, if (current == null) "Model default" else "Set for this chat", 12.5f, Pal.FAINT).apply { gravity = Gravity.CENTER }
        val sl = SliderView(ctx, 0f, 1.5f).apply { set(v.toFloat()) }
        val ends = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        ends.addView(text(ctx, "0", 12.5f, Pal.FAINT), lp(0, WRAP, 1f)); ends.addView(text(ctx, "1.5", 12.5f, Pal.FAINT))
        sl.onChange = { f -> val r = Math.round(f * 20f) / 20.0; if (r != v) { v = r; big.text = Commands.label(r); tag.text = "Set for this chat" } }
        s.add(big, 2f); s.add(tag, -14f); s.add(sl, 2f); s.add(ends, -12f)
        val save = button(ctx, "Save", "primary"); val reset = button(ctx, "Use the model default", "ghost")
        for (b in listOf(save, reset)) b.setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f))
        s.add(save, 6f); s.add(reset, -6f)
        save.setOnClickListener { s.close(); done(v) }; reset.setOnClickListener { s.close(); done(null) }
        s.show(); Motion.arrive(big, 60L); Motion.arrive(sl, 110L); Motion.arrive(save, 160L)
    }
    fun privacy() {
        val ctx = Host.act; val pg = Page("Privacy policy"); val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(ctx.px(20f), ctx.px(8f), ctx.px(20f), ctx.px(32f)) }
        pg.add(box)
        fun draw(raw: String): Boolean {
            val j = try { org.json.JSONObject(raw) } catch (_: Throwable) { return false }
            val secs = j.optJSONArray("sections") ?: return false
            box.removeAllViews(); var k = 0
            fun put(v: View, mt: Float) { box.addView(v, lp(MATCH, WRAP).apply { topMargin = ctx.px(mt) }); if (k < 14) Motion.arrive(v, 30L * k++) }
            val up = j.optString("updated").take(20); if (up.isNotEmpty()) put(text(ctx, "Updated $up", 12.5f, Pal.FAINT), 0f)
            val intro = j.optString("intro").take(2000); if (intro.isNotEmpty()) put(text(ctx, intro, 15.5f, Pal.TEXT, lh = 1.55f), 10f)
            for (i in 0 until Math.min(30, secs.length())) {
                val o = secs.optJSONObject(i) ?: continue; val h = o.optString("h").take(120)
                if (h.isNotEmpty()) put(text(ctx, h, 16.5f, Pal.TEXT, weight = 600, lh = 1.35f), 26f)
                val ps = o.optJSONArray("p") ?: continue
                for (q in 0 until Math.min(20, ps.length())) { val t = ps.optString(q).take(2000); if (t.isNotEmpty()) put(text(ctx, t, 15f, Pal.MUTED, lh = 1.55f).apply { setTextIsSelectable(true) }, 8f) }
            }
            return box.childCount > 0
        }
        val cached = Prefs.str("privacy"); var shown = cached != null && draw(cached)
        if (!shown) box.addView(text(ctx, "Loading…", 15f, Pal.FAINT))
        fun load() {
            Bg.run({ val r = Http.call("GET", Cfg.SITE + "/privacy.json", timeoutMs = 12000); if (r.code != 200 || r.body.length > 200_000) throw Exception("bad"); r.body }) { r ->
                r.onSuccess { b -> if (b != cached && draw(b)) { Prefs.set("privacy", b); shown = true } }
                 .onFailure { if (shown) return@onFailure; box.removeAllViews()
                    box.addView(text(ctx, "Couldn't load the privacy policy. Check your connection.", 15f, Pal.MUTED, lh = 1.5f))
                    val again = button(ctx, "Try again", "ghost"); again.setOnClickListener { box.removeAllViews(); box.addView(text(ctx, "Loading…", 15f, Pal.FAINT)); load() }
                    box.addView(again, lp(MATCH, WRAP).apply { topMargin = ctx.px(12f) }) }
            }
        }
        load(); pg.show()
    }
    fun sttSetup(ready: () -> Unit) {
        val ctx = Host.act; val s = Sheet(380, bottom = true); s.title("Speech to text on your phone")
        val info = text(ctx, "Xenon turns your voice and audio files into text right on this phone, so the sound never leaves it. It needs a one-time ${Stt.SIZE_MB} MB download.", 14.5f, Pal.MUTED, lh = 1.5f)
        val bar = FrameLayout(ctx).apply { background = box(Pal.S3, 4f, ctx); visibility = View.GONE }; val fill = View(ctx).apply { background = box(Pal.TEXT, 4f, ctx) }; bar.addView(fill, FrameLayout.LayoutParams(0, MATCH))
        val go = button(ctx, "Download (${Stt.SIZE_MB} MB)", "primary"); val no = button(ctx, "Not now", "ghost")
        for (b in listOf(go, no)) b.setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f))
        s.add(info); s.add(bar, 4f); (bar.layoutParams as LinearLayout.LayoutParams).height = ctx.px(4f); s.add(go, 6f); s.add(no, -6f)
        var open = true; s.onClose = { open = false }
        fun set(f: Float) { val w = bar.width.takeIf { it > 0 } ?: return; val lp = fill.layoutParams as FrameLayout.LayoutParams; val t = (w * f.coerceIn(0f, 1f)).toInt(); if (lp.width != t) { lp.width = t; fill.layoutParams = lp } }
        go.setOnClickListener {
            if (Stt.downloading) return@setOnClickListener
            go.isEnabled = false; go.alpha = 0.5f; go.text = "Downloading…"; bar.visibility = View.VISIBLE; Motion.fadeIn(bar); info.setTextColor(Pal.MUTED)
            Bg.run({ Stt.download(ctx) { f -> if (open) { set(f); go.text = if (f >= 0.92f) "Setting up…" else "Downloading… ${(f / 0.92f * 100).toInt()}%" } } }) { r ->
                r.onSuccess { if (open) { s.close(); ready() } }
                 .onFailure { e -> if (!open) return@onFailure; go.isEnabled = true; go.alpha = 1f; go.text = "Try again"; bar.visibility = View.GONE; set(0f); info.text = e.message ?: "Couldn't download the speech model"; info.setTextColor(Pal.DANGER) }
            }
        }
        no.setOnClickListener { s.close() }
        s.show(); Motion.arrive(info, 40L); Motion.arrive(go, 90L); Motion.arrive(no, 130L)
    }
    fun notifOffer(turnOn: () -> Unit) {
        val ctx = Host.act; val s = Sheet(380, bottom = true); s.title("Know when Xenon is done")
        s.add(text(ctx, "A reply finished while you were away. Turn on notifications and you'll get a quiet heads-up next time.", 14.5f, Pal.MUTED, lh = 1.5f))
        val on = button(ctx, "Turn on", "primary").apply { setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f)); setOnClickListener { s.close(); turnOn() } }
        val later = button(ctx, "Not now", "text").apply { setTextColor(Pal.MUTED); setOnClickListener { s.close() } }
        s.add(on); s.add(later, -8f); s.show()
    }
    /** what is waiting to be sent, and the way to write a new one */
    fun settings(s: Page, version: String, state: () -> JSONObject?, check: () -> Unit, install: () -> Unit, notifOn: () -> Boolean, setNotif: (Boolean) -> Unit): (JSONObject) -> Unit {
        val ctx = Host.act
        val app = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        fun head(t: String) = app.addView(sectionHead(ctx, t), lp(MATCH, WRAP).apply { bottomMargin = ctx.px(2f) })
        fun setRow(): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.px(44f) }
        head("App")
        val vr = setRow(); vr.addView(text(ctx, "Version", 15f, Pal.MUTED), lp(0, WRAP, 1f)); vr.addView(text(ctx, version, 15f, Pal.TEXT, weight = 600), lp(WRAP, WRAP).apply { leftMargin = ctx.px(12f) }); app.addView(vr, lp(MATCH, WRAP))
        val ur = setRow(); val ut = text(ctx, "Checking for updates…", 14f, Pal.FAINT); val ub = button(ctx, "Check again", "text", small = true).apply { visibility = View.GONE; setTextColor(Pal.TEXT) }
        ur.addView(ut, lp(0, WRAP, 1f)); ur.addView(ub, lp(WRAP, WRAP).apply { leftMargin = ctx.px(8f); rightMargin = -ctx.px(12f) }); app.addView(ur, lp(MATCH, WRAP))
        val bar = FrameLayout(ctx).apply { background = box(Pal.S3, 4f, ctx); visibility = View.GONE }; val fill = View(ctx).apply { background = box(Pal.TEXT, 4f, ctx) }; bar.addView(fill, FrameLayout.LayoutParams(0, MATCH)); app.addView(bar, lp(MATCH, ctx.px(4f)).apply { topMargin = ctx.px(2f); bottomMargin = ctx.px(6f) })
        val note = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        note.addView(sectionHead(ctx, "Notifications"), lp(MATCH, WRAP).apply { bottomMargin = ctx.px(2f) })
        val nr = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = ctx.px(56f); isClickable = true }
        val nt = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        nt.addView(text(ctx, "Reply notifications", 15f, Pal.TEXT)); nt.addView(text(ctx, "Get notified when Xenon is done", 12.5f, Pal.MUTED, lh = 1.4f))
        val sw = Switch2(ctx); sw.setOn(notifOn(), now = true); sw.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        nr.addView(nt, lp(0, WRAP, 1f)); nr.addView(sw, lp(WRAP, WRAP).apply { leftMargin = ctx.px(16f) })
        fun describe() { nr.contentDescription = "Reply notifications, " + if (sw.on) "on" else "off" }; describe()
        nr.setOnClickListener { sw.setOn(!sw.on); setNotif(sw.on); describe() }; note.addView(nr, lp(MATCH, WRAP))
        val focus = android.view.ViewTreeObserver.OnWindowFocusChangeListener { f -> if (f) { val now = notifOn(); if (now != sw.on) { sw.setOn(now); describe() } } }
        nr.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener { override fun onViewAttachedToWindow(v: View) { v.viewTreeObserver.addOnWindowFocusChangeListener(focus) }; override fun onViewDetachedFromWindow(v: View) { v.viewTreeObserver.removeOnWindowFocusChangeListener(focus) } })
        s.add(note, 8f); s.add(app, 8f)
        var cur: JSONObject? = state()
        val paint: (JSONObject?) -> Unit = { st ->
            val k = st?.optString("state") ?: "idle"; val pr = st?.optInt("progress") ?: 0
            ut.text = when (k) { "checking" -> "Checking for updates…"; "uptodate" -> "You have the latest version"; "available" -> "Version ${st?.optString("latest")} is ready"; "downloading" -> "Downloading… $pr%"; "installing" -> st?.optString("message").orEmpty().ifEmpty { "Installing…" }; "error" -> st?.optString("message").orEmpty().ifEmpty { "Couldn't check for updates" }; else -> "" }
            ub.visibility = if (k in listOf("available", "error", "uptodate")) View.VISIBLE else View.GONE; ub.text = if (k == "available") "Update" else "Check again"
            bar.visibility = if (k == "downloading") View.VISIBLE else View.GONE; val target = (Math.max(0, pr) / 100f * (bar.width.takeIf { w -> w > 0 } ?: ctx.dp(300))).toInt(); val from = (fill.layoutParams as FrameLayout.LayoutParams).width
            if (from != target) fill.layoutParams = (fill.layoutParams as FrameLayout.LayoutParams).also { lp -> lp.width = target }
        }
        ub.setOnClickListener { if (cur?.optString("state") == "available") install() else check() }
        paint(cur); if (cur == null || cur?.optString("state") == "idle") check()
        val l: (JSONObject) -> Unit = { j -> cur = j; paint(j) }; Settings.listener = l; return l
    }

    // ---------------------------------------------------------------- the file viewer (tap a file in a message to read it here)
    fun fileViewer(name: String, body: String) {
        val ctx = Host.act; val layer = FrameLayout(ctx).apply { setBackgroundColor(Pal.BG); isClickable = true }
        val chunks = ArrayList<String>(); var i = 0
        while (i < body.length) { var e = Math.min(body.length, i + 1800); if (e < body.length) { val nl = body.lastIndexOf('\n', e); if (nl > i + 600) e = nl + 1 }; chunks.add(body.substring(i, e)); i = e }
        val list = ListView(ctx).apply { divider = null; dividerHeight = 0; overScrollMode = View.OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false; setSelector(android.R.color.transparent) }
        val top = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setBackgroundColor(Pal.BG) }
        val back = roundIcon(ctx, "x", 40, 20, Pal.MUTED, Color.TRANSPARENT); top.addView(back, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)))
        top.addView(text(ctx, name, 16f, Pal.TEXT, true).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE }, lp(0, WRAP, 1f).apply { leftMargin = ctx.dp(8) })
        val cp = roundIcon(ctx, "copy", 40, 19, Pal.MUTED, Color.TRANSPARENT); top.addView(cp, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)))
        val sep = View(ctx).apply { setBackgroundColor(Pal.LINE) }
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }; col.addView(top, lp(MATCH, ctx.dp(52))); col.addView(sep, lp(MATCH, 1)); col.addView(list, lp(MATCH, 0, 1f))
        layer.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        list.adapter = object : BaseAdapter() {
            override fun getCount() = chunks.size; override fun getItem(p: Int) = chunks[p]; override fun getItemId(p: Int) = p.toLong()
            override fun getView(p: Int, cv: View?, parent: ViewGroup): View = (cv as? TextView ?: text(ctx, "", 14.5f, Pal.TEXT).apply { lhAbs(14.5f, 21.75f) }).also { it.text = chunks[p]; it.setPadding(ctx.dp(16), if (p == 0) ctx.dp(14) else 0, ctx.dp(16), if (p == chunks.size - 1) ctx.dp(24) + Insets.bottom else 0) }
        }
        fun pad() { col.setPadding(Insets.left, Insets.top, Insets.right, 0) }; pad(); val cb: () -> Unit = { pad() }; Insets.listeners.add(cb)
        var closing = false; lateinit var close: () -> Unit
        close = { if (!closing) { closing = true; Back.remove(close); Insets.listeners.remove(cb); Host.root.removeView(layer) } }
        back.setOnClickListener { close() }
        cp.setOnClickListener { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("file", body)); Toaster.show("Copied") }
        Host.root.addView(layer, FrameLayout.LayoutParams(MATCH, MATCH)); Motion.arrive(layer); Back.push(close)
    }

    // ---------------------------------------------------------------- photo cropper
    class CropResult(val x: Float, val y: Float, val size: Float)
    fun crop(bmp: Bitmap, gif: ByteArray?, done: (CropResult?) -> Unit) {
        val ctx = Host.act; val s = Sheet(420); var result: CropResult? = null
        s.title("Adjust photo")
        val stageSize = Math.min(ctx.px(300f), Math.min(ctx.px(420f), Host.root.width - ctx.px(38f)) - ctx.px(42f))
        val stage = CropView(ctx, bmp, gif); val holder = FrameLayout(ctx); holder.addView(stage, FrameLayout.LayoutParams(stageSize, stageSize, Gravity.CENTER_HORIZONTAL)); s.add(holder)
        val zoom = SliderView(ctx, 1f, 4f); zoom.onChange = { v -> stage.setZoom(v) }; stage.onZoom = { z -> zoom.set(z) }
        s.add(zoom, -8f, -8f)
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
        val no = button(ctx, "Cancel", "ghost"); val go = button(ctx, "Save", "primary"); row.addView(no, lp(0, WRAP, 1f)); row.addView(go, lp(0, WRAP, 1f).apply { leftMargin = ctx.px(10f) }); s.add(row)
        no.setOnClickListener { s.close() }; go.setOnClickListener { result = stage.result(); s.close() }
        s.onClose = { done(result) }; s.show()
    }
}

object Settings { var listener: ((JSONObject) -> Unit)? = null }

/** the picture you drag and pinch inside a square; a circle shows what will be kept */
class CropView(ctx: Context, private val bmp: Bitmap, gif: ByteArray? = null) : View(ctx) {
    private var anim: android.graphics.drawable.Drawable? = null
    init {
        if (gif != null && android.os.Build.VERSION.SDK_INT >= 28) try { startGif(gif) } catch (_: Throwable) {}
    }
    @android.annotation.SuppressLint("NewApi")
    private fun startGif(b: ByteArray) {
        val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(b)))
        if (d is android.graphics.drawable.AnimatedImageDrawable) {
            d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
            d.callback = object : android.graphics.drawable.Drawable.Callback {
                override fun invalidateDrawable(w: android.graphics.drawable.Drawable) { invalidate() }
                override fun scheduleDrawable(w: android.graphics.drawable.Drawable, what: Runnable, whenMs: Long) { postDelayed(what, Math.max(0L, whenMs - android.os.SystemClock.uptimeMillis())) }
                override fun unscheduleDrawable(w: android.graphics.drawable.Drawable, what: Runnable) { removeCallbacks(what) }
            }
            anim = d
        }
    }
    @android.annotation.SuppressLint("NewApi")
    override fun onAttachedToWindow() { super.onAttachedToWindow(); (anim as? android.graphics.drawable.AnimatedImageDrawable)?.start() }
    @android.annotation.SuppressLint("NewApi")
    override fun onDetachedFromWindow() { (anim as? android.graphics.drawable.AnimatedImageDrawable)?.stop(); super.onDetachedFromWindow() }
    private var base = 1f; private var z = 1f; private var tx = 0f; private var ty = 0f; private val m = Matrix(); private val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    var onZoom: (Float) -> Unit = {}
    private var lastX = 0f; private var lastY = 0f; private var drag = false
    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean { zoomAt((z * d.scaleFactor), d.focusX, d.focusY); return true }
    })
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { base = w.toFloat() / Math.min(bmp.width, bmp.height); z = 1f; tx = (w - bmp.width * base) / 2; ty = (h - bmp.height * base) / 2; clamp() }
    private fun clamp() { val sc = base * z; val s = width.toFloat(); tx = tx.coerceIn(Math.min(0f, s - bmp.width * sc), 0f); ty = ty.coerceIn(Math.min(0f, s - bmp.height * sc), 0f) }
    private fun zoomAt(nz: Float, cx: Float, cy: Float) { val old = base * z; z = nz.coerceIn(1f, 4f); val ns = base * z; tx = cx - (cx - tx) * ns / old; ty = cy - (cy - ty) * ns / old; clamp(); onZoom(z); invalidate() }
    fun setZoom(nz: Float) = zoomAt(nz, width / 2f, height / 2f)
    fun result(): Dialogs.CropResult { val sc = base * z; val size = Math.min(width / sc, Math.min(bmp.width, bmp.height).toFloat()); return Dialogs.CropResult((-tx / sc).coerceIn(0f, bmp.width - size), (-ty / sc).coerceIn(0f, bmp.height - size), size) }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        parent?.requestDisallowInterceptTouchEvent(true); scaler.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = e.x; lastY = e.y; drag = true }
            MotionEvent.ACTION_POINTER_DOWN -> drag = false
            MotionEvent.ACTION_POINTER_UP -> { drag = false; val i = if (e.actionIndex == 0) 1 else 0; lastX = e.getX(i); lastY = e.getY(i); drag = true }
            MotionEvent.ACTION_MOVE -> if (e.pointerCount == 1 && drag && !scaler.isInProgress) { tx += e.x - lastX; ty += e.y - lastY; lastX = e.x; lastY = e.y; clamp(); invalidate() }
        }
        return true
    }
    override fun onDraw(c: Canvas) {
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), context.fdp(18f), context.fdp(18f), Path.Direction.CW) }; c.clipPath(clip)
        c.drawColor(Color.BLACK); m.reset(); m.postScale(base * z, base * z); m.postTranslate(tx, ty); val an = anim
        if (an != null) { c.save(); c.concat(m); an.setBounds(0, 0, bmp.width, bmp.height); an.draw(c); c.restore() } else c.drawBitmap(bmp, m, p)
        val r = width / 2f; val outside = Path().apply { addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW); addCircle(r, r, r - context.fdp(1f), Path.Direction.CCW) }
        p.style = Paint.Style.FILL; p.color = 0xA8000000.toInt(); c.drawPath(outside, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = context.fdp(2f); p.color = 0xD9FFFFFF.toInt(); c.drawCircle(r, r, r - context.fdp(1f), p); p.style = Paint.Style.FILL
    }
}
