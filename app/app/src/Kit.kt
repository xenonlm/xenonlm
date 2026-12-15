package com.xenonlm.app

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

// ------------------------------------------------------------------ motion: one language, the same as the website (style.css)
//   Change 120ms  a control changing state (press, switch, chevron, focus border). A press dims to 60% at once and recovers over 120ms. Never scale or bounce.
//   Arrive 180ms  anything that appears (menus, dialogs, toasts, banners, composer strips, new messages, a chat's content, a screen): fade in + rise 4dp.
//   Leave         anything that goes away is gone at once.
//   Move   240ms  only the panels you drag (sidebar, file picker sheet): they slide from their edge both ways; the scrim follows.
//   Wait   1.2s   anything busy (dots, caret, placeholders, sync bar, photo upload) pulses alpha 1 > .35 > 1. Nothing spins or sweeps.
//   One curve for all of it. The phone's "remove animations" setting scales every animator here to nothing.
object Motion {
    val CURVE = PathInterpolator(0.2f, 0f, 0f, 1f)
    const val CHANGE = 120L; const val ARRIVE = 180L; const val MOVE = 240L; const val WAIT = 1200L
    fun arrive(v: View, delay: Long = 0L) { v.animate().cancel(); v.alpha = 0f; v.translationY = v.context.fdp(10f); v.animate().alpha(1f).translationY(0f).setStartDelay(delay).setDuration(ARRIVE + 40).setInterpolator(CURVE).setListener(null).start() }
    fun grow(v: View, px: Float, py: Float) { v.animate().cancel(); v.pivotX = px; v.pivotY = py; v.alpha = 0f; v.scaleX = 0.86f; v.scaleY = 0.86f; v.animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(MOVE).setInterpolator(CURVE).setListener(null).start() }
    fun shrink(v: View, end: () -> Unit) { v.animate().cancel(); v.isEnabled = false; v.animate().alpha(0f).scaleX(0.92f).scaleY(0.92f).setStartDelay(0L).setDuration(CHANGE + 40).setInterpolator(CURVE).setListener(null).withEndAction(end).start() }
    fun stagger(g: android.view.ViewGroup, from: Int = 0, step: Long = 30L) { for (i in from until g.childCount) arrive(g.getChildAt(i), (i - from) * step) }
    fun slideIn(v: View, dx: Float, delay: Long) { v.animate().cancel(); v.alpha = 0f; v.translationX = dx; v.animate().alpha(1f).translationX(0f).setStartDelay(delay).setDuration(MOVE).setInterpolator(CURVE).setListener(null).start() }
    /** a backdrop arriving with its panel: fade only */
    /** leaving: fade and sink 4 over 120 (Change), then `end` (it removes the view). Leaving is quicker than arriving, so nothing lingers. */
    fun leave(v: View, end: () -> Unit) { v.animate().cancel(); v.isEnabled = false; v.animate().alpha(0f).translationY(v.context.fdp(8f)).setStartDelay(0L).setDuration(CHANGE + 30).setInterpolator(CURVE).setListener(null).withEndAction(end).start() }
    /** a small press-confirm for a toggled icon: dips to 80% and springs back */
    fun pop(v: View) { v.animate().cancel(); v.scaleX = 0.8f; v.scaleY = 0.8f; v.animate().scaleX(1f).scaleY(1f).setStartDelay(0L).setDuration(ARRIVE).setInterpolator(android.view.animation.OvershootInterpolator(2.2f)).setListener(null).start() }
    fun fadeIn(v: View) { v.animate().cancel(); v.alpha = 0f; v.animate().alpha(1f).setStartDelay(0L).setDuration(ARRIVE).setInterpolator(CURVE).setListener(null).start() }
    /** Wait, eased like the website's keyframe: t in 0..1 -> 1 at the ends, .35 in the middle */
    fun level(t: Float): Float = 1f - 0.65f * ((1f - Math.cos(t * 2.0 * Math.PI).toFloat()) / 2f)
    /** a running Wait pulse; whoever starts it cancels it when its view leaves the screen */
    fun pulse(update: (Float) -> Unit): ValueAnimator = ValueAnimator.ofFloat(0f, 1f).apply { duration = WAIT; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator(); addUpdateListener { update(level(it.animatedValue as Float)) }; start() }
}

