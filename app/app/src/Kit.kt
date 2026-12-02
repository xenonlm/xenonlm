package com.xenonlm.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

// ------------------------------------------------------------------ the website's motion curves
object Motion {
    val EASE = PathInterpolator(0.22f, 0.9f, 0.25f, 1f)
    val SPRING = PathInterpolator(0.34f, 1.4f, 0.64f, 1f)
    val SOFT = PathInterpolator(0.4f, 0f, 0.2f, 1f)
}

/** window insets in px (status bar / cutout, gesture bar, keyboard); screens subscribe and re-pad themselves */
object Insets {
    var top = 0; var bottom = 0; var left = 0; var right = 0; var ime = 0
    val listeners = ArrayList<() -> Unit>()
    fun set(t: Int, b: Int, l: Int, r: Int, i: Int) { if (t == top && b == bottom && l == left && r == right && i == ime) return; top = t; bottom = b; left = l; right = r; ime = i; ArrayList(listeners).forEach { it() } }
    val bottomOrIme get() = Math.max(bottom, ime)
}

/** the one overlay layer on top of the app: toasts, menus and dialogs live here */
object Host {
    lateinit var act: Activity
    lateinit var root: FrameLayout
    var dockTop: () -> Int = { 0 }                  // distance from the bottom edge to the top of the message box, for toasts
}

/** the back button closes the newest overlay first */
object Back {
    private val stack = ArrayList<() -> Unit>()
    fun push(f: () -> Unit) { stack.add(f) }
    fun remove(f: () -> Unit) { stack.remove(f) }
    fun handle(): Boolean { if (stack.isEmpty()) return false; val f = stack.removeAt(stack.size - 1); f(); return true }
}

// ------------------------------------------------------------------ press feedback: the control shrinks a little while pressed and springs back (no highlight anywhere, like the page)
fun View.pressFx(radiusDp: Float = 12f, scale: Float = 0.98f) {
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (scale < 1f) v.animate().scaleX(scale).scaleY(scale).setDuration(90).setInterpolator(Motion.EASE).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> v.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(Motion.SPRING).start()
        }
        false
    }
}

// ------------------------------------------------------------------ small factories, so every screen uses the same sizes, colours and radii
fun Context.sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)
fun Context.fdp(v: Float) = v * resources.displayMetrics.density

fun box(color: Int, radiusDp: Float, ctx: Context, stroke: Int = 0, strokeDp: Float = 1f): GradientDrawable = GradientDrawable().apply {
    setColor(color); cornerRadius = radiusDp * ctx.resources.displayMetrics.density
    if (stroke != 0) setStroke(Math.max(1, (strokeDp * ctx.resources.displayMetrics.density).toInt()), stroke)
}

/** text styled like the website: size in CSS px, line height 1.55 unless the page says otherwise, weight 400/500/600+ */
fun text(ctx: Context, s: CharSequence = "", size: Float = 15f, color: Int = Pal.TEXT, bold: Boolean = false, lh: Float = 1.55f, weight: Int = if (bold) 700 else 400, ls: Float = 0f): CssText =
    CssText(ctx).css(size, lh, weight, color, ls).also { it.text = s }

/** button styles from the website: .btn (primary, normal, ghost, danger), .btn.small, .text-btn, .net-retry. Heights come from padding + line height + border, like the page. */
fun button(ctx: Context, label: String, style: String = "normal", small: Boolean = false): CssText {
    val size = if (small) 14f else 15f; val padV = if (small) 7f else 12f; val padH = if (small) 14f else 20f
    val t = text(ctx, label, size, Pal.TEXT, weight = 550); t.gravity = Gravity.CENTER; t.isClickable = true; t.isFocusable = true; t.maxLines = 1
    var border = 1f; var ph = padH; var pv = padV
    when (style) {
        "primary" -> { t.setTextColor(Pal.INK); t.background = box(Pal.TEXT, 999f, ctx, Color.TRANSPARENT) }
        "danger" -> { t.setTextColor(Color.WHITE); t.background = box(Pal.DANGER, 999f, ctx, Color.TRANSPARENT) }
        "ghost" -> { t.setTextColor(Pal.MUTED); t.background = box(Color.TRANSPARENT, 999f, ctx, Color.TRANSPARENT) }
        "text" -> { border = 0f; pv = if (small) 7f else 12f; ph = if (small) 12f else 12f; t.setTextColor(Pal.MUTED); t.background = null }
        "retry" -> { border = 0f; pv = 6f; ph = 14f; t.css(13.5f, 1.55f, 550, Pal.TEXT); t.background = box(Pal.S3, 999f, ctx) }
        else -> t.background = box(Pal.S1, 999f, ctx, Pal.LINE_HI)
    }
    t.setPadding(ctx.px(ph + border), ctx.px(pv + border), ctx.px(ph + border), ctx.px(pv + border))
    t.pressFx(999f, if (style == "retry") 0.95f else if (style == "text") 0.96f else 0.975f); return t
}

