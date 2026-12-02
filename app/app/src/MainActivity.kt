package com.xenonlm.app

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.io.File

/**
 * XenonLM, 100% native: this activity only hosts the screens (sign-in, chat) and talks to the phone
 * (pickers, notifications, updates, the system back button). No WebView, no web page anywhere.
 */
class MainActivity : Activity(), Platform {
    private lateinit var root: FrameLayout
    private lateinit var holder: FrameLayout
    private lateinit var updater: Updater
    private var main: MainView? = null
    private var updState: JSONObject? = null
    private var generating = false
    private var inForeground = false
    private var pendingChat: String? = null
    private var fileCb: ((File?) -> Unit)? = null
    private var imageCb: ((Uri?) -> Unit)? = null
    private val prefs by lazy { getSharedPreferences("xenon", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashCatcher()
        val earlier = readCrash()
        if (earlier != null) { showCrash(earlier); return }          // last time the app stopped on an error: show it instead of closing silently
        try { setup() } catch (t: Throwable) { val text = stackText(t); saveCrash(text); showCrash(text) }
    }

    // ------------------------------------------------------------------ if something goes wrong, show what instead of closing
    private fun crashFile() = File(filesDir, "last_crash.txt")
    private fun stackText(t: Throwable): String {
        val sw = java.io.StringWriter(); t.printStackTrace(java.io.PrintWriter(sw))
        return "XenonLM ${try { updater.currentName() } catch (e: Throwable) { "?" }} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL}\n\n" + sw.toString().take(6000)
    }
    private fun saveCrash(text: String) { try { crashFile().writeText(text) } catch (e: Throwable) { } }
    private fun readCrash(): String? = try { if (crashFile().exists()) crashFile().readText() else null } catch (e: Throwable) { null }
    private fun installCrashCatcher() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { th, e -> try { saveCrash(stackText(e)) } catch (x: Throwable) { }; previous?.uncaughtException(th, e) }
    }
    private fun showCrash(text: String) {
        val box = LinearLayout(this); box.orientation = LinearLayout.VERTICAL; box.setBackgroundColor(Color.BLACK); box.setPadding(dp(20), dp(48), dp(20), dp(20))
        val title = TextView(this); title.text = "XenonLM hit a problem"; title.setTextColor(Color.parseColor("#F4F4F5")); title.textSize = 22f
        val sub = TextView(this); sub.text = "Please send a screenshot of this to the developer."; sub.setTextColor(Color.parseColor("#8B8B93")); sub.textSize = 14f; sub.setPadding(0, dp(6), 0, dp(14))
        val body = TextView(this); body.text = text; body.setTextColor(Color.parseColor("#C9C9CF")); body.textSize = 10.5f; body.typeface = android.graphics.Typeface.MONOSPACE; body.setTextIsSelectable(true)
        val scroll = android.widget.ScrollView(this); scroll.addView(body)
        val row = LinearLayout(this); row.orientation = LinearLayout.HORIZONTAL; row.gravity = Gravity.CENTER; row.setPadding(0, dp(14), 0, 0)
        fun pill(label: String, light: Boolean, action: () -> Unit): Button {
            val b = Button(this); b.text = label; b.isAllCaps = false; b.stateListAnimator = null; b.setTextColor(if (light) Color.BLACK else Color.parseColor("#F4F4F5"))
            val d = GradientDrawable(); d.setColor(if (light) Color.parseColor("#F4F4F5") else Color.parseColor("#1C1C1F")); d.cornerRadius = dp(100).toFloat(); b.background = d; b.setPadding(dp(24), 0, dp(24), 0); b.setOnClickListener { action() }; return b
        }
        row.addView(pill("Copy", false) { (getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("XenonLM error", text)) }, LinearLayout.LayoutParams(0, dp(48), 1f).also { it.setMargins(dp(4), 0, dp(4), 0) })
        row.addView(pill("Try again", true) { try { crashFile().delete() } catch (e: Throwable) { }; recreate() }, LinearLayout.LayoutParams(0, dp(48), 1f).also { it.setMargins(dp(4), 0, dp(4), 0) })
        box.addView(title); box.addView(sub); box.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)); box.addView(row)
        setContentView(box)
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

    // ------------------------------------------------------------------ the app
    private fun setup() {
        edgeToEdgeWindow(); Notifier.ensureChannels(this)
        Prefs.init(this); Cache.init(this); Session.init(this)
        root = FrameLayout(this); root.setBackgroundColor(Color.BLACK)
        holder = FrameLayout(this); root.addView(holder, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        Host.act = this; Host.root = root
        root.setOnApplyWindowInsetsListener { _, insets ->
            try {
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    Insets.set(bars.top, bars.bottom, bars.left, bars.right, insets.getInsets(WindowInsets.Type.ime()).bottom)
                } else {
                    @Suppress("DEPRECATION") Insets.set(insets.systemWindowInsetTop, 0, insets.systemWindowInsetLeft, insets.systemWindowInsetRight, 0)
                    @Suppress("DEPRECATION") Insets.bottom = insets.systemWindowInsetBottom
                }
            } catch (t: Throwable) { }
            if (Build.VERSION.SDK_INT >= 30) WindowInsets.CONSUMED else insets
        }
        setContentView(root); lightIconsOnDark()
        updater = Updater(this) { j -> runOnUiThread { updState = j; main?.onUpdateState(j) } }
        if (Session.signedIn) showMain(false) else showAuth()
        handleIntent(intent)
        root.postDelayed({ try { updater.check() } catch (_: Throwable) {} }, 4000)         // look for a new version once per launch
    }

    private fun swapTo(v: View, fade: Boolean) {
        holder.removeAllViews(); holder.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (fade) { v.alpha = 0f; v.animate().alpha(1f).setDuration(400).setInterpolator(Motion.EASE).start() }
    }
    private fun showAuth() { main = null; swapTo(AuthScreen(this, this) { showMain(true) }, true) }
    private fun showMain(fade: Boolean) {
        val v = MainView(this, this); main = v; swapTo(v, fade); v.start()
        pendingChat?.let { id -> pendingChat = null; v.openChatFromNotification(id) }
    }
    override fun signedOut() {
        App.chats = ArrayList(); App.chatsLoaded = false; App.chatId = null; App.messages = ArrayList(); App.busy = false; App.generating = false; App.file = null; App.editing = null; App.name = "You"; App.avatarPath = null; Live.clear()
        if (generating) onGeneratingChanged(false); showAuth()
    }

    // ------------------------------------------------------------------ Platform: what the screens ask of the phone
    override fun pickFile(accept: Array<String>, cb: (File?) -> Unit) {
        fileCb = cb; val i = Intent(this, FilePickerActivity::class.java); i.putExtra("title", "Upload a file"); i.putExtra("accept", accept); startActivityForResult(i, REQ_FILE)
    }
    override fun pickImage(cb: (Uri?) -> Unit) {
        imageCb = cb; val i = Intent(Intent.ACTION_GET_CONTENT); i.type = "image/*"; i.addCategory(Intent.CATEGORY_OPENABLE)
        try { startActivityForResult(Intent.createChooser(i, "Choose a photo"), REQ_IMG) } catch (e: ActivityNotFoundException) { imageCb = null; Toaster.show("No app can pick a photo") }
    }
    override fun openUrl(url: String) {
        val u = try { Uri.parse(url) } catch (_: Throwable) { return }
        if (u.scheme != "https" && u.scheme != "http") return
        try { startActivity(Intent(Intent.ACTION_VIEW, u)) } catch (e: ActivityNotFoundException) { }
    }
    override fun generating(on: Boolean) { onGeneratingChanged(on) }
    private fun onGeneratingChanged(on: Boolean) { generating = on; if (on) askNotifPermission(false) else stopReplyService() }
    override fun notifyReply(chatId: String, title: String, text: String, inChat: Boolean) {
        if (!notifOn()) return; if (inForeground && inChat) return; if (!Notifier.canPost(this)) return
        Notifier.replyDone(this, chatId, title.take(80), text.take(300))
    }
    override fun version(): String = try { updater.currentName() } catch (_: Throwable) { "" }
    override fun updateState(): JSONObject? = updState
    override fun checkUpdate() = updater.check()
    override fun installUpdate() = updater.install()
    override fun notifOn(): Boolean = prefs.getBoolean("notif", true)
    override fun setNotif(on: Boolean) { prefs.edit().putBoolean("notif", on).apply(); if (on) askNotifPermission(true) }
    override fun foreground(): Boolean = inForeground

    private fun askNotifPermission(force: Boolean) {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (!force && prefs.getBoolean("askedNotif", false)) return
        prefs.edit().putBoolean("askedNotif", true).apply(); requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
    }
    private fun startReplyService() { try { startForegroundService(Intent(this, ReplyService::class.java)) } catch (e: Exception) { } }
    private fun stopReplyService() { try { stopService(Intent(this, ReplyService::class.java)) } catch (e: Exception) { } }

    // ------------------------------------------------------------------ results, intents, lifecycle
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            REQ_FILE -> { val cb = fileCb; fileCb = null; val path = if (resultCode == RESULT_OK) data?.data?.path else null; cb?.invoke(path?.let { File(it) }?.takeIf { it.exists() }) }
            REQ_IMG -> { val cb = imageCb; imageCb = null; cb?.invoke(if (resultCode == RESULT_OK) data?.data else null) }
            else -> @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        }
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode >= 100) Perm.result(requestCode, grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED)
        else super.onRequestPermissionsResult(requestCode, permissions, grantResults)
    }
    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); setIntent(intent); handleIntent(intent) }
    private fun handleIntent(i: Intent?) {
        val chat = i?.getStringExtra(Notifier.EXTRA_CHAT) ?: return; i.removeExtra(Notifier.EXTRA_CHAT)
        if (!Regex("[0-9a-fA-F-]{36}").matches(chat)) return
        Notifier.clearReply(this, chat); val m = main; if (m != null) m.openChatFromNotification(chat) else pendingChat = chat
    }
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!::root.isInitialized) { finish(); return }
        if (Back.handle()) return
        if (main?.handleBack() == true) return
        @Suppress("DEPRECATION") super.onBackPressed()
    }
    override fun onPause() { inForeground = false; main?.onPause(); if (generating) startReplyService(); super.onPause() }
    override fun onResume() { super.onResume(); if (!::root.isInitialized) return; inForeground = true; stopReplyService(); main?.onResume() }

    companion object { private const val REQ_FILE = 11; private const val REQ_IMG = 12; private const val REQ_NOTIF = 9 }
}
