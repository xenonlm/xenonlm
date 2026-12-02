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

/** a round avatar: the photo, or the first letter on a soft gradient */
class AvatarView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG); private var bmp: Bitmap? = null; private var letter = "?"; private val tp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.TEXT; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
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
        else { p.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), 0xFF3A3A40.toInt(), 0xFF18181B.toInt(), Shader.TileMode.CLAMP); c.drawCircle(r, r, r, p); p.shader = null; tp.textSize = width * 0.42f; c.drawText(letter, r, r - (tp.descent() + tp.ascent()) / 2, tp) }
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

interface SideActions { fun open(id: String); fun newChat(); fun profile(); fun settings(); fun renamed(c: Chat, t: String); fun deleted(c: Chat) }

/** the three dots of a chat row, drawn at the page's size: an 18 x 4 strip, dots 1.7 across, 6 apart */
class MoreDots(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.MUTED }
    override fun onDraw(c: Canvas) { val d = context.fdp(1f); val x0 = (width - 18f * d) / 2f; val cy = height / 2f; for (i in 0 until 3) c.drawCircle(x0 + (3f + 6f * i) * d, cy, 1.7f * d, p) }
}

class Sidebar(ctx: Context, private val act: SideActions) : LinearLayout(ctx) {
    private val list = ListView(ctx); private val adapter = Adapter(); val avatar = AvatarView(ctx); private val meName = text(ctx, "You", 15f, Pal.MUTED); val dot = View(ctx)
    private var rows: List<Any> = emptyList(); private val seen = HashSet<String>(); private var renaming: String? = null
    private class Header(val t: String); private class Skel; private class Empty
    init {
        orientation = VERTICAL; background = object : android.graphics.drawable.Drawable() { private val p = Paint(); override fun draw(c: Canvas) { val b = bounds; p.color = Pal.RAISE; c.drawRect(b, p); p.color = Pal.LINE; c.drawRect((b.right - ctx.px(1f)).toFloat(), b.top.toFloat(), b.right.toFloat(), b.bottom.toFloat(), p) }; override fun setAlpha(a: Int) {}; override fun setColorFilter(f: android.graphics.ColorFilter?) {}; @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT }; elevation = 0f
        val head = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(10f), 0, ctx.px(2f), ctx.px(8f)) }
        head.addView(text(ctx, "XenonLM", 17f, Pal.TEXT, weight = 700, ls = -0.3f), lp(0, WRAP, 1f))
        val nc = roundIcon(ctx, "compose", 40, 20, Pal.MUTED, Color.TRANSPARENT); nc.setOnClickListener { act.newChat() }; head.addView(nc, LayoutParams(ctx.px(40f), ctx.px(40f))); addView(head, lp(MATCH, WRAP))
        list.divider = null; list.dividerHeight = 0; list.overScrollMode = View.OVER_SCROLL_NEVER; list.isVerticalScrollBarEnabled = false; list.setSelector(android.R.color.transparent); list.adapter = adapter; list.setPadding(0, 0, 0, 0)
        addView(list, lp(MATCH, 0, 1f).apply { topMargin = ctx.px(4f) })
        val sep = View(ctx).apply { setBackgroundColor(Pal.LINE) }; addView(sep, lp(MATCH, ctx.px(1f)).apply { topMargin = ctx.px(6f) })
        val foot = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val me = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(8f), ctx.px(8f), ctx.px(8f), ctx.px(8f)); isClickable = true; pressFx(0f, 0.98f); setOnClickListener { act.profile() } }
        me.addView(avatar, LayoutParams(ctx.px(32f), ctx.px(32f))); me.addView(meName.apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.px(10f) })
        foot.addView(me, LayoutParams(0, WRAP, 1f))
        val g = FrameLayout(ctx); val gear = roundIcon(ctx, "gear", 40, 20, Pal.MUTED, Color.TRANSPARENT); gear.setOnClickListener { act.settings() }
        g.addView(gear, FrameLayout.LayoutParams(ctx.px(40f), ctx.px(40f))); dot.background = box(Pal.TEXT, 999f, ctx, Pal.RAISE, 2f); dot.visibility = GONE; g.addView(dot, FrameLayout.LayoutParams(ctx.px(12f), ctx.px(12f), Gravity.TOP or Gravity.END).apply { topMargin = ctx.px(5f); rightMargin = ctx.px(5f) })
        foot.addView(g, LayoutParams(ctx.px(40f), ctx.px(40f)).apply { leftMargin = ctx.px(4f) })
        addView(foot, lp(MATCH, WRAP))
    }
    fun pad() { setPadding(ctx0.px(10f) + Insets.left, ctx0.px(10f) + Insets.top, ctx0.px(11f), ctx0.px(10f) + Insets.bottom) }
    private val ctx0 get() = context
    fun setProfile(name: String, bmp: Bitmap?) { meName.text = name; avatar.set(bmp, name) }
    fun render() {
        val out = ArrayList<Any>()
        if (App.chats.isEmpty()) { if (App.chatsLoaded) out.add(Empty()) else repeat(5) { out.add(Skel()) } }
        else { var last: String? = null; for (c in App.chats) { val g = Fmt.group(c.updatedAt); if (g != last) { out.add(Header(g)); last = g }; out.add(c) } }
        rows = out; adapter.notifyDataSetChanged()
    }
    /** the slide-in when the sidebar opens: each row 10px from the left, .4s, delayed 24ms per row (max 14) plus 60ms */
    fun playOpen() {
        val ctx = context
        for (i in 0 until list.childCount) {
            val v = list.getChildAt(i); val pos = list.firstVisiblePosition + i; val chat = rows.getOrNull(pos) is Chat
            v.animate().cancel(); v.alpha = 0f; v.translationX = -ctx.fdp(10f)
            v.animate().alpha(1f).translationX(0f).setStartDelay((if (chat) Math.min(pos, 14) * 24L else 0L) + 60L).setDuration(400).setInterpolator(Motion.EASE).start()
        }
    }
    private fun rowMenu(c: Chat, anchor: View) {
        Pop.show(anchor, listOf(
            MenuItem("Rename", "edit") { renaming = c.id; adapter.notifyDataSetChanged() },
            MenuItem("Delete", "trash", kind = "danger") { act.deleted(c) }), above = false, minDp = 176, leftFromRight = 170)
    }
    private inner class Adapter : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(i: Int) = rows[i]
        override fun getItemId(i: Int) = i.toLong()
        override fun getViewTypeCount() = 4
        override fun getItemViewType(i: Int) = when (rows[i]) { is Header -> 0; is Chat -> 1; is Skel -> 2; else -> 3 }
        override fun isEnabled(i: Int) = false
        override fun getView(i: Int, cv: View?, parent: ViewGroup): View {
            val ctx = parent.context; val r = rows[i]
            return when (r) {
                is Header -> (cv as? CssText ?: text(ctx, "", 12f, Pal.FAINT, weight = 600, ls = 0.2f).apply { setPadding(ctx.px(10f), ctx.px(14f), ctx.px(10f), ctx.px(6f)) }).also { it.text = r.t }
                is Skel -> (cv ?: skel(ctx))
                is Empty -> (cv as? CssText ?: text(ctx, "No chats yet.", 14f, Pal.FAINT).apply { setPadding(ctx.px(12f), ctx.px(18f), ctx.px(12f), ctx.px(18f)) })
                else -> chatRow(ctx, r as Chat, i)
            }
        }
        private fun skel(ctx: Context): View = object : View(ctx) {
            private val sh = Paint(Paint.ANTI_ALIAS_FLAG); private var f = -1f; private var anim: ValueAnimator? = null
            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), ctx.px(44f))
            override fun onAttachedToWindow() { super.onAttachedToWindow(); anim = ValueAnimator.ofFloat(-1f, 1f).apply { duration = 1300; repeatCount = ValueAnimator.INFINITE; interpolator = Motion.SOFT; addUpdateListener { f = it.animatedValue as Float; invalidate() }; start() } }
            override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }
            override fun onDraw(c: Canvas) { val l = ctx.fdp(2f); val t = ctx.fdp(4f); val rr = ctx.fdp(12f); val w = width - 2 * l; sh.color = Pal.S1; c.drawRoundRect(l, t, l + w, t + ctx.fdp(36f), rr, rr, sh)
                sh.shader = android.graphics.LinearGradient(l + f * w, 0f, l + f * w + w, 0f, intArrayOf(0, 0x0FFFFFFF, 0), null, Shader.TileMode.CLAMP); c.drawRoundRect(l, t, l + w, t + ctx.fdp(36f), rr, rr, sh); sh.shader = null }
        }
        private fun chatRow(ctx: Context, c: Chat, pos: Int): View {
            val row = FrameLayout(ctx); val active = c.id == App.chatId
            if (renaming == c.id) {
                val inp = field(ctx, "", sizeDp = 15f).apply { setText(c.title); setPadding(ctx.px(11f), ctx.px(9f), ctx.px(11f), ctx.px(9f)); filters = arrayOf(android.text.InputFilter.LengthFilter(80)); setSelectAllOnFocus(true); minHeight = 0; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE }
                var done = false
                fun finish(save: Boolean) { if (done) return; done = true; val t = inp.text.toString().trim().take(80); renaming = null; if (save && t.isNotEmpty() && t != c.title) act.renamed(c, t) else adapter.notifyDataSetChanged() }
                inp.setOnEditorActionListener { _, _, _ -> finish(true); true }; inp.setOnFocusChangeListener { v, f -> v.background = box(if (f) Pal.S2 else Pal.S1, 12f, ctx, if (f) Pal.LINE_HI else Pal.LINE); if (!f) finish(true) }
                row.addView(inp, FrameLayout.LayoutParams(MATCH, WRAP).apply { topMargin = ctx.px(2f); bottomMargin = ctx.px(2f) }); inp.post { inp.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(inp, 0) }
                return row
            }
            val open = LinearLayout(ctx).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), ctx.px(11f), if (active) ctx.px(42f) else ctx.px(14f), ctx.px(11f)); isClickable = true; background = if (active) box(Pal.S2, 12f, ctx) else null; pressFx(12f, 0.98f) }
            val t = text(ctx, c.title, 15f, if (active) Pal.TEXT else Pal.MUTED).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
            open.addView(t, LayoutParams(WRAP, WRAP, 0f)); if (c.status == "full") open.addView(text(ctx, "full", 11f, Pal.FAINT).apply { setPadding(ctx.px(6f), 0, 0, 0) })
            open.setOnClickListener { act.open(c.id) }
            row.addView(open, FrameLayout.LayoutParams(MATCH, WRAP))
            val more = FrameLayout(ctx).apply { isClickable = true; pressFx(999f, 0.93f); setOnClickListener { rowMenu(c, this) } }
            if (active) more.addView(MoreDots(ctx), FrameLayout.LayoutParams(MATCH, MATCH))
            row.addView(more, FrameLayout.LayoutParams(ctx.px(32f), ctx.px(32f), Gravity.END or Gravity.CENTER_VERTICAL).apply { rightMargin = ctx.px(2f) })
            if (seen.add(c.id) && seen.size > 1 && App.chatsLoaded && pos < 6) { row.alpha = 0f; row.translationX = -ctx.fdp(6f); row.animate().alpha(1f).translationX(0f).setDuration(300).setInterpolator(Motion.EASE).start() }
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
    var onOpenChange: (Boolean) -> Unit = {}
    private val back: () -> Unit = { close() }
    fun width() = Math.min((width * 0.84f).toInt(), context.dp(280))
    private fun apply(p: Float) { progress = p.coerceIn(0f, 1f); sideW = width(); side.translationX = -sideW * (1f - progress); scrim.alpha = progress; scrim.visibility = if (progress > 0f) VISIBLE else GONE; side.visibility = if (progress > 0f) VISIBLE else INVISIBLE; shadow?.let { it.translationX = side.translationX + sideW; it.alpha = progress; it.visibility = if (progress > 0f) VISIBLE else INVISIBLE } }
    fun layoutSide() { side.layoutParams = (side.layoutParams as LayoutParams).also { it.width = width() }; apply(progress) }
    private fun animateTo(t: Float, v: Float = 0f) { anim?.cancel(); val from = progress; val o = t > 0.5f; if (o != open) { open = o; if (o) Back.push(back) else Back.remove(back); onOpenChange(o) }
        anim = ValueAnimator.ofFloat(from, t).apply { duration = if (v == 0f) 300 else (Math.abs(t - from) * 300).toLong().coerceIn(120, 300); interpolator = Motion.EASE; addUpdateListener { apply(it.animatedValue as Float) }; start() } }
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