/** an input from the website: 13/16 padding, 1px border, 12 radius, 16px text on a 1.55 line, focus lifts the colours */
fun field(ctx: Context, hint: String, password: Boolean = false, multiline: Boolean = false, sizeDp: Float = 16f): CssEdit = CssEdit(ctx).apply {
    css(sizeDp, 1.55f); placeholder(hint); highlightColor = 0x553A3A40
    setPadding(ctx.px(17f), ctx.px(14f), ctx.px(17f), ctx.px(14f)); background = box(Pal.S1, 12f, ctx, Pal.LINE)
    inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES else InputType.TYPE_CLASS_TEXT
    gravity = Gravity.CENTER_VERTICAL; minHeight = ctx.px(13f * 2 + sizeDp * 1.55f + 2f); oneLine = !multiline; if (!multiline) { maxLines = 1; setHorizontallyScrolling(true) }
    setOnFocusChangeListener { v, f -> v.background = box(if (f) Pal.S2 else Pal.S1, 12f, ctx, if (f) Pal.LINE_HI else Pal.LINE) }
}

fun lp(w: Int, h: Int, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight)
const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

// ------------------------------------------------------------------ a round tool button (icon in a circle)
fun roundIcon(ctx: Context, icon: String, sizeDp: Int = 36, iconDp: Int = 20, color: Int = Pal.MUTED, stroke: Int = Pal.LINE_HI, bg: Int = 0, strokeW: Float = 1.8f): FrameLayout {
    val f = FrameLayout(ctx); val ico = Ico(ctx, icon, iconDp, strokeW, color)
    f.addView(ico, FrameLayout.LayoutParams(ctx.dp(iconDp), ctx.dp(iconDp), Gravity.CENTER)); f.tag = ico
    f.background = box(bg, 999f, ctx, stroke); f.isClickable = true; f.isFocusable = true; f.pressFx(999f, 0.93f)
    f.layoutParams = LinearLayout.LayoutParams(ctx.dp(sizeDp), ctx.dp(sizeDp)); return f
}

// ------------------------------------------------------------------ toast
object Toaster {
    private var cur: View? = null; private var hide: Runnable? = null
    fun show(msg: String) {
        val ctx = Host.act; val root = Host.root
        cur?.let { old -> hide?.let { old.removeCallbacks(it) }; root.removeView(old) }
        val t = text(ctx, msg, 14f, Pal.TEXT, weight = 500).apply { setPadding(ctx.px(17f), ctx.px(11f), ctx.px(17f), ctx.px(11f)); background = box(Pal.S2, 14f, ctx, Pal.LINE_HI); elevation = ctx.fdp(10f); maxWidth = root.width - ctx.dp(32) }
        val p = FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL); p.bottomMargin = Host.dockTop() + ctx.dp(16)
        root.addView(t, p); cur = t; t.alpha = 0f; t.translationY = ctx.fdp(8f)
        t.animate().alpha(1f).translationY(0f).setDuration(260).setInterpolator(Motion.EASE).start()
        val h = Runnable { t.animate().alpha(0f).translationY(ctx.fdp(6f)).setDuration(200).setListener(object : AnimatorListenerAdapter() { override fun onAnimationEnd(a: Animator) { root.removeView(t); if (cur === t) cur = null } }).start() }
        hide = h; t.postDelayed(h, 2200)
    }
}

