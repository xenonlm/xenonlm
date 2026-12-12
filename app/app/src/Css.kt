package com.xenonlm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Editable
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextWatcher
import android.text.style.LineHeightSpan
import android.util.TypedValue
import android.widget.EditText
import android.widget.TextView

/**
 * CSS line-height, reproduced. A browser centres the glyphs in each line box (half of the extra goes above, half below)
 * and keeps fractional heights (24.8px). TextView adds the extra below and uses whole pixels. This span fixes both:
 * every line's top is round(n * lineHeight), so even 40 lines never drift, and the text sits where the website puts it.
 */
class CssLH(private val h: Float) : LineHeightSpan {
    override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
        val i = Math.round((v - spanstartv) / h)                         // which line this is (its top so far is round(i * h))
        val height = Math.round((i + 1) * h) - Math.round(i * h)
        val extra = height - (fm.descent - fm.ascent)
        val up = extra / 2
        fm.ascent -= up; fm.top = fm.ascent
        fm.descent += extra - up; fm.bottom = fm.descent
    }
}

fun applyWeight(t: TextView, w: Int) {
    t.typeface = when { w >= 600 -> Typeface.create(Typeface.DEFAULT, Typeface.BOLD); w >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL); else -> Typeface.DEFAULT }
}

/** a TextView that lays out like the website: font size in CSS px (= dp), line height as a multiple of it, letter spacing in px */
open class CssText(ctx: Context) : TextView(ctx) {
    var lhPx = 0f
    init { includeFontPadding = false }
    fun css(sizeDp: Float, lhMult: Float = 1.55f, weight: Int = 400, color: Int = Pal.TEXT, spacingPx: Float = 0f): CssText {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp); lhPx = sizeDp * lhMult * resources.displayMetrics.density; applyWeight(this, weight); setTextColor(color)
        if (spacingPx != 0f) letterSpacing = spacingPx / sizeDp
        return this
    }
    fun lhAbs(sizeDp: Float, lineDp: Float) { setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp); lhPx = lineDp * resources.displayMetrics.density }
    override fun setText(text: CharSequence?, type: BufferType?) {
        val t = text ?: ""
        if (lhPx <= 0f) return super.setText(t, type)
        val sp: Spannable = if (t is Spannable) t else SpannableString(t)
        for (o in sp.getSpans(0, sp.length, CssLH::class.java)) sp.removeSpan(o)
        sp.setSpan(CssLH(lhPx), 0, sp.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
        super.setText(sp, BufferType.SPANNABLE)
    }
    /** height of n lines in px, as the website computes it */
    fun lines(n: Int) = Math.round(n * lhPx)
}

/** an input that lays out like the website's: same line height on what you type, and a placeholder drawn with the same metrics */
class CssEdit(ctx: Context) : EditText(ctx) {
    var oneLine = false
    private var lhPx = 0f; private var hintText: CharSequence? = null; private var hintColor = Pal.FAINT; private var hintLayout: StaticLayout? = null; private var hintW = -1
    init { includeFontPadding = false; background = null }
    fun css(sizeDp: Float, lhMult: Float, color: Int = Pal.TEXT): CssEdit { setTextSize(TypedValue.COMPLEX_UNIT_DIP, sizeDp); lhPx = sizeDp * lhMult * resources.displayMetrics.density; setTextColor(color); fix(); hintLayout = null; return this }
    fun placeholder(t: CharSequence?, color: Int = Pal.FAINT) { hintText = t; hintColor = color; hintLayout = null; invalidate() }
    private fun fix() { val e = text ?: return; if (lhPx <= 0f) return; for (o in e.getSpans(0, e.length, CssLH::class.java)) e.removeSpan(o); e.setSpan(CssLH(lhPx), 0, e.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE) }
    override fun onTextChanged(text: CharSequence?, start: Int, lengthBefore: Int, lengthAfter: Int) { super.onTextChanged(text, start, lengthBefore, lengthAfter); if (lhPx > 0f && text is Spannable && text.getSpans(0, text.length, CssLH::class.java).isEmpty()) text.setSpan(CssLH(lhPx), 0, text.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE) }
    /** the line height goes on together with the text, so the first layout already has it (adding it afterwards re-lays the text out and the letters jump) */
    override fun setText(text: CharSequence?, type: BufferType?) {
        if (lhPx <= 0f) return super.setText(text, type)
        val sp = android.text.SpannableStringBuilder(text ?: ""); for (o in sp.getSpans(0, sp.length, CssLH::class.java)) sp.removeSpan(o)
        sp.setSpan(CssLH(lhPx), 0, sp.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE); super.setText(sp, BufferType.EDITABLE)
    }
    fun linePx() = Math.round(lhPx)
    /** a single-line input is always padding + one CSS line tall, empty or not, so the first letter never makes the box grow */
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        if (oneLine && lhPx > 0f && MeasureSpec.getMode(h) != MeasureSpec.EXACTLY) setMeasuredDimension(measuredWidth, paddingTop + paddingBottom + Math.round(lhPx))
    }
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val h = hintText ?: return; if ((text?.length ?: 0) > 0) return
        val w = width - compoundPaddingLeft - compoundPaddingRight; if (w <= 0) return
        if (hintLayout == null || hintW != w) {
            val p = TextPaint(paint); p.color = hintColor; val s = SpannableString(h); if (lhPx > 0f) s.setSpan(CssLH(lhPx), 0, s.length, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
            hintLayout = StaticLayout.Builder.obtain(s, 0, s.length, p, w).setIncludePad(false).setAlignment(Layout.Alignment.ALIGN_NORMAL).build(); hintW = w
        }
        c.save(); c.translate((compoundPaddingLeft + scrollX).toFloat(), extendedPaddingTop.toFloat()); hintLayout!!.draw(c); c.restore()
    }
}

/** dp (CSS px) to whole pixels, rounded the way the browser snaps its boxes */
fun Context.px(dp: Float): Int = Math.round(dp * resources.displayMetrics.density)
