package com.xenonlm.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View

/** A small SVG path reader, so every icon is the website's own icon (same shapes, same stroke), drawn crisp at any size. Arcs use x-axis rotation 0, which is all the icon set needs. */
object SvgPath {
    private val TOKEN = Regex("[a-zA-Z]|-?(?:\\d+\\.?\\d*|\\.\\d+)(?:[eE][-+]?\\d+)?")

    fun parse(d: String): Path {
        val t = TOKEN.findAll(d).map { it.value }.toList(); var i = 0
        val p = Path(); var cx = 0f; var cy = 0f; var sx = 0f; var sy = 0f; var lcx = 0f; var lcy = 0f; var cmd = ' '; var prev = ' '
        fun n() = t[i++].toFloat()
        fun isCmd(s: String) = s.length == 1 && s[0].isLetter()
        while (i < t.size) {
            if (isCmd(t[i])) cmd = t[i++][0]
            val rel = cmd.isLowerCase()
            when (cmd.uppercaseChar()) {
                'M' -> { var x = n(); var y = n(); if (rel) { x += cx; y += cy }; p.moveTo(x, y); cx = x; cy = y; sx = x; sy = y; cmd = if (rel) 'l' else 'L' }
                'L' -> { var x = n(); var y = n(); if (rel) { x += cx; y += cy }; p.lineTo(x, y); cx = x; cy = y }
                'H' -> { var x = n(); if (rel) x += cx; p.lineTo(x, cy); cx = x }
                'V' -> { var y = n(); if (rel) y += cy; p.lineTo(cx, y); cy = y }
                'C' -> {
                    var x1 = n(); var y1 = n(); var x2 = n(); var y2 = n(); var x = n(); var y = n()
                    if (rel) { x1 += cx; y1 += cy; x2 += cx; y2 += cy; x += cx; y += cy }
                    p.cubicTo(x1, y1, x2, y2, x, y); lcx = x2; lcy = y2; cx = x; cy = y
                }
                'S' -> {
                    var x2 = n(); var y2 = n(); var x = n(); var y = n()
                    if (rel) { x2 += cx; y2 += cy; x += cx; y += cy }
                    val x1 = if (prev == 'C' || prev == 'S') 2 * cx - lcx else cx; val y1 = if (prev == 'C' || prev == 'S') 2 * cy - lcy else cy
                    p.cubicTo(x1, y1, x2, y2, x, y); lcx = x2; lcy = y2; cx = x; cy = y
                }
                'A' -> {
                    val rx = n(); val ry = n(); n(); val fa = n() != 0f; val fs = n() != 0f; var x = n(); var y = n()
                    if (rel) { x += cx; y += cy }
                    arc(p, cx, cy, rx, ry, fa, fs, x, y); cx = x; cy = y
                }
                'Z' -> { p.close(); cx = sx; cy = sy }
                else -> return p
            }
            prev = cmd.uppercaseChar()
        }
        return p
    }

    private fun arc(p: Path, x0: Float, y0: Float, rx0: Float, ry0: Float, fa: Boolean, fs: Boolean, x: Float, y: Float) {
        if (rx0 == 0f || ry0 == 0f || (x0 == x && y0 == y)) { p.lineTo(x, y); return }
        var rx = Math.abs(rx0.toDouble()); var ry = Math.abs(ry0.toDouble())
        val x1 = (x0 - x) / 2.0; val y1 = (y0 - y) / 2.0
        val lam = x1 * x1 / (rx * rx) + y1 * y1 / (ry * ry)
        if (lam > 1) { val s = Math.sqrt(lam); rx *= s; ry *= s }
        val num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1
        val den = rx * rx * y1 * y1 + ry * ry * x1 * x1
        var coef = Math.sqrt(Math.max(0.0, num / den)); if (fa == fs) coef = -coef
        val cxp = coef * rx * y1 / ry; val cyp = -coef * ry * x1 / rx
        val cx = cxp + (x0 + x) / 2.0; val cy = cyp + (y0 + y) / 2.0
        val t1 = Math.atan2((y1 - cyp) / ry, (x1 - cxp) / rx); val t2 = Math.atan2((-y1 - cyp) / ry, (-x1 - cxp) / rx)
        var dt = t2 - t1
        if (!fs && dt > 0) dt -= 2 * Math.PI else if (fs && dt < 0) dt += 2 * Math.PI
        p.arcTo(RectF((cx - rx).toFloat(), (cy - ry).toFloat(), (cx + rx).toFloat(), (cy + ry).toFloat()), Math.toDegrees(t1).toFloat(), Math.toDegrees(dt).toFloat())
    }
}