// ------------------------------------------------------------------ the switch used in menus and settings
class Switch2(ctx: Context) : View(ctx) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG); private val knob = Paint(Paint.ANTI_ALIAS_FLAG); private var f = 0f; private var anim: ValueAnimator? = null
    var on = false; private set
    init { setOn(false, false) }
    fun setOn(v: Boolean, animate: Boolean = true) { on = v; anim?.cancel(); if (!animate) { f = if (v) 1f else 0f; invalidate(); return }; anim = ValueAnimator.ofFloat(f, if (v) 1f else 0f).apply { duration = 220; interpolator = Motion.SPRING; addUpdateListener { f = it.animatedValue as Float; invalidate() }; start() } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(34), context.dp(20))
    private fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    override fun onDraw(c: Canvas) {
        val t = f.coerceIn(0f, 1f); track.color = mix(Pal.S3, Pal.TEXT, t); c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), height / 2f, height / 2f, track)
        knob.color = mix(Pal.MUTED, Pal.INK, t); val r = context.fdp(7f); c.drawCircle(context.fdp(10f) + f * context.fdp(14f), height / 2f, r, knob)
    }
}

// ------------------------------------------------------------------ a pop-up menu next to a button (the "+" menu, the model menu, a chat's menu)
class MenuItem(val label: String, val icon: String? = null, val sub: String? = null, val kind: String = "normal" /* normal | danger | switch | check */, val on: Boolean = false, val closeOnTap: Boolean = true, val onTap: (Switch2?) -> Unit)

object Pop {
    /** above: the menu's bottom edge sits 10 above the button (below: 4 under it). alignRightMinus: place its left edge this many dp left of the button's right edge (the chat-row menu). */
    fun show(anchor: View, items: List<MenuItem>, above: Boolean = true, minDp: Int = 170, leftFromRight: Int = -1, widthDp: Int = -1, gapDp: Float = if (above) 10f else 4f, center: Boolean = false, onClose: (() -> Unit)? = null): () -> Unit {
        val ctx = Host.act; val root = Host.root
        val catcher = FrameLayout(ctx); catcher.isClickable = true
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = box(Pal.S1, 16f, ctx, Pal.LINE_HI); setPadding(ctx.px(6f), ctx.px(6f), ctx.px(6f), ctx.px(6f)); elevation = ctx.fdp(14f); minimumWidth = ctx.px(minDp.toFloat()) }
        var closed = false; lateinit var dismiss: () -> Unit
        for (it in items) {
            val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), ctx.px(12f), ctx.px(14f), ctx.px(12f)); isClickable = true; isFocusable = true }
            val tint = if (it.kind == "danger") Pal.DANGER else Pal.TEXT
            if (it.icon != null) row.addView(Ico(ctx, it.icon, 19, 1.8f, if (it.kind == "danger") Pal.DANGER else Pal.MUTED), LinearLayout.LayoutParams(ctx.px(19f), ctx.px(19f)).apply { rightMargin = ctx.px(12f) })
            val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
            col.addView(text(ctx, it.label, 15f, tint)); if (it.sub != null) col.addView(text(ctx, it.sub, 12.5f, Pal.MUTED))
            row.addView(col, lp(0, WRAP, 1f))
            var sw: Switch2? = null
            if (it.kind == "switch") { sw = Switch2(ctx); sw.setOn(it.on, false); row.addView(sw, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(12f) }) }
            if (it.kind == "check") { row.addView(Ico(ctx, "check", 19, 1.8f, if (it.on) Pal.TEXT else Color.TRANSPARENT), LinearLayout.LayoutParams(ctx.px(19f), ctx.px(19f)).apply { leftMargin = ctx.px(12f) }) }
            row.pressFx(11f, 0.98f)
            row.setOnClickListener { _ -> if (it.kind == "switch") { sw?.setOn(!sw.on); it.onTap(sw) } else { if (it.closeOnTap) dismiss(); it.onTap(null) } }
            card.addView(row, lp(MATCH, WRAP))
        }
        dismiss = {
            if (!closed) { closed = true; Back.remove(dismiss); onClose?.invoke()
                card.animate().alpha(0f).scaleX(0.95f).scaleY(0.95f).setDuration(120).withEndAction { root.removeView(catcher) }.start() }
        }
        catcher.setOnClickListener { dismiss() }
        root.addView(catcher, FrameLayout.LayoutParams(MATCH, MATCH))
        card.measure(View.MeasureSpec.makeMeasureSpec(if (widthDp > 0) ctx.px(widthDp.toFloat()) else root.width - ctx.dp(16), if (widthDp > 0) View.MeasureSpec.EXACTLY else View.MeasureSpec.AT_MOST), View.MeasureSpec.makeMeasureSpec(root.height, View.MeasureSpec.AT_MOST))
        val a = IntArray(2); anchor.getLocationInWindow(a); val r = IntArray(2); root.getLocationInWindow(r)
        val ax = a[0] - r[0]; val ay = a[1] - r[1]; val w = card.measuredWidth; val h = card.measuredHeight
        var x = if (leftFromRight >= 0) Math.max(ctx.dp(8), ax + anchor.width - ctx.px(leftFromRight.toFloat())) else if (center) ax + (anchor.width - w) / 2 else ax
        x = x.coerceIn(ctx.dp(8), Math.max(ctx.dp(8), root.width - w - ctx.dp(8)))
        var y = if (above) ay - h - ctx.px(gapDp) else ay + anchor.height + ctx.px(gapDp)
        y = y.coerceIn(ctx.dp(8), Math.max(ctx.dp(8), root.height - h - ctx.dp(8)))
        catcher.addView(card, FrameLayout.LayoutParams(w, h).apply { leftMargin = x; topMargin = y })
        card.pivotX = if (leftFromRight >= 0) w.toFloat() else 0f; card.pivotY = if (above) h.toFloat() else 0f
        card.alpha = 0f; card.scaleX = 0.92f; card.scaleY = 0.92f; card.translationY = ctx.fdp(6f)
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(180).setInterpolator(Motion.EASE).start()
        Back.push(dismiss); return dismiss
    }
}