/** Wait on any view: its alpha pulses while it is attached */
fun View.pulse() {
    var a: ValueAnimator? = null
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) { a?.cancel(); a = Motion.pulse { alpha = it } }
        override fun onViewDetachedFromWindow(v: View) { a?.cancel(); a = null; alpha = 1f }
    })
    if (isAttachedToWindow) a = Motion.pulse { alpha = it }
}

/** the phone's status and navigation bars take the colour of whatever dims the app (a sheet's scrim, the sidebar's), so the dim reaches the screen's edges */
object Bars {
    private val stack = ArrayList<Int>()
    private fun mix(base: Int, scrim: Int, sh: Int, a: Float): Int = (((base shr sh) and 255) * (1f - a) + ((scrim shr sh) and 255) * a).toInt()
    private fun over(base: Int, scrim: Int): Int { val a = (scrim ushr 24) / 255f; return Color.rgb(mix(base, scrim, 16, a), mix(base, scrim, 8, a), mix(base, scrim, 0, a)) }
    private fun paint() { if (android.os.Build.VERSION.SDK_INT >= 30) return; val c = stack.lastOrNull()?.let { over(Pal.BG, it) } ?: Pal.BG; try { val w = Host.act.window; w.statusBarColor = c; w.navigationBarColor = c; if (android.os.Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false } catch (_: Throwable) {} }
    fun push(scrim: Int) { stack.add(scrim); paint() }
    fun pop(scrim: Int) { stack.remove(scrim); paint() }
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
    fun empty() = stack.isEmpty()
    fun clear() = stack.clear()
}

// ------------------------------------------------------------------ press feedback (Change): dims to 60% at once, recovers over 120ms. Disabled views never get here.
// The recovery stops if anything else sets the alpha meanwhile (a click that dims its own button while it works).
fun View.pressFx() {
    var rec: ValueAnimator? = null
    setOnTouchListener { v, e ->
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { rec?.cancel(); v.alpha = 0.6f }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { rec?.cancel(); var last = v.alpha
                rec = ValueAnimator.ofFloat(last, 1f).apply { duration = Motion.CHANGE; interpolator = Motion.CURVE
                    addUpdateListener { a -> if (v.alpha != last) a.cancel() else { last = a.animatedValue as Float; v.alpha = last } }; start() } }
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
        "primary" -> { t.setTextColor(Pal.INK); t.background = box(Pal.TEXT, 12f, ctx, Color.TRANSPARENT) }
        "danger" -> { t.setTextColor(Pal.INK); t.background = box(Pal.DANGER, 12f, ctx, Color.TRANSPARENT) }
        "ghost" -> { t.setTextColor(Pal.MUTED); t.background = box(Color.TRANSPARENT, 12f, ctx, Color.TRANSPARENT) }
        "text" -> { border = 0f; pv = if (small) 7f else 12f; ph = if (small) 12f else 12f; t.setTextColor(Pal.MUTED); t.background = null }
        "retry" -> { border = 0f; pv = 6f; ph = 14f; t.css(13.5f, 1.55f, 550, Pal.TEXT); t.background = box(Pal.S3, 999f, ctx) }
        else -> t.background = box(Pal.S1, 12f, ctx, Pal.LINE_HI)
    }
    t.setPadding(ctx.px(ph + border), ctx.px(pv + border), ctx.px(ph + border), ctx.px(pv + border))
    t.pressFx(); return t
}

/** an input from the website: 13/16 padding, 1px border, 12 radius, 16px text on a 1.55 line, focus lifts the colours */
fun field(ctx: Context, hint: String, password: Boolean = false, multiline: Boolean = false, sizeDp: Float = 16f): CssEdit = CssEdit(ctx).apply {
    css(sizeDp, 1.55f); placeholder(hint); highlightColor = Pal.SEL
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
    f.background = box(bg, 999f, ctx, stroke); f.isClickable = true; f.isFocusable = true; f.pressFx()
    f.defaultFocusHighlightEnabled = false                                              // the system's square focus box on a round button: replaced by a round ring (keyboard and d-pad users)
    f.foreground = android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused), box(Color.TRANSPARENT, 999f, ctx, Pal.LINE_HI, 2f)) }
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
        root.addView(t, p); cur = t; Motion.arrive(t)
        val h = Runnable { if (cur === t) cur = null; Motion.leave(t) { root.removeView(t) } }
        hide = h; t.postDelayed(h, 2200)
        var downX = 0f; var downY = 0f; var dx = 0f; var dy = 0f; val slop = android.view.ViewConfiguration.get(ctx).scaledTouchSlop; var vt: android.view.VelocityTracker? = null; var drag = false
        t.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; dx = 0f; dy = 0f; drag = false; v.removeCallbacks(h); v.animate().cancel(); vt?.recycle(); vt = android.view.VelocityTracker.obtain(); vt!!.addMovement(e); true }
                android.view.MotionEvent.ACTION_MOVE -> { vt?.addMovement(e); dx = e.rawX - downX; dy = e.rawY - downY
                    if (!drag && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) { drag = true; v.parent?.requestDisallowInterceptTouchEvent(true) }
                    if (drag) { val d = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat(); v.translationX = dx; v.translationY = dy; v.rotation = dx / v.width * 6f; v.alpha = (1f - d / (v.width * 0.9f)).coerceIn(0.15f, 1f) }; true }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    vt?.computeCurrentVelocity(1000); val vx = vt?.xVelocity ?: 0f; val vy = vt?.yVelocity ?: 0f; vt?.recycle(); vt = null
                    val speed = Math.hypot(vx.toDouble(), vy.toDouble()).toFloat(); val dist = Math.hypot(dx.toDouble(), dy.toDouble()).toFloat(); val fast = speed > ctx.fdp(700f)
                    if (drag && (fast || dist > Math.min(v.width / 3f, ctx.fdp(110f)))) {
                        val ux = if (fast) vx / speed else dx / dist; val uy = if (fast) vy / speed else dy / dist
                        val far = Math.hypot(root.width.toDouble(), root.height.toDouble()).toFloat() * 0.6f
                        val ms = (far / Math.max(speed, ctx.fdp(1400f)) * 1000f * 1.6f).toLong().coerceIn(160L, 380L)
                        v.animate().translationX(v.translationX + ux * far).translationY(v.translationY + uy * far).rotation(v.rotation + ux * 18f).alpha(0f).setStartDelay(0L).setDuration(ms)
                            .setInterpolator(android.view.animation.DecelerateInterpolator(1.2f)).setListener(null).withEndAction { root.removeView(v); if (cur === v) cur = null }.start()
                    } else { v.animate().translationX(0f).translationY(0f).rotation(0f).alpha(1f).setStartDelay(0L).setDuration(Motion.MOVE).setInterpolator(android.view.animation.OvershootInterpolator(1.6f)).setListener(null).start(); v.postDelayed(h, 1800) }
                    true
                }
                else -> false
            }
        }
    }
}

