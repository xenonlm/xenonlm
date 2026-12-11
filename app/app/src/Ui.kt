package com.xenonlm.app

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.view.WindowInsetsController
import android.view.WindowManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View

/** The same colours as the website. Light unless the Appearance setting says Dark, or Device (then the phone decides). Each activity calls init() before it builds views. */
object Pal {
    const val LIGHT = "light"; const val DARK = "dark"; const val DEVICE = "device"
    var dark = false; private set
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("xenon_prefs", Context.MODE_PRIVATE)
    fun night(ctx: Context) = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
    /** the Appearance setting; anything unknown reads as Light */
    fun choice(ctx: Context): String = prefs(ctx).getString("theme", null).takeIf { it == DARK || it == DEVICE } ?: LIGHT
    fun want(ctx: Context) = when (choice(ctx)) { DARK -> true; DEVICE -> night(ctx); else -> false }
    fun init(ctx: Context) { tellSystem(ctx); dark = want(ctx) }
    fun choose(ctx: Context, v: String) { prefs(ctx).edit().putString("theme", if (v == DARK || v == DEVICE) v else LIGHT).apply(); tellSystem(ctx) }
    /** Android 12+: hand the choice to the system as well, so the launch screen opens in the same colours (Device clears the override). Only when it changed. */
    private fun tellSystem(ctx: Context) {
        if (Build.VERSION.SDK_INT < 31) return
        val c = choice(ctx); val p = prefs(ctx); if (p.getString("themeSys", null) == c) return
        try {
            (ctx.getSystemService(Context.UI_MODE_SERVICE) as android.app.UiModeManager).setApplicationNightMode(when (c) { DARK -> android.app.UiModeManager.MODE_NIGHT_YES; DEVICE -> android.app.UiModeManager.MODE_NIGHT_AUTO; else -> android.app.UiModeManager.MODE_NIGHT_NO })
            p.edit().putString("themeSys", c).apply()
        } catch (_: Throwable) { }
    }
    private fun c(light: Long, dark: Long): Int = (if (this.dark) dark else light).toInt()
    val BG get() = c(0xFFFFFFFF, 0xFF18181B)
    val RAISE get() = c(0xFFF8F8F9, 0xFF121214)          // sidebar, code blocks
    val S1 get() = c(0xFFF4F4F5, 0xFF1F1F23)
    val S2 get() = c(0xFFECECEF, 0xFF27272A)
    val S3 get() = c(0xFFE4E4E7, 0xFF34343A)
    val LINE get() = c(0xFFE4E4E7, 0xFF2A2A2F)
    val LINE_HI get() = c(0xFFD4D4D8, 0xFF3F3F46)
    val TEXT get() = c(0xFF18181B, 0xFFFAFAFA)
    val TEXT_PRESS get() = c(0xFF3F3F46, 0xFFD4D4D8)     // a primary button while held
    val MUTED get() = c(0xFF52525B, 0xFFA1A1AA)
    val FAINT get() = c(0xFF6B6B74, 0xFF8B8B93)
    val DANGER get() = c(0xFFDC2626, 0xFFF87171)
    val INK get() = c(0xFFFFFFFF, 0xFF18181B)            // text on a TEXT-coloured fill
    val SCRIM get() = c(0x52000000, 0x99000000)
    val SEL get() = c(0xFFD4D4D8, 0xFF3F3F46)            // selected text
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun roundedBg(color: Int, radiusPx: Float): GradientDrawable {
    val d = GradientDrawable()
    d.setColor(color)
    d.cornerRadius = radiusPx
    return d
}

/** rounded background that changes while pressed: at once going in, over 120ms coming back (Change) */
fun pressableBg(color: Int, pressed: Int, radiusPx: Float): StateListDrawable {
    val s = StateListDrawable(); s.setExitFadeDuration(Motion.CHANGE.toInt())
    s.addState(intArrayOf(android.R.attr.state_pressed), roundedBg(pressed, radiusPx))
    s.addState(intArrayOf(), roundedBg(color, radiusPx))
    return s
}

/** small line icons drawn in code (no image files) */
class Glyph(ctx: Context, private val kind: Int, private val tint: Int = Pal.MUTED) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        p.style = Paint.Style.STROKE
        p.strokeCap = Paint.Cap.ROUND
        p.strokeJoin = Paint.Join.ROUND
        p.strokeWidth = 1.8f
        p.color = tint
    }

    override fun onDraw(c: Canvas) {
        val s = width / 24f
        c.save()
        c.scale(s, s)
        when (kind) {
            BACK -> {
                val path = Path(); path.moveTo(15f, 5f); path.lineTo(8f, 12f); path.lineTo(15f, 19f); c.drawPath(path, p)
            }
            SEARCH -> {
                c.drawCircle(11f, 11f, 6.5f, p); c.drawLine(16f, 16f, 20f, 20f, p)
            }
            CLEAR -> {
                c.drawLine(6f, 6f, 18f, 18f, p); c.drawLine(18f, 6f, 6f, 18f, p)
            }
            FOLDER -> {
                c.drawRoundRect(RectF(3f, 7f, 21f, 19f), 2.5f, 2.5f, p)
                val t = Path(); t.moveTo(3f, 9f); t.lineTo(3f, 6.5f); t.quadTo(3f, 5f, 4.5f, 5f); t.lineTo(9f, 5f); t.lineTo(11f, 7f); c.drawPath(t, p)
            }
            FILE -> {
                val f = Path()
                f.moveTo(6f, 3.5f); f.lineTo(14f, 3.5f); f.lineTo(19f, 8.5f); f.lineTo(19f, 20.5f); f.lineTo(6f, 20.5f); f.close(); c.drawPath(f, p)
                val fold = Path(); fold.moveTo(14f, 3.5f); fold.lineTo(14f, 8.5f); fold.lineTo(19f, 8.5f); c.drawPath(fold, p)
                c.drawLine(9f, 13f, 16f, 13f, p); c.drawLine(9f, 17f, 14f, 17f, p)
            }
            AUDIO -> {                                           // two joined notes
                val fill = Paint(p); fill.style = Paint.Style.FILL
                c.drawCircle(7.5f, 17.5f, 2.6f, fill); c.drawCircle(16.5f, 15.5f, 2.6f, fill)
                c.drawLine(10.1f, 17.5f, 10.1f, 6.2f, p); c.drawLine(19.1f, 15.5f, 19.1f, 4.2f, p)
                val beam = Paint(p); beam.strokeWidth = 2.8f
                c.drawLine(10.1f, 6.4f, 19.1f, 4.4f, beam)
            }
            TABLE -> {
                c.drawRoundRect(RectF(4f, 5f, 20f, 19f), 2.2f, 2.2f, p)
                c.drawLine(4f, 10f, 20f, 10f, p); c.drawLine(4f, 14.5f, 20f, 14.5f, p); c.drawLine(10f, 5f, 10f, 19f, p)
            }
            CODE -> {
                val l = Path(); l.moveTo(9f, 8f); l.lineTo(5f, 12f); l.lineTo(9f, 16f); c.drawPath(l, p)
                val r = Path(); r.moveTo(15f, 8f); r.lineTo(19f, 12f); r.lineTo(15f, 16f); c.drawPath(r, p)
                c.drawLine(13f, 6f, 11f, 18f, p)
            }
            SUBS -> {
                c.drawRoundRect(RectF(3f, 6f, 21f, 18f), 2.6f, 2.6f, p)
                c.drawLine(6.5f, 11f, 10f, 11f, p); c.drawLine(12f, 11f, 17.5f, 11f, p); c.drawLine(6.5f, 14.5f, 13f, 14.5f, p)
            }
            GEAR -> {
                c.drawCircle(12f, 12f, 3f, p)
                for (i in 0 until 8) {
                    c.save(); c.rotate(i * 45f, 12f, 12f); c.drawLine(12f, 3f, 12f, 5.5f, p); c.restore()
                }
                c.drawCircle(12f, 12f, 6.6f, p)
            }
        }
        c.restore()
    }

    companion object {
        const val BACK = 0
        const val SEARCH = 1
        const val CLEAR = 2
        const val FOLDER = 3
        const val FILE = 4
        const val GEAR = 5
        const val AUDIO = 6
        const val TABLE = 7
        const val CODE = 8
        const val SUBS = 9
    }
}