// ------------------------------------------------------------------ a dialog card (settings, profile, crop) or, for the password check on phones, a bottom sheet. Same numbers as the website's <dialog>.
class Sheet(private val widthDp: Int = 420, private val bottom: Boolean = false) {
    private val ctx = Host.act
    private val radius = if (bottom) 24f else 28f
    val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = box(Pal.RAISE, radius, ctx, Pal.LINE_HI); setPadding(ctx.px(21f), ctx.px(19f), ctx.px(21f), ctx.px(21f)) }
    private val layer = FrameLayout(ctx)
    private val scrim = View(ctx).apply { setBackgroundColor(Color.argb(178, 0, 0, 0)) }
    private val scroller = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = false }
    var onClose: (() -> Unit)? = null
    private var closing = false; private var shown = false
    private val insetsCb: () -> Unit = { pad() }
    private val backCb: () -> Unit = { close() }
    private fun pad() { layer.setPadding(Insets.left, Insets.top, Insets.right, Insets.bottomOrIme); (scroller.layoutParams as? FrameLayout.LayoutParams)?.let { if (bottom) it.bottomMargin = ctx.px(10f) } }
    /** blocks are spaced like the website's grid: a 16 gap between them, plus each block's own margins (mt / mb in dp) */
    fun add(v: View, mt: Float = 0f, mb: Float = 0f, bleed: Float = 0f): View { card.addView(v, lp(MATCH, WRAP).apply { topMargin = ctx.px((if (card.childCount == 0) 0f else 16f) + mt); bottomMargin = ctx.px(mb); if (bleed != 0f) { leftMargin = -ctx.px(bleed); rightMargin = -ctx.px(bleed) } }); return v }
    /** the title row: h2 (19px, bold, -0.2px) and a 40px close button that pokes 8px into the padding */
    fun title(t: String, withClose: Boolean = true) {
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(text(ctx, t, 19f, Pal.TEXT, weight = 700, ls = -0.2f), lp(0, WRAP, 1f))
        if (withClose) { val x = roundIcon(ctx, "x", 40, 20, Pal.MUTED, Color.TRANSPARENT); x.setOnClickListener { close() }; row.addView(x, LinearLayout.LayoutParams(ctx.px(40f), ctx.px(40f)).apply { rightMargin = -ctx.px(8f) }) }
        add(row, -4f, -4f)
    }
    fun show(): Sheet {
        if (shown) return this; shown = true
        layer.isClickable = true; layer.addView(scrim, FrameLayout.LayoutParams(MATCH, MATCH))
        scrim.setOnClickListener { close() }
        scroller.addView(card, FrameLayout.LayoutParams(MATCH, WRAP))
        val w = if (bottom) Math.min(ctx.px(420f), Host.root.width - ctx.px(20f)) else Math.min(ctx.px(widthDp.toFloat()), Host.root.width - ctx.px(38f))
        layer.addView(scroller, FrameLayout.LayoutParams(w, WRAP, if (bottom) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.CENTER))
        pad(); Insets.listeners.add(insetsCb)
        Host.root.addView(layer, FrameLayout.LayoutParams(MATCH, MATCH))
        scrim.alpha = 0f; scrim.animate().alpha(1f).setDuration(250).start()
        if (bottom) { scroller.alpha = 0f; scroller.translationY = ctx.fdp(40f); scroller.animate().alpha(1f).translationY(0f).setDuration(320).setInterpolator(Motion.EASE).start() }
        else { scroller.alpha = 0f; scroller.scaleX = 0.94f; scroller.scaleY = 0.94f; scroller.translationY = ctx.fdp(6f); scroller.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(320).setInterpolator(Motion.SPRING).start() }
        Back.push(backCb); return this
    }
    fun close(after: (() -> Unit)? = null) {
        if (closing) return; closing = true; Back.remove(backCb); Insets.listeners.remove(insetsCb)
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(layer.windowToken, 0)
        scrim.animate().alpha(0f).setDuration(170).start()
        val anim = scroller.animate().alpha(0f).setDuration(if (bottom) 200 else 170).setInterpolator(Motion.EASE)
        if (bottom) anim.translationY(ctx.fdp(40f)) else anim.scaleX(0.96f).scaleY(0.96f).translationY(ctx.fdp(6f))
        anim.withEndAction { Host.root.removeView(layer); onClose?.invoke(); after?.invoke() }.start()
    }
}

