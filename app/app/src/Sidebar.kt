package com.xenonlm.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** a round avatar: the photo, or the first letter in white on flat grey (the website's monogram) */
class AvatarView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var bmp: Bitmap? = null; private var letter = "?"; private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    init { outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(v: View, o: android.graphics.Outline) { o.setOval(0, 0, v.width, v.height) } }; clipToOutline = true }
    private var anim: android.graphics.drawable.Drawable? = null; private val mask = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN) }
    fun set(bitmap: Bitmap?, name: String) {
        (anim as? android.graphics.drawable.AnimatedImageDrawable)?.stop(); anim = null; bmp = bitmap; letter = (name.trim().firstOrNull() ?: '?').uppercase()
        val g = if (bitmap != null) Avatars.gif(bitmap) else null
        if (g != null && android.os.Build.VERSION.SDK_INT >= 28) startAnim(g)
        invalidate()
    }
    /** a GIF photo plays (loops) like it does on the website; older phones keep the first frame */
    @android.annotation.SuppressLint("NewApi")
    private fun startAnim(bytes: ByteArray) {
        try {
            val d = android.graphics.ImageDecoder.decodeDrawable(android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes)))
            if (d is android.graphics.drawable.AnimatedImageDrawable) {
                d.repeatCount = android.graphics.drawable.AnimatedImageDrawable.REPEAT_INFINITE
                d.callback = object : android.graphics.drawable.Drawable.Callback {
                    override fun invalidateDrawable(w: android.graphics.drawable.Drawable) { invalidate() }
                    override fun scheduleDrawable(w: android.graphics.drawable.Drawable, what: Runnable, whenMs: Long) { postDelayed(what, Math.max(0L, whenMs - android.os.SystemClock.uptimeMillis())) }
                    override fun unscheduleDrawable(w: android.graphics.drawable.Drawable, what: Runnable) { removeCallbacks(what) }
                }
                anim = d; if (isAttachedToWindow) d.start()
            }
        } catch (_: Throwable) {}
    }
    @android.annotation.SuppressLint("NewApi")
    override fun onAttachedToWindow() { super.onAttachedToWindow(); (anim as? android.graphics.drawable.AnimatedImageDrawable)?.start() }
    @android.annotation.SuppressLint("NewApi")
    override fun onDetachedFromWindow() { (anim as? android.graphics.drawable.AnimatedImageDrawable)?.stop(); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        val r = width / 2f
        val b = bmp; val a = anim
        if (b != null && a != null) {
            val iw = a.intrinsicWidth.coerceAtLeast(1); val ih = a.intrinsicHeight.coerceAtLeast(1); val s = width.toFloat() / Math.min(iw, ih); val dw = (iw * s).toInt(); val dh = (ih * s).toInt()
            a.setBounds((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2); a.draw(c)
        }
        else if (b != null) { p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { sh -> val m = android.graphics.Matrix(); val s = width.toFloat() / Math.min(b.width, b.height); m.setScale(s, s); m.postTranslate((width - b.width * s) / 2, (height - b.height * s) / 2); sh.setLocalMatrix(m) }; c.drawCircle(r, r, r, p); p.shader = null }
        else { p.shader = null; p.color = 0xFF71717A.toInt(); c.drawCircle(r, r, r, p); tp.textSize = width * 0.42f; c.drawText(letter, r, r - (tp.descent() + tp.ascent()) / 2, tp) }
    }
}

/** loads avatar pictures once and keeps them */
object Avatars {
    private val cache = HashMap<String, Bitmap>(); private val gifs = java.util.WeakHashMap<Bitmap, ByteArray>()
    fun gif(b: Bitmap): ByteArray? = gifs[b]
    fun load(path: String?, done: (Bitmap?) -> Unit) {
        if (path == null) return done(null); cache[path]?.let { return done(it) }
        Bg.run({ val r = java.net.URL(Api.avatarUrl(path)).openStream().use { it.readBytes() }; android.graphics.BitmapFactory.decodeByteArray(r, 0, r.size)?.also { bm -> if (r.size > 6 && String(r, 0, 4, Charsets.ISO_8859_1) == "GIF8") synchronized(gifs) { gifs[bm] = r } } }) { res -> val b = res.getOrNull(); if (b != null) cache[path] = b; done(b) }
    }
}

