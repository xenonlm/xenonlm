package com.xenonlm.app

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.AccelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.ArrayList
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * XenonLM's own file picker, shown as a floating bottom sheet (about 75% of the screen).
 * Folders are file types (.txt, .pdf, .mp3 ...), newest first; inside a folder the files are grouped by day.
 * Search finds types and files ("txt", ".txt" and "text" all bring up the text folder).
 * Reading the phone, indexing and searching run on a background thread, so opening folders and typing are instant.
 */
class FilePickerActivity : Activity() {
    private class Item(val path: String, val name: String, val lname: String, val ext: String, val size: Long, val mtime: Long)

    private sealed class Row {
        class Header(val text: String) : Row()
        class TypeRow(val ext: String, val count: Int, val latest: Long) : Row()
        class FileRow(val item: Item) : Row()
    }

    // ---- navigation state (UI thread)
    private var typeExt: String? = null
    private var query = ""
    @Volatile private var reqId = 0

    // ---- data (worker thread only)
    private val items = ArrayList<Item>()
    private var byExt: Map<String, List<Item>> = emptyMap()          // each list newest first
    private var typeRows: List<Row.TypeRow> = emptyList()            // newest folder first
    private val worker = Executors.newSingleThreadExecutor()
    private val thumbPool = Executors.newFixedThreadPool(2)
    @Volatile private var cancelled = false
    @Volatile private var scanDone = false

    private val ui = Handler(Looper.getMainLooper())
    private var allowed: Set<String> = emptySet()
    private var baseTitle = "Upload a file"
    private var scanStarted = false
    private val rows = ArrayList<Row>()

    private lateinit var root: FrameLayout
    private lateinit var sheet: LinearLayout
    private lateinit var scrim: View
    private lateinit var list: ListView
    private lateinit var titleView: TextView
    private lateinit var crumb: TextView
    private lateinit var backBtn: View
    private lateinit var search: EditText
    private lateinit var clear: View
    private lateinit var empty: TextView
    private lateinit var permBox: LinearLayout
    private lateinit var adapter: RowAdapter
    private val thumbs = object : LruCache<String, Bitmap>(64) {}
    private var closing = false
    private var padL = 0
    private var padR = 0
    private var padB = 0
    private var padT = 0

