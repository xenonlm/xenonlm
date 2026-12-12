package com.xenonlm.app

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.text.InputFilter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** the recording waveform: 27 bars, 3 wide, 3 apart, 30 tall at most, mirrored from the centre; they breathe and follow your voice */
class WaveView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Pal.TEXT; alpha = 217 }
    private val cur = FloatArray(Recorder.BARS) { 0.12f }; var source: (() -> FloatArray)? = null
    private val frame = object : Choreographer.FrameCallback { override fun doFrame(t: Long) { step(t / 1_000_000.0); if (isAttachedToWindow) Choreographer.getInstance().postFrameCallback(this) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Choreographer.getInstance().postFrameCallback(frame) }
    private fun step(now: Double) {
        val lv = source?.invoke() ?: FloatArray(Recorder.BARS)
        for (i in cur.indices) {
            var target = Math.min(1f, Math.pow((lv.getOrElse(i) { 0f }).toDouble(), 1.1).toFloat() * 2.1f)
            target = Math.max(target, (0.08 + 0.05 * Math.sin(now / 240 + i * 0.7)).toFloat())
            cur[i] = if (target > cur[i]) cur[i] + (target - cur[i]) * 0.6f else cur[i] * 0.86f + target * 0.14f
        }
        invalidate()
    }
    override fun onDraw(c: Canvas) {
        val n = cur.size; val bw = context.fdp(3f); val gap = context.fdp(3f); val total = n * bw + (n - 1) * gap; val x0 = (width - total) / 2f; val full = context.fdp(30f)
        for (i in 0 until n) { val bh = Math.max(bw, full * cur[i].coerceAtMost(1f)); val x = x0 + i * (bw + gap); c.drawRoundRect(RectF(x, (height - bh) / 2, x + bw, (height + bh) / 2), bw / 2, bw / 2, p) }
    }
}

/** the message box: text, attachment chip, "editing" strip, tools row (+, send/mic/stop) and the recording bar. The model picker lives in the top bar. */
private const val TOOL_STROKE = 2f