// ------------------------------------------------------------------ the switch used in menus and settings
class Switch2(ctx: Context) : View(ctx) {
    private val track = Paint(Paint.ANTI_ALIAS_FLAG); private val knob = Paint(Paint.ANTI_ALIAS_FLAG); private var f = 0f; private var anim: ValueAnimator? = null
    var on = false; private set
    /** Change: the knob slides and the track recolours over 120ms; the first paint is set without motion */
    fun setOn(v: Boolean, now: Boolean = false) { on = v; anim?.cancel(); val to = if (v) 1f else 0f
        if (now || !isAttachedToWindow) { f = to; invalidate(); return }
        anim = ValueAnimator.ofFloat(f, to).apply { duration = Motion.CHANGE; interpolator = Motion.CURVE; addUpdateListener { f = it.animatedValue as Float; invalidate() }; start() } }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(34), context.dp(20))
    private fun mix(a: Int, b: Int, t: Float) = Color.rgb((Color.red(a) + (Color.red(b) - Color.red(a)) * t).toInt(), (Color.green(a) + (Color.green(b) - Color.green(a)) * t).toInt(), (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t).toInt())
    override fun onDraw(c: Canvas) {
        val t = f.coerceIn(0f, 1f); track.color = mix(Pal.S3, Pal.TEXT, t); c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), height / 2f, height / 2f, track)
        knob.color = mix(Pal.MUTED, Pal.INK, t); val r = context.fdp(7f); c.drawCircle(context.fdp(10f) + f * context.fdp(14f), height / 2f, r, knob)
    }
}