/** Draw edge to edge (behind the status bar, camera cut-out and gesture bar). Each step is guarded so one unsupported call can never stop the app. */
fun Activity.edgeToEdgeWindow() {
    if (Build.VERSION.SDK_INT >= 30) {
        try { window.setDecorFitsSystemWindows(false) } catch (t: Throwable) { }
        try { window.statusBarColor = Color.TRANSPARENT; window.navigationBarColor = Color.TRANSPARENT } catch (t: Throwable) { }
        try { window.isNavigationBarContrastEnforced = false } catch (t: Throwable) { }
        try { window.isStatusBarContrastEnforced = false } catch (t: Throwable) { }
        try {
            val lp = window.attributes
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            window.attributes = lp
        } catch (t: Throwable) { }
    } else {
        try { window.statusBarColor = Pal.BG; window.navigationBarColor = Pal.BG } catch (t: Throwable) { }
    }
}

/** status/navigation bar icons: dark on the light theme, white on the dark one. Needs the window to have content, so call it after setContentView. */
fun Activity.barIcons() {
    val light = !Pal.dark
    if (Build.VERSION.SDK_INT >= 30) {
        try {
            val m = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(if (light) m else 0, m)
        } catch (t: Throwable) { }
    } else {
        try {
            @Suppress("DEPRECATION") val m = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION") val f = window.decorView.systemUiVisibility
            @Suppress("DEPRECATION") run { window.decorView.systemUiVisibility = if (light) f or m else f and m.inv() }
        } catch (t: Throwable) { }
    }
}