interface SideActions { fun open(id: String); fun newChat(); fun profile(); fun settings(); fun renamed(c: Chat, t: String); fun deleted(c: Chat); fun deletedMany(ids: List<String>, done: (Boolean) -> Unit) }

/** the three dots of a chat row, drawn at the page's size: an 18 x 4 strip, dots 1.7 across, 6 apart */
class MoreDots(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.MUTED }
    override fun onDraw(c: Canvas) { val d = context.fdp(1f); val x0 = (width - 18f * d) / 2f; val cy = height / 2f; for (i in 0 until 3) c.drawCircle(x0 + (3f + 6f * i) * d, cy, 1.7f * d, p) }
}

class Sidebar(ctx: Context, private val act: SideActions) : LinearLayout(ctx) {
    private companion object { const val LIMIT = 12 }
    private val list = ListView(ctx); private val adapter = Adapter(); val avatar = AvatarView(ctx); private val meName = text(ctx, L("You"), 15f, Pal.TEXT, weight = 500); val dot = View(ctx)
    private var rows: List<Any> = emptyList(); private var renaming: String? = null
    private var reveal = -1; private var expanded = false; private var search: EditText? = null; private var query = ""; private var inside: Set<String> = emptySet(); private var finding: Runnable? = null; private var stop: Runnable? = null
    private val sel = LinkedHashSet<String>(); private var selecting = false; private val selBar = LinearLayout(ctx); private val selCount = text(ctx, "", 15f, Pal.TEXT, weight = 600); private val selDel: FrameLayout; private lateinit var topRows: List<View>; private var busy = false; private var popId: String? = null
    private val selBack: () -> Unit = { endSelect() }
    private class Skel; private class Empty(val t: String = L("No chats yet.")); private class More(val open: Boolean, val extra: Int)
    init {
        orientation = VERTICAL; background = object : android.graphics.drawable.Drawable() { private val p = Paint(); override fun draw(c: Canvas) { val b = bounds; p.color = Pal.RAISE; c.drawRect(b, p); p.color = Pal.LINE; c.drawRect((b.right - ctx.px(1f)).toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), p) }; override fun setAlpha(a: Int) {}; override fun setColorFilter(f: android.graphics.ColorFilter?) {}; @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT }; elevation = 0f
        val nc = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), 0, ctx.px(14f), 0); isClickable = true; isFocusable = true
            background = android.graphics.drawable.StateListDrawable().apply { setExitFadeDuration(Motion.CHANGE.toInt()); addState(intArrayOf(android.R.attr.state_pressed), box(Pal.S1, 12f, ctx)); addState(intArrayOf(), null) } }
        nc.addView(Ico(ctx, "compose", 18, 1.8f, Pal.TEXT), LayoutParams(ctx.px(18f), ctx.px(18f)).apply { rightMargin = ctx.px(12f) }); nc.addView(text(ctx, L("New chat"), 15f, Pal.TEXT, weight = 500))
        nc.setOnClickListener { act.newChat() }; addView(nc, lp(MATCH, ctx.px(44f)))
        selBar.orientation = HORIZONTAL; selBar.gravity = Gravity.CENTER_VERTICAL; selBar.visibility = GONE
        val selX = roundIcon(ctx, "x", 40, 19, Pal.MUTED, Color.TRANSPARENT).apply { contentDescription = L("Stop selecting"); pressFx(); setOnClickListener { endSelect() } }
        selDel = roundIcon(ctx, "trash", 40, 19, Pal.DANGER, Color.TRANSPARENT).apply { contentDescription = L("Delete selected chats"); pressFx(); setOnClickListener { askDelete() } }
        selBar.addView(selX, LayoutParams(ctx.px(40f), ctx.px(40f))); selBar.addView(selCount, LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.px(6f) }); selBar.addView(selDel, LayoutParams(ctx.px(40f), ctx.px(40f)))
        addView(selBar, lp(MATCH, ctx.px(44f)))
        val sb = FrameLayout(ctx); val q = field(ctx, L("Search chats"), sizeDp = 15f).apply { setPadding(ctx.px(44f), ctx.px(10f), ctx.px(38f), ctx.px(10f)); minHeight = 0; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH; filters = arrayOf(android.text.InputFilter.LengthFilter(60)); background = null; onFocusChangeListener = null; placeholder(L("Search chats"), Pal.TEXT); applyWeight(this, 500) }
        val clear = roundIcon(ctx, "x", 32, 16, Pal.MUTED, Color.TRANSPARENT).apply { visibility = GONE; contentDescription = L("Clear search") }
        sb.addView(q, FrameLayout.LayoutParams(MATCH, WRAP)); sb.addView(Ico(ctx, "search", 18, 1.8f, Pal.TEXT), FrameLayout.LayoutParams(ctx.px(18f), ctx.px(18f), Gravity.START or Gravity.CENTER_VERTICAL).apply { leftMargin = ctx.px(14f) })
        sb.addView(clear, FrameLayout.LayoutParams(ctx.px(32f), ctx.px(32f), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = ctx.px(3f) })
        clear.setOnClickListener { q.setText("") }
        q.setOnEditorActionListener { v, _, _ -> (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0); q.clearFocus(); true }
        q.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { clear.visibility = if (s.isNullOrEmpty()) GONE else VISIBLE; find(s?.toString() ?: "") }
        })
        search = q; addView(sb, lp(MATCH, WRAP)); topRows = listOf(nc, sb)
        list.divider = null; list.dividerHeight = 0; list.overScrollMode = View.OVER_SCROLL_NEVER; list.isVerticalScrollBarEnabled = false; list.setSelector(android.R.color.transparent); list.adapter = adapter; list.setPadding(0, 0, 0, 0); list.isVerticalFadingEdgeEnabled = true; list.setFadingEdgeLength(ctx.px(28f))
        addView(list, lp(MATCH, 0, 1f).apply { topMargin = ctx.px(16f) })
        val sep = View(ctx).apply { setBackgroundColor(Pal.LINE) }; addView(sep, lp(MATCH, ctx.px(1f)).apply { topMargin = ctx.px(6f) })
        val foot = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val me = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(8f), ctx.px(8f), ctx.px(8f), ctx.px(8f)); isClickable = true; pressFx(); setOnClickListener { act.profile() } }
        val face = FrameLayout(ctx); face.addView(avatar, FrameLayout.LayoutParams(ctx.px(32f), ctx.px(32f)))
        dot.background = box(Pal.TEXT, 999f, ctx, Pal.DRAWER, 2f); dot.visibility = GONE; face.addView(dot, FrameLayout.LayoutParams(ctx.px(11f), ctx.px(11f), Gravity.TOP or Gravity.END).apply { topMargin = -ctx.px(2f); rightMargin = -ctx.px(2f) })
        face.clipChildren = false; me.clipChildren = false
        me.addView(face, LayoutParams(ctx.px(32f), ctx.px(32f))); me.addView(meName.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.px(10f) })
        me.contentDescription = L("Profile and settings"); foot.addView(me, LayoutParams(0, WRAP, 1f))
        addView(foot, lp(MATCH, WRAP))
    }
    /** the panel ends above the keyboard, and a chat being renamed is scrolled into view, so the box you type in is never under the keys */
    fun pad() {
        setPadding(ctx0.px(10f) + Insets.left, ctx0.px(10f) + Insets.top, ctx0.px(11f), ctx0.px(10f) + Insets.bottomOrIme)
        renaming?.let { id -> val i = rows.indexOfFirst { it is Chat && it.id == id }; if (i >= 0) list.post { list.smoothScrollToPosition(i) } }
    }
    private val ctx0 get() = context
    fun setProfile(name: String, bmp: Bitmap?) { meName.text = name; avatar.set(bmp, name) }
    /** titles match at once; what was said inside chats is looked up in the phone's cache a moment after you stop typing */
    private fun find(t: String) {
        query = t.trim().lowercase(); finding?.let { removeCallbacks(it) }; stop?.run(); inside = emptySet(); render()
        if (query.length < 2) return
        val ids = App.chats.map { it.id }; val asked = query
        finding = Runnable { stop = Bg.run({ Cache.mentions(ids, asked) + (try { Api.searchChats(asked) } catch (_: Throwable) { emptySet() }) }) { r -> if (asked == query) { inside = r.getOrDefault(emptySet()); render() } } }; postDelayed(finding, 250)
    }
    fun render() {
        val out = ArrayList<Any>()
        val shown = if (query.isEmpty()) App.chats else App.chats.filter { it.title.lowercase().contains(query) || it.id in inside }
        if (App.chats.isEmpty()) { if (App.chatsLoaded) out.add(Empty()) else repeat(5) { out.add(Skel()) } }
        else if (shown.isEmpty()) out.add(Empty(L("No chats match")))
        else { val capped = query.isEmpty() && !expanded && shown.size > LIMIT; out.addAll(if (capped) shown.take(LIMIT) else shown)
            if (query.isEmpty() && shown.size > LIMIT) out.add(More(expanded, shown.size - LIMIT)) }
        if (selecting) { sel.retainAll(App.chats.map { it.id }.toSet()); if (sel.isEmpty() && !busy) endSelect() else paintSel() }
        rows = out; adapter.notifyDataSetChanged()
    }
    private fun fold() {
        val first = list.firstVisiblePosition; var last = 0L
        for (k in 0 until list.childCount) { val pos = first + k; if (pos >= LIMIT && rows.getOrNull(pos) is Chat) { val v = list.getChildAt(k); val d = ((pos - LIMIT) * 18L).coerceAtMost(160L); last = Math.max(last, d); v.animate().cancel(); v.animate().alpha(0f).translationY(context.fdp(-6f)).setStartDelay(d).setDuration(Motion.CHANGE).setInterpolator(Motion.CURVE).setListener(null).start() } }
        list.isEnabled = false
        postDelayed({ list.isEnabled = true; expanded = false; render(); if (list.firstVisiblePosition > 0) list.smoothScrollToPosition(0) }, last + Motion.CHANGE)
    }
    fun enter() {
        val dx = -context.fdp(18f); var n = 0
        for (k in 0 until childCount) { val v = getChildAt(k); if (v === list) break; v.alpha = 0f; Motion.slideIn(v, dx, n++ * 30L) }
        list.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener { override fun onPreDraw(): Boolean { list.viewTreeObserver.removeOnPreDrawListener(this)
            for (k in 0 until Math.min(list.childCount, 14)) Motion.slideIn(list.getChildAt(k), dx, (n + k) * 22L); return true } })
    }
    private fun startSelect(c: Chat) {
        if (selecting || busy) return; renaming = null; selecting = true; sel.clear(); sel.add(c.id); popId = c.id
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        for (v in topRows) v.visibility = GONE; selBar.visibility = VISIBLE; Motion.arrive(selBar)
        search?.let { (context.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0); it.clearFocus() }
        Back.push(selBack); paintSel(); adapter.notifyDataSetChanged()
    }
    fun endSelect() {
        if (!selecting || busy) return; selecting = false; sel.clear(); Back.remove(selBack)
        selBar.visibility = GONE; for ((k, v) in topRows.withIndex()) { v.visibility = VISIBLE; Motion.arrive(v, 30L * k) }
        adapter.notifyDataSetChanged()
    }
    private fun toggle(c: Chat) { if (busy) return; if (!sel.remove(c.id)) { sel.add(c.id); popId = c.id }; if (sel.isEmpty()) endSelect() else { paintSel(); adapter.notifyDataSetChanged() } }
    private fun paintSel() { selCount.text = if (sel.size == 1) "1 chat selected" else "${sel.size} chats selected" }
    private fun askDelete() {
        if (busy || sel.isEmpty()) return; val ids = sel.toList(); val n = ids.size
        Dialogs.confirm(if (n == 1) L("Delete this chat?") else Remote.f("Delete {n} chats?", "n" to n), "${if (n == 1) L("It is") else L("They are")} deleted for good, with every message inside. This can't be undone.", L("Delete")) {
            busy = true; selDel.alpha = 0.4f
            act.deletedMany(ids) { ok -> busy = false; selDel.alpha = 1f; if (ok) endSelect() }
        }
    }
    private fun rowMenu(c: Chat, anchor: View) {
        Pop.show(anchor, listOf(
            MenuItem(L("Rename"), "edit") { renaming = c.id; adapter.notifyDataSetChanged() },
            MenuItem(L("Delete"), "trash", kind = "danger") { act.deleted(c) }), above = false, minDp = 176, leftFromRight = 170)
    }
    private inner class Adapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 5
        override fun getItemViewType(i: Int) = when (rows[i]) { is Chat -> 1; is Skel -> 2; is More -> 4; else -> 3 }
        override fun isEnabled(i: Int) = false
        override fun getView(i: Int, cv: View?, parent: ViewGroup): View {
            val ctx = parent.context; val r = rows[i]
            return when (r) {
                is Skel -> (cv ?: skel(ctx))
                is More -> moreRow(ctx, r)
                is Empty -> (cv as? CssText ?: text(ctx, "", 14f, Pal.FAINT).apply { setPadding(ctx.px(12f), ctx.px(18f), ctx.px(12f), ctx.px(18f)) }).also { it.text = r.t }
                else -> chatRow(ctx, r as Chat).also { if (reveal in 0..i) Motion.arrive(it, ((i - reveal) * 28L).coerceAtMost(280L)) }      // older chats just unfolded arrive instead of popping in
            }
        }
        /** the end of the list: older chats wait behind a ">" button; open, the same button reads "<" and folds them away again */
        private fun moreRow(ctx: Context, m: More): View {
            val row = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), ctx.px(11f), ctx.px(14f), ctx.px(11f)); isClickable = true; pressFx() }
            row.addView(text(ctx, if (m.open) L("Show fewer") else Remote.f("Older chats · {n}", "n" to m.extra), 14.5f, Pal.MUTED, weight = 500), LayoutParams(0, WRAP, 1f))
            row.addView(Ico(ctx, "chev-right", 18, 1.8f, Pal.MUTED).apply { rotation = if (m.open) 180f else 0f }, LayoutParams(ctx.px(18f), ctx.px(18f)))
            row.contentDescription = if (m.open) L("Show fewer chats") else L("Show older chats")
            row.setOnClickListener { if (expanded) fold() else { expanded = true; reveal = rows.indexOf(m); render(); list.postDelayed({ reveal = -1 }, 400) } }
            return row
        }
        /** a placeholder row while the list loads: it Waits (pulses), no shimmer */
        private fun skel(ctx: Context): View = object : View(ctx) {
            private val sh = Paint(Paint.ANTI_ALIAS_FLAG)
            init { pulse() }
            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ctx.px(44f))
            override fun onDraw(c: Canvas) { val l = ctx.fdp(2f); val t = ctx.fdp(4f); val rr = ctx.fdp(12f); val w = width - 2 * l; sh.color = Pal.S1; c.drawRoundRect(l, t, l + w, t + ctx.fdp(36f), rr, rr, sh) }
        }
        private fun chatRow(ctx: Context, c: Chat): View {
            val row = FrameLayout(ctx); val active = c.id == App.chatId
            if (renaming == c.id) {
                val inp = field(ctx, "", sizeDp = 15f).apply { setText(c.title); setPadding(ctx.px(11f), ctx.px(9f), ctx.px(11f), ctx.px(9f)); filters = arrayOf(android.text.InputFilter.LengthFilter(80)); setSelectAllOnFocus(true); minHeight = 0; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE }
                var done = false
                fun finish(save: Boolean) { if (done) return; done = true; val t = inp.text.toString().trim().take(80); renaming = null; if (save && t.isNotEmpty() && t != c.title) act.renamed(c, t) else adapter.notifyDataSetChanged() }
                inp.setOnEditorActionListener { _, _, _ -> finish(true); true }; inp.setOnFocusChangeListener { v, f -> v.background = box(if (f) Pal.S2 else Pal.S1, 12f, ctx, if (f) Pal.LINE_HI else Pal.LINE); if (!f) finish(true) }
                row.addView(inp, FrameLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.px(2f); bottomMargin = ctx.px(2f) }); inp.post { inp.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(inp, 0) }
                return row
            }
            val picked = selecting && c.id in sel
            val open = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(if (selecting) ctx.px(10f) else ctx.px(14f), ctx.px(11f), if (active && !selecting) ctx.px(42f) else ctx.px(14f), ctx.px(11f)); isClickable = true; background = if (picked || (active && !selecting)) box(Pal.S2, 12f, ctx) else null; pressFx() }
            if (selecting) {
                val mark = FrameLayout(ctx).apply { background = if (picked) box(Pal.TEXT, 999f, ctx) else box(Color.TRANSPARENT, 999f, ctx, Pal.LINE_HI, 1.6f) }
                if (picked) mark.addView(Ico(ctx, "check", 13, 2.6f, Pal.BG), FrameLayout.LayoutParams(ctx.px(13f), ctx.px(13f), Gravity.CENTER))
                open.addView(mark, LayoutParams(ctx.px(20f), ctx.px(20f)).apply { rightMargin = ctx.px(12f) })
                if (picked && c.id == popId) { popId = null; mark.post { Motion.pop(mark) } }
            }
            val t = text(ctx, c.title, 15.5f, Pal.TEXT, weight = if (active && !selecting) 600 else 400).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            open.addView(t, LayoutParams(WRAP, WRAP, 0f)); if (c.status == "full") open.addView(text(ctx, "full", 11f, Pal.FAINT).apply { setPadding(ctx.px(6f), 0, 0, 0) })
            open.setOnClickListener { if (selecting) toggle(c) else act.open(c.id) }
            open.setOnLongClickListener { if (selecting) toggle(c) else startSelect(c); true }
            row.addView(open, FrameLayout.LayoutParams(MATCH, WRAP))
            if (selecting) return row
            val more = FrameLayout(ctx).apply { isClickable = true; pressFx(); setOnClickListener { rowMenu(c, this) } }
            if (active) more.addView(MoreDots(ctx), FrameLayout.LayoutParams(MATCH, MATCH))
            row.addView(more, FrameLayout.LayoutParams(ctx.px(32f), ctx.px(32f), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = ctx.px(2f) })
            return row
        }
    }
}