class Composer(ctx: Context) : FrameLayout(ctx) {
    val input = CssEdit(ctx); val send: FrameLayout; val plus: FrameLayout; val talk: FrameLayout
    private val sendIco: Ico; private val plusIco: Ico; private val col = LinearLayout(ctx); private val attach = LinearLayout(ctx); private val editRow = LinearLayout(ctx); private val tools = LinearLayout(ctx)
    private val tray = LinearLayout(ctx); private var trayAnim: ValueAnimator? = null; private var trayDone: (() -> Unit)? = null
    val trayOpen get() = trayDone != null
    private val recBar = LinearLayout(ctx); val wave = WaveView(ctx); private val recTime = text(ctx, "0:00", 14f, Pal.MUTED); private val recLabel = text(ctx, "", 14f, Pal.MUTED); private val recDot = Dot(ctx)
    val recDone: FrameLayout; val recCancel: FrameLayout
    var onSend: () -> Unit = {}; var onMic: () -> Unit = {}; var onTalk: () -> Unit = {}; var onStop: () -> Unit = {}; var onTextChanged: () -> Unit = {}; var onEditCancel: () -> Unit = {}; var onChipRemove: () -> Unit = {}
    var recording = false; private set; private var generating = false; private var fixedH = 0; private var stroke = 0; private var tintAnim: ValueAnimator? = null; private var sendOn = false; private var micMode = false
    init {
        setPadding(ctx.px(9f), ctx.px(9f), ctx.px(9f), ctx.px(9f)); paintCard(Pal.LINE_HI)
        col.orientation = LinearLayout.VERTICAL; addView(col, LayoutParams(MATCH, WRAP))
        tray.orientation = LinearLayout.VERTICAL; tray.visibility = GONE; col.addView(tray, LinearLayout.LayoutParams(MATCH, WRAP))
        editRow.orientation = LinearLayout.HORIZONTAL; editRow.gravity = Gravity.CENTER_VERTICAL; editRow.background = box(Pal.S2, 14f, ctx); editRow.setPadding(ctx.px(12f), ctx.px(7f), ctx.px(8f), ctx.px(7f)); editRow.visibility = GONE
        editRow.addView(Ico(ctx, "edit", 16, 1.8f, Pal.MUTED), LinearLayout.LayoutParams(ctx.px(16f), ctx.px(16f)).apply { rightMargin = ctx.px(8f) })
        editRow.addView(text(ctx, "Editing message", 14f, Pal.MUTED), LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = ctx.px(8f) })
        editRow.addView(chipX { onEditCancel() }, LinearLayout.LayoutParams(ctx.px(24f), ctx.px(24f)))
        col.addView(editRow, LinearLayout.LayoutParams(MATCH, WRAP).apply { setMargins(ctx.px(2f), 0, ctx.px(2f), ctx.px(6f)) })
        attach.orientation = LinearLayout.HORIZONTAL; attach.visibility = GONE; attach.setPadding(ctx.px(2f), ctx.px(2f), ctx.px(2f), ctx.px(6f)); col.addView(attach, LinearLayout.LayoutParams(MATCH, WRAP))
        input.css(16f, 1.5f); input.placeholder("Message"); input.setHintTextColor(Pal.FAINT); input.highlightColor = Pal.SEL
        input.setPadding(ctx.px(10f), ctx.px(8f), ctx.px(10f), ctx.px(4f)); input.maxHeight = ctx.px(220f); input.minHeight = ctx.px(36f); input.gravity = Gravity.TOP
        input.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI; input.filters = arrayOf(InputFilter.LengthFilter(8000)); input.isVerticalScrollBarEnabled = false
        input.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(s: android.text.Editable?) { onTextChanged() } })
        input.setOnFocusChangeListener { _, f -> tintTo(if (f) Pal.FAINT else Pal.LINE_HI) }
        col.addView(input, LinearLayout.LayoutParams(MATCH, WRAP))
        tools.orientation = LinearLayout.HORIZONTAL; tools.gravity = Gravity.CENTER_VERTICAL; tools.setPadding(0, ctx.px(4f), 0, 0); col.addView(tools, LinearLayout.LayoutParams(MATCH, WRAP))
        // every button in the box is the same tool: a 36 S1 circle, a 20 icon in the text colour, 2.0 strokes
        plus = tool(ctx, "plus", "Add"); plusIco = plus.tag as Ico; tools.addView(plus, LinearLayout.LayoutParams(ctx.px(36f), ctx.px(36f)))
        tools.addView(View(ctx), LinearLayout.LayoutParams(0, 1, 1f))
        talk = tool(ctx, "wave", "Live talk"); talk.setOnClickListener { onTalk() }; tools.addView(talk, LinearLayout.LayoutParams(ctx.px(36f), ctx.px(36f)).apply { rightMargin = ctx.px(8f) })
        send = FrameLayout(ctx); sendIco = Ico(ctx, "up", 20, TOOL_STROKE, Pal.TEXT); send.addView(sendIco, LayoutParams(WRAP, WRAP, Gravity.CENTER)); send.background = box(Pal.S1, 999f, ctx); send.isClickable = true; send.pressFx(); send.alpha = 0.18f
        send.setOnClickListener { if (generating) onStop() else if (micMode) onMic() else onSend() }; tools.addView(send, LinearLayout.LayoutParams(ctx.px(36f), ctx.px(36f)))
        // recording bar: 40 tall (36 + 2 padding), 10 between items
        recBar.orientation = LinearLayout.HORIZONTAL; recBar.gravity = Gravity.CENTER_VERTICAL; recBar.visibility = GONE; recBar.setPadding(ctx.px(2f), ctx.px(2f), ctx.px(2f), ctx.px(2f))
        recCancel = tool(ctx, "x", "Cancel"); recBar.addView(recCancel, LinearLayout.LayoutParams(ctx.px(36f), ctx.px(36f)))
        val mid = FrameLayout(ctx); mid.addView(wave, LayoutParams(MATCH, ctx.px(36f), Gravity.CENTER)); val busy = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        busy.addView(recDot, LinearLayout.LayoutParams(ctx.px(8f), ctx.px(8f)).apply { rightMargin = ctx.px(10f) }); busy.addView(recLabel); busy.visibility = GONE; busy.tag = "busy"; mid.addView(busy, LayoutParams(MATCH, MATCH, Gravity.CENTER)); mid.tag = "mid"
        recBar.addView(mid, LinearLayout.LayoutParams(0, ctx.px(36f), 1f).apply { setMargins(ctx.px(10f), 0, ctx.px(10f), 0) })
        recTime.minWidth = ctx.px(34f); recTime.gravity = Gravity.END; recBar.addView(recTime, LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = ctx.px(10f) })
        recDone = tool(ctx, "check", "Done")
        recBar.addView(recDone, LinearLayout.LayoutParams(ctx.px(36f), ctx.px(36f))); addView(recBar, LayoutParams(MATCH, WRAP, Gravity.TOP))
    }
    private fun chipX(tap: () -> Unit): FrameLayout { val c = Host.act; val f = FrameLayout(c); f.addView(Ico(c, "x", 13, 2.4f, Pal.MUTED), LayoutParams(c.px(13f), c.px(13f), Gravity.CENTER)); f.background = box(Pal.S3, 999f, c); f.isClickable = true; f.pressFx(); f.setOnClickListener { tap() }; return f }
    /** the page's colour inside and a 1px border that turns stronger while you type (Change, 120ms) */
    private fun paintCard(c: Int) { stroke = c; background = box(Pal.BG, 22f, context, c) }
    private fun tintTo(to: Int) { tintAnim?.cancel(); val from = stroke; val ev = ArgbEvaluator()
        tintAnim = ValueAnimator.ofFloat(0f, 1f).apply { duration = Motion.CHANGE; interpolator = Motion.CURVE; addUpdateListener { paintCard(ev.evaluate(it.animatedValue as Float, from, to) as Int) }; start() } }

    private fun tool(c: Context, icon: String, label: String): FrameLayout = roundIcon(c, icon, 36, 20, Pal.TEXT, Color.TRANSPARENT, Pal.S1, TOOL_STROKE).apply { contentDescription = label }
    fun openTray(items: List<MenuItem>, onClose: () -> Unit) {
        if (trayOpen) return closeTray()
        trayAnim?.cancel(); tray.removeAllViews(); trayDone = onClose; Back.push(trayBack)
        for (it in items) tray.addView(menuRow(context, it) { closeTray() }, LinearLayout.LayoutParams(MATCH, WRAP))
        tray.addView(View(context).apply { setBackgroundColor(Pal.LINE) }, LinearLayout.LayoutParams(MATCH, context.px(1f)).apply { setMargins(context.px(8f), context.px(4f), context.px(8f), context.px(6f)) })
        tray.measure(MeasureSpec.makeMeasureSpec(Math.max(1, col.width), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val full = tray.measuredHeight; tray.layoutParams.height = 0; tray.alpha = 0f; tray.visibility = VISIBLE; tray.requestLayout()
        trayAnim = ValueAnimator.ofFloat(0f, 1f).apply { duration = Motion.MOVE; interpolator = Motion.CURVE
            addUpdateListener { v -> val f = v.animatedValue as Float; tray.layoutParams.height = (full * f).toInt(); tray.alpha = f; tray.requestLayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { if (trayDone != null) { tray.layoutParams.height = WRAP; tray.requestLayout() } } })
            start() }
    }
    private val trayBack: () -> Unit = { closeTray() }
    fun closeTray() {
        val done = trayDone ?: return; trayDone = null; Back.remove(trayBack); trayAnim?.cancel(); done()
        val from = tray.height
        trayAnim = ValueAnimator.ofFloat(1f, 0f).apply { duration = Motion.CHANGE; interpolator = Motion.CURVE
            addUpdateListener { v -> val f = v.animatedValue as Float; tray.layoutParams.height = (from * f).toInt(); tray.alpha = f; tray.requestLayout() }
            addListener(object : android.animation.AnimatorListenerAdapter() { override fun onAnimationEnd(x: android.animation.Animator) { if (trayDone == null) { tray.visibility = GONE; tray.removeAllViews(); tray.layoutParams.height = WRAP } } })
            start() }
    }
    /** the "+" button sits one step lighter (S2) while its menu is open */
    fun plusOpen(open: Boolean) { plus.background = box(if (open) Pal.S2 else Pal.S1, 999f, context) }
    /** the send button is also the microphone: with nothing typed or attached it shows a mic and starts dictation, once there is something to send it turns into the arrow */
    fun setSendEnabled(on: Boolean) {
        val was = sendOn; val wasMic = micMode; sendOn = on || generating
        micMode = !sendOn && !generating && attach.visibility == GONE && editRow.visibility == GONE && !recording
        send.isEnabled = sendOn || micMode; send.animate().alpha(if (sendOn || micMode) 1f else 0.18f).setDuration(Motion.CHANGE).setInterpolator(Motion.CURVE).start()
        if (!generating && (micMode != wasMic || (sendOn && !was))) {
            sendIco.setIcon(if (micMode) "mic" else "up")
        }
        talk.visibility = if (micMode) VISIBLE else GONE; send.contentDescription = if (generating) "Stop" else if (micMode) "Dictate" else "Send"
    }
    fun setGenerating(g: Boolean) {
        if (generating == g) return; generating = g; if (g) micMode = false
        sendIco.setIcon(if (g) "stop" else "up"); sendIco.fillMode(g); sendIco.resize(if (g) 14 else 20); if (g) talk.visibility = GONE
    }
    fun showEdit(on: Boolean) { val was = editRow.visibility == VISIBLE; editRow.visibility = if (on) VISIBLE else GONE; if (on && !was) Motion.fadeIn(editRow) }        // fade only: sliding it would move the text under your finger
    fun showChip(name: String, sub: String, bad: Boolean = false) {
        attach.removeAllViews(); val chip = FileChip(context, name, sub, bad); chip.maxChipWidth(context.resources.displayMetrics.widthPixels - context.px(60f))
        attach.addView(chip, LinearLayout.LayoutParams(WRAP, WRAP)); val x = chipX { onChipRemove() }
        chip.addView(x, LinearLayout.LayoutParams(context.px(24f), context.px(24f)).apply { leftMargin = context.px(8f); rightMargin = -context.px(4f) })
        if (attach.visibility != VISIBLE) { attach.visibility = VISIBLE; Motion.fadeIn(attach) }
    }
    fun clearChip() { attach.removeAllViews(); attach.visibility = GONE }
    fun setText(s: String) { input.setText(s); input.setSelection(input.text.length) }
    fun text(): String = input.text.toString()

    // recording: the box keeps its height, the bar sits at the top (like the page)
    fun showRecording(on: Boolean) {
        recording = on
        if (on) { fixedH = height; col.visibility = INVISIBLE; recBar.visibility = VISIBLE; Motion.arrive(recBar); setBusy(false); recTime.text = "0:00"; layoutParams.height = fixedH; requestLayout() }
        else { recBar.visibility = GONE; col.visibility = VISIBLE; layoutParams.height = WRAP; requestLayout(); onTextChanged() }
    }
    fun setBusy(b: Boolean, label: String = "") { val mid = recBar.findViewWithTag<FrameLayout>("mid"); wave.visibility = if (b) INVISIBLE else VISIBLE; recTime.visibility = if (b) GONE else VISIBLE; mid.findViewWithTag<View>("busy").visibility = if (b) VISIBLE else GONE; recLabel.text = label; recDone.isEnabled = !b; recDone.alpha = if (b) 0.25f else 1f }
    fun setTime(sec: Int) { recTime.text = "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}" }
}
