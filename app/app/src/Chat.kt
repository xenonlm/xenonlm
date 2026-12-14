package com.xenonlm.app

import android.Manifest
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.net.Uri
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/** what the screens need from the phone itself */
interface Platform {
    fun pickFile(accept: Array<String>, cb: (File?) -> Unit)
    fun saveFile(name: String, mime: String, cb: (android.net.Uri?) -> Unit)
    fun pickImage(cb: (Uri?) -> Unit)
    fun openUrl(url: String)
    fun generating(on: Boolean)
    fun notifyReply(chatId: String, title: String, text: String, inChat: Boolean)
    fun signedOut()
    fun version(): String
    fun updateState(): JSONObject?
    fun checkUpdate()
    fun installUpdate()
    fun notifOn(): Boolean
    fun setNotif(on: Boolean)
    fun foreground(): Boolean
}

/** a solid bar in the page colour with a 1px line along its bottom edge (the top bar) */
class BarBg(private val linePx: Int) : Drawable() {
    private val p = Paint()
    override fun draw(c: Canvas) { val b = bounds; p.color = Pal.BG; c.drawRect(b, p); p.color = Pal.LINE; c.drawRect(b.left.toFloat(), (b.bottom - linePx).toFloat(), b.right.toFloat(), b.bottom.toFloat(), p) }
    override fun setAlpha(a: Int) {}
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

/** the whole signed-in app: chat + sidebar. Everything the website's chat does, natively. */
class MainView(private val ctx: Context, private val pf: Platform) : Shell(ctx), RowActions, SideActions {
    private val mainLayer = FrameLayout(ctx); private val list = MsgListView(ctx); private val adapter = MsgAdapter(ctx, this)
    private val topbar = LinearLayout(ctx); private val topSpacer = View(ctx); private val bottomSpacer = View(ctx)
    private val modelName = text(ctx, "Xenon-Nano", 15f, Pal.TEXT, weight = 600).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
    private val modelBtn = LinearLayout(ctx)
    private val dock = LinearLayout(ctx); private val composer = Composer(ctx); private val fullBanner = LinearLayout(ctx)
    private val palette = CmdPalette(ctx) { c -> if (c.takesArg) { composer.setText("/" + c.name + " "); composer.input.requestFocus() } else runCmd(c, "") }
    private val netBanner = LinearLayout(ctx); private val netText = text(ctx, "", 13.5f, Pal.MUTED); private val syncBar = View(ctx)
    private val sidebar = Sidebar(ctx, this); private var scrimView = View(ctx)
    private var avatarBmp: Bitmap? = null; private var netRetry: Runnable? = null; private var lastSync = 0L; private var syncN = 0
    private var rec: Recorder? = null; private var ear: PhoneEar? = null; private var recId = 0; private var recTick: Runnable? = null
    private var renderPending = false; private var caretAnim: ValueAnimator? = null; private val supportShown = HashSet<String>(); private var draftT: Runnable? = null
    private class Run(val m: Msg, val voice: Speaker?) { var finished = false }
    private val insetsCb: () -> Unit = { applyInsets() }
    override fun onDetachedFromWindow() { Insets.listeners.remove(insetsCb); caretAnim?.cancel(); super.onDetachedFromWindow() }

