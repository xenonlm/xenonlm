package com.xenonlm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import org.json.JSONObject

/** what the rows can ask the screen to do */
interface RowActions {
    fun copy(text: String, done: () -> Unit)
    fun edit(m: Msg)
    fun regenerate()
    fun openFile(name: String, text: String)
    fun openSource(r: JSONObject)
    fun supportOpen()
    fun supportDismiss()
    /** read this reply aloud, or stop if it is the one being read; ico shows which */
    fun speak(m: Msg, ico: Ico)
    fun speaking(m: Msg): Boolean
    /** thumbs: 1 up, -1 down, 0 none; rate() toggles (a thumbs-down asks what went wrong first) */
    fun rating(m: Msg): Int
    fun rate(m: Msg, up: Boolean)
}

/** the reply that is being written right now (the row shows it live, even if it is scrolled away and comes back) */
object Live {
    var msg: Msg? = null; var status: String? = null; var error: String? = null; var onRetry: (() -> Unit)? = null
    var t0 = 0L; var thought = 0L; var secs = 0.0
    fun clear() { msg = null; status = null; error = null; onRetry = null }
}

/** a 32px round action button with a 17px icon (copy, edit, regenerate) */
fun actButton(ctx: Context, icon: String, label: String, onTap: (FrameLayout, Ico) -> Unit): FrameLayout {
    val f = FrameLayout(ctx); val ico = Ico(ctx, icon, 17, 1.8f, Pal.FAINT)
    f.addView(ico, FrameLayout.LayoutParams(ctx.px(17f), ctx.px(17f), Gravity.CENTER)); f.contentDescription = label
    f.isClickable = true; f.isFocusable = true; f.pressFx(); f.setOnClickListener { onTap(f, ico) }
    f.layoutParams = LinearLayout.LayoutParams(ctx.px(32f), ctx.px(32f)); return f
}

/** .file-chip: 14px text on a 1.55 line, 8/12 padding + 1px border, 14px corners, 18px icon, 8px gaps */
class FileChip(ctx: Context, name: String, sub: String = "", bad: Boolean = false) : LinearLayout(ctx) {
    private val nameView: CssText
    private var subView: View? = null
    private var limit = 0
    init {
        orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(13f), ctx.px(9f), ctx.px(13f), ctx.px(9f)); clipToPadding = false; clipChildren = false     // the remove button pokes into the padding and must not be cut
        background = box(Pal.S1, 14f, ctx, if (bad) (Pal.DANGER and 0x00FFFFFF) or 0x66000000 else Pal.LINE)
        addView(Ico(ctx, "file", 18, 1.8f, Pal.MUTED), LayoutParams(ctx.px(18f), ctx.px(18f)).apply { rightMargin = ctx.px(8f) })
        nameView = text(ctx, name, 14f, Pal.TEXT); nameView.maxLines = 1; nameView.ellipsize = TextUtils.TruncateAt.END; addView(nameView, LayoutParams(WRAP, WRAP))
        if (sub.isNotEmpty()) { subView = text(ctx, sub, 14f, if (bad) Pal.DANGER else Pal.FAINT).apply { maxLines = 1 }; addView(subView, LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(8f) }) }
    }
    fun maxChipWidth(px: Int) { limit = px; nameView.maxWidth = Math.max(context.px(60f), px - context.px(80f)) }
    /** the name gives way, so the status text and the remove button always fit inside the chip */
    override fun onMeasure(w: Int, h: Int) {
        val sv = subView
        if (limit > 0 && sv != null) {
            sv.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val hasX = childCount > 3; val reserve = context.px(26f + 26f + 8f) + sv.measuredWidth + (if (hasX) context.px(32f) else 0)
            val room = if (MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED) limit else Math.min(limit, MeasureSpec.getSize(w))      // never wider than the space it is given
            nameView.maxWidth = Math.max(context.px(48f), room - reserve)
        }
        super.onMeasure(w, h)
    }
}

/** clips its child and fades the top edge (the live "thinking" window): transparent 0, opaque 30%..82%, 35% at the bottom */
class FadeBox(ctx: Context) : FrameLayout(ctx) {
    var fade = false
    private val p = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
    override fun dispatchDraw(c: Canvas) {
        if (!fade || height == 0) { super.dispatchDraw(c); return }
        val s = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null); super.dispatchDraw(c)
        p.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), intArrayOf(0x00000000, Color.BLACK, Color.BLACK, 0x59000000), floatArrayOf(0f, 0.3f, 0.82f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p); c.restoreToCount(s)
    }
}