// ------------------------------------------------------------------ a dot that beats (waiting / thinking / typing)
class Dot(ctx: Context, private val sizeDp: Int = 8, dotColor: Int = Pal.TEXT) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
    private var anim: ValueAnimator? = null; private var f = 0f
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(sizeDp), context.dp(sizeDp))
    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }
    private fun start() { anim?.cancel(); anim = ValueAnimator.ofFloat(0f, 1f).apply { duration = 900; repeatCount = ValueAnimator.INFINITE; addUpdateListener { f = it.animatedValue as Float; invalidate() }; start() } }
    override fun onDraw(c: Canvas) { val beat = 1f - Math.abs(f * 2f - 1f); val k = 1f - beat; val s = 0.7f + 0.3f * k; p.alpha = (255 * (0.25f + 0.75f * k)).toInt(); c.drawCircle(width / 2f, height / 2f, width / 2f * s, p) }
}

/** text whose colours sweep across it (the "Thinking" and "Searching the web" words): faint -> white -> faint, 1.5s, like the page */
class Shimmer(ctx: Context) : CssText(ctx) {
    private var anim: ValueAnimator? = null; private var shift = 0f
    init { css(14f, 1.55f, 400, Pal.MUTED) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim = ValueAnimator.ofFloat(1.1f, -1.1f).apply { duration = 1500; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator(); addUpdateListener { shift = it.animatedValue as Float; sweep() }; start() } }
    override fun onDetachedFromWindow() { anim?.cancel(); super.onDetachedFromWindow() }
    private fun sweep() {
        val w = Math.max(1, width) * 2.2f
        val g = android.graphics.LinearGradient(0f, 0f, w, 0f, intArrayOf(Pal.FAINT, Pal.TEXT, Pal.FAINT), floatArrayOf(0f, 0.45f, 0.9f), android.graphics.Shader.TileMode.CLAMP)
        val m = android.graphics.Matrix(); m.setTranslate(shift * width, 0f); g.setLocalMatrix(m); paint.shader = g; invalidate()
    }
}