    // ------------------------------------------------------------------ lifecycle
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        edgeToEdgeWindow()
        baseTitle = intent.getStringExtra("title") ?: "Upload a file"
        allowed = parseAccept(intent.getStringArrayExtra("accept") ?: emptyArray())
        buildUi()
        lightIconsOnDark()
        overridePendingTransition(0, 0)
    }

    override fun onResume() {
        super.onResume()
        if (hasAccess()) {
            permBox.visibility = View.GONE
            if (!scanStarted) startScan()
        } else {
            permBox.visibility = View.VISIBLE
        }
    }

    override fun onDestroy() {
        cancelled = true
        worker.shutdownNow()
        thumbPool.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (query.isNotEmpty()) { search.setText(""); return }
        if (typeExt != null) { goUp() } else dismiss(false, null)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(0, 0)
    }

    // ------------------------------------------------------------------ access
    private fun hasAccess(): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun askAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE), 21)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 21 && hasAccess()) {
            permBox.visibility = View.GONE
            if (!scanStarted) startScan()
        }
    }

    private fun parseAccept(acc: Array<String>): Set<String> {
        val out = HashSet<String>()
        for (raw in acc) for (t in raw.split(",")) {
            val s = t.trim().lowercase()
            when {
                s.startsWith(".") -> out.add(s.substring(1))
                s == "audio/*" || s.startsWith("audio/") -> out.addAll(AUDIO)
                s == "image/*" || s.startsWith("image/") -> out.addAll(IMAGE)
                s == "text/*" -> out.addAll(TEXTY)
                s == "text/plain" -> out.add("txt")
                s == "text/markdown" -> out.add("md")
                s == "text/csv" -> out.add("csv")
                s == "application/pdf" -> out.add("pdf")
                s == "application/json" -> out.add("json")
            }
        }
        return if (out.isEmpty()) TEXTY + AUDIO + IMAGE + setOf("pdf") else out
    }

    // ------------------------------------------------------------------ reading the phone (background)
    private fun cacheFile(): File = File(cacheDir, "files-" + allowed.sorted().joinToString(",").hashCode() + ".tsv")

    private fun setItems(list: List<Item>) {                        // worker thread: replace the data and build the folder index once
        items.clear(); items.addAll(list)
        val map = HashMap<String, ArrayList<Item>>()
        for (i in items) map.getOrPut(i.ext) { ArrayList() }.add(i)
        val rowsOut = ArrayList<Row.TypeRow>()
        for ((e, l) in map) { l.sortByDescending { it.mtime }; rowsOut.add(Row.TypeRow(e, l.size, l[0].mtime)) }
        rowsOut.sortByDescending { it.latest }
        byExt = map
        typeRows = rowsOut
    }

    private fun startScan() {
        scanStarted = true
        // 1) what we found last time: shown at once
        worker.execute {
            try {
                val f = cacheFile()
                if (f.exists()) {
                    val loaded = ArrayList<Item>()
                    f.forEachLine { line ->
                        val p = line.split('\t')
                        if (p.size == 3) {
                            val n = p[0].substringAfterLast('/')
                            loaded.add(Item(p[0], n, n.lowercase(), n.substringAfterLast('.', "").lowercase(), p[1].toLongOrNull() ?: 0, p[2].toLongOrNull() ?: 0))
                        }
                    }
                    setItems(loaded)
                    recompute(0)
                }
            } catch (e: Exception) {
            }
        }
        // 2) a fresh look through the phone
        Thread {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
            val root = Environment.getExternalStorageDirectory()
            val stack = java.util.ArrayDeque<Pair<File, Int>>()
            stack.add(Pair(root, 0))
            val fresh = ArrayList<Item>()
            var total = 0
            while (stack.isNotEmpty() && !cancelled && total < 150000) {
                val (dir, depth) = stack.removeLast()
                val kids = dir.listFiles() ?: continue
                for (f in kids) {
                    val n = f.name
                    if (n.startsWith(".")) continue
                    if (f.isDirectory) {
                        if (depth == 0 && n == "Android") continue
                        if (n == "node_modules" || depth >= 12) continue
                        stack.add(Pair(f, depth + 1))
                    } else {
                        val dot = n.lastIndexOf('.')
                        if (dot <= 0) continue
                        val ext = n.substring(dot + 1).lowercase()
                        if (ext in allowed) { fresh.add(Item(f.absolutePath, n, n.lowercase(), ext, f.length(), f.lastModified())); total++ }
                    }
                }
            }
            if (cancelled) return@Thread
            scanDone = true
            try { worker.execute { setItems(fresh); recompute(0) } } catch (e: Exception) { }
            try {
                cacheFile().bufferedWriter().use { w -> for (i in fresh) w.write("${i.path}\t${i.size}\t${i.mtime}\n") }
            } catch (e: Exception) {
            }
        }.start()
    }

    // ------------------------------------------------------------------ names, icons, grouping
    private fun label(ext: String): String = when (ext) {
        "txt" -> "Text files"; "md", "markdown" -> "Markdown"; "pdf" -> "PDF documents"; "csv" -> "CSV tables"; "tsv" -> "TSV tables"
        "json", "jsonl" -> "JSON"; "xml" -> "XML"; "html", "htm" -> "Web pages"; "log" -> "Log files"; "yaml", "yml" -> "YAML"
        "ini" -> "INI settings"; "toml" -> "TOML settings"; "srt", "vtt" -> "Subtitles"
        "mp3" -> "MP3 audio"; "wav" -> "WAV audio"; "m4a" -> "M4A audio"; "aac" -> "AAC audio"; "ogg", "oga", "opus" -> "Ogg audio"
        "flac" -> "FLAC audio"; "weba" -> "WebM audio"; "png", "jpg", "jpeg", "gif", "webp" -> ext.uppercase() + " pictures"
        else -> ext.uppercase() + " files"
    }

    private fun kindOf(ext: String): Int = when (ext) {
        in AUDIO -> Glyph.AUDIO
        "csv", "tsv" -> Glyph.TABLE
        "json", "jsonl", "xml", "html", "htm", "yaml", "yml", "ini", "toml" -> Glyph.CODE
        "srt", "vtt" -> Glyph.SUBS
        else -> Glyph.FILE
    }

    private fun aliases(ext: String): List<String> = when (ext) {
        "txt" -> listOf("text", "plain", "note", "notes")
        "md", "markdown" -> listOf("markdown", "readme")
        "pdf" -> listOf("document", "documents", "doc")
        "csv", "tsv" -> listOf("spreadsheet", "table", "tables")
        "json", "jsonl" -> listOf("data")
        "html", "htm" -> listOf("web", "page", "website")
        "log" -> listOf("logs")
        "srt", "vtt" -> listOf("subtitle", "subtitles", "captions")
        "yaml", "yml", "ini", "toml" -> listOf("config", "settings")
        in AUDIO -> listOf("audio", "music", "sound", "song", "songs", "voice", "recording")
        in IMAGE -> listOf("image", "images", "photo", "photos", "picture", "pictures", "pic", "img")
        else -> emptyList()
    }

    private fun typeMatches(ext: String, q: String): Boolean = ext.startsWith(q) || label(ext).lowercase().contains(q) || aliases(ext).any { it.startsWith(q) }

    private fun dayHeader(ms: Long): String {
        fun startOfDay(t: Long): Long { val c = Calendar.getInstance(); c.timeInMillis = t; c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0); return c.timeInMillis }
        val days = ((startOfDay(System.currentTimeMillis()) - startOfDay(ms)) / 86_400_000L).toInt()
        return when {
            days <= 0 -> "Today"
            days == 1 -> "Yesterday"
            days < 7 -> "This week"
            days < 31 -> "This month"
            else -> SimpleDateFormat("MMMM yyyy", Locale.US).format(Date(ms))
        }
    }

    // ------------------------------------------------------------------ what to show (worker; reads only the prepared index)
    /** anim: 0 none, 1 slide forward, -1 slide back, 2 fade */
    private fun recompute(anim: Int) {
        val type = typeExt
        val q = query.trim().lowercase().removePrefix(".")
        val id = ++reqId
        val out = ArrayList<Row>()
        if (type != null) {
            val src = byExt[type] ?: emptyList()
            var shown = 0
            var last = ""
            for (f in src) {
                if (q.isNotEmpty() && !f.lname.contains(q)) continue
                val h = dayHeader(f.mtime)
                if (h != last) { out.add(Row.Header(h)); last = h }
                out.add(Row.FileRow(f))
                if (++shown >= 500) break
            }
        } else if (q.isEmpty()) {
            out.addAll(typeRows)
        } else {
            val folders = typeRows.filter { typeMatches(it.ext, q) }
            val files = ArrayList<Item>()
            for (i in items) if (i.lname.contains(q)) files.add(i)
            files.sortByDescending { it.mtime }
            if (folders.isNotEmpty()) { out.add(Row.Header("Folders")); out.addAll(folders) }
            if (files.isNotEmpty()) { out.add(Row.Header("Files")); for (f in files.take(150)) out.add(Row.FileRow(f)) }
        }
        val itemCount = items.size
        ui.post {
            if (cancelled || id != reqId) return@post
            rows.clear(); rows.addAll(out)
            adapter.notifyDataSetChanged()
            titleView.text = if (type != null) label(type) else baseTitle
            crumb.text = when {
                type != null -> "." + type
                scanDone || itemCount > 0 -> if (itemCount == 0) "" else "Choose a folder"
                else -> "Looking through your files…"
            }
            backBtn.visibility = if (type != null) View.VISIBLE else View.GONE
            empty.visibility = if (out.isEmpty() && hasAccess()) View.VISIBLE else View.GONE
            empty.text = when {
                !scanDone && itemCount == 0 -> "Looking through your files…"
                q.isNotEmpty() -> "Nothing found"
                else -> "No matching files on this phone"
            }
            animateList(anim)
        }
    }

    private fun requestRecompute(anim: Int) {
        try { worker.execute { recompute(anim) } } catch (e: Exception) { }
    }

    private fun animateList(anim: Int) {
        if (anim == 0) return
        list.animate().cancel()
        val d = dpf(26)
        list.alpha = 0f
        list.translationX = when (anim) { 1 -> d; -1 -> -d; else -> 0f }
        list.setSelection(0)
        list.animate().alpha(1f).translationX(0f).setDuration(200).setInterpolator(DecelerateInterpolator(1.6f)).start()
    }

    private fun dpf(v: Int): Float = v * resources.displayMetrics.density

    // ------------------------------------------------------------------ navigation
    private fun openType(ext: String) {
        typeExt = ext
        titleView.text = label(ext)                                   // react at once, the list follows in a moment
        search.setText("")
        requestRecompute(1)
    }

    private fun goUp() {
        typeExt = null
        search.setText("")
        requestRecompute(-1)
    }

    private fun pick(item: Item) {
        val data = Intent()
        data.data = Uri.fromFile(File(item.path))
        dismiss(true, data)
    }

    // ------------------------------------------------------------------ the sheet
    private fun dismiss(ok: Boolean, data: Intent?) {
        if (closing) return
        closing = true
        setResult(if (ok) RESULT_OK else RESULT_CANCELED, data)
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
        scrim.animate().alpha(0f).setDuration(200).start()
        sheet.animate().translationY(sheet.height.toFloat() + padB + dpf(24)).setDuration(220).setInterpolator(AccelerateInterpolator(1.4f))
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: Animator) { finish() }
            }).start()
    }

    private fun layoutSheet() {
        val lp = sheet.layoutParams as FrameLayout.LayoutParams
        val m = dp(8)
        lp.leftMargin = maxOf(padL, m)
        lp.rightMargin = maxOf(padR, m)
        lp.bottomMargin = padB + dp(10)                               // keeps clear of the gesture bar and the rounded screen corners
        val avail = root.height - lp.bottomMargin - padT - dp(16)
        val want = minOf((resources.displayMetrics.heightPixels * 0.75f).toInt(), if (avail > 0) avail else Int.MAX_VALUE)
        lp.height = want
        sheet.layoutParams = lp
    }

    private fun buildUi() {
        root = FrameLayout(this)
        root.setBackgroundColor(Color.TRANSPARENT)

        scrim = View(this)
        scrim.setBackgroundColor(Color.parseColor("#99000000"))
        scrim.alpha = 0f
        scrim.setOnClickListener { dismiss(false, null) }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        sheet = LinearLayout(this)
        sheet.orientation = LinearLayout.VERTICAL
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#0B0B0C"))
        bg.cornerRadius = dpf(30)
        bg.setStroke(dp(1), Pal.S3)
        sheet.background = bg
        sheet.clipToOutline = true
        sheet.isClickable = true
        root.addView(sheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (resources.displayMetrics.heightPixels * 0.75f).toInt(), Gravity.BOTTOM))

        // header: handle + title row (drag it down to close)
        val header = LinearLayout(this)
        header.orientation = LinearLayout.VERTICAL
        val handle = View(this)
        handle.background = roundedBg(Pal.S3, dp(3).toFloat())
        val hl = LinearLayout.LayoutParams(dp(40), dp(5))
        hl.gravity = Gravity.CENTER_HORIZONTAL
        hl.topMargin = dp(10)
        header.addView(handle, hl)

        val bar = LinearLayout(this)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.setPadding(dp(8), dp(4), dp(8), 0)
        val back = FrameLayout(this)
        back.setOnClickListener { onBackPressed() }
        back.background = pressableBg(Color.TRANSPARENT, Pal.S2, dp(24).toFloat())
        back.addView(Glyph(this, Glyph.BACK, Pal.TEXT), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        back.visibility = View.GONE
        backBtn = back
        bar.addView(back, LinearLayout.LayoutParams(dp(44), dp(44)))
        val col = LinearLayout(this)
        col.orientation = LinearLayout.VERTICAL
        col.setPadding(dp(14), 0, 0, 0)
        titleView = TextView(this)
        titleView.setTextColor(Pal.TEXT)
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        titleView.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
        titleView.maxLines = 1
        titleView.ellipsize = TextUtils.TruncateAt.END
        crumb = TextView(this)
        crumb.setTextColor(Pal.MUTED)
        crumb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        crumb.maxLines = 1
        crumb.ellipsize = TextUtils.TruncateAt.END
        col.addView(titleView)
        col.addView(crumb)
        bar.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val closeBtn = FrameLayout(this)
        closeBtn.setOnClickListener { dismiss(false, null) }
        closeBtn.background = pressableBg(Color.TRANSPARENT, Pal.S2, dp(24).toFloat())
        closeBtn.addView(Glyph(this, Glyph.CLEAR, Pal.MUTED), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        bar.addView(closeBtn, LinearLayout.LayoutParams(dp(44), dp(44)))
        header.addView(bar)
        sheet.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        attachDrag(header)

        // search
        val sb = LinearLayout(this)
        sb.orientation = LinearLayout.HORIZONTAL
        sb.gravity = Gravity.CENTER_VERTICAL
        sb.background = roundedBg(Pal.S2, dp(24).toFloat())
        sb.setPadding(dp(16), 0, dp(6), 0)
        sb.addView(Glyph(this, Glyph.SEARCH, Pal.MUTED), LinearLayout.LayoutParams(dp(20), dp(20)))
        search = EditText(this)
        search.hint = "Search files, or a type like txt"
        search.setHintTextColor(Pal.FAINT)
        search.setTextColor(Pal.TEXT)
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        search.background = null
        search.isSingleLine = true
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        search.setPadding(dp(12), 0, dp(8), 0)
        sb.addView(search, LinearLayout.LayoutParams(0, dp(48), 1f))
        val clearBox = FrameLayout(this)
        clearBox.addView(Glyph(this, Glyph.CLEAR, Pal.MUTED), FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        clearBox.setOnClickListener { search.setText("") }
        clearBox.visibility = View.GONE
        clear = clearBox
        sb.addView(clearBox, LinearLayout.LayoutParams(dp(40), dp(40)))
        val sbLp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        sbLp.setMargins(dp(16), dp(10), dp(16), dp(6))
        sheet.addView(sb, sbLp)
        var typing: Runnable? = null
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString() ?: ""
                clear.visibility = if (query.isEmpty()) View.GONE else View.VISIBLE
                typing?.let { ui.removeCallbacks(it) }                                  // wait for a short pause in typing, then search off the UI thread
                val run = Runnable { requestRecompute(0) }
                typing = run
                ui.postDelayed(run, 70)
            }
        })
        search.setOnEditorActionListener { v, id, _ ->
            if (id == EditorInfo.IME_ACTION_SEARCH) {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(v.windowToken, 0)
                true
            } else false
        }

        // list + empty + permission
        val body = FrameLayout(this)
        list = ListView(this)
        list.divider = null
        list.dividerHeight = 0
        list.selector = ColorDrawable(Color.TRANSPARENT)                                  // no system highlight (it ran edge to edge); rows draw their own inset highlight
        list.isVerticalScrollBarEnabled = false
        list.overScrollMode = View.OVER_SCROLL_NEVER
        list.setBackgroundColor(Color.TRANSPARENT)
        list.clipToPadding = false
        list.setPadding(0, dp(4), 0, dp(24))
        adapter = RowAdapter()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ ->
            if (pos < 0 || pos >= rows.size) return@setOnItemClickListener
            when (val row = rows[pos]) {
                is Row.TypeRow -> openType(row.ext)
                is Row.FileRow -> pick(row.item)
                else -> {}
            }
        }
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(v: AbsListView, state: Int) {
                if (state != AbsListView.OnScrollListener.SCROLL_STATE_IDLE) {
                    for (i in 0 until v.childCount) v.getChildAt(i).isPressed = false     // a row never stays lit while you scroll
                }
                if (state == AbsListView.OnScrollListener.SCROLL_STATE_TOUCH_SCROLL) {
                    (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(search.windowToken, 0)
                }
            }
            override fun onScroll(v: AbsListView, a: Int, b: Int, c: Int) {}
        })
        body.addView(list, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        empty = TextView(this)
        empty.setTextColor(Pal.MUTED)
        empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        empty.gravity = Gravity.CENTER
        empty.visibility = View.GONE
        body.addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        permBox = LinearLayout(this)
        permBox.orientation = LinearLayout.VERTICAL
        permBox.gravity = Gravity.CENTER
        permBox.setPadding(dp(32), dp(24), dp(32), dp(24))
        val pt = TextView(this)
        pt.text = "Allow access to your files"
        pt.setTextColor(Pal.TEXT)
        pt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        pt.gravity = Gravity.CENTER
        val pb = TextView(this)
        pb.text = "To show your files in folders by type, XenonLM needs “All files access”. Nothing leaves your phone until you pick a file."
        pb.setTextColor(Pal.MUTED)
        pb.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        pb.gravity = Gravity.CENTER
        pb.setPadding(0, dp(10), 0, dp(22))
        val pbtn = Button(this)
        pbtn.text = "Open settings"
        pbtn.isAllCaps = false
        pbtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        pbtn.setTextColor(Color.BLACK)
        pbtn.stateListAnimator = null
        pbtn.background = pressableBg(Pal.TEXT, Color.parseColor("#D4D4D8"), dp(100).toFloat())
        pbtn.setPadding(dp(32), 0, dp(32), 0)
        pbtn.setOnClickListener { askAccess() }
        permBox.addView(pt)
        permBox.addView(pb)
        permBox.addView(pbtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(52)))
        permBox.visibility = View.GONE
        body.addView(permBox, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        sheet.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(root)
        titleView.text = baseTitle
        crumb.text = "Looking through your files…"

        // the sheet floats clear of the system bars, the camera cut-out and the keyboard
        if (Build.VERSION.SDK_INT >= 30) {
            root.setOnApplyWindowInsetsListener { _, insets ->
                try {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    val ime = insets.getInsets(WindowInsets.Type.ime()).bottom
                    padL = bars.left; padR = bars.right; padT = bars.top
                    padB = maxOf(bars.bottom, ime)
                    layoutSheet()
                    WindowInsets.CONSUMED
                } catch (t: Throwable) {
                    insets
                }
            }
        }
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> }
        root.post {
            layoutSheet()
            sheet.visibility = View.INVISIBLE
            sheet.post {
                sheet.translationY = sheet.height.toFloat() + padB + dpf(24)
                sheet.visibility = View.VISIBLE
                sheet.animate().translationY(0f).setDuration(300).setInterpolator(DecelerateInterpolator(1.8f)).start()
                scrim.animate().alpha(1f).setDuration(260).start()
            }
        }
    }

    /** drag the header down to close the sheet */
    private fun attachDrag(v: View) {
        var startY = 0f
        var dragging = false
        v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startY = e.rawY; dragging = true; sheet.animate().cancel(); true }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val dy = maxOf(0f, e.rawY - startY)
                        sheet.translationY = dy
                        scrim.alpha = 1f - minOf(1f, dy / sheet.height)
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    if (sheet.translationY > sheet.height * 0.25f) dismiss(false, null)
                    else {
                        sheet.animate().translationY(0f).setDuration(200).setInterpolator(DecelerateInterpolator()).start()
                        scrim.animate().alpha(1f).setDuration(200).start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    // ------------------------------------------------------------------ list rows
    private class H0(val v: TextView)
    private class H1(val title: TextView, val sub: TextView, val chip: TextView, val glyphBox: FrameLayout, val wrap: FrameLayout)
    private class H2(val name: TextView, val sub: TextView, val glyphBox: FrameLayout, val thumb: ImageView, val wrap: FrameLayout)

    private fun tile(kind: Int, size: Int): Pair<FrameLayout, Glyph> {
        val box = FrameLayout(this)
        box.background = roundedBg(Pal.S2, dp(13).toFloat())
        val g = Glyph(this, kind, Pal.TEXT)
        box.addView(g, FrameLayout.LayoutParams(dp(size), dp(size), Gravity.CENTER))
        return Pair(box, g)
    }

    private inner class RowAdapter : BaseAdapter() {
        override fun getCount(): Int = rows.size
        override fun getItem(position: Int): Any = rows[position]
        override fun getItemId(position: Int): Long = position.toLong()
        override fun getViewTypeCount(): Int = 3
        override fun getItemViewType(position: Int): Int = when (rows[position]) { is Row.Header -> 0; is Row.TypeRow -> 1; is Row.FileRow -> 2 }
        override fun isEnabled(position: Int): Boolean = rows[position] !is Row.Header

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val v = when (val r = rows[position]) {
                is Row.Header -> header(r, convertView)
                is Row.TypeRow -> folder(r, convertView)
                is Row.FileRow -> file(r, convertView)
            }
            v.isPressed = false
            return v
        }

        private fun header(r: Row.Header, cv: View?): View {
            val h = (cv?.tag as? H0) ?: run {
                val t = TextView(this@FilePickerActivity)
                t.setTextColor(Pal.FAINT)
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                t.typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
                t.letterSpacing = 0.05f
                t.setPadding(dp(26), dp(16), dp(26), dp(6))
                val hh = H0(t)
                t.tag = hh
                hh
            }
            h.v.text = r.text.uppercase()
            return h.v
        }

        private fun folder(r: Row.TypeRow, cv: View?): View {
            val h = (cv?.tag as? H1) ?: run {
                val wrap = FrameLayout(this@FilePickerActivity)
                wrap.setPadding(dp(12), dp(3), dp(12), dp(3))
                val row = LinearLayout(this@FilePickerActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(12), dp(16), dp(12))
                row.background = pressableBg(Pal.S1, Pal.S3, dp(20).toFloat())
                val (box, _) = tile(Glyph.FILE, 24)
                row.addView(box, LinearLayout.LayoutParams(dp(46), dp(46)))
                val col = LinearLayout(this@FilePickerActivity)
                col.orientation = LinearLayout.VERTICAL
                col.setPadding(dp(14), 0, dp(8), 0)
                val t1 = TextView(this@FilePickerActivity); t1.setTextColor(Pal.TEXT); t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f); t1.maxLines = 1
                val t2 = TextView(this@FilePickerActivity); t2.setTextColor(Pal.MUTED); t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f); t2.maxLines = 1; t2.ellipsize = TextUtils.TruncateAt.END
                col.addView(t1); col.addView(t2)
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val c = TextView(this@FilePickerActivity)
                c.setTextColor(Pal.MUTED); c.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                c.background = roundedBg(Pal.S2, dp(12).toFloat()); c.setPadding(dp(10), dp(4), dp(10), dp(4))
                row.addView(c)
                wrap.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val hh = H1(t1, t2, c, box, wrap)
                wrap.tag = hh
                hh
            }
            h.title.text = label(r.ext)
            h.sub.text = "${r.count} file${if (r.count == 1) "" else "s"} · latest ${rel(r.latest)}"
            h.chip.text = "." + r.ext
            setKind(h.glyphBox, kindOf(r.ext))
            return h.wrap
        }

        private fun file(r: Row.FileRow, cv: View?): View {
            val h = (cv?.tag as? H2) ?: run {
                val wrap = FrameLayout(this@FilePickerActivity)
                wrap.setPadding(dp(12), dp(2), dp(12), dp(2))
                val row = LinearLayout(this@FilePickerActivity)
                row.orientation = LinearLayout.HORIZONTAL
                row.gravity = Gravity.CENTER_VERTICAL
                row.setPadding(dp(14), dp(10), dp(14), dp(10))
                row.background = pressableBg(Color.TRANSPARENT, Pal.S1, dp(20).toFloat())
                val (box, _) = tile(Glyph.FILE, 24)
                val img = ImageView(this@FilePickerActivity); img.scaleType = ImageView.ScaleType.CENTER_CROP; img.visibility = View.GONE
                box.addView(img, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                box.clipToOutline = true
                row.addView(box, LinearLayout.LayoutParams(dp(46), dp(46)))
                val col = LinearLayout(this@FilePickerActivity)
                col.orientation = LinearLayout.VERTICAL
                col.setPadding(dp(14), 0, dp(4), 0)
                val t1 = TextView(this@FilePickerActivity); t1.setTextColor(Pal.TEXT); t1.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f); t1.maxLines = 1; t1.ellipsize = TextUtils.TruncateAt.MIDDLE
                val t2 = TextView(this@FilePickerActivity); t2.setTextColor(Pal.MUTED); t2.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); t2.maxLines = 1; t2.ellipsize = TextUtils.TruncateAt.END
                col.addView(t1); col.addView(t2)
                row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                wrap.addView(row, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                val hh = H2(t1, t2, box, img, wrap)
                wrap.tag = hh
                hh
            }
            val it = r.item
            h.name.text = it.name
            h.sub.text = (it.path.substringBeforeLast('/', "").substringAfterLast('/')) + " · " + fmtSize(it.size) + " · " + rel(it.mtime)
            val g = h.glyphBox.getChildAt(0) as Glyph
            if (it.ext in IMAGE) {
                g.visibility = View.GONE; h.thumb.visibility = View.VISIBLE; loadThumb(it.path, h.thumb)
            } else {
                h.thumb.visibility = View.GONE; g.visibility = View.VISIBLE; setKind(h.glyphBox, kindOf(it.ext))
            }
            return h.wrap
        }

        /** swap the drawn icon of a tile (e.g. the music note for audio) */
        private fun setKind(box: FrameLayout, kind: Int) {
            val cur = box.getChildAt(0) as Glyph
            if (cur.tag == kind) return
            box.removeViewAt(0)
            val g = Glyph(this@FilePickerActivity, kind, Pal.TEXT)
            g.tag = kind
            box.addView(g, 0, FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }
    }

    private fun loadThumb(path: String, iv: ImageView) {
        iv.setTag(THUMB_PATH, path)
        val hit = thumbs.get(path)
        if (hit != null) { iv.setImageBitmap(hit); return }
        iv.setImageDrawable(null)
        try {
            thumbPool.execute {
                val b = try {
                    val o = BitmapFactory.Options(); o.inJustDecodeBounds = true
                    BitmapFactory.decodeFile(path, o)
                    var s = 1
                    while (o.outWidth / (s * 2) >= 140 && o.outHeight / (s * 2) >= 140) s *= 2
                    val o2 = BitmapFactory.Options(); o2.inSampleSize = s
                    BitmapFactory.decodeFile(path, o2)
                } catch (e: Throwable) { null }
                ui.post { if (b != null && iv.getTag(THUMB_PATH) == path) { thumbs.put(path, b); iv.setImageBitmap(b) } }
            }
        } catch (e: Exception) {
        }
    }

    private fun rel(ms: Long): String {
        val d = System.currentTimeMillis() - ms
        return when {
            d < 60_000 -> "just now"
            d < 3_600_000 -> "${d / 60_000} min ago"
            d < 86_400_000 -> "${d / 3_600_000} h ago"
            d < 172_800_000 -> "yesterday"
            else -> SimpleDateFormat("MMM d", Locale.US).format(Date(ms))
        }
    }

    private fun fmtSize(b: Long): String = when {
        b < 1024 -> "$b B"
        b < 1024 * 1024 -> "${b / 1024} KB"
        else -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    }

    companion object {
        private val THUMB_PATH = 0x7f0f0001
        val TEXTY = setOf("txt", "md", "markdown", "csv", "tsv", "json", "jsonl", "xml", "html", "htm", "log", "yaml", "yml", "ini", "toml", "srt", "vtt")
        val AUDIO = setOf("mp3", "wav", "m4a", "aac", "ogg", "oga", "opus", "flac", "weba")
        val IMAGE = setOf("png", "jpg", "jpeg", "gif", "webp")
    }
}