/** "Thinking" (live preview) / "Thought for 3 seconds" (folded, tap to open) */
class ThinkView(ctx: Context) : LinearLayout(ctx) {
    private val live = text(ctx, "Thinking", 14f, Pal.MUTED)
    private val plain = text(ctx, "", 14f, Pal.MUTED)
    private val chev = Ico(ctx, "chev", 15, 1.8f, Pal.MUTED)
    private val wrap = FadeBox(ctx)
    private val body = text(ctx, "", 13.5f, Pal.MUTED, lh = 1.6f)
    private var open = false; private var thinking = false; private var first = true
    var onToggle: ((Boolean) -> Unit)? = null
    init {
        orientation = VERTICAL
        val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, ctx.px(2f), 0, ctx.px(2f)); isClickable = true }
        head.addView(live); head.addView(plain); head.addView(chev, LayoutParams(ctx.px(15f), ctx.px(15f)).apply { leftMargin = ctx.px(4f) })
        head.setOnClickListener { if (!thinking) { open = !open; onToggle?.invoke(open); apply() } }
        addView(head, LayoutParams(WRAP, WRAP))
        val inner = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        inner.addView(View(ctx).apply { setBackgroundColor(Pal.LINE_HI) }, LayoutParams(ctx.px(2f), MATCH))
        inner.addView(body, LayoutParams(MATCH, WRAP).apply { leftMargin = ctx.px(14f) })
        wrap.addView(inner, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM).apply { leftMargin = ctx.px(1f) })
        addView(wrap, LayoutParams(MATCH, 0).apply { topMargin = ctx.px(6f); bottomMargin = ctx.px(2f) })
        setPadding(0, 0, 0, ctx.px(8f))
    }
    fun reset() { thinking = false; open = false; first = true }
    private fun contentH(): Int {
        val w = (if (width > 0) width else resources.displayMetrics.widthPixels - context.px(32f)) - context.px(17f)
        body.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)); return body.measuredHeight
    }
    private fun target(): Int = if (thinking) Math.min(contentH(), Math.round(8f * 13.5f * resources.displayMetrics.density)) else if (open) contentH() else 0
    /** the text opens at its full height and Arrives; it folds at once (Leave); the chevron turns over 120ms (Change). A freshly bound row is set without motion. */
    private fun apply() {
        val to = target(); val lp = wrap.layoutParams as LayoutParams; val wasShut = lp.height == 0
        wrap.fade = thinking && contentH() > Math.round(8f * 13.5f * resources.displayMetrics.density)
        val rot = if (open || thinking) 0f else -90f
        if (first) chev.rotation = rot else if (chev.rotation != rot) chev.animate().rotation(rot).setDuration(Motion.CHANGE).setInterpolator(Motion.CURVE).start()
        if (lp.height != to) { lp.height = to; wrap.layoutParams = lp }
        if (to == 0) { wrap.animate().cancel(); wrap.alpha = 0f } else if (wasShut && !first) Motion.arrive(wrap) else if (wrap.alpha == 0f) wrap.alpha = 1f
        first = false
    }
    fun set(think: String, isThinking: Boolean, secs: Double?, userOpen: Boolean?) {
        thinking = isThinking; open = userOpen ?: isThinking
        live.visibility = if (isThinking) VISIBLE else GONE; plain.visibility = if (isThinking) GONE else VISIBLE
        val s = if (secs != null && secs > 0) Math.max(1, Math.round(secs).toInt()) else 0
        plain.text = if (s > 0) "Thought for $s second${if (s == 1) "" else "s"}" else "Thought process"
        if (body.text.toString() != think) body.text = think
        apply()
    }
}