// ------------------------------------------------------------------ a pop-up menu next to a button (the "+" menu, the model menu, a chat's menu)
class MenuItem(val label: String, val icon: String? = null, val sub: String? = null, val kind: String = "normal" /* normal | danger | switch | check */, val on: Boolean = false, val closeOnTap: Boolean = true, val dim: Boolean = false, val onTap: (Switch2?) -> Unit)

fun menuRow(ctx: Context, it: MenuItem, close: () -> Unit): View {
    val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), ctx.px(12f), ctx.px(14f), ctx.px(12f)); isClickable = true; isFocusable = true }
    val tint = if (it.dim) Pal.FAINT else if (it.kind == "danger") Pal.DANGER else Pal.TEXT
    if (it.icon != null) row.addView(Ico(ctx, it.icon, 19, 1.8f, if (it.dim) Pal.FAINT else if (it.kind == "danger") Pal.DANGER else Pal.MUTED), LinearLayout.LayoutParams(ctx.px(19f), ctx.px(19f)).apply { rightMargin = ctx.px(12f) })
    val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    col.addView(text(ctx, it.label, 15f, tint)); if (it.sub != null) col.addView(text(ctx, it.sub, 12.5f, Pal.MUTED))
    row.addView(col, lp(0, WRAP, 1f))
    var sw: Switch2? = null
    if (it.kind == "switch") { sw = Switch2(ctx); sw.setOn(it.on, now = true); if (it.dim) sw.alpha = 0.35f; row.addView(sw, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(12f) }) }
    if (it.kind == "check") { row.addView(Ico(ctx, "check", 19, 1.8f, if (it.on) Pal.TEXT else Color.TRANSPARENT), LinearLayout.LayoutParams(ctx.px(19f), ctx.px(19f)).apply { leftMargin = ctx.px(12f) }) }
    row.pressFx()
    row.setOnClickListener { _ -> if (it.dim) it.onTap(null) else if (it.kind == "switch") { sw?.setOn(!sw.on); it.onTap(sw) } else { if (it.closeOnTap) close(); it.onTap(null) } }
    return row
}

object Pop {
    /** above: the menu's bottom edge sits 10 above the button (below: 4 under it). alignRightMinus: place its left edge this many dp left of the button's right edge (the chat-row menu). */
    fun show(anchor: View, items: List<MenuItem>, above: Boolean = true, minDp: Int = 170, leftFromRight: Int = -1, widthDp: Int = -1, gapDp: Float = if (above) 10f else 4f, center: Boolean = false, onClose: (() -> Unit)? = null): () -> Unit {
        val ctx = Host.act; val root = Host.root
        val catcher = FrameLayout(ctx); catcher.isClickable = true
        val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = box(Pal.S1, 16f, ctx, Pal.LINE_HI); setPadding(ctx.px(6f), ctx.px(6f), ctx.px(6f), ctx.px(6f)); elevation = ctx.fdp(14f); minimumWidth = ctx.px(minDp.toFloat()) }
        var closed = false; lateinit var dismiss: () -> Unit
        for (it in items) card.addView(menuRow(ctx, it) { dismiss() }, lp(MATCH, WRAP))
        dismiss = {
            if (!closed) { closed = true; Back.remove(dismiss); onClose?.invoke(); catcher.setOnClickListener(null)
                Motion.shrink(card) { root.removeView(catcher) } }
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
        Motion.grow(card, (ax + anchor.width / 2f - x).coerceIn(0f, w.toFloat()), (ay + anchor.height / 2f - y).coerceIn(0f, h.toFloat())); Motion.stagger(card, step = 35L)
        Back.push(dismiss); return dismiss
    }
}

