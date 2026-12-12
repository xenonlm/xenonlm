package com.xenonlm.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Messages you wrote now and want sent later. They live on the phone (small, private); an alarm wakes the app at the time.
 *  If the app is running, the message is sent by itself in the chat it was written in, and the reply comes as usual.
 *  If the app is closed, a notification says it is due and opening the app sends it. At most 20 are kept. */
object Schedule {
    class Item(val n: Int, val chat: String?, val text: String, val at: Long)
    private val items = ArrayList<Item>()
    /** set by the chat screen while it is alive: sends what is due right now */
    var onDue: (() -> Unit)? = null

    fun init() {
        items.clear()
        try { val a = JSONArray(Prefs.str("sched") ?: "[]"); for (i in 0 until a.length()) { val o = a.getJSONObject(i); items.add(Item(o.getInt("n"), o.optString("chat").ifEmpty { null }, o.getString("text"), o.getLong("at"))) } } catch (_: Throwable) {}
    }
    private fun save() { Prefs.set("sched", JSONArray(items.map { JSONObject().put("n", it.n).put("chat", it.chat).put("text", it.text).put("at", it.at) }).toString()) }
    fun all(): List<Item> = items.sortedBy { it.at }
    fun add(ctx: Context, chat: String?, text: String, at: Long): Boolean {
        if (items.size >= 20) return false
        val n = (Prefs.long("schedN") + 1).toInt(); Prefs.set("schedN", n.toLong()); items.add(Item(n, chat, text.take(8000), at)); save(); arm(ctx); return true
    }
    fun remove(ctx: Context, n: Int) { items.removeAll { it.n == n }; save(); arm(ctx) }
    fun nextDue(now: Long): Item? = items.filter { it.at <= now }.minByOrNull { it.at }

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 7, Intent(ctx, ScheduleReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    /** one alarm, always for the earliest message; it may come a few minutes late while the phone is dozing */
    fun arm(ctx: Context) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager; val next = items.minByOrNull { it.at }
        try { if (next == null) am.cancel(pending(ctx)) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Math.max(next.at, System.currentTimeMillis() + 1000), pending(ctx)) } catch (_: Throwable) {}
    }
    /** the alarm went off */
    fun fire(ctx: Context) {
        val live = onDue; if (live != null) { Bg.ui { live() } } else if (nextDue(System.currentTimeMillis()) != null && Notifier.canPost(ctx)) Notifier.scheduledDue(ctx)
        arm(ctx)
    }

    private val hm = SimpleDateFormat("h:mm a", Locale.US); private val dm = SimpleDateFormat("EEE d MMM", Locale.US)
    /** "Today, 3:05 PM", "Tomorrow, 9:00 AM", "Mon 14 Dec, 9:00 AM" */
    fun label(at: Long): String {
        val t = Calendar.getInstance(); t.timeInMillis = at; val now = Calendar.getInstance()
        fun day(c: Calendar) = c.get(Calendar.YEAR) * 400 + c.get(Calendar.DAY_OF_YEAR)
        val d = day(t) - day(now); val time = hm.format(t.time)
        return (if (d == 0) "Today" else if (d == 1) "Tomorrow" else dm.format(t.time)) + ", " + time
    }
}

/** the alarm */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) { try { Prefs.init(ctx); Schedule.init(); Schedule.fire(ctx) } catch (_: Throwable) {} }
}
/** alarms are forgotten when the phone restarts: set the next one again */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent?) { if (i?.action != Intent.ACTION_BOOT_COMPLETED) return; try { Prefs.init(ctx); Schedule.init(); Schedule.arm(ctx) } catch (_: Throwable) {} }
}