/** the answer: paragraphs in one text view (16px on a 1.55 line, 2px padding) and ``` blocks as bordered cards; the views are reused while text streams in */
class AnswerView(ctx: Context) : LinearLayout(ctx) {
    private val rows = ArrayList<View>()
    init { orientation = VERTICAL }
    private fun textView(): CssText = text(context, "", 16f, Pal.TEXT).apply { setPadding(context.px(2f), context.px(2f), context.px(2f), 0); movementMethod = LinkMovementMethod.getInstance() }
    /** a ``` block: header (file icon + name, copy) over the scrolling code; tapping the icon of an HTML page saves it to Downloads (the app has no web view) */
    private class CodeState { var code = ""; var lang = "" }
    private fun codeCard(): FrameLayout {
        val f = FrameLayout(context); f.background = box(Pal.RAISE, 18f, context, Pal.LINE); f.setPadding(context.px(15f), context.px(10f), context.px(15f), context.px(15f))
        val st = CodeState(); f.tag = st
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        val head = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val file = actButton(context, "file", "Play") { _, _ -> if (Play.isHtml(st.lang, st.code)) Play.open(context, st.code) else Toaster.show("Only HTML pages can be played") }
        val name = text(context, "", 13f, Pal.FAINT)
        head.addView(file); head.addView(name, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = context.px(4f) })
        head.addView(actButton(context, "copy", "Copy code") { b, ico ->
            (context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("code", st.code))
            ico.setIcon("check"); ico.tint = Pal.TEXT; b.postDelayed({ ico.setIcon("copy"); ico.tint = Pal.FAINT }, 1400)
        })
        col.addView(head, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = context.px(6f) })
        val sc = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; overScrollMode = OVER_SCROLL_NEVER }
        sc.addView(text(context, "", 16f, Pal.TEXT).apply { typeface = android.graphics.Typeface.MONOSPACE }); col.addView(sc, LinearLayout.LayoutParams(MATCH, WRAP))
        f.addView(col, FrameLayout.LayoutParams(MATCH, WRAP)); return f
    }
    private fun fileName(st: CodeState): String = when {
        Play.isHtml(st.lang, st.code) -> Play.nameOf(st.code)
        st.lang in setOf("python", "py") -> "main.py"; st.lang in setOf("javascript", "js") -> "script.js"; st.lang == "css" -> "style.css"
        st.lang.isNotEmpty() -> st.lang; else -> "code"
    }
    fun show(segs: List<Md.Seg>) {
        var i = 0
        for (seg in segs) {
            val want = seg is Md.Seg.Code
            var v = rows.getOrNull(i)
            if (v != null && (v is FrameLayout) != want) { removeView(v); rows.removeAt(i); v = null }
            if (v == null) { v = if (want) codeCard() else textView(); rows.add(i, v); addView(v, i, LayoutParams(MATCH, WRAP).apply { if (want) { topMargin = context.px(16f); bottomMargin = context.px(16f) } }) }
            if (seg is Md.Seg.Text) (v as CssText).text = seg.text else {
                val c = seg as Md.Seg.Code; val st = (v as FrameLayout).tag as CodeState; st.code = c.code; st.lang = c.lang; if (Play.isHtml(c.lang, c.code)) Play.warm(context)
                val col = v.getChildAt(0) as LinearLayout; ((col.getChildAt(0) as LinearLayout).getChildAt(1) as CssText).text = fileName(st)
                ((col.getChildAt(1) as HorizontalScrollView).getChildAt(0) as CssText).let { if (it.text.toString() != c.code) it.text = c.code }
            }
            i++
        }
        while (rows.size > i) { removeView(rows.removeAt(rows.size - 1)) }
    }
    fun invalidateText() { for (v in rows) v.invalidate() }
}