// ------------------------------------------------------------------ a dialog card (settings, profile, crop) or, for the password check on phones, a bottom sheet. Same numbers as the website's <dialog>.
class Sheet(private val widthDp: Int = 420, private val bottom: Boolean = false) {
    private val ctx = Host.act
    private val radius = if (bottom) 24f else 28f
    val card = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; background = box(Pal.BG, radius, ctx, Pal.LINE); setPadding(ctx.px(21f), ctx.px(19f), ctx.px(21f), ctx.px(21f)) }
    private val layer = FrameLayout(ctx); private val inner = FrameLayout(ctx)
    private val scrim = View(ctx).apply { setBackgroundColor(Pal.SCRIM) }
    private val scroller = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = false }
    var onClose: (() -> Unit)? = null
    var locked = false
    private var closing = false; private var shown = false
    private val insetsCb: () -> Unit = { pad() }
    private val backCb: () -> Unit = { if (!locked) close() }
    private fun pad() { inner.setPadding(Insets.left, Insets.top, Insets.right, Insets.bottomOrIme); (scroller.layoutParams as? FrameLayout.LayoutParams)?.let { if (bottom) it.bottomMargin = ctx.px(10f) } }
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
        scrim.setOnClickListener { if (!locked) close() }
        scroller.addView(card, FrameLayout.LayoutParams(MATCH, WRAP))
        val w = if (bottom) Math.min(ctx.px(420f), Host.root.width - ctx.px(20f)) else Math.min(ctx.px(widthDp.toFloat()), Host.root.width - ctx.px(38f))
        inner.addView(scroller, FrameLayout.LayoutParams(w, WRAP, if (bottom) Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL else Gravity.CENTER)); layer.addView(inner, FrameLayout.LayoutParams(MATCH, MATCH))
        pad(); Insets.listeners.add(insetsCb)
        Host.root.addView(layer, FrameLayout.LayoutParams(MATCH, MATCH)); Motion.fadeIn(scrim); Bars.push(Pal.SCRIM)
        if (bottom) { scroller.alpha = 0f; scroller.post { scroller.translationY = scroller.height.toFloat() + ctx.fdp(24f); scroller.alpha = 1f; scroller.animate().translationY(0f).setDuration(Motion.MOVE + 40).setInterpolator(Motion.CURVE).setListener(null).start() } }
        else Motion.arrive(scroller)
        Back.push(backCb); return this
    }
    fun close(after: (() -> Unit)? = null) {
        if (closing) return; closing = true; Back.remove(backCb); Insets.listeners.remove(insetsCb)
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(layer.windowToken, 0)
        layer.isClickable = false; scrim.setOnClickListener(null); Bars.pop(Pal.SCRIM); scrim.animate().alpha(0f).setDuration(Motion.CHANGE).start()
        if (bottom) { scroller.animate().cancel(); scroller.animate().translationY(scroller.height.toFloat() + ctx.fdp(24f)).setDuration(Motion.MOVE - 40).setInterpolator(Motion.CURVE).setListener(null).withEndAction { Host.root.removeView(layer) }.start() }
        else Motion.leave(scroller) { Host.root.removeView(layer) }
        onClose?.invoke(); after?.invoke()
    }
}