/** the website's icon sprite, one entry per icon: path data, circles (c), rounded rects (r) */
object Icons {
    private val src: Map<String, String> = mapOf(
        "menu" to "p:M4 7h16M4 12h10M4 17h16",
        "compose" to "p:M20 12a8 8 0 0 1-11.6 7.1L4 20l1-4.1A8 8 0 1 1 20 12Z|p:M12 8.5v7M8.5 12h7",
        "globe" to "c:12,12,9|p:M3 12h18M12 3c2.6 2.8 3.9 5.8 3.9 9s-1.3 6.2-3.9 9c-2.6-2.8-3.9-5.8-3.9-9S9.4 5.8 12 3z",
        "shield" to "p:M12 3l7 3v5c0 4.6-3 8.4-7 10-4-1.6-7-5.4-7-10V6l7-3z|p:M9.2 12.2l2 2 3.6-3.8",
        "link" to "p:M10 14a4 4 0 0 0 5.7 0l3-3a4 4 0 0 0-5.7-5.7l-1 1M14 10a4 4 0 0 0-5.7 0l-3 3a4 4 0 0 0 5.7 5.7l1-1",
        "plus" to "p:M12 5v14M5 12h14",
        "up" to "p:M12 19V5M6 11l6-6 6 6",
        "stop" to "r:7,7,10,10,2",
        "chev" to "p:M7 10l5 5 5-5",
        "back" to "p:M19 12H5M11 6l-6 6 6 6",
        "wave" to "p:M4 10.5v3M8 7v10M12 4v16M16 8v8M20 10.5v3",
        "check" to "p:M5 12.5l4.5 4.5L19 7.5",
        "sliders" to "p:M4 7h10M18 7h2M4 17h4M12 17h8|c:16,7,2|c:10,17,2",
        "copy" to "r:9,9,11,11,2.5|p:M15 9V6.5A2.5 2.5 0 0 0 12.5 4h-6A2.5 2.5 0 0 0 4 6.5v6A2.5 2.5 0 0 0 6.5 15H9",
        "redo" to "p:M20 11a8 8 0 1 0-2.3 5.7|p:M20 4v7h-7",
        "edit" to "p:M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4Z",
        "dots" to "c:6,12,1.2|c:12,12,1.2|c:18,12,1.2",
        "x" to "p:M6 6l12 12M18 6L6 18",
        "trash" to "p:M4 7h16M9 7V4.5h6V7M6.5 7l1 13h9l1-13",
        "download" to "p:M12 4v11|p:M7 10l5 5 5-5|p:M5 20h14",
        "file" to "p:M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8Z|p:M14 3v5h5M9 13h6M9 17h4",
        "camera" to "p:M4 8.5A2.5 2.5 0 0 1 6.5 6H8l1.5-2h5L16 6h1.5A2.5 2.5 0 0 1 20 8.5v8a2.5 2.5 0 0 1-2.5 2.5h-11A2.5 2.5 0 0 1 4 16.5Z|c:12,12.5,3.5",
        "out" to "p:M15 4h3a2 2 0 0 1 2 2v12a2 2 0 0 1-2 2h-3M10 16l-4-4 4-4M6 12h10",
        "eye" to "p:M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12Z|c:12,12,3",
        "eye-off" to "p:M3 3l18 18M10.6 5.7A9.5 9.5 0 0 1 12 5.5C18 5.5 21.5 12 21.5 12a17 17 0 0 1-3 3.9M6.2 6.8A16.5 16.5 0 0 0 2.5 12S6 18.5 12 18.5c1.5 0 2.8-.4 4-1M9.9 9.9a3 3 0 0 0 4.2 4.2",
        "mic" to "r:9,3,6,11,3|p:M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M8.5 21h7",
        "mic-off" to "r:9,3,6,11,3|p:M5.5 11.5a6.5 6.5 0 0 0 13 0M12 18v3M8.5 21h7M4 4l16 16",
        "speaker" to "p:M4 9.5h3.5L12 6v12l-4.5-3.5H4Z|p:M15.5 9a4 4 0 0 1 0 6M18 6.5a7.5 7.5 0 0 1 0 11",
        "thumb-up" to "p:M7 11v9H4a1 1 0 0 1-1-1v-7a1 1 0 0 1 1-1Z|p:M7 11l3.5-7.2a1.8 1.8 0 0 1 3.3 1.5L13 9h5.6a2 2 0 0 1 2 2.4l-1.3 6.2A2 2 0 0 1 17.3 19H7",
        "thumb-down" to "p:M7 13V4H4a1 1 0 0 0-1 1v7a1 1 0 0 0 1 1Z|p:M7 13l3.5 7.2a1.8 1.8 0 0 0 3.3-1.5L13 15h5.6a2 2 0 0 0 2-2.4l-1.3-6.2A2 2 0 0 0 17.3 5H7",
        "chev-right" to "p:M10 7l5 5-5 5",
        "clock" to "c:12,12,8.5|p:M12 7.5V12l3 2",
        "calendar" to "r:3,5,18,16,3|p:M3 10h18M8 3v4M16 3v4",
        "cmd-rename" to "p:M4 8h9M4 12h6M4 16h9|p:M18 5v14M16 5h4M16 19h4",
        "cmd-export" to "p:M12 3v11M8 10l4 4 4-4|p:M5 15v4.5h14V15",
        "cmd-clear" to "p:M4 20h16|p:M7.5 16.5l-2-2a1.5 1.5 0 0 1 0-2.1l7.4-7.4a1.5 1.5 0 0 1 2.1 0l3.6 3.6a1.5 1.5 0 0 1 0 2.1L12.5 16.5z|p:M9.5 8.5l6 6",
        "cmd-temp" to "p:M10 13.5V5a2 2 0 0 1 4 0v8.5a4 4 0 1 1-4 0z|p:M12 9v7|p:M17 6h2M17 9.5h2",
        "cmd-calc" to "r:5,3,14,18,2.5|p:M8.5 7.5h7|p:M8.5 12h.01M12 12h.01M15.5 12h.01M8.5 16h.01M12 16h.01M15.5 16h.01",
        "search" to "c:11,11,6.5|p:M16 16l4.5 4.5",
        "gear" to "c:12,12,3|c:12,12,6.6|p:M12 3v2.4M12 18.6V21M3 12h2.4M18.6 12H21M5.6 5.6l1.7 1.7M16.7 16.7l1.7 1.7M5.6 18.4l1.7-1.7M16.7 7.3l1.7-1.7",
        "user" to "c:12,8.5,3.5|p:M5 19.5c1.3-3.3 4-5 7-5s5.7 1.7 7 5"
    )
    private val cache = HashMap<String, Path>()
    fun path(name: String): Path = cache.getOrPut(name) {
        val out = Path()
        for (part in (src[name] ?: "").split("|")) {
            val kind = part.substringBefore(":"); val body = part.substringAfter(":")
            when (kind) {
                "p" -> out.addPath(SvgPath.parse(body))
                "c" -> { val v = body.split(",").map { it.toFloat() }; out.addCircle(v[0], v[1], v[2], Path.Direction.CW) }
                "r" -> { val v = body.split(",").map { it.toFloat() }; out.addRoundRect(RectF(v[0], v[1], v[0] + v[2], v[1] + v[3]), v[4], v[4], Path.Direction.CW) }
            }
        }
        out
    }
}

/** an icon at a given size, with the website's stroke (1.8 in a 24-unit box) */
class Ico(ctx: Context, private var name: String, sizeDp: Int = 20, private val stroke: Float = 1.8f, color: Int = Pal.MUTED, filled: Boolean = false) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = if (filled) Paint.Style.FILL else Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = stroke; this.color = color }
    /** the stop square is filled with no outline, like the website's `.send.stop svg rect` */
    fun fillMode(on: Boolean) { paint.style = if (on) Paint.Style.FILL else Paint.Style.STROKE; invalidate() }
    private var px = ctx.px(sizeDp.toFloat())
    fun resize(dp: Int) { px = context.px(dp.toFloat()); requestLayout() }
    var tint: Int get() = paint.color; set(v) { paint.color = v; invalidate() }
    fun setIcon(n: String) { name = n; invalidate() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(px, px)
    override fun onDraw(c: Canvas) { val s = width / 24f; c.save(); c.scale(s, s); c.drawPath(Icons.path(name), paint); c.restore() }
}