class UserRow(ctx: Context, private val act: RowActions) : LinearLayout(ctx) {
    private val chipHolder = FrameLayout(ctx); private val bubble = text(ctx, "", 16f, Pal.TEXT); private val meta = LinearLayout(ctx)
    init {
        orientation = VERTICAL; gravity = Gravity.END
        addView(chipHolder, LayoutParams(WRAP, WRAP).apply { bottomMargin = ctx.px(6f) })
        bubble.background = GradientDrawable().apply { setColor(Pal.S2); val a = ctx.fdp(22f); val b = ctx.fdp(6f); cornerRadii = floatArrayOf(a, a, a, a, b, b, a, a) }
        bubble.setPadding(ctx.px(16f), ctx.px(10f), ctx.px(16f), ctx.px(10f)); addView(bubble, LayoutParams(WRAP, WRAP))
        meta.orientation = HORIZONTAL; meta.gravity = Gravity.CENTER_VERTICAL; addView(meta, LayoutParams(WRAP, ctx.px(32f)).apply { topMargin = ctx.px(4f) })
    }
    fun bind(m: Msg, maxW: Int) {
        var t = m.content; chipHolder.removeAllViews()
        val f = Fmt.FILE_RE.find(t)
        if (f != null) { val chip = FileChip(context, f.groupValues[1]); chip.maxChipWidth((maxW * 0.85f).toInt()); chip.pressFx(); chip.setOnClickListener { act.openFile(f.groupValues[1], f.groupValues[2]) }; chip.layoutParams = FrameLayout.LayoutParams(WRAP, WRAP); chipHolder.addView(chip); chipHolder.visibility = VISIBLE; t = t.substring(f.value.length) }
        else chipHolder.visibility = GONE
        bubble.maxWidth = (maxW * 0.85f).toInt(); bubble.text = t; bubble.visibility = if (t.isBlank()) GONE else VISIBLE
        val shown = t.ifBlank { m.content }
        meta.removeAllViews()
        if (m.id != null) {
            meta.addView(actButton(context, "copy", "Copy") { b, ico -> act.copy(shown) { ico.setIcon("check"); ico.tint = Pal.TEXT; b.postDelayed({ ico.setIcon("copy"); ico.tint = Pal.FAINT }, 1400) } })
            meta.addView(actButton(context, "edit", "Edit") { _, _ -> act.edit(m) }, LinearLayout.LayoutParams(context.px(32f), context.px(32f)).apply { leftMargin = context.px(2f) })
        }
    }
}

class AssistRow(ctx: Context, private val act: RowActions) : LinearLayout(ctx) {
    private val think = ThinkView(ctx); private val wait = LinearLayout(ctx); private val dot = Dot(ctx); private val label = text(ctx, "", 14f, Pal.MUTED)
    private val answer = AnswerView(ctx); private val err = text(ctx, "", 16f, Pal.DANGER); private val meta = LinearLayout(ctx)
    private var cur: Msg? = null
    val message: Msg? get() = cur
    fun tick() { answer.invalidateText() }
    init {
        orientation = VERTICAL
        addView(think, LayoutParams(MATCH, WRAP)); think.visibility = GONE
        wait.orientation = HORIZONTAL; wait.gravity = Gravity.CENTER_VERTICAL; wait.setPadding(ctx.px(4f), ctx.px(12f), 0, ctx.px(10f))
        wait.addView(dot, LayoutParams(ctx.px(8f), ctx.px(8f))); label.visibility = GONE; wait.addView(label, LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(12f) })
        addView(wait, LayoutParams(WRAP, WRAP)); wait.visibility = GONE
        addView(answer, LayoutParams(MATCH, WRAP))
        err.setPadding(ctx.px(2f), ctx.px(2f), ctx.px(2f), 0); err.visibility = GONE; addView(err, LayoutParams(MATCH, WRAP))
        meta.orientation = HORIZONTAL; meta.gravity = Gravity.CENTER_VERTICAL; addView(meta, LayoutParams(MATCH, WRAP).apply { topMargin = ctx.px(4f) }); meta.minimumHeight = ctx.px(32f)
        think.onToggle = { o -> cur?.open = o }
    }
    /** one drawing path for static and live rows */
    fun bind(m: Msg, isLast: Boolean) {
        val same = cur === m; if (!same) think.reset(); cur = m; val live = Live.msg === m
        val sp = Md.split(m.content, live)
        val translating = m.tl != null && m.shown == null
        val ans = if (translating) "" else m.shown ?: sp.answer           // while a reply is being translated only the dots show
        val hasThink = sp.think.isNotEmpty() || (live && Regex("^\\s*<think>").containsMatchIn(m.content))
        if (hasThink && same && think.visibility != VISIBLE) Motion.arrive(think)          // the thought box Arrives when the reply starts thinking
        think.visibility = if (hasThink) VISIBLE else GONE
        if (hasThink) think.set(sp.think, live && !sp.done, if (live) null else m.thinkSecs, m.open)
        val showWait = (live || translating) && ans.isEmpty() && sp.think.isEmpty() && Live.error == null
        wait.visibility = if (showWait) VISIBLE else GONE
        val st = Live.status
        if (live && !st.isNullOrEmpty()) { label.visibility = VISIBLE; label.text = st } else label.visibility = GONE
        answer.visibility = if (ans.isEmpty()) GONE else VISIBLE
        if (ans.isNotEmpty()) {
            answer.show(Md.render(ans, m.search, live) { r -> act.openSource(r) })
        }
        val e = if (live) Live.error else null
        err.visibility = if (e != null) VISIBLE else GONE; if (e != null) err.text = e
        meta.removeAllViews()
        if (live && e != null) meta.addView(actButton(context, "redo", "Retry") { _, _ -> Live.onRetry?.invoke() })
        else if (!live) {
            if (m.tokens != null) meta.addView(text(context, "${if ((m.tps ?: 0.0) > 0.0) "${fmtTps(m.tps!!)} tok/s · " else ""}${m.tokens} tokens${if (m.shown != null) " · translated" else ""}", 13f, Pal.FAINT).apply { setPadding(context.px(2f), 0, 0, 0) }, LayoutParams(WRAP, WRAP).apply { rightMargin = context.px(8f) })
            meta.addView(actButton(context, "copy", "Copy") { b, ico -> act.copy(m.shown ?: Md.answerOf(m.content)) { ico.setIcon("check"); ico.tint = Pal.TEXT; b.postDelayed({ ico.setIcon("copy"); ico.tint = Pal.FAINT }, 1400) } })
            meta.addView(actButton(context, if (act.speaking(m)) "stop" else "speaker", "Read aloud") { _, ico -> act.speak(m, ico) }, LinearLayout.LayoutParams(context.px(32f), context.px(32f)).apply { leftMargin = context.px(2f) })
            for (up in listOf(true, false)) {
                val on = act.rating(m) == (if (up) 1 else -1)
                meta.addView(actButton(context, if (up) "thumb-up" else "thumb-down", if (up) "Good reply" else "Bad reply") { _, _ -> act.rate(m, up) }.also { b -> (b.getChildAt(0) as Ico).let { if (on) { it.fillMode(true); it.tint = Pal.TEXT; if (m.id != null && m.id == Feedback.justRated) { Feedback.justRated = null; it.post { Motion.pop(it) } } } } }, LinearLayout.LayoutParams(context.px(32f), context.px(32f)).apply { leftMargin = context.px(2f) })
            }
            if (isLast) meta.addView(actButton(context, "redo", "Regenerate") { _, _ -> act.regenerate() }, LinearLayout.LayoutParams(context.px(32f), context.px(32f)).apply { leftMargin = context.px(2f) })
            Play.htmlOf(m.content)?.let { page -> meta.addView(android.view.View(context), LinearLayout.LayoutParams(0, 1, 1f)); meta.addView(actButton(context, "download", "Download page") { _, _ -> Play.save(context, page) }) }
        }
    }
    private fun fmtTps(d: Double): String = if (d == Math.rint(d)) d.toInt().toString() else String.format(java.util.Locale.US, "%.1f", d)
}