    init {
        setBackgroundColor(Pal.BG)
        // list
        list.addHeaderView(topSpacer, null, false); list.addFooterView(bottomSpacer, null, false); list.adapter = adapter; mainLayer.addView(list, FrameLayout.LayoutParams(MATCH, MATCH))
        // top bar
        topbar.orientation = LinearLayout.HORIZONTAL; topbar.background = BarBg(Math.max(1, ctx.px(1f))); topbar.gravity = Gravity.CENTER_VERTICAL
        val menu = roundIcon(ctx, "menu", 40, 20, Pal.MUTED, Color.TRANSPARENT); menu.setOnClickListener { hideKeyboard(); open() }
        val nc = roundIcon(ctx, "compose", 40, 20, Pal.MUTED, Color.TRANSPARENT); nc.setOnClickListener { newChat() }
        // the model picker sits in the middle of the top bar (name + chevron), like the website
        modelBtn.orientation = LinearLayout.HORIZONTAL; modelBtn.gravity = Gravity.CENTER_VERTICAL; modelBtn.setPadding(ctx.px(12f), 0, ctx.px(10f), 0)
        modelBtn.isClickable = true; modelBtn.isFocusable = true; modelBtn.contentDescription = "Model"
        modelBtn.background = android.graphics.drawable.StateListDrawable().apply { setExitFadeDuration(Motion.CHANGE.toInt()); val r = ctx.fdp(10f)
            addState(intArrayOf(android.R.attr.state_selected), roundedBg(Pal.S1, r)); addState(intArrayOf(android.R.attr.state_pressed), roundedBg(Pal.S1, r)); addState(intArrayOf(), roundedBg(Color.TRANSPARENT, r)) }
        modelBtn.addView(modelName, LinearLayout.LayoutParams(WRAP, WRAP)); modelBtn.addView(Ico(ctx, "chev", 16, 1.8f, Pal.MUTED), LinearLayout.LayoutParams(ctx.px(16f), ctx.px(16f)).apply { leftMargin = ctx.px(4f) })
        val mid = FrameLayout(ctx); mid.addView(modelBtn, FrameLayout.LayoutParams(WRAP, ctx.px(40f), Gravity.CENTER))
        topbar.addView(menu, LinearLayout.LayoutParams(ctx.px(40f), ctx.px(40f))); topbar.addView(mid, LinearLayout.LayoutParams(0, ctx.px(40f), 1f).apply { leftMargin = ctx.px(4f); rightMargin = ctx.px(4f) }); topbar.addView(nc, LinearLayout.LayoutParams(ctx.px(40f), ctx.px(40f)))
        mainLayer.addView(topbar, FrameLayout.LayoutParams(MATCH, ctx.dp(52), Gravity.TOP))
        // banners
        netBanner.orientation = LinearLayout.HORIZONTAL; netBanner.gravity = Gravity.CENTER_VERTICAL; netBanner.background = box(Pal.S1, 999f, ctx, Pal.LINE_HI); netBanner.setPadding(ctx.px(17f), ctx.px(9f), ctx.px(9f), ctx.px(9f)); netBanner.visibility = GONE
        netBanner.addView(netText.apply { maxLines = 2 }, LinearLayout.LayoutParams(0, WRAP, 1f)); val retry = button(ctx, "Retry", "retry"); retry.setOnClickListener { refreshAll() }; netBanner.addView(retry, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(10f) })
        mainLayer.addView(netBanner, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.TOP).apply { leftMargin = ctx.px(12f); rightMargin = ctx.px(12f) })
        syncBar.background = box(Pal.MUTED, 0f, ctx); syncBar.visibility = GONE; mainLayer.addView(syncBar, FrameLayout.LayoutParams(MATCH, ctx.dp(2), Gravity.TOP))
        // dock: full banner or composer
        dock.orientation = LinearLayout.VERTICAL; dock.setBackgroundColor(Pal.BG)
        fullBanner.orientation = LinearLayout.HORIZONTAL; fullBanner.gravity = Gravity.CENTER_VERTICAL; fullBanner.background = box(Pal.S1, 999f, ctx); fullBanner.setPadding(ctx.px(18f), ctx.px(8f), ctx.px(8f), ctx.px(8f)); fullBanner.visibility = GONE
        fullBanner.addView(text(ctx, "This chat is full.", 14f, Pal.MUTED), LinearLayout.LayoutParams(0, WRAP, 1f)); val fn = button(ctx, "New chat", "primary", small = true); fn.setOnClickListener { newChat() }; fullBanner.addView(fn, LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = ctx.px(12f) })
        dock.addView(fullBanner, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.px(10f) }); composer.isClickable = true; dock.addView(palette, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = ctx.px(8f); leftMargin = ctx.px(2f); rightMargin = ctx.px(2f) }); dock.addView(composer, LinearLayout.LayoutParams(MATCH, WRAP))
        mainLayer.addView(dock, FrameLayout.LayoutParams(MATCH, WRAP, Gravity.BOTTOM))
        // shell parts
        scrimView.setBackgroundColor(Pal.DRAWER); scrimView.visibility = GONE; scrimView.setOnClickListener { close() }
        addView(mainLayer, LayoutParams(MATCH, MATCH)); addView(scrimView, LayoutParams(MATCH, MATCH)); addView(sidebar, LayoutParams(ctx.px(280f), MATCH, Gravity.START))      // no edge shadow: the dimmed chat and the sidebar share one tone, split by the sidebar's 1px line
        main_(); wire(); applyInsets(); Insets.listeners.add(insetsCb)
        dock.viewTreeObserver.addOnGlobalLayoutListener { val h = dock.height + ctx.px(8f); if ((bottomSpacer.layoutParams?.height ?: 0) != h) { list.footerH = h; bottomSpacer.layoutParams = android.widget.AbsListView.LayoutParams(MATCH, h) } }
        Host.dockTop = { dock.height }
    }
    private fun main_() { this.main = mainLayer; this.scrim = scrimView; this.side = sidebar; onOpenChange = { o -> if (o) sidebar.render(); if (o) Bars.push(Pal.DRAWER) else Bars.pop(Pal.DRAWER) }; onEnter = { sidebar.enter() } }
    private fun hideKeyboard() { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).hideSoftInputFromWindow(windowToken, 0); composer.input.clearFocus() }

    private fun applyInsets() {
        topbar.setPadding(ctx.px(8f) + Insets.left, Insets.top, ctx.px(8f) + Insets.right, 0); (topbar.layoutParams as FrameLayout.LayoutParams).height = ctx.px(52f) + Insets.top; topbar.requestLayout()
        topSpacer.layoutParams = android.widget.AbsListView.LayoutParams(MATCH, ctx.px(60f) + Insets.top)
        dock.setPadding(ctx.px(12f) + Insets.left, ctx.px(8f), ctx.px(12f) + Insets.right, ctx.px(12f) + Insets.bottomOrIme)
        (netBanner.layoutParams as FrameLayout.LayoutParams).topMargin = Insets.top + ctx.dp(60); (syncBar.layoutParams as FrameLayout.LayoutParams).topMargin = Insets.top
        sidebar.pad()
    }

    private fun wire() {
        composer.onSend = { send() }; composer.onStop = { stopGen() }; composer.onTextChanged = { syncSend(); slash(); if (App.editing == null) { draftT?.let { removeCallbacks(it) }; val id = App.chatId; val t = composer.text(); draftT = Runnable { Cache.saveDraft(id, t) }; postDelayed(draftT, 300) } }
        composer.onEditCancel = { stopEdit() }; composer.onChipRemove = { clearFile(); syncSend() }
        composer.plus.setOnClickListener { plusMenu() }; modelBtn.setOnClickListener { modelMenu() }
        composer.onMic = { startRec() }; composer.onTalk = { Toaster.show("Live talk isn't available yet") }; composer.recDone.setOnClickListener { finishRec(true) }; composer.recCancel.setOnClickListener { finishRec(false) }
        composer.wave.source = { rec?.levels }; composer.wave.loud = { ear?.loud ?: -1f }
        list.onTouchScroll = { App.touch() }
        list.setOnTouchListener { _, e -> if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) { hideKeyboard(); App.touch() }; false }
        composer.input.setOnFocusChangeListener { _, f -> if (f) postDelayed({ if (list.pinned) list.smoothScrollBy(Math.max(0, (list.getChildAt(list.childCount - 1)?.bottom ?: 0) - list.height), 260) }, 280) }
    }

    // ================================================================ start / sync
    fun start() {
        val cp = Cache.profile(); if (cp != null) { App.name = cp.first; App.avatarPath = cp.second; paintProfile() }
        Cache.chats()?.let { App.chats = ArrayList(it); App.chatsLoaded = true }
        sidebar.render(); renderModels(); fetchModels(); fetchWebAvail(); Ctx.load(); Feedback.flush()
        val idle = System.currentTimeMillis() - Prefs.long("active") > 10 * 60 * 1000; val spot = Prefs.str("spotChat")
        if (!idle && spot != null && App.chats.any { it.id == spot }) openChat(spot) else newChat()
        App.touch(); loadProfile(); loadChats { ok -> netBanner(if (ok) null else offlineMsg()); if (ok && App.chatId != null && App.chats.none { it.id == App.chatId }) newChat() }
    }
    private fun offlineMsg() = "Can't reach the server. Your chats are safe."
    private fun netBanner(msg: String?) {
        netRetry?.let { removeCallbacks(it) }
        if (msg == null) { netBanner.visibility = GONE; return }
        netText.text = msg; if (netBanner.visibility != VISIBLE) { netBanner.visibility = VISIBLE; Motion.arrive(netBanner) }
        netRetry = Runnable { refreshAll() }; postDelayed(netRetry, 8000)
    }
    private fun syncBusy(d: Int) {
        syncN = Math.max(0, syncN + d)
        if (syncN > 0 && syncAnim == null && syncShow == null) { val r = Runnable { syncShow = null; syncBar.visibility = VISIBLE; syncAnim = Motion.pulse { syncBar.alpha = it } }; syncShow = r; postDelayed(r, 450) }      // quick syncs never show it
        else if (syncN == 0) { syncShow?.let { removeCallbacks(it) }; syncShow = null; syncAnim?.cancel(); syncAnim = null; syncBar.visibility = GONE }
    }
    private var syncAnim: ValueAnimator? = null; private var syncShow: Runnable? = null
    private fun loadProfile() {
        Bg.run({ Api.profile() }) { r -> r.onSuccess { (n, a) -> App.name = n; App.avatarPath = a; paintProfile(); Cache.saveProfile(n, a) } }
    }
    private fun paintProfile() { sidebar.setProfile(App.name, avatarBmp); Avatars.load(App.avatarPath) { b -> avatarBmp = b; sidebar.setProfile(App.name, b) } }
    fun loadChats(done: ((Boolean) -> Unit)? = null) {
        syncBusy(1)
        Bg.run({ Api.chats() }) { r -> syncBusy(-1)
            r.onSuccess { l -> App.chats = ArrayList(l); App.chatsLoaded = true; Cache.saveChats(App.chats); lastSync = System.currentTimeMillis(); sidebar.render(); done?.invoke(true) }
             .onFailure { done?.invoke(false) } }
    }
    fun refreshAll() {
        loadChats { ok -> if (ok && App.chatId != null && !App.busy && !App.generating) syncMessages(App.chatId!!, null, hadCache = true) { ok2 -> netBanner(if (ok2) null else offlineMsg()) } else netBanner(if (ok) null else offlineMsg()) }
    }
    fun onResume() { if (System.currentTimeMillis() - lastSync > 20000 && Session.signedIn) refreshAll(); backFromAway() }
    fun onPause() { talk?.close(); hush(); Prefs.set("spotChat", App.chatId); App.touch() }
    private fun backFromAway() {
        val idle = System.currentTimeMillis() - Prefs.long("active") > 10 * 60 * 1000
        if (idle && !App.busy && !App.generating && App.editing == null && !composer.recording && (App.chatId != null || App.messages.isNotEmpty())) newChat()
        App.touch()
    }

    // ================================================================ chats
    private fun refreshList() { adapter.items = ArrayList(App.messages); adapter.notifyDataSetChanged() }
    private fun setFull(full: Boolean) {
        val was = App.full; App.full = full; fullBanner.visibility = if (full) VISIBLE else GONE; composer.visibility = if (full) GONE else VISIBLE
        if (full && !was) Motion.arrive(fullBanner)
        App.chat(App.chatId)?.status = if (full) "full" else "active"
    }
    private fun dropFailed() { val m = Live.msg; if (m != null && Live.error != null) { App.messages.remove(m); Live.clear() } }
    private fun removeSupport() { App.messages.removeAll { it.role == "support" } }
    override fun newChat() {
        hush(); if (composer.recording) finishRec(false)
        dropFailed(); removeSupport(); if (App.editing != null) stopEdit()
        App.chatId = null; App.messages = ArrayList(); Commands.setTemp(null, null); clearFile(); refreshList(); setFull(false); sidebar.render(); close(); restoreDraft(); list.toBottom(); Motion.arrive(list)
    }
    override fun open(id: String) { close(); openChat(id) }
    private fun openChat(id: String) {
        if (App.busy) { close(); Toaster.show("Xenon is still replying"); return }
        hush(); if (composer.recording) finishRec(false)
        dropFailed(); removeSupport(); if (App.editing != null) stopEdit()
        App.chatId = id; Commands.setTemp(null, null); clearFile(); close(); sidebar.render(); restoreDraft(); setFull(App.chat(id)?.status == "full")
        App.messages = arrayListOf(Msg(null, "skel", "")); refreshList(); list.toBottom(); Motion.arrive(list)
        Bg.run({ Cache.messages(id) }) { r ->
            if (App.chatId != id) return@run
            val cached = r.getOrNull()
            if (cached != null) { App.messages = ArrayList(cached); refreshList(); list.toBottom(); trRefresh() }
            syncMessages(id, cached) { ok -> if (App.chatId == id) netBanner(if (ok) null else offlineMsg()) }
        }
    }
    private fun trRefresh() { Tr.refresh(App.messages) { refreshList() } }
    private fun syncMessages(id: String, cached: List<Msg>?, hadCache: Boolean = cached != null, done: (Boolean) -> Unit) {
        syncBusy(1)
        Bg.run({ Api.messages(id) }) { r -> syncBusy(-1)
            r.onSuccess { data ->
                if (App.chatId != id || App.busy || App.generating) return@onSuccess done(true)
                val sig = { a: List<Msg> -> a.joinToString("\u0001") { "${it.id}|${it.content}" } }
                val have = cached ?: App.messages.filter { it.id != null }
                if (!hadCache || sig(data) != sig(have)) { val secs = have.associate { it.id to it.thinkSecs }; data.forEach { it.thinkSecs = secs[it.id] }; val keepPin = list.pinned; App.messages = ArrayList(data); refreshList(); trRefresh(); if (!hadCache) list.toBottom() else if (keepPin) list.toBottom() }
                Cache.saveMessages(id, App.messages); lastSync = System.currentTimeMillis(); done(true)
            }.onFailure { done(false); if (!hadCache && App.chatId == id) { App.messages = ArrayList(); refreshList() } } }
    }
    override fun renamed(c: Chat, t: String) {
        Bg.run({ Api.renameChat(c.id, t) }) { r -> if (r.isFailure) Toaster.show("Rename failed") else { c.title = t; Cache.saveChats(App.chats) }; sidebar.render() }
    }
    override fun deleted(c: Chat) {
        Bg.run({ Api.deleteChat(c.id) }) { r ->
            if (r.isFailure) return@run Toaster.show("Delete failed")
            App.chats.removeAll { it.id == c.id }; Cache.saveChats(App.chats); Cache.forgetChat(c.id); Feedback.forgetChat(c.id); Commands.forget(c.id)
            if (App.chatId == c.id) newChat() else sidebar.render(); Toaster.show("Chat deleted")
        }
    }
    private fun restoreDraft() { composer.setText(Cache.draft(App.chatId)); syncSend() }

    // ================================================================ composer
    private fun syncSend() {
        val t = composer.text().trim(); val f = App.file
        composer.setSendEnabled(when { App.generating -> true; App.editing != null -> !App.busy && (t.isNotEmpty() || App.editPrefix.isNotEmpty()); else -> !App.busy && (t.isNotEmpty() || f != null) && (f == null || f.ok) })
    }
    private fun setGenerating(v: Boolean) { App.generating = v; App.stopping = false; composer.setGenerating(v); syncSend(); pf.generating(v)
        caretAnim?.cancel(); caretAnim = if (v) Motion.pulse { lv -> Caret.level = lv; liveRow()?.tick() } else null }
    private fun liveRow(): AssistRow? { val m = Live.msg ?: return null; for (i in 0 until list.childCount) { val c = list.getChildAt(i); if (c is AssistRow && c.message === m) return c }; return null }

    // ---- "+" menu, model menu
    private fun plusMenu() {
        val items = ArrayList<MenuItem>()
        if (App.editing == null) items.add(MenuItem("Upload a file", "file") { chooseFile() })
        items.add(MenuItem("Web search", "globe", kind = "switch", on = false, closeOnTap = false, dim = true) { Toaster.show("Web search isn't available yet") })
        if (items.isNotEmpty()) { composer.plusOpen(true); Pop.show(composer.plus, items, above = true, minDp = 250, onClose = { composer.plusOpen(false) }) }
    }
    private var genSpace: String? = null
    private var modelList: JSONArray = JSONArray().put(jsonOf("id" to "xenon-nano", "name" to "Xenon-Nano"))
    private fun currentModel(): JSONObject {
        val id = Prefs.str("model"); val l = (0 until modelList.length()).map { modelList.getJSONObject(it) }
        return l.firstOrNull { it.optString("id") == id } ?: l.firstOrNull { it.optString("id") == Prefs.str("modelDefault") } ?: l.first()
    }
    private fun levelOf(m: JSONObject): String? { val l = m.optJSONArray("levels") ?: return null; if (l.length() == 0) return null; val want = Prefs.str("level"); return if ((0 until l.length()).any { l.optString(it) == want }) want else "base" }
    private fun modelLabel(m: JSONObject): String = m.optString("name", "Xenon-Nano") + if (levelOf(m) == "high") " · High" else ""
    private fun syncSpace() { val s = currentModel().optString("space"); App.spaceBase = if (s.isNotEmpty()) s else null }
    private fun setModelName(n: String) { modelName.text = n }
    /** the picker is filled while held and while its menu is open; it clears over 120ms (Change) */
    private fun modelOpen(open: Boolean) { modelBtn.isSelected = open }
    private fun renderModels() {
        Prefs.str("models")?.let { try { val j = JSONArray(it); if (j.length() > 0) modelList = j } catch (_: Throwable) {} }
        setModelName(modelLabel(currentModel())); syncSpace()
    }
    private fun fetchModels() {
        Bg.run({ val r = Http.call("GET", "${Cfg.SITE}/models.json", mapOf("Cache-Control" to "no-cache")); if (r.code != 200) null else JSONObject(r.body) }) { res ->
            val j = res.getOrNull() ?: return@run; val a = j.optJSONArray("models") ?: return@run
            val ok = JSONArray(); for (i in 0 until Math.min(8, a.length())) { val m = a.optJSONObject(i) ?: continue; if (m.optString("id").length in 1..39 && m.optString("name").length in 1..23) ok.put(m) }
            if (ok.length() == 0) return@run; modelList = ok; Prefs.set("models", ok.toString()); Prefs.set("modelDefault", j.optString("default")); setModelName(modelLabel(currentModel())); syncSpace()
        }
    }
    private fun fetchWebAvail() { Bg.run({ Api.models() }) { r -> r.onSuccess { a -> val any = (0 until a.length()).any { a.getJSONObject(it).optBoolean("search") }; App.webAvail = any; Prefs.set("webAvail", any) } } }
    private fun levelName(l: String) = if (l == "base") "Medium" else l.replaceFirstChar { it.uppercase() }
    private fun effortMenu() {
        val cm = currentModel(); val lv = cm.optJSONArray("levels") ?: return
        val items = (0 until lv.length()).map { lv.optString(it) }.map { l -> MenuItem(levelName(l), kind = "check", on = levelOf(cm) == l) { Prefs.set("level", l); setModelName(modelLabel(cm)) } }
        modelOpen(true); Pop.show(modelBtn, items, above = false, minDp = 190, gapDp = 6f, center = true, onClose = { modelOpen(false) })
    }
    private fun modelMenu() {
        val cur = currentModel().optString("id"); val items = (0 until modelList.length()).map { modelList.getJSONObject(it) }.map { m -> MenuItem(m.optString("name"), kind = "check", on = m.optString("id") == cur) { Prefs.set("model", m.optString("id")); setModelName(modelLabel(m)); syncSpace() } }.toMutableList()
        val cm = currentModel(); val lv = cm.optJSONArray("levels")
        if (lv != null && lv.length() > 0) items.add(MenuItem("Effort", sub = levelName(levelOf(cm) ?: "base"), kind = "normal") { effortMenu() })
        modelOpen(true); Pop.show(modelBtn, items, above = false, minDp = 190, gapDp = 6f, center = true, onClose = { modelOpen(false) })
    }

    // ---- files
    private fun chooseFile() {
        pf.pickFile(Files.ACCEPT) { f ->
            if (f == null) return@pickFile
            val audio = Files.AUDIO_EXT.matches(f.name); composer.showChip(f.name, if (audio) "Listening…" else "Reading…"); App.file = null; syncSend()
            val used = App.chat(App.chatId)?.contextTokens ?: 0
            Bg.run({ Files.read(f, App.chatId, used) }) { r ->
                r.onSuccess { a -> App.file = a; composer.showChip(a.name, if (a.ok) "${Fmt.tokens(a.tokens)} tokens" else "Too long: ${Fmt.tokens(a.tokens)} / ${Fmt.tokens(a.allowed)} tokens", !a.ok) }
                 .onFailure { clearFile(); Toaster.show(it.message ?: "Couldn't read that file") }
                syncSend()
            }
        }
    }
    private fun slash() {
        val t = composer.text()
        if (App.editing != null || !t.startsWith("/")) return palette.hide()
        if (t.contains('\n')) { val p = if (t.indexOf('\n') == t.length - 1) Commands.parse(t.trim()) else null; if (p != null) { composer.setText(t.trim()); runCmd(p.first, p.second) } else palette.hide(); return }
        palette.update(Commands.matches(t))
    }
    private fun runCmd(c: Cmd, arg: String) {
        palette.hide(); val cid = App.chatId; val chat = App.chat(cid)
        when (c.name) {
            "calc" -> {
                if (arg.isEmpty()) return Toaster.show("Type math after /calc, like /calc 12*(3+4)")
                try { composer.setText(arg + " = " + Calc.format(Calc.eval(arg))); composer.input.requestFocus() } catch (e: Calc.Bad) { Toaster.show(e.message ?: "Couldn't work that out") }
            }
            "temp" -> {
                if (arg.isEmpty()) { composer.setText(""); hideKeyboard(); Dialogs.temperature(Commands.temp(cid)) { v -> tempSet(cid, v) }; return }
                if (arg.equals("default", true) || arg.equals("reset", true)) { composer.setText(""); return tempSet(cid, null) }
                val v = Commands.readTemp(arg) ?: return Toaster.show("Use a number from 0 to 1.5, like /temp 0.4")
                composer.setText(""); tempSet(cid, v)
            }
            "rename" -> {
                if (chat == null) return Toaster.show("Send a message first, then rename the chat")
                composer.setText("")
                if (arg.isNotEmpty()) { val t = arg.replace(Regex("\\s+"), " ").take(80); if (t != chat.title) renamed(chat, t); Toaster.show("Renamed to \u201C$t\u201D") }
                else { hideKeyboard(); Dialogs.rename(chat.title) { t -> renamed(chat, t); Toaster.show("Renamed to \u201C$t\u201D") } }
            }
            "export" -> {
                if (chat == null || cid == null) return Toaster.show("Nothing to export yet")
                composer.setText(""); exportChat(cid, chat.title)
            }
            "clear" -> {
                if (chat == null || cid == null || App.messages.none { it.id != null }) return Toaster.show("This chat is already empty")
                if (App.busy || App.generating) return Toaster.show("Wait for this reply to finish")
                composer.setText(""); hideKeyboard()
                Dialogs.confirm("Clear this chat?", "Every message in \u201C${chat.title}\u201D is removed for good. The chat stays in your list.", "Clear") { clearChat(cid) }
            }
        }
    }
    private fun tempSet(cid: String?, v: Double?) { Commands.setTemp(cid, v); Toaster.show(if (v == null) "Temperature: model default" else "Temperature for this chat: " + Commands.label(v)) }
    private fun exportChat(cid: String, title: String) {
        val name = title.replace(Regex("[^A-Za-z0-9 _-]"), "").trim().replace(Regex("\\s+"), "-").take(40).ifEmpty { "chat" } + ".jsonl"
        pf.saveFile(name, "application/jsonl") { uri ->
            if (uri == null) return@saveFile
            Bg.run({
                val rows = Api.exportMessages(cid); val sb = StringBuilder()
                for (i in 0 until rows.length()) { val o = rows.getJSONObject(i); sb.append(org.json.JSONObject().put("role", o.optString("role")).put("content", o.optString("content")).put("timestamp", o.optString("created_at")).toString().replace("\\/", "/")).append('\n') }
                ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(sb.toString().toByteArray(Charsets.UTF_8)) } ?: throw Exception("Couldn't open that file")
                rows.length()
            }) { r -> r.onSuccess { n -> Toaster.show("Saved $n message" + (if (n == 1) "" else "s")) }.onFailure { Toaster.show(Fmt.friendly(it)) } }
        }
    }
    private fun clearChat(cid: String) {
        Bg.run({ Api.deleteAfter(cid, 0); try { Api.reopenChat(cid) } catch (_: Throwable) {} }) { r ->
            if (r.isFailure) return@run Toaster.show("Couldn't clear this chat")
            Feedback.forgetAfter(cid, 0)
            App.chat(cid)?.let { it.status = "active"; it.contextTokens = 0 }; Cache.saveChats(App.chats)
            if (App.chatId == cid) { App.messages = ArrayList(); Cache.saveMessages(cid, App.messages); setFull(false); refreshList(); Motion.arrive(list) }
            Toaster.show("Chat cleared")
        }
    }
    private fun clearFile() { App.file = null; composer.clearChip() }

    // ---- voice
    /** wakes the speech models while you are still speaking (at most once every 90 s), so the first transcript is not the slow one */
    private var warmAt = 0L
    private fun warmUp() { val n = System.currentTimeMillis(); if (n - warmAt < 90_000) return; warmAt = n; Bg.stream { Api.warm() } }
    private fun startRec() {
        if (composer.recording || App.generating) return
        Perm.ask(Host.act, Manifest.permission.RECORD_AUDIO) { ok ->
            if (!ok) return@ask Toaster.show("Allow the microphone to dictate")
            if (PhoneEar.usable(ctx)) { val e = PhoneEar(ctx) { serverEar() }; if (e.start()) { ear = e; beginRec(); return@ask } }
            warmUp(); val r = Recorder(); if (!r.start()) return@ask Toaster.show("Couldn't start the microphone")
            rec = r; beginRec()
        }
    }
    private fun beginRec() {
        recId++; composer.showRecording(true); hideKeyboard()
        val t = object : Runnable { override fun run() { if (!composer.recording) return; val sec = ear?.seconds ?: rec?.seconds ?: return; composer.setTime(sec); if (sec >= Recorder.MAX_SECS - 3) { finishRec(true); return }; postDelayed(this, 250) } }; recTick = t; postDelayed(t, 250)
    }
    private fun serverEar() {
        val e = ear ?: return; ear = null; if (!composer.recording) return
        warmUp(); val r = Recorder(); if (!r.start()) { recTick?.let { removeCallbacks(it) }; composer.showRecording(false); return Toaster.show("Couldn't start the microphone") }
        r.startedAt = e.startedAt; rec = r
    }
    private fun finishRec(send: Boolean) {
        ear?.let { e -> recTick?.let { removeCallbacks(it) }; val my = ++recId
            if (!send) { e.cancel(); ear = null; composer.showRecording(false); return }
            composer.setBusy(true, "Finishing…")
            composer.recCancel.setOnClickListener { recId++; e.cancel(); ear = null; composer.showRecording(false); composer.recCancel.setOnClickListener { finishRec(false) } }
            e.finish { t -> if (recId != my) return@finish; ear = null; composer.recCancel.setOnClickListener { finishRec(false) }; composer.showRecording(false); insertText(t) }
            return }
        val r = rec ?: return; recTick?.let { removeCallbacks(it) }; val my = ++recId
        if (!send) { r.cancel(); rec = null; composer.showRecording(false); return }
        composer.setBusy(true, "Transcribing…"); val t0 = System.currentTimeMillis()
        val tick = object : Runnable { override fun run() { if (recId != my || !composer.recording) return; val s = ((System.currentTimeMillis() - t0) / 1000).toInt(); composer.setBusy(true, if (s < 2) "Transcribing…" else "Transcribing… ${s}s"); postDelayed(this, 1000) } }; postDelayed(tick, 1000)
        composer.recCancel.setOnClickListener { recId++; rec = null; composer.showRecording(false); composer.recCancel.setOnClickListener { finishRec(false) } }
        Bg.run({ val wav = r.stop() ?: throw Exception("Didn't catch anything"); val b64 = android.util.Base64.encodeToString(wav, android.util.Base64.NO_WRAP); val j = JSONObject(Api.transcribe(b64, "dictation")); if (j.has("error")) throw Exception(j.getString("error")); j.optString("text") }) { res ->
            if (recId != my) return@run; rec = null; composer.recCancel.setOnClickListener { finishRec(false) }; composer.showRecording(false)
            res.onSuccess { t -> post { insertText(t) } }.onFailure { Toaster.show(Fmt.friendly(it)) }
        }
    }
    private fun insertText(t0: String) {
        val t = t0.trim(); if (t.isEmpty()) return Toaster.show("Didn't catch anything")
        val v = composer.text(); composer.setText(((if (v.isNotEmpty() && !v.last().isWhitespace()) "$v " else v) + t).take(8000)); composer.input.requestFocus()
    }

    // ---- Live talk: a full page that listens, asks in this chat, and speaks the answer
    private var talk: Talk? = null; private var talkCb: ((Boolean) -> Unit)? = null; private var talkVoice: Speaker? = null
    private fun startTalk() {
        if (talk != null) return
        if (App.generating || App.busy) return Toaster.show("Wait for this reply to finish")
        if (App.editing != null) return Toaster.show("Finish editing first")
        warmUp()
        Perm.ask(Host.act, Manifest.permission.RECORD_AUDIO) { ok ->
            if (!ok) return@ask Toaster.show("Allow the microphone to talk")
            hush(); hideKeyboard(); talk = Talk(ctx, { t, sp, cb -> talkSend(t, sp, cb) }, { stopGen() }) { talk = null; talkCb = null; talkVoice = null }.also { it.open() }
        }
    }
    /** a spoken turn goes in like a typed one (same chat, same saving); spoken text is already English, so no language check */
    private fun talkSend(t: String, sp: Speaker, cb: (Boolean) -> Unit) {
        if (App.editing != null) return cb(false)
        if (App.busy || App.generating) return waitIdle(t, sp, cb, 0)               // you interrupted him: his reply is being stopped, then yours goes in
        talkCb = cb; talkVoice = sp; langOk = t; composer.setText(t); send()
        if (!App.busy) talkDone(null)
    }
    private fun waitIdle(t: String, sp: Speaker, cb: (Boolean) -> Unit, n: Int) {
        if (n > 40) return cb(false)                                                   // about 6 s: give up
        if (!App.busy && !App.generating) return talkSend(t, sp, cb)
        if (App.generating) stopGen()
        postDelayed({ if (talk != null) waitIdle(t, sp, cb, n + 1) }, 150)
    }
    /** The server voices his reply inside the stream ("voice", then "audio" pieces, then "audio_end"), so no sentence needs a trip of its own.
     *  With a server that does not, the app cuts the text and voices it piece by piece as before. */
    private fun talkEvent(r: Run, ev: JSONObject, content: String) {
        val sp = r.voice ?: return; if (sp !== talkVoice) return                     // a late piece of an interrupted reply never reaches the next one
        when (ev.optString("t")) {
            "voice" -> sp.useClips()
            "delta" -> if (!sp.clips) sp.feed(Md.split(content, true).answer, false)
            "audio" -> sp.clip(ev.optString("text"), ev.optString("a"))
            "audio_end" -> { sp.endClips(); talkVoice = null }
        }
    }
    /** answer = the finished reply (null: none came). The voice may still be arriving after the text is done; the stream's end closes it. */
    private fun talkDone(answer: String?) {
        val cb = talkCb ?: return; talkCb = null; val sp = talkVoice
        if (answer == null) { talkVoice = null; cb(false); return }
        if (sp != null && !sp.clips) { sp.feed(answer, true); talkVoice = null }
        cb(true)
    }
    private fun talkStreamEnd(r: Run) { val sp = r.voice ?: return; if (sp.clips) sp.endClips(); if (talkVoice === sp) talkVoice = null }

    private var say: Speaker? = null; private var sayMsg: Msg? = null; private var sayIco: Ico? = null
    override fun rating(m: Msg) = Feedback.rating(m.id)
    override fun rate(m: Msg, up: Boolean) {
        if (m.id == null) return; val now = Feedback.rating(m.id); val title = App.chat(App.chatId)?.title ?: ""
        when {
            now != 0 && (now > 0) == up -> { Feedback.clear(m); refreshList() }                                     // the same thumb again takes it back
            up -> { Feedback.save(App.chatId, title, App.messages, m, 1, ""); Feedback.justRated = m.id; refreshList() }
            else -> { hideKeyboard(); Dialogs.dislike { note -> Feedback.save(App.chatId, title, App.messages, m, -1, note); Feedback.justRated = m.id; refreshList(); Toaster.show("Thanks, sent") } }
        }
    }
    override fun speaking(m: Msg) = sayMsg === m
    override fun speak(m: Msg, ico: Ico) {
        val was = sayMsg; hush(); if (was === m) return
        val text = m.shown ?: Md.answerOf(m.content)
        val sp = Speaker(ctx); say = sp; sayMsg = m; sayIco = ico; ico.setIcon("stop"); Motion.pop(ico)
        sp.onEnd = { e -> if (say === sp) { hush(); if (e != null) Toaster.show(e) } }
        sp.feed(text, true)
    }
    private fun hush() { val sp = say; say = null; sayMsg = null; val ic = sayIco; sayIco = null; sp?.stop()
        if (ic != null) { if (ic.isAttachedToWindow) ic.setIcon("speaker") else refreshList() } }   // its row was rebuilt meanwhile: redraw so no stale stop icon stays

    // ================================================================ sending
    private var langOk: String? = null
    private fun send() {
        if (App.generating) return stopGen()
        val text = composer.text().trim()
        if (App.editing != null) { if ((text.isNotEmpty() || App.editPrefix.isNotEmpty()) && !App.busy) submitEdit(text); return }
        Commands.parse(text)?.let { (c, arg) -> runCmd(c, arg); return }
        val f = App.file; if ((text.isEmpty() && f == null) || App.busy || (f != null && !f.ok)) return
        if (text.isNotEmpty() && langOk != text) {                                       // first find out what language it is: he only reads English, other languages are translated on the phone
            Tr.detect(text) { l -> if (l != "en" && !Tr.supported(l)) Toaster.show("Xenon can't read that language yet. Please write in English.") else { langOk = text; send() } }
            return
        }
        langOk = null
        val content = ((if (f != null) "[File: ${f.name}]\n${f.text}\n[End of file]\n\n" else "") + text).trim()
        App.busy = true; dropFailed(); removeSupport(); val tmp = Msg(null, "user", content); hideKeyboard()
        composer.setText(""); clearFile(); Cache.saveDraft(App.chatId, ""); syncSend()
        App.messages.add(tmp); adapter.enterMsgs.add(tmp); refreshList(); list.toBottom()
        val title = Fmt.shortTitle(text.ifEmpty { f?.name ?: "New chat" }); val model = currentModel().optString("id", "xenon-lite"); val hadChat = App.chatId
        stream(false, {
            var cid = hadChat
            if (cid == null) { val c = Api.newChat(title, "xenon-lite"); cid = c.id; Commands.adopt(c.id); Bg.ui { App.chats.add(0, c); App.chatId = c.id; sidebar.render() } }
            val saved = Api.addUserMessage(cid, content); Bg.ui { tmp.id = saved.id; refreshList() }; cid
        }) { _ -> App.messages.remove(tmp); refreshList(); composer.setText(text); Toaster.show("Couldn't send. Check your connection.") }
    }
    private fun regenerate0() {
        if (App.busy) return; App.busy = true; syncSend(); dropFailed(); removeSupport()
        if (App.messages.lastOrNull()?.role == "assistant") Feedback.forgetMsg(App.messages.removeAt(App.messages.size - 1))
        refreshList(); stream(true, null) { _ -> }
    }
    override fun regenerate() = regenerate0()
    private fun history(skip: Msg): String {
        val withSearch = App.messages.filter { it !== skip && it.role == "assistant" && it.search != null }.takeLast(2).toSet(); val a = JSONArray()
        for (x in App.messages) { if (x === skip || x.content.isEmpty() || x.role == "support" || x.role == "skel") continue
            val o = jsonOf("role" to x.role, "content" to (if (x.role == "user") x.en ?: x.content else x.content))
            if (x in withSearch) { val s = x.search!!; val res = JSONArray(); val rr = s.optJSONArray("results"); if (rr != null) for (i in 0 until rr.length()) { val r = rr.getJSONObject(i); res.put(jsonOf("domain" to r.opt("domain"), "title" to r.opt("title"), "snippet" to r.opt("snippet"), "url" to r.opt("url"))) }
                o.put("search", jsonOf("query" to s.opt("query"), "results" to res, "sources" to (s.optJSONArray("sources") ?: JSONArray()))) }
            a.put(o) }
        return a.toString()
    }
    /** prep runs on a background thread and returns the chat id; if it fails, the caller undoes the send */
    private fun stream(regen: Boolean, prep: (() -> String)?, onPrepFail: (Throwable) -> Unit) {
        val m = Msg(null, "assistant", ""); App.messages.add(m); adapter.enterMsgs.add(m); Live.clear(); Live.msg = m; Live.t0 = 0; Live.thought = 0
        Live.onRetry = { dropFailed(); regenerate0() }
        setGenerating(true); refreshList(); list.toBottom()
        Tr.prepare(App.messages.filter { it !== m }) {
            m.tl = Tr.target(App.messages)
            val run = Run(m, talkVoice); val hist = history(m); val web = App.webOn(); val cmod = currentModel(); val model = cmod.optString("id", "xenon-lite"); val mspace = cmod.optString("space").ifEmpty { null }; val mthink = levelOf(cmod); val mreply = Math.max(512, cmod.optInt("maxReply", 0)); genSpace = mspace
            Bg.stream {
                val cid: String = try { prep?.invoke() ?: App.chatId!! } catch (e: Throwable) { Bg.ui { Live.clear(); App.messages.remove(m); refreshList(); setGenerating(false); App.busy = false; syncSend(); onPrepFail(e); talkDone(null) }; return@stream }
                try {
                    Api.chat(cid, regen, model, 0.7, 0.9, mreply, web, hist, mspace, mthink, voice = run.voice != null, chatTemp = Commands.temp(cid)) { ev -> Bg.ui { onEvent(run, cid, ev) }; !run.finished || true }
                    Bg.ui { if (!run.finished) finish(run, cid); talkStreamEnd(run) }
                } catch (e: Throwable) { Bg.ui { fail(run, e); talkStreamEnd(run) } }
            }
        }
    }
    private fun onEvent(r: Run, cid: String, ev: JSONObject) {
        val m = r.m
        when (ev.optString("t")) {
            "delta" -> { val now = System.currentTimeMillis(); if (Live.t0 == 0L) Live.t0 = now; m.content += ev.optString("v"); if (Live.thought == 0L && m.content.contains("</think>")) Live.thought = now; scheduleRender(); talkEvent(r, ev, m.content) }
            "voice", "audio", "audio_end" -> talkEvent(r, ev, m.content)
            "status" -> { val v = ev.optString("v"); if (v.isNotEmpty()) Live.status = v else { m.content = ""; Live.status = null }; scheduleRender() }
            "done" -> {
                r.finished = true; ev.optJSONObject("search")?.let { m.search = it }
                if (!ev.isNull("id") && ev.has("id")) m.id = ev.optLong("id"); if (ev.has("tokens") && !ev.isNull("tokens")) m.tokens = ev.optInt("tokens"); if (ev.has("tps") && !ev.isNull("tps")) m.tps = ev.optDouble("tps")
                m.content = (if (ev.has("final") && !ev.isNull("final")) ev.optString("final") else m.content).trim().ifEmpty { "…" }; finish(r, cid)
            }
            "saved" -> { if (!ev.isNull("id") && ev.has("id") && ev.optLong("id") != 0L) { m.id = ev.optLong("id"); Cache.saveMessages(cid, App.messages) } else Toaster.show("Couldn't save that reply") }
            "stopped" -> { r.finished = true; Live.clear(); App.messages.remove(m); refreshList(); endRun(); talkDone(null) }
            "full" -> { r.finished = true; Live.clear(); App.messages.remove(m); refreshList(); setFull(true); endRun(); talkDone(null) }
            "error" -> fail(r, Exception(ev.optString("v")))
        }
    }
    private fun scheduleRender() { if (renderPending) return; renderPending = true; Choreographer.getInstance().postFrameCallback { renderPending = false; val m = Live.msg; val row = liveRow(); if (m != null && row != null) row.bind(m, true) else if (m != null) adapter.notifyDataSetChanged() } }
    private fun finish(r: Run, cid: String) {
        r.finished = true; val m = r.m
        val sp = Md.split(m.content, false); if (sp.think.isNotEmpty() && Live.t0 > 0) m.thinkSecs = ((if (Live.thought > 0) Live.thought else System.currentTimeMillis()) - Live.t0) / 1000.0         // from the first word of the thought to the end of the thought (not the whole reply)
        Live.clear(); App.busy = false; setGenerating(false); refreshList()
        m.tl?.let { tl -> if (sp.answer.isEmpty()) m.tl = null else Tr.fromEnglish(sp.answer, tl) { t -> if (t != null) m.shown = t else m.tl = null; refreshList() } }
        App.chat(cid)?.let { c -> c.updatedAt = java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", java.util.Locale.US).also { it.timeZone = java.util.TimeZone.getTimeZone("UTC") }.format(java.util.Date()) + "Z"; App.chats.remove(c); App.chats.add(0, c); sidebar.render(); Cache.saveChats(App.chats) }
        Cache.saveMessages(cid, App.messages); App.touch()
        val answer = Md.answerOf(m.content).replace(Regex("\\s+"), " ").trim().take(300)
        pf.notifyReply(cid, App.chat(cid)?.title ?: "Xenon", answer, pf.foreground() && App.chatId == cid)
        maybeSupport(cid); syncSend(); talkDone(Md.split(m.content, false).answer)
    }
    private fun fail(r: Run, e: Throwable) { if (r.finished) return; r.finished = true; Live.error = Fmt.friendly(e); App.busy = false; setGenerating(false); refreshList(); syncSend(); talkDone(null) }
    private fun endRun() { App.busy = false; setGenerating(false); syncSend() }
    private fun stopGen() {
        if (!App.generating || App.stopping) return; App.stopping = true; val cid = App.chatId
        Bg.stream { for (i in 0 until 40) { if (!App.generating) break; try { Api.stop(cid, genSpace ?: Cfg.SPACE) } catch (_: Throwable) {}; try { Thread.sleep(400) } catch (_: Throwable) {} } }
    }

    // ---- editing
    override fun edit(m: Msg) {
        if (App.busy) return; val f = Fmt.FILE_RE.find(m.content)
        App.editing = m; App.editPrefix = f?.value ?: ""; clearFile()
        composer.setText(m.content.substring(App.editPrefix.length)); composer.showEdit(true)                          // text first, so the box takes its final shape in one layout pass
        if (f != null) { composer.showChip(f.groupValues[1], "attached"); composer.onChipRemove = { App.editPrefix = ""; clearFile(); syncSend() } }
        composer.input.requestFocus(); syncSend()
        composer.input.post { (ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager).showSoftInput(composer.input, 0) }      // the keyboard comes after the box has settled, not during it
    }
    private fun stopEdit() { App.editing = null; App.editPrefix = ""; clearFile(); composer.showEdit(false); composer.onChipRemove = { clearFile(); syncSend() }; composer.setText(""); syncSend() }
    private fun submitEdit(text: String) {
        val m = App.editing ?: return; val prefix = App.editPrefix; val content = (prefix + text).trim(); if (content.isEmpty()) return
        App.busy = true; syncSend(); stopEdit(); hideKeyboard()
        val i = App.messages.indexOfFirst { it.id == m.id && m.id != null }; if (i < 0) { App.busy = false; syncSend(); return }
        App.messages = ArrayList(App.messages.subList(0, i + 1)); App.messages[i].content = content; App.messages[i].lang = null; App.messages[i].en = null; refreshList()
        val fm = Fmt.FILE_RE.find(prefix); val titleSrc = text.ifEmpty { fm?.groupValues?.get(1) ?: "New chat" }; val cid = App.chatId!!
        stream(true, {
            Api.editMessage(m.id!!, content)
            if (i == 0) { val t = Fmt.shortTitle(titleSrc); try { Api.renameChat(cid, t); Bg.ui { App.chat(cid)?.title = t; sidebar.render(); Cache.saveChats(App.chats) } } catch (_: Throwable) {} }
            Api.deleteAfter(cid, m.id!!); val mid = m.id!!; Bg.ui { Feedback.forgetAfter(cid, mid) }; cid
        }) { _ -> Toaster.show("Edit failed"); openChat(cid) }
    }

    // ================================================================ row actions
    override fun copy(text: String, done: () -> Unit) { (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Xenon", text)); done() }
    override fun openFile(name: String, text: String) { hideKeyboard(); Dialogs.fileViewer(name, text) }
    override fun openSource(r: JSONObject) {
        val url = r.optString("url"); if (!url.startsWith("https://", true)) return Toaster.show("Blocked: that link isn't secure")
        if (r.optBoolean("safe")) return pf.openUrl(url)
        Toaster.show("Checking the link…"); Bg.run({ Api.checkLink(url) }) { res -> if (res.getOrDefault(false)) pf.openUrl(url) else Toaster.show("Blocked: that link isn't safe") }
    }
    private fun maybeSupport(cid: String) {
        if (Prefs.str("support") == "off") return
        val n = App.messages.count { it.role == "user" }; val key = "$cid:$n"; if ((n != 3 && n != 15) || !supportShown.add(key)) return
        val sm = Msg(null, "support", ""); App.messages.add(sm); adapter.enterMsgs.add(sm); refreshList(); list.toBottom()
    }
    override fun supportOpen() { Prefs.set("support", "off"); removeSupport(); refreshList(); pf.openUrl(Cfg.KOFI) }
    override fun supportDismiss() { Prefs.set("support", "off"); removeSupport(); refreshList() }

    // ================================================================ sidebar: profile + settings
    /** Settings is one full page: the profile (photo, name), Notifications, App, then the account. The profile row and the gear both open it. */
    override fun settings() { close(); openSettings() }
    override fun profile() { close(); openSettings() }
    fun onUpdateState(j: JSONObject) { sidebar.dot.visibility = if (j.optString("state") == "available") VISIBLE else GONE; Settings.listener?.invoke(j) }
    private fun openSettings() {
        val s = Page("Settings")
        val pfp = FrameLayout(ctx); val av = AvatarView(ctx); av.set(avatarBmp, App.name); val big = ctx.px(112f)
        pfp.addView(av, FrameLayout.LayoutParams(MATCH, MATCH)); val spin = object : View(ctx) { private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Pal.TEXT; strokeWidth = ctx.fdp(2f) }; private var a: ValueAnimator? = null      // uploading: a ring that waits (pulses), like the website
            override fun onVisibilityAggregated(isVisible: Boolean) { super.onVisibilityAggregated(isVisible); a?.cancel(); a = if (isVisible) Motion.pulse { alpha = it } else null }
            override fun onDetachedFromWindow() { a?.cancel(); a = null; super.onDetachedFromWindow() }
            override fun onDraw(c: Canvas) { c.drawCircle(width / 2f, height / 2f, width / 2f - ctx.fdp(1f), p) } }
        spin.visibility = GONE; pfp.addView(spin, FrameLayout.LayoutParams(MATCH, MATCH))
        val cam = FrameLayout(ctx).apply { background = box(Pal.TEXT, 999f, ctx, Pal.RAISE, 3f) }; cam.addView(Ico(ctx, "camera", 16, 2f, Pal.INK), FrameLayout.LayoutParams(ctx.px(16f), ctx.px(16f), Gravity.CENTER))
        pfp.addView(cam, FrameLayout.LayoutParams(ctx.px(34f), ctx.px(34f), Gravity.BOTTOM or Gravity.END).apply { rightMargin = ctx.px(2f); bottomMargin = ctx.px(2f) })
        val holder = FrameLayout(ctx); holder.addView(pfp, FrameLayout.LayoutParams(big, big, Gravity.CENTER_HORIZONTAL))
        pfp.isClickable = true; pfp.pressFx()
        val setBusy = { b: Boolean -> spin.visibility = if (b) VISIBLE else GONE }
        pfp.setOnClickListener {
            if (App.avatarPath == null) pickAvatar(av, setBusy)
            else Pop.show(pfp, listOf(MenuItem("Change photo", "camera") { pickAvatar(av, setBusy) }, MenuItem("Remove photo", "trash", kind = "danger") { removeAvatar(av) }), above = false, widthDp = 230, gapDp = 10f, center = true)
        }
        s.add(holder, 4f)
        val lab = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }; lab.addView(text(ctx, "Display name", 13f, Pal.MUTED)); val nm = field(ctx, "", sizeDp = 13f).apply { setText(App.name); filters = arrayOf(android.text.InputFilter.LengthFilter(40)) }; lab.addView(nm, lp(MATCH, WRAP).apply { topMargin = ctx.px(8f) }); s.add(lab)
        val save = button(ctx, "Save", "primary"); s.add(save)
        save.setOnClickListener {
            val n = nm.text.toString().trim().take(40); if (n.isEmpty()) { nm.requestFocus(); return@setOnClickListener }
            save.isEnabled = false; save.alpha = 0.4f
            Bg.run({ Api.setName(n) }) { r -> save.isEnabled = true; save.alpha = 1f; if (r.isFailure) Toaster.show("Couldn't save") else { App.name = n; Cache.saveProfile(n, App.avatarPath); paintProfile(); nm.clearFocus(); Toaster.show("Saved") } }
        }
        val list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        list.addView(View(ctx).apply { setBackgroundColor(Pal.LINE) }, lp(MATCH, ctx.px(1f))); list.addView(View(ctx), lp(MATCH, ctx.px(8f)))
        fun item(icon: String, label: String, color: Int, tap: () -> Unit) = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(ctx.px(16f), ctx.px(13f), ctx.px(16f), ctx.px(13f)); isClickable = true; pressFx()
            addView(Ico(ctx, icon, 20, 1.8f, color), LinearLayout.LayoutParams(ctx.px(20f), ctx.px(20f)).apply { rightMargin = ctx.px(12f) }); addView(text(ctx, label, 15f, color)); setOnClickListener { tap() } }
        fun bleed() = lp(MATCH, WRAP).apply { leftMargin = -ctx.px(10f); rightMargin = -ctx.px(10f) }
        list.addView(item("link", "Privacy policy", Pal.MUTED) { pf.openUrl("${Cfg.SITE}/#privacy") }, bleed())
        list.addView(item("out", "Sign out", Pal.MUTED) { s.close { signOut() } }, bleed())
        list.addView(item("trash", "Delete account", Pal.DANGER) { s.close { deleteAccount() } }, bleed())
        Dialogs.settings(s, pf.version(), { pf.updateState() }, { pf.checkUpdate() }, { pf.installUpdate() }, { pf.notifOn() }, { on -> pf.setNotif(on) })
        s.add(list, 12f)
        s.onClose = { Settings.listener = null }; s.show()
    }
    private fun pickAvatar(av: AvatarView, busy: (Boolean) -> Unit) {
        pf.pickImage { uri ->
            if (uri == null) return@pickImage
            Bg.run({ val bytes = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }; val gif = bytes.size > 6 && String(bytes, 0, 4, Charsets.ISO_8859_1) == "GIF8"
                if (gif && bytes.size > 15 * 1024 * 1024) throw Exception("That GIF is too big (max 15 MB).")
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                if (o.outWidth <= 0) throw Exception("Use a PNG, JPG, WebP or GIF.")
                var sample = 1; while (Math.max(o.outWidth, o.outHeight) / sample > 2400) sample *= 2
                val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: throw Exception("Couldn't open that picture.")
                Triple(bytes, bmp, Pair(gif, sample)) }) { r ->
                r.onFailure { Toaster.show(it.message ?: "Couldn't open that picture.") }.onSuccess { (bytes, bmp, meta) ->
                    Dialogs.crop(bmp, if (meta.first) bytes else null) { c ->
                        if (c == null) return@crop; busy(true)
                        Bg.run({ val gif = meta.first; val path = "${Session.userId}/avatar-${System.currentTimeMillis()}.${if (gif) "gif" else "webp"}"
                            val data: ByteArray = if (gif) { val s = Api.cropGif(android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP), (c.x * meta.second).toDouble(), (c.y * meta.second).toDouble(), (c.size * meta.second).toDouble()); if (s.startsWith("ERR")) throw Exception(s.removePrefix("ERR").trim()); android.util.Base64.decode(s, android.util.Base64.DEFAULT) }
                            else { val out = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888); Canvas(out).drawBitmap(bmp, android.graphics.Rect(c.x.toInt(), c.y.toInt(), (c.x + c.size).toInt(), (c.y + c.size).toInt()), android.graphics.Rect(0, 0, 256, 256), Paint(Paint.FILTER_BITMAP_FLAG)); val bo = ByteArrayOutputStream(); @Suppress("DEPRECATION") out.compress(Bitmap.CompressFormat.WEBP, 92, bo); bo.toByteArray() }
                            Api.uploadAvatar(path, data, if (gif) "image/gif" else "image/webp"); val old = App.avatarPath; Api.setAvatar(path); if (old != null) Api.removeAvatar(old); path }) { res ->
                            busy(false); res.onSuccess { p -> App.avatarPath = p; Cache.saveProfile(App.name, p); Avatars.load(p) { b -> avatarBmp = b; av.set(b, App.name); paintProfile() }; Toaster.show("Photo updated") }.onFailure { Toaster.show(it.message?.takeIf { m -> m.length < 90 } ?: "Upload failed. Try another picture.") } }
                    }
                }
            }
        }
    }
    private fun removeAvatar(av: AvatarView) {
        val old = App.avatarPath ?: return
        Bg.run({ Api.setAvatar(null); Api.removeAvatar(old) }) { r -> if (r.isFailure) Toaster.show("Couldn't remove photo") else { App.avatarPath = null; avatarBmp = null; Cache.saveProfile(App.name, null); av.set(null, App.name); paintProfile(); Toaster.show("Photo removed") } }
    }
    private fun signOut() {
        Dialogs.passwordGate("Sign out?", "Enter your password to sign out.", "Sign out", false, { pw -> if (Session.verifyPassword(pw)) null else "Wrong password." }) { ok -> if (ok) { Cache.wipeUser(); Session.signOut(); pf.signedOut() } }
    }
    private fun deleteAccount() {
        Dialogs.passwordGate("Delete your account?", "Your login, chats, messages and profile picture are deleted forever. Enter your password to confirm.", "Delete account", true, { pw -> val r = Api.deleteAccount(pw); if (r == "OK") null else r.replace(Regex("^ERR\\s*"), "").ifEmpty { "Something went wrong." } }) { ok -> if (ok) { Cache.wipeUser(); Session.wipeLocal(); pf.signedOut(); Toaster.show("Account deleted") } }
    }

    /** back button: close what is open on this screen. Returns true if it did. */
    /** nothing in progress that a rebuild (new light/dark colours) would lose */
    fun quiet() = !composer.recording && App.editing == null && rec == null
    fun handleBack(): Boolean {
        if (composer.recording) { finishRec(false); return true }
        if (App.editing != null) { stopEdit(); return true }
        return false
    }
    fun openChatFromNotification(id: String) { if (App.chats.any { it.id == id }) openChat(id) else loadChats { openChat(id) } }
}