// ------------------------------------------------------------------ a full page over the app (Settings, Preview): the chat's top bar shape (52 + status bar, a 1px line),
// back on the left, the title where the model picker sits, one optional action on the right. It Arrives, and Leaves a little quicker.
class Page(title: String, private val scroll: Boolean = true) {
    private val ctx = Host.act
    private val layer = FrameLayout(ctx).apply { setBackgroundColor(Pal.BG); isClickable = true }
    private val bar = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = BarBg(Math.max(1, ctx.px(1f))) }
    private val right = FrameLayout(ctx)
    private val content = FrameLayout(ctx)
    private val scroller = android.widget.ScrollView(ctx).apply { isVerticalScrollBarEnabled = false; overScrollMode = View.OVER_SCROLL_NEVER; isFillViewport = true }
    /** scrolling pages: blocks go here with add(); a 560 column, centred on wide screens */
    val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    var onClose: (() -> Unit)? = null
    private var closing = false
    private val backCb: () -> Unit = { close() }
    private val insetsCb: () -> Unit = { pad() }
    init {
        val back = roundIcon(ctx, "back", 40, 20, Pal.MUTED, Color.TRANSPARENT); back.contentDescription = L("Back"); back.setOnClickListener { close() }
        bar.addView(back, LinearLayout.LayoutParams(ctx.px(40f), ctx.px(40f)))
        bar.addView(text(ctx, title, 15f, Pal.TEXT, weight = 600).apply { gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }, LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = ctx.px(4f); rightMargin = ctx.px(4f) })
        bar.addView(right, LinearLayout.LayoutParams(ctx.px(40f), ctx.px(40f)))
        val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        col.addView(bar, lp(MATCH, ctx.px(52f))); col.addView(content, lp(MATCH, 0, 1f))
        if (scroll) {
            val wrap = FrameLayout(ctx); wrap.addView(body, FrameLayout.LayoutParams(Math.min(ctx.px(560f), Host.root.width.takeIf { it > 0 } ?: ctx.resources.displayMetrics.widthPixels), WRAP, Gravity.CENTER_HORIZONTAL))
            scroller.addView(wrap, FrameLayout.LayoutParams(MATCH, WRAP)); content.addView(scroller, FrameLayout.LayoutParams(MATCH, MATCH))
        }
        layer.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
    }
    /** one action at the top right (icon + what it does, for screen readers) */
    fun action(icon: String, label: String, tap: () -> Unit) { val b = roundIcon(ctx, icon, 40, 20, Pal.MUTED, Color.TRANSPARENT); b.contentDescription = label; b.setOnClickListener { tap() }; right.addView(b, FrameLayout.LayoutParams(MATCH, MATCH)) }
    /** blocks are spaced like the sheets: a 16 gap between them, plus each block's own top margin */
    fun add(v: View, mt: Float = 0f): View { body.addView(v, lp(MATCH, WRAP).apply { topMargin = ctx.px((if (body.childCount == 0) 0f else 16f) + mt) }); return v }
    /** non-scrolling pages: one view fills everything under the bar */
    fun fill(v: View) { content.addView(v, FrameLayout.LayoutParams(MATCH, MATCH)) }
    private fun pad() {
        bar.setPadding(ctx.px(8f) + Insets.left, Insets.top, ctx.px(8f) + Insets.right, 0); (bar.layoutParams as LinearLayout.LayoutParams).height = ctx.px(52f) + Insets.top; bar.requestLayout()
        if (scroll) body.setPadding(ctx.px(20f) + Insets.left, ctx.px(20f), ctx.px(20f) + Insets.right, ctx.px(28f) + Insets.bottomOrIme)
        else content.setPadding(Insets.left, 0, Insets.right, Insets.bottomOrIme)
    }
    fun show(): Page {
        pad(); Insets.listeners.add(insetsCb)
        Host.root.addView(layer, FrameLayout.LayoutParams(MATCH, MATCH)); Motion.arrive(layer); Back.push(backCb); return this
    }
    fun close(after: (() -> Unit)? = null) {
        if (closing) return; closing = true; Back.remove(backCb); Insets.listeners.remove(insetsCb)
        (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(layer.windowToken, 0)
        Motion.leave(layer) { Host.root.removeView(layer) }; onClose?.invoke(); after?.invoke()
    }
}

// ------------------------------------------------------------------ the busy dot (waiting / thinking / transcribing): Wait, and only while it is shown
class Dot(ctx: Context, private val sizeDp: Int = 8, dotColor: Int = Pal.TEXT) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = dotColor }
    private var anim: ValueAnimator? = null
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(context.dp(sizeDp), context.dp(sizeDp))
    override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); anim?.cancel(); anim = if (isVisible) Motion.pulse { alpha = it } else null }
    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) { c.drawCircle(width / 2f, height / 2f, width / 2f, p) }
}