/** .support-note: 14/16 padding, S1 with a 1px line, 18px corners, 14px text on a 1.45 line */
class SupportRow(ctx: Context, act: RowActions) : FrameLayout(ctx) {
    private val card = LinearLayout(ctx)
    init {
        setPadding(0, ctx.px(10f), 0, 0)
        card.orientation = LinearLayout.VERTICAL; card.background = box(Pal.S1, 18f, ctx, Pal.LINE); card.setPadding(ctx.px(17f), ctx.px(15f), ctx.px(17f), ctx.px(15f))
        card.addView(text(ctx, "Xenon is a one-person project running on free compute. Any support helps it grow.", 14f, Pal.MUTED, lh = 1.45f))
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val yes = button(ctx, "Support Xenon", "primary", small = true); yes.setOnClickListener { act.supportOpen() }
        val no = button(ctx, "Not now", "text", small = true); no.setOnClickListener { act.supportDismiss() }
        row.addView(yes, LinearLayout.LayoutParams(WRAP, WRAP)); row.addView(no, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(6f) })
        card.addView(row, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = ctx.px(10f) })
        addView(card, LayoutParams(MATCH, WRAP))
    }
}

/** the message list: recycles rows, stays pinned to the newest text while a reply is written, lets you scroll up freely */
class MsgListView(ctx: Context) : ListView(ctx) {
    var pinned = true
    var footerH = 0
    var onTouchScroll: () -> Unit = {}
    private var guard = false; private var state = AbsListView.OnScrollListener.SCROLL_STATE_IDLE
    init {
        divider = null; dividerHeight = 0; overScrollMode = OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = false; isVerticalFadingEdgeEnabled = false; setSelector(android.R.color.transparent); cacheColorHint = Color.TRANSPARENT; isFocusable = false
        setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, s: Int) { state = s; if (s == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) onTouchScroll() }
            override fun onScroll(v: AbsListView, first: Int, visible: Int, total: Int) { if (!guard && state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) pinned = nearBottom() }     // only your own scrolling can unpin the list
        })
        viewTreeObserver.addOnGlobalLayoutListener(ViewTreeObserver.OnGlobalLayoutListener { if (pinned) stick() })
    }
    fun nearBottom(): Boolean {
        val n = adapter?.count ?: return true; if (n == 0) return true
        val last = getChildAt(childCount - 1) ?: return true
        return lastVisiblePosition >= n - 1 && last.bottom - (height - paddingBottom) < context.dp(80)
    }
    fun stick() {
        if (height == 0) return
        val n = adapter?.count ?: return; if (n == 0 || lastVisiblePosition < n - 1) { if (n > 0 && pinned) { guard = true; try { setSelectionFromTop(n - 1, Math.max(0, height - paddingBottom - footerH)) } finally { guard = false } }; return }
        val last = getChildAt(childCount - 1) ?: return; val d = last.bottom - (height - paddingBottom)
        if (d != 0) { guard = true; try { if (d > 0) scrollListBy(d) else if (firstVisiblePosition > 0 || getChildAt(0).top < 0) scrollListBy(d) } finally { guard = false } }
    }
    fun toBottom() { pinned = true; post { stick() } }
}