/** the container for chat + sidebar: slides the sidebar with your finger (edge swipe to open, swipe back to close) */
open class Shell(ctx: Context) : FrameLayout(ctx) {
    lateinit var side: View; lateinit var scrim: View; lateinit var main: View
    var shadow: View? = null
    var onOpened: () -> Unit = {}
    var open = false; private set
    private var progress = 0f; private var sideW = 0; private var drag = false; private var tracking = false; private var downX = 0f; private var downY = 0f; private var vt: VelocityTracker? = null; private var anim: ValueAnimator? = null
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop; private val edge = ctx.dp(24)
    var onOpenChange: (Boolean) -> Unit = {}; var onEnter: () -> Unit = {}
    private val back: () -> Unit = { close() }
    fun width() = Math.min((width * 0.84f).toInt(), context.dp(280))
    private fun apply(p: Float) { progress = p.coerceIn(0f, 1f); sideW = width(); side.translationX = -sideW * (1f - progress); scrim.alpha = progress; scrim.visibility = if (progress > 0f) VISIBLE else GONE; side.visibility = if (progress > 0f) VISIBLE else INVISIBLE; shadow?.let { it.translationX = side.translationX + sideW; it.alpha = progress; it.visibility = if (progress > 0f) VISIBLE else INVISIBLE } }
    fun layoutSide() { side.layoutParams = (side.layoutParams as LayoutParams).also { it.width = width() }; apply(progress) }
    private fun animateTo(t: Float, v: Float = 0f) { anim?.cancel(); val from = progress; val o = t > 0.5f; if (o != open) { open = o; if (o) Back.push(back) else Back.remove(back); onOpenChange(o); if (o && from < 0.1f) onEnter() }
        anim = ValueAnimator.ofFloat(from, t).apply { duration = if (v == 0f) Motion.MOVE else (Math.abs(t - from) * Motion.MOVE).toLong().coerceIn(120, Motion.MOVE); interpolator = Motion.CURVE; addUpdateListener { apply(it.animatedValue as Float) }; start() } }
    fun open() = animateTo(1f)
    fun close() = animateTo(0f)
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) { super.onLayout(c, l, t, r, b); if (c) layoutSide() }
    override fun onInterceptTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y; drag = false; tracking = (!open && e.x <= edge + Insets.left) || (open && e.x > sideW * progress - context.dp(8)); vt?.recycle(); vt = VelocityTracker.obtain(); vt!!.addMovement(e) }
            MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); if (tracking && !drag) { val dx = e.x - downX; val dy = e.y - downY; if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.4f && ((!open && dx > 0) || (open && dx < 0))) { drag = true; anim?.cancel(); parent?.requestDisallowInterceptTouchEvent(true) } } }
        }
        return drag
    }
    override fun onTouchEvent(e: MotionEvent): Boolean {
        vt?.addMovement(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_MOVE -> if (drag) { val base = if (open) 1f else 0f; apply(base + (e.x - downX) / sideW) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (drag) { vt?.computeCurrentVelocity(1000); val vx = vt?.xVelocity ?: 0f; animateTo(if (Math.abs(vx) > 900) (if (vx > 0) 1f else 0f) else if (progress > 0.5f) 1f else 0f, vx) }; drag = false; tracking = false; vt?.recycle(); vt = null }
        }
        return drag || super.onTouchEvent(e)
    }
}
