package com.xenonlm.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.os.Build

object Notifier {
    const val CH_REPLY = "reply"
    const val CH_PROGRESS = "progress"
    const val EXTRA_CHAT = "chat"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val reply = NotificationChannel(CH_REPLY, L("Replies"), NotificationManager.IMPORTANCE_HIGH)
        reply.description = L("When Xenon finishes a reply while you are away from that chat")
        val progress = NotificationChannel(CH_PROGRESS, L("Xenon is replying"), NotificationManager.IMPORTANCE_LOW)
        progress.description = L("Shown while a reply is being written and the app is in the background")
        try { nm.deleteNotificationChannel("scheduled") } catch (_: Throwable) {}
        nm.createNotificationChannel(reply)
        nm.createNotificationChannel(progress)
    }

    fun canPost(ctx: Context): Boolean {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return false
        if (!nm.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= 26) { val ch = nm.getNotificationChannel(CH_REPLY); if (ch != null && ch.importance == NotificationManager.IMPORTANCE_NONE) return false }
        return true
    }

    private fun smallIcon(ctx: Context): Icon? {
        var id = ctx.resources.getIdentifier("ic_notify", "drawable", ctx.packageName)
        if (id == 0) id = ctx.resources.getIdentifier("ic_notify", "drawable", "com.xenonlm.app")
        return if (id != 0) Icon.createWithResource(ctx, id) else null
    }

    private fun openApp(ctx: Context, chat: String?, code: Int): PendingIntent {
        val i = Intent(ctx, MainActivity::class.java)
        i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (chat != null) i.putExtra(EXTRA_CHAT, chat)
        return PendingIntent.getActivity(ctx, code, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    /** "Xenon replied": the text only shows once the phone is unlocked */
    fun replyDone(ctx: Context, chat: String, title: String, text: String) {
        ensureChannels(ctx)
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val pub = Notification.Builder(ctx, CH_REPLY).setContentTitle(L("Xenon replied")).setContentText(L("Open the app to read it"))
        smallIcon(ctx)?.let { pub.setSmallIcon(it) }
        val b = Notification.Builder(ctx, CH_REPLY)
            .setContentTitle(title.ifBlank { L("Xenon") })
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setPublicVersion(pub.build())
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, chat, chat.hashCode()))
        smallIcon(ctx)?.let { b.setSmallIcon(it) }
        nm.notify(chat.hashCode(), b.build())
    }

    /** the quiet notification that keeps the app alive while it writes in the background */
    fun progress(ctx: Context): Notification {
        ensureChannels(ctx)
        val b = Notification.Builder(ctx, CH_PROGRESS)
            .setContentTitle(L("Xenon is replying…"))
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openApp(ctx, null, 1))
        smallIcon(ctx)?.let { b.setSmallIcon(it) }
        return b.build()
    }

    fun clearReply(ctx: Context, chat: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(chat.hashCode())
    }
}