class MsgAdapter(private val ctx: Context, private val act: RowActions) : BaseAdapter() {
    var items: List<Msg> = emptyList(); var maxW = 0
    val enterMsgs: MutableSet<Msg> = java.util.Collections.newSetFromMap(java.util.IdentityHashMap())     // rows that Arrive the first time they are drawn
    override fun getCount() = items.size
    override fun getItem(i: Int): Any = items[i]
    override fun getItemId(i: Int): Long = System.identityHashCode(items[i]).toLong()
    override fun getViewTypeCount() = 4
    override fun getItemViewType(i: Int) = when (items[i].role) { "user" -> 0; "assistant" -> 1; "support" -> 2; else -> 3 }
    override fun getView(i: Int, cv: View?, parent: ViewGroup): View {
        val m = items[i]; val side = Math.max(ctx.px(16f), (parent.width - ctx.px(740f)) / 2); val lastReal = items.indexOfLast { it.role != "support" }
        val v: View = when (getItemViewType(i)) {
            0 -> (cv as? UserRow ?: UserRow(ctx, act)).also { it.bind(m, parent.width - side * 2) }
            1 -> (cv as? AssistRow ?: AssistRow(ctx, act)).also { it.bind(m, i == lastReal) }
            2 -> (cv as? SupportRow ?: SupportRow(ctx, act))
            else -> cv ?: SkelRow(ctx)
        }
        v.setPadding(side, 0, side, ctx.px(if (m.role == "support") 16f else 22f))
        if (v.tag !== m) { v.animate().cancel(); v.alpha = 1f; v.translationY = 0f }          // a recycled row never carries another message's arrival
        v.tag = m
        if (enterMsgs.remove(m)) Motion.arrive(v)
        return v
    }
}

/** placeholder bars while a chat's messages load: 4 bars, 18 tall, 14 apart, alternating 70% / 92% wide; they Wait (pulse) together */
class SkelRow(ctx: Context) : LinearLayout(ctx) {
    private val bars = ArrayList<View>()
    init {
        orientation = VERTICAL; pulse()
        for (i in 0 until 4) { val v = View(ctx).apply { background = box(Pal.S1, 9f, ctx) }; bars.add(v); addView(v, LayoutParams(0, ctx.px(18f)).apply { topMargin = if (i == 0) ctx.px(12f) else ctx.px(14f) }); v.tag = if (i % 2 == 0) 0.7f else 0.92f }
    }
    override fun onMeasure(w: Int, h: Int) { val full = MeasureSpec.getSize(w) - paddingLeft - paddingRight; for (b in bars) (b.layoutParams as LayoutParams).width = (full * (b.tag as Float)).toInt(); super.onMeasure(w, h) }
}
