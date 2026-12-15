package com.xenonlm.app

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.TextView

object Rich {
    fun of(t: String): CharSequence {
        val runs = Conf.rich(t); if (runs.size == 1 && !runs[0].bold && !runs[0].italic && runs[0].url.isEmpty()) return runs[0].text
        val sb = SpannableStringBuilder()
        for (r in runs) {
            val s = sb.length; sb.append(r.text); val e = sb.length
            if (r.bold) sb.setSpan(StyleSpan(Typeface.BOLD), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (r.italic) sb.setSpan(StyleSpan(Typeface.ITALIC), s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (r.url.isNotEmpty()) { val u = r.url; sb.setSpan(object : ClickableSpan() {
                override fun onClick(w: View) { if (Conf.safeUrl(u)) (Host.act as? Platform)?.openUrl(u) }
                override fun updateDrawState(ds: TextPaint) { ds.isUnderlineText = true }
            }, s, e, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
        }
        return sb
    }
    fun set(v: TextView, t: String) {
        val c = of(t); v.text = c
        v.movementMethod = if (c is Spanned && c.getSpans(0, c.length, ClickableSpan::class.java).isNotEmpty()) android.text.method.LinkMovementMethod.getInstance() else null
    }
}
