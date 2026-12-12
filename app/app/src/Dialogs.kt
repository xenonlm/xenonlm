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
    // ---------------------------------------------------------------- send later: our own day and time picker (day chips, hour / minute steppers, AM / PM), not the system one
    private fun pill(ctx: Context, label: String, on: Boolean, tap: () -> Unit): CssText {
        val t = text(ctx, label, 14f, if (on) Pal.INK else Pal.MUTED, weight = 550); t.gravity = Gravity.CENTER; t.setPadding(ctx.px(14f), ctx.px(8f), ctx.px(14f), ctx.px(8f)); t.isClickable = true; t.maxLines = 1
        t.background = if (on) box(Pal.TEXT, 12f, ctx, Color.TRANSPARENT) else box(Pal.S1, 12f, ctx, Pal.LINE); t.setOnClickListener { tap() }; return t
    }
    private class Choice(ctx: Context, val view: FrameLayout, private val lines: List<Pair<TextView, Int>>) {
        private val fill = View(ctx).apply { background = box(Pal.TEXT, 14f, ctx, Color.TRANSPARENT); alpha = 0f }
        private var on = false; private var anim: android.animation.ValueAnimator? = null
        init { view.background = box(Pal.S1, 14f, ctx, Pal.LINE); view.addView(fill, 0, FrameLayout.LayoutParams(MATCH, MATCH)); view.isClickable = true; view.pressFx() }
        fun set(v: Boolean, now: Boolean = false) {
            if (v == on && !now) return; on = v; view.isSelected = v; anim?.cancel(); val from = fill.alpha; val to = if (v) 1f else 0f; val ev = android.animation.ArgbEvaluator()
            fun paint(f: Float) { fill.alpha = f; for ((t, off) in lines) t.setTextColor(ev.evaluate(f, off, Pal.INK) as Int) }
            if (now) { paint(to); return }
            anim = android.animation.ValueAnimator.ofFloat(from, to).apply { duration = Motion.CHANGE + 40; interpolator = Motion.CURVE; addUpdateListener { paint(it.animatedValue as Float) }; start() }
        }
    }
    private fun choice(ctx: Context, top: String, bottom: String, topSize: Float, bottomSize: Float, topColor: Int, bottomColor: Int, padV: Float): Choice {
        val f = FrameLayout(ctx); val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(ctx.px(4f), ctx.px(padV), ctx.px(4f), ctx.px(padV + 1f)) }
        val a = text(ctx, top, topSize, topColor, weight = 600).apply { gravity = Gravity.CENTER; maxLines = 1 }; val b = text(ctx, bottom, bottomSize, bottomColor, weight = if (bottomSize > 15f) 650 else 400).apply { gravity = Gravity.CENTER; maxLines = 1 }
        col.addView(a, lp(MATCH, WRAP)); col.addView(b, lp(MATCH, WRAP).apply { topMargin = ctx.px(1f) }); f.addView(col, FrameLayout.LayoutParams(MATCH, WRAP))
        return Choice(ctx, f, listOf(a to topColor, b to bottomColor))
    }
    private fun roll(t: TextView, v: String, up: Boolean) {
        if (t.text.toString() == v) return
        val d = t.context.fdp(10f) * (if (up) -1f else 1f); t.animate().cancel()
        t.animate().translationY(d).alpha(0f).setDuration(60).setInterpolator(Motion.CURVE).setListener(null).withEndAction { t.text = v; t.translationY = -d; t.animate().translationY(0f).alpha(1f).setDuration(Motion.CHANGE).setInterpolator(Motion.CURVE).start() }.start()
    }
    private fun expand(v: View, open: Boolean) {
        v.animate().cancel()
        if (open) {
            v.measure(View.MeasureSpec.makeMeasureSpec((v.parent as View).width - (v.parent as View).paddingLeft - (v.parent as View).paddingRight, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            val full = v.measuredHeight; v.layoutParams.height = 0; v.visibility = View.VISIBLE; v.alpha = 0f
            android.animation.ValueAnimator.ofFloat(0f, 1f).apply { duration = Motion.MOVE; interpolator = Motion.CURVE; addUpdateListener { val f = it.animatedValue as Float; v.layoutParams.height = (full * f).toInt(); v.alpha = f; v.requestLayout() }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { v.layoutParams.height = WRAP; v.requestLayout() } }); start() }
        } else {
            val from = v.height
            android.animation.ValueAnimator.ofFloat(1f, 0f).apply { duration = Motion.CHANGE + 40; interpolator = Motion.CURVE; addUpdateListener { val f = it.animatedValue as Float; v.layoutParams.height = (from * f).toInt(); v.alpha = f; v.requestLayout() }
                addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { v.visibility = View.GONE; v.layoutParams.height = WRAP } }); start() }
        }
    }

    /** Send later: the message, three quick times, and one button that says when it goes. The full day and time picker opens only when asked for. */
    fun schedule(draft: String, where: String, done: (String, Long) -> Unit) {
        val ctx = Host.act; val s = Sheet(380, bottom = true)
        s.title("Send later")
        val msg = field(ctx, "Message", multiline = true, sizeDp = 15.5f).apply { setText(draft); filters = arrayOf(android.text.InputFilter.LengthFilter(8000)); maxLines = 5; minLines = 2; gravity = Gravity.TOP
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        s.add(msg); s.add(text(ctx, where, 13f, Pal.FAINT).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(ctx.px(4f), 0, ctx.px(4f), 0) }, -8f)
        val C = java.util.Calendar.getInstance()
        fun dayOf(c: java.util.Calendar): Int { val t = java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }; return ((c.timeInMillis - t.timeInMillis) / 86_400_000L).toInt() }
        fun round5(c: java.util.Calendar) = c.apply { set(java.util.Calendar.MINUTE, (get(java.util.Calendar.MINUTE) + 4) / 5 * 5); set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0) }
        var day = 0; var h12 = 12; var min = 0; var pm = false
        fun at(): Long { val c = java.util.Calendar.getInstance(); c.add(java.util.Calendar.DAY_OF_YEAR, day); c.set(java.util.Calendar.HOUR, h12 % 12); c.set(java.util.Calendar.AM_PM, if (pm) java.util.Calendar.PM else java.util.Calendar.AM); c.set(java.util.Calendar.MINUTE, min); c.set(java.util.Calendar.SECOND, 0); c.set(java.util.Calendar.MILLISECOND, 0); return c.timeInMillis }
        fun load(c: java.util.Calendar) { day = dayOf(c).coerceIn(0, 6); pm = c.get(java.util.Calendar.AM_PM) == java.util.Calendar.PM; h12 = c.get(java.util.Calendar.HOUR).let { if (it == 0) 12 else it }; min = c.get(java.util.Calendar.MINUTE) / 5 * 5 }
        lateinit var refresh: (Boolean) -> Unit
        var picked = 0; var custom = false
        val tf = java.text.SimpleDateFormat("h:mm a", java.util.Locale.US)
        val quick = ArrayList<Pair<String, () -> java.util.Calendar>>()
        quick.add("In 1 hour" to { round5(java.util.Calendar.getInstance().apply { add(java.util.Calendar.MINUTE, 60) }) })
        if (C.get(java.util.Calendar.HOUR_OF_DAY) < 19) quick.add("Tonight" to { java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, 20); set(java.util.Calendar.MINUTE, 0) } })
        else quick.add("In 3 hours" to { round5(java.util.Calendar.getInstance().apply { add(java.util.Calendar.MINUTE, 180) }) })
        quick.add("Tomorrow" to { java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, 1); set(java.util.Calendar.HOUR_OF_DAY, 9); set(java.util.Calendar.MINUTE, 0) } })
        val quickRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }; val quickC = ArrayList<Choice>()
        for ((i, q) in quick.withIndex()) {
            val c = choice(ctx, q.first, tf.format(q.second().time), 14f, 12.5f, Pal.TEXT, Pal.FAINT, 10f)
            c.view.contentDescription = "${q.first}, ${tf.format(q.second().time)}"; c.view.setOnClickListener { picked = i; custom = false; load(q.second()); refresh(true) }
            quickC.add(c); quickRow.addView(c.view, lp(0, WRAP, 1f).apply { if (i > 0) leftMargin = ctx.px(8f) })
        }
        val moreIco = Ico(ctx, "chev", 18, 1.8f, Pal.MUTED)
        val more = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(4f), ctx.px(10f), ctx.px(4f), ctx.px(10f)); isClickable = true; pressFx() }
        val moreT = text(ctx, "Pick a day and time", 14.5f, Pal.MUTED); more.addView(moreT, lp(0, WRAP, 1f)); more.addView(moreIco, lp(ctx.px(18f), ctx.px(18f)))
        val picker = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        val week = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }; val days = ArrayList<Choice>()
        val wd = java.text.SimpleDateFormat("EEE", java.util.Locale.US)
        for (i in 0..6) {
            val c = java.util.Calendar.getInstance().apply { add(java.util.Calendar.DAY_OF_YEAR, i) }
            val ch = choice(ctx, if (i == 0) "Today" else wd.format(c.time), c.get(java.util.Calendar.DAY_OF_MONTH).toString(), 11f, 16.5f, Pal.FAINT, Pal.TEXT, 7f)
            ch.view.contentDescription = if (i == 0) "Today" else java.text.SimpleDateFormat("EEEE d MMMM", java.util.Locale.US).format(c.time); ch.view.setOnClickListener { day = i; custom = true; refresh(true) }
            days.add(ch); week.addView(ch.view, lp(0, WRAP, 1f).apply { if (i > 0) leftMargin = ctx.px(4f) })
        }
        val hourT = text(ctx, "", 30f, Pal.TEXT, weight = 600).apply { gravity = Gravity.CENTER }; val minT = text(ctx, "", 30f, Pal.TEXT, weight = 600).apply { gravity = Gravity.CENTER }
        val ampm = text(ctx, "", 18f, Pal.TEXT, weight = 650, ls = 0.4f).apply { gravity = Gravity.CENTER }
        val numH = ctx.px(46f)
        fun arrow(up: Boolean, act: () -> Unit) = roundIcon(ctx, "chev", 40, 18, Pal.MUTED, Color.TRANSPARENT).apply {
            if (up) rotation = 180f; contentDescription = if (up) "Later" else "Earlier"
            val h = android.os.Handler(android.os.Looper.getMainLooper()); var rep: Runnable? = null
            setOnTouchListener { v, e -> when (e.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> { v.isPressed = true; act(); rep = object : Runnable { override fun run() { act(); h.postDelayed(this, 110) } }.also { h.postDelayed(it, 420) } }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { v.isPressed = false; rep?.let { h.removeCallbacks(it) }; rep = null; if (e.actionMasked == android.view.MotionEvent.ACTION_UP) v.performClick() }
            }; true }
        }
        var dir = true
        fun stepper(big: TextView, w: Float, up: () -> Unit, down: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(arrow(true) { dir = true; custom = true; up(); refresh(true) }, lp(ctx.px(40f), ctx.px(40f))); addView(big, lp(ctx.px(w), numH)); addView(arrow(false) { dir = false; custom = true; down(); refresh(true) }, lp(ctx.px(40f), ctx.px(40f))) }
        val clock = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        clock.addView(stepper(hourT, 64f, { h12 = h12 % 12 + 1; if (h12 == 12) { pm = !pm; if (!pm) day = (day + 1).coerceAtMost(6) } }, { if (h12 == 12) { pm = !pm; if (pm) day = (day - 1).coerceAtLeast(0) }; h12 = if (h12 == 1) 12 else h12 - 1 }))
        clock.addView(text(ctx, ":", 30f, Pal.FAINT, weight = 600).apply { gravity = Gravity.CENTER }, lp(WRAP, numH))
        clock.addView(stepper(minT, 64f, { min = (min + 5) % 60 }, { min = (min + 55) % 60 }))
        clock.addView(stepper(ampm, 56f, { pm = !pm }, { pm = !pm }), lp(WRAP, WRAP).apply { leftMargin = ctx.px(6f) })
        picker.addView(week, lp(MATCH, WRAP).apply { topMargin = ctx.px(4f) }); picker.addView(clock, lp(MATCH, WRAP).apply { topMargin = ctx.px(6f) })
        more.setOnClickListener { val open = picker.visibility != View.VISIBLE; moreIco.animate().rotation(if (open) 180f else 0f).setDuration(Motion.MOVE).setInterpolator(Motion.CURVE).start(); moreT.setTextColor(if (open) Pal.TEXT else Pal.MUTED); expand(picker, open) }
        val go = button(ctx, "Schedule", "primary").apply { setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f)) }
        var goOn = true
        refresh = { animate ->
            for ((i, c) in quickC.withIndex()) c.set(!custom && i == picked, now = !animate)
            for ((i, c) in days.withIndex()) c.set(i == day, now = !animate)
            if (animate) { roll(hourT, h12.toString(), dir); roll(minT, min.toString().padStart(2, '0'), dir); roll(ampm, if (pm) "PM" else "AM", dir) }
            else { hourT.text = h12.toString(); minT.text = min.toString().padStart(2, '0'); ampm.text = if (pm) "PM" else "AM" }
            val t = at(); val future = t > System.currentTimeMillis() + 30_000; val ok = future && msg.text.isNotBlank()
            go.text = if (!future) "Pick a time in the future" else "Schedule · " + Schedule.label(t)
            if (ok != goOn) { goOn = ok; go.isEnabled = ok; go.animate().alpha(if (ok) 1f else 0.4f).setDuration(Motion.CHANGE).start() }
        }
        msg.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}; override fun onTextChanged(a: CharSequence?, b: Int, c: Int, d: Int) {}; override fun afterTextChanged(e: android.text.Editable?) { refresh(false) } })
        s.add(quickRow, 2f); s.add(more, -4f, 0f, 4f); s.add(picker, -12f); s.add(go, 4f)
        go.setOnClickListener { val t = at(); val m = msg.text.toString().trim(); if (t > System.currentTimeMillis() + 30_000 && m.isNotEmpty()) { s.close(); done(m, t) } }
        load(quick[0].second()); refresh(false); s.show()
        if (draft.isEmpty()) msg.post { msg.requestFocus(); (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(msg, 0) }
    }
    fun notifOffer(turnOn: () -> Unit) {
        val ctx = Host.act; val s = Sheet(380, bottom = true); s.title("Know when Xenon is done")
        s.add(text(ctx, "A reply finished while you were away. Turn on notifications and you'll get a quiet heads-up next time.", 14.5f, Pal.MUTED, lh = 1.5f))
        val on = button(ctx, "Turn on", "primary").apply { setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f)); setOnClickListener { s.close(); turnOn() } }
        val later = button(ctx, "Not now", "text").apply { setTextColor(Pal.MUTED); setOnClickListener { s.close() } }
        s.add(on); s.add(later, -8f); s.show()
    }
    /** what is waiting to be sent, and the way to write a new one */
    fun scheduled(newOne: () -> Unit, changed: () -> Unit) {
        val ctx = Host.act; val s = Sheet(380, bottom = true); s.title("Scheduled"); val holder = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }; s.add(holder)
        val empty = text(ctx, "Nothing scheduled. Write a message now and Xenon sends it at the time you pick.", 14.5f, Pal.MUTED, lh = 1.5f)
        val add = button(ctx, "New message", "primary").apply { setPadding(ctx.px(21f), ctx.px(15f), ctx.px(21f), ctx.px(15f)); setOnClickListener { s.close(); newOne() } }
        fun fill(first: Boolean) {
            holder.removeAllViews(); val l = Schedule.all()
            if (l.isEmpty()) { holder.addView(empty, lp(MATCH, WRAP)); if (!first) Motion.fadeIn(empty); return }
            for ((k, item) in l.withIndex()) {
                val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(14f), ctx.px(10f), ctx.px(6f), ctx.px(10f)); background = box(Pal.S1, 14f, ctx, Pal.LINE) }
                val col = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                col.addView(text(ctx, Schedule.label(item.at), 14.5f, Pal.TEXT, weight = 600)); col.addView(text(ctx, item.text.replace(Regex("\\s+"), " ").take(100), 14f, Pal.MUTED, lh = 1.4f).apply { maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                row.addView(col, lp(0, WRAP, 1f)); val x = roundIcon(ctx, "trash", 40, 18, Pal.MUTED, Color.TRANSPARENT).apply { contentDescription = "Cancel this message"; setOnClickListener { isEnabled = false; Schedule.remove(ctx, item.n); changed(); Motion.leave(row) { fill(false) } } }
                row.addView(x, lp(ctx.px(40f), ctx.px(40f)).apply { leftMargin = ctx.px(6f) }); holder.addView(row, lp(MATCH, WRAP).apply { topMargin = if (holder.childCount == 0) 0 else ctx.px(8f) })
                if (first) { row.alpha = 0f; row.translationY = ctx.fdp(10f); row.animate().alpha(1f).translationY(0f).setStartDelay(90L + 40L * k).setDuration(Motion.ARRIVE).setInterpolator(Motion.CURVE).start() }
            }
        }
        s.add(add); fill(true); s.show()
    }

    // ---------------------------------------------------------------- settings: Notifications and App, added to the Settings page under the profile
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
