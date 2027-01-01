package com.example.substudio

import android.content.ContentValues
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
    private val main = Handler(Looper.getMainLooper())

    private lateinit var previewBox: FrameLayout
    private lateinit var video: VideoView
    private lateinit var plusBtn: LinearLayout
    private lateinit var overlayText: TextView
    private lateinit var playBtn: ImageView
    private lateinit var timeline: TimelineView
    private lateinit var fmtPill: TextView
    private lateinit var toolbarMain: LinearLayout
    private lateinit var toolbarCue: LinearLayout
    private lateinit var cueScroll: HorizontalScrollView
    private lateinit var undoBtn: ImageView
    private lateinit var redoBtn: ImageView
    private val mainItems = ArrayList<View>()

    private val undoStack = ArrayList<List<List<Cue>>>()
    private val redoStack = ArrayList<List<List<Cue>>>()
    private var dirty = false
    private var editRef: Cue? = null
    private var lastFind = ""
    private var lastReplace = ""

    private var videoUri: Uri? = null
    private var videoName = ""
    private var durationMs = 0L
    private var tracks: List<Track> = emptyList()
    private var prepared = false
    private var playing = false
    private var posMs = 0L
    private var overlayTrack = -1
    private var loadToken = 0
    private var exportFmt = "SRT"

    private var lastSeekAt = 0L
    private var pendingSeek = -1L

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            if (playing) main.postDelayed(this, 50)
        }
    }

    private val seekApply = Runnable {
        val p = pendingSeek
        if (p >= 0 && prepared) {
            video.seekTo(p.toInt())
            lastSeekAt = System.currentTimeMillis()
        }
        pendingSeek = -1L
    }

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) loadVideo(uri)
        }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun toast(t: String) {
        Toast.makeText(this, t, Toast.LENGTH_SHORT).show()
    }

    private fun lp(w: Int, h: Int, wt: Float = 0f) = LinearLayout.LayoutParams(w, h, wt)

    private fun rounded(color: Int, r: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun iconButton(path: String, size: Int = 44, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            setImageDrawable(PathIcon(path, Color.WHITE, 1.8f))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
            setOnClickListener { onClick() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = T.bg
        window.navigationBarColor = T.bg
        exportFmt = getSharedPreferences("app", MODE_PRIVATE).getString("fmt", "SRT") ?: "SRT"
        setContentView(buildUi())
        setLoaded(false)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (timeline.selCue >= 0) {
                    timeline.clearSelection()
                    showCueToolbar(false)
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    override fun onPause() {
        pausePlayback()
        super.onPause()
    }

    override fun onDestroy() {
        main.removeCallbacks(ticker)
        main.removeCallbacks(seekApply)
        try { video.stopPlayback() } catch (_: Throwable) {}
        super.onDestroy()
    }

    // ---------- স্ক্রিন বানানো ----------

    private fun previewHeight(w: Int, h: Int): Int {
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels
        val base = sw * 9 / 16
        if (w <= 0 || h <= 0) return base
        val ideal = (sw.toFloat() * h / w).toInt()
        return ideal.coerceIn(base, (sh * 0.42f).toInt())
    }

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(T.bg)
        }

        // ওপরের বার: X, খোঁজা, ... ফরম্যাট, Export
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }
        top.addView(iconButton(Ic.CLOSE) { onClose() })
        top.addView(iconButton(Ic.SEARCH) { findDialog() })
        top.addView(View(this), lp(0, 1, 1f))
        fmtPill = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = rounded(T.panel, 8)
            setPadding(dp(14), dp(9), dp(12), dp(9))
            setOnClickListener { pickFormat() }
        }
        updateFmtPill()
        top.addView(fmtPill, lp(WRAP, WRAP).apply { rightMargin = dp(10) })
        top.addView(TextView(this).apply {
            text = "Export"
            textSize = 15f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.BLACK)
            gravity = Gravity.CENTER
            background = rounded(T.accent, 8)
            setPadding(dp(18), dp(9), dp(18), dp(9))
            setOnClickListener { exportDialog() }
        })
        root.addView(top)

        // ভিডিও প্রিভিউ (যত সম্ভব ওপরে)
        previewBox = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        video = VideoView(this)
        previewBox.addView(video, FrameLayout.LayoutParams(MATCH, MATCH, Gravity.CENTER))

        plusBtn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setOnClickListener { pickVideo() }
        }
        val circle = FrameLayout(this).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1F1F23"))
                setStroke(dp(2), Color.parseColor("#55FFFFFF"))
            }
        }
        circle.addView(
            lineIcon(this, Ic.PLUS, Color.WHITE, 34),
            FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER)
        )
        plusBtn.addView(circle, lp(dp(76), dp(76)))
        plusBtn.addView(TextView(this).apply {
            text = "ভিডিও বাছুন"
            textSize = 14f
            setTextColor(T.sub)
            gravity = Gravity.CENTER
            setPadding(0, dp(10), 0, 0)
        })
        previewBox.addView(plusBtn, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))

        overlayText = TextView(this).apply {
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
            background = rounded(Color.parseColor("#88000000"), 6)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }
        previewBox.addView(
            overlayText,
            FrameLayout.LayoutParams(WRAP, WRAP, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(10)
                leftMargin = dp(12)
                rightMargin = dp(12)
            }
        )
        root.addView(previewBox, lp(MATCH, previewHeight(0, 0)))

        // কন্ট্রোল সারি: বড় করা | প্লে | আনডু, রিডু
        val ctrl = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(2), dp(10), dp(2))
        }
        val left = LinearLayout(this).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        left.addView(iconButton(Ic.EXPAND, 40) { toast("পুরো স্ক্রিন পরের ধাপে আসছে") })
        val center = LinearLayout(this).apply { gravity = Gravity.CENTER }
        playBtn = iconButton(Ic.PLAY, 48) { togglePlay() }
        center.addView(playBtn)
        val right = LinearLayout(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        undoBtn = iconButton(Ic.UNDO, 40) { undo() }
        redoBtn = iconButton(Ic.REDO, 40) { redo() }
        right.addView(undoBtn)
        right.addView(redoBtn)
        updateUndoButtons()
        ctrl.addView(left, lp(0, WRAP, 1f))
        ctrl.addView(center, lp(0, WRAP, 1f))
        ctrl.addView(right, lp(0, WRAP, 1f))
        root.addView(ctrl, lp(MATCH, dp(52)))

        // টাইমলাইন
        timeline = TimelineView(this).apply {
            hint = "ভিডিও বাছলে অডিও ও সাবটাইটেল ট্র্যাকগুলো এখানে দেখা যাবে"
            onSeek = { ms -> userSeek(ms) }
            onSelect = { ti, ci -> onCueSelected(ti, ci) }
            onLabelTap = { ti -> onLabelTapped(ti) }
            onEditBegin = {
                pushUndo()
                editRef = tracks.getOrNull(timeline.selTrack)?.cues?.getOrNull(timeline.selCue)
            }
            onEditEnd = { finishDragEdit() }
            onCueDoubleTap = { ti, ci -> openEdit(ti, ci, false) }
        }
        root.addView(timeline, lp(MATCH, 0, 1f))

        // নিচের টুলবার
        val line = View(this).apply { setBackgroundColor(T.line) }
        root.addView(line, lp(MATCH, dp(1)))

        val bar = FrameLayout(this).apply { setBackgroundColor(T.bg) }
        toolbarMain = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addMain("Extract", Ic.EXTRACT) { exportDialog() }
        addMain("Edit", Ic.EDIT) { editMenu() }
        addMain("Change", Ic.CHANGE) { soon("Change") }
        addMain("Merge", Ic.MERGE) { soon("Merge") }
        addMain("Box", Ic.BOX) { showCapabilities() }
        toolbarCue = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        cueScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            visibility = View.GONE
            addView(toolbarCue, FrameLayout.LayoutParams(WRAP, MATCH))
        }
        toolbarCue.addView(toolItem("", Ic.BACK2, true, true) {
            timeline.clearSelection()
            showCueToolbar(false)
        })
        toolbarCue.addView(toolItem("Edit", Ic.EDIT, true, true) {
            val sel = selectedCue()
            if (sel != null) openEdit(timeline.selTrack, sel.second, false)
        })
        toolbarCue.addView(toolItem("Add text", Ic.ADD_TEXT, true, true) { addTextAtPlayhead() })
        toolbarCue.addView(toolItem("Split", Ic.SPLIT, true, true) { splitSelected() })
        toolbarCue.addView(toolItem("Join", Ic.JOIN, true, true) { joinSelected() })
        toolbarCue.addView(toolItem("Style", null, true, true) { soon("Style") })
        toolbarCue.addView(toolItem("Delete", Ic.TRASH, true, true) { deleteSelected() })
        bar.addView(toolbarMain, FrameLayout.LayoutParams(MATCH, dp(64)))
        bar.addView(cueScroll, FrameLayout.LayoutParams(MATCH, dp(64)))
        root.addView(bar, lp(MATCH, WRAP))

        return root
    }

    private fun addMain(label: String, path: String, onClick: () -> Unit) {
        val v = toolItem(label, path, false, false, onClick)
        mainItems.add(v)
        toolbarMain.addView(v)
    }

    private fun toolItem(label: String, path: String?, alwaysOn: Boolean, fixed: Boolean, onClick: () -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = if (fixed) {
                LinearLayout.LayoutParams(dp(78), ViewGroup.LayoutParams.MATCH_PARENT)
            } else {
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }
            isClickable = true
            setOnClickListener {
                if (alwaysOn || videoUri != null) onClick() else toast("আগে ভিডিও বাছুন")
            }
        }
        if (path != null) {
            col.addView(lineIcon(this, path, Color.WHITE, 24))
        } else {
            col.addView(TextView(this).apply {
                text = "Aa"
                textSize = 20f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
            }, lp(dp(24), dp(24)))
        }
        if (label.isNotEmpty()) {
            col.addView(TextView(this).apply {
                text = label
                textSize = 11f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                setPadding(0, dp(3), 0, 0)
            })
        }
        return col
    }

    private fun soon(name: String) {
        toast("$name পরের ধাপে আসছে")
    }

    private fun setLoaded(on: Boolean) {
        plusBtn.visibility = if (on) View.GONE else View.VISIBLE
        video.visibility = if (on) View.VISIBLE else View.INVISIBLE
        playBtn.alpha = if (on) 1f else 0.4f
        for (v in mainItems) v.alpha = if (on) 1f else 0.4f
        fmtPill.alpha = 1f
    }

    private fun showCueToolbar(on: Boolean) {
        cueScroll.visibility = if (on) View.VISIBLE else View.GONE
        toolbarMain.visibility = if (on) View.GONE else View.VISIBLE
    }

    // ---------- ভিডিও বাছা ও পড়া ----------

    private fun pickVideo() {
        pickLauncher.launch(arrayOf("*/*"))
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (i >= 0 && c.moveToFirst()) return c.getString(i) ?: "video"
            }
        } catch (_: Throwable) {
        }
        return "video"
    }

    private fun showWait(msg: String): AlertDialog {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(20), dp(24), dp(20))
        }
        row.addView(ProgressBar(this), lp(dp(36), dp(36)))
        row.addView(TextView(this).apply {
            text = msg
            textSize = 15f
            setPadding(dp(16), 0, 0, 0)
        })
        val dlg = AlertDialog.Builder(this).setView(row).setCancelable(false).create()
        dlg.show()
        return dlg
    }

    private fun loadVideo(uri: Uri) {
        val wait = showWait("ভিডিও পড়া হচ্ছে…")
        Thread {
            val info = MediaProbe.probe(this, uri)
            val name = displayName(uri)
            runOnUiThread {
                try { wait.dismiss() } catch (_: Throwable) {}
                if (info == null || !info.hasVideo) {
                    AlertDialog.Builder(this)
                        .setTitle("Invalid file")
                        .setMessage("এই ফাইলটি ভিডিও ফাইল নয়, বা পড়া যায়নি।")
                        .setPositiveButton("Close", null)
                        .show()
                } else {
                    applyVideo(uri, name, info)
                }
            }
        }.start()
    }

    private fun applyVideo(uri: Uri, name: String, info: MediaInfo) {
        pausePlayback()
        loadToken++
        val token = loadToken

        videoUri = uri
        videoName = name
        durationMs = info.durationMs
        posMs = 0L
        prepared = false
        overlayTrack = -1
        tracks = info.audio + info.subs
        clearHistory()

        previewBox.layoutParams = previewBox.layoutParams.apply {
            height = previewHeight(info.width, info.height)
        }
        timeline.hint = ""
        timeline.durationMs = durationMs
        timeline.tracks = tracks
        timeline.clearSelection()
        timeline.setPos(0L)
        showCueToolbar(false)
        updateOverlay()
        setLoaded(true)
        updatePlayIcon()

        video.setOnPreparedListener {
            prepared = true
            if (durationMs <= 0L) {
                durationMs = video.duration.toLong()
                timeline.durationMs = durationMs
            }
            video.seekTo(1)
        }
        video.setOnCompletionListener {
            playing = false
            updatePlayIcon()
            main.removeCallbacks(ticker)
        }
        video.setOnErrorListener { _, _, _ ->
            toast("ভিডিও চালানো যায়নি")
            true
        }
        video.setVideoURI(uri)

        // সফট সাবটাইটেলগুলো একে একে পড়া (ব্যাকগ্রাউন্ডে)
        Thread {
            for (t in info.subs) {
                if (token != loadToken) return@Thread
                if (t.bitmap) {
                    t.loaded = true
                } else {
                    MediaProbe.extractSubtitle(this, uri, t)
                    t.loaded = true
                }
                runOnUiThread {
                    if (token == loadToken) {
                        timeline.invalidate()
                        if (overlayTrack < 0 && t.cues.isNotEmpty()) overlayTrack = tracks.indexOf(t)
                        updateOverlay()
                    }
                }
            }
        }.start()
    }

    private fun onClose() {
        if (videoUri == null) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setMessage(
                if (dirty) "সেভ না করা পরিবর্তন আছে (Export করলে সেভ হয়)। তবুও বন্ধ করবেন?"
                else "এই ভিডিও বন্ধ করে নতুন করে শুরু করবেন?"
            )
            .setNegativeButton("না", null)
            .setPositiveButton("হ্যাঁ") { _, _ -> resetToEmpty() }
            .show()
    }

    private fun resetToEmpty() {
        pausePlayback()
        loadToken++
        try { video.stopPlayback() } catch (_: Throwable) {}
        videoUri = null
        videoName = ""
        durationMs = 0L
        posMs = 0L
        tracks = emptyList()
        clearHistory()
        prepared = false
        overlayTrack = -1
        previewBox.layoutParams = previewBox.layoutParams.apply { height = previewHeight(0, 0) }
        timeline.hint = "ভিডিও বাছলে অডিও ও সাবটাইটেল ট্র্যাকগুলো এখানে দেখা যাবে"
        timeline.durationMs = 0L
        timeline.tracks = emptyList()
        timeline.clearSelection()
        timeline.setPos(0L)
        showCueToolbar(false)
        updateOverlay()
        setLoaded(false)
        updatePlayIcon()
    }

    // ---------- প্লে ও সময় ----------

    private fun updatePlayIcon() {
        playBtn.setImageDrawable(PathIcon(if (playing) Ic.PAUSE else Ic.PLAY, Color.WHITE, 1.8f))
    }

    private fun togglePlay() {
        if (!prepared) {
            if (videoUri == null) toast("আগে ভিডিও বাছুন")
            return
        }
        if (playing) {
            pausePlayback()
        } else {
            if (posMs >= durationMs - 100) {
                posMs = 0L
                video.seekTo(0)
            }
            video.start()
            playing = true
            updatePlayIcon()
            main.post(ticker)
        }
    }

    private fun pausePlayback() {
        if (playing) {
            try { video.pause() } catch (_: Throwable) {}
            playing = false
            main.removeCallbacks(ticker)
            updatePlayIcon()
        }
    }

    private fun tick() {
        if (!prepared) return
        posMs = video.currentPosition.toLong()
        timeline.setPos(posMs)
        updateOverlay()
    }

    // টাইমলাইনে আঙুল টেনে সময় বদলালে ভিডিও সেই জায়গায় যায়
    private fun userSeek(ms: Long) {
        posMs = ms
        if (playing) pausePlayback()
        updateOverlay()
        if (!prepared) return
        val now = System.currentTimeMillis()
        if (now - lastSeekAt >= 90) {
            video.seekTo(ms.toInt())
            lastSeekAt = now
            pendingSeek = -1L
        } else {
            pendingSeek = ms
            main.removeCallbacks(seekApply)
            main.postDelayed(seekApply, 100)
        }
    }

    private fun updateOverlay() {
        val ti = overlayTrack
        if (ti < 0 || ti >= tracks.size || videoUri == null) {
            overlayText.visibility = View.GONE
            return
        }
        val t = tracks[ti]
        var text: String? = null
        if (t.kind == Kind.SUB && t.loaded) {
            for (c in t.cues) {
                if (posMs >= c.startMs && posMs < c.endMs) {
                    text = c.text
                    break
                }
            }
        }
        if (text == null) {
            overlayText.visibility = View.GONE
        } else {
            overlayText.text = text
            overlayText.visibility = View.VISIBLE
        }
    }

    private fun onCueSelected(ti: Int, ci: Int) {
        if (ti >= 0 && ci >= 0) {
            overlayTrack = ti
            showCueToolbar(true)
            updateOverlay()
        } else {
            showCueToolbar(false)
        }
    }

    private fun onLabelTapped(ti: Int) {
        val t = tracks.getOrNull(ti) ?: return
        if (t.kind == Kind.SUB) {
            overlayTrack = ti
            updateOverlay()
            toast("ভিডিওর ওপর দেখানো হচ্ছে: " + t.name)
        } else {
            toast(t.name + " (অডিও ট্র্যাক)")
        }
    }

    // ---------- আনডু / রিডু ----------

    private fun snapshot(): List<List<Cue>> =
        tracks.map { t -> t.cues.map { Cue(it.startMs, it.endMs, it.text) } }

    private fun restore(s: List<List<Cue>>) {
        for ((i, t) in tracks.withIndex()) {
            val src = s.getOrNull(i) ?: continue
            t.cues.clear()
            for (c in src) t.cues.add(Cue(c.startMs, c.endMs, c.text))
        }
    }

    private fun pushUndo() {
        undoStack.add(snapshot())
        if (undoStack.size > 60) undoStack.removeAt(0)
        redoStack.clear()
        dirty = true
        updateUndoButtons()
    }

    private fun clearHistory() {
        undoStack.clear()
        redoStack.clear()
        dirty = false
        updateUndoButtons()
    }

    private fun updateUndoButtons() {
        undoBtn.alpha = if (undoStack.isEmpty()) 0.35f else 1f
        redoBtn.alpha = if (redoStack.isEmpty()) 0.35f else 1f
    }

    private fun afterHistoryChange() {
        timeline.clearSelection()
        showCueToolbar(false)
        timeline.invalidate()
        updateOverlay()
        updateUndoButtons()
    }

    private fun undo() {
        if (undoStack.isEmpty()) return
        redoStack.add(snapshot())
        restore(undoStack.removeAt(undoStack.size - 1))
        afterHistoryChange()
    }

    private fun redo() {
        if (redoStack.isEmpty()) return
        undoStack.add(snapshot())
        restore(redoStack.removeAt(redoStack.size - 1))
        afterHistoryChange()
    }

    // নতুন বসানো ব্লকে Cancel দিলে সেটা মুছে ফেলা (রিডুতে ফিরবে না)
    private fun cancelNew() {
        if (undoStack.isNotEmpty()) restore(undoStack.removeAt(undoStack.size - 1))
        redoStack.clear()
        afterHistoryChange()
    }

    // ---------- সাবটাইটেল এডিট ----------

    private fun selectedCue(): Pair<Track, Int>? {
        val t = tracks.getOrNull(timeline.selTrack) ?: return null
        val ci = timeline.selCue
        if (ci < 0 || ci >= t.cues.size) return null
        return Pair(t, ci)
    }

    // যে সাবটাইটেল ট্র্যাক এখন ভিডিওর ওপর দেখানো হচ্ছে (না থাকলে প্রথমটি), না থাকলে -1
    private fun activeSubTrack(): Int {
        if (overlayTrack in tracks.indices && tracks[overlayTrack].kind == Kind.SUB) return overlayTrack
        return tracks.indexOfFirst { it.kind == Kind.SUB }
    }

    // আঙুল দিয়ে ব্লকের ধার টানা বা সরানো শেষ হলে
    private fun finishDragEdit() {
        val t = tracks.getOrNull(timeline.selTrack)
        val ref = editRef
        editRef = null
        if (t != null && ref != null) {
            t.cues.sortBy { it.startMs }
            timeline.select(timeline.selTrack, t.cues.indexOf(ref))
        }
        timeline.invalidate()
        updateOverlay()
    }

    private fun smallLabel(t: String): TextView = TextView(this).apply {
        text = t
        textSize = 12f
        setTextColor(T.sub)
        setPadding(0, dp(14), 0, dp(2))
    }

    // ঘণ্টা : মিনিট : সেকেন্ড . মিলিসেকেন্ড ঘর। দ্বিতীয় মান: লেখা সময় মিলিসেকেন্ডে পাওয়ার ফাংশন।
    private fun timeRow(ms: Long): Pair<View, () -> Long> {
        val v = ms.coerceAtLeast(0L)
        fun field(init: String, len: Int, hintText: String): EditText = EditText(this).apply {
            setText(init)
            hint = hintText
            inputType = InputType.TYPE_CLASS_NUMBER
            filters = arrayOf(InputFilter.LengthFilter(len))
            gravity = Gravity.CENTER
            setSelectAllOnFocus(true)
            setSingleLine(true)
        }
        fun sep(t: String): TextView = TextView(this).apply {
            text = t
            textSize = 18f
            setPadding(dp(4), 0, dp(4), 0)
        }
        val fh = field(String.format(Locale.US, "%d", v / 3600000), 2, "hh")
        val fm = field(String.format(Locale.US, "%02d", (v % 3600000) / 60000), 2, "mm")
        val fs = field(String.format(Locale.US, "%02d", (v % 60000) / 1000), 2, "ss")
        val fms = field(String.format(Locale.US, "%03d", v % 1000), 3, "ms")
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(fh, lp(0, WRAP, 1f))
        row.addView(sep(":"))
        row.addView(fm, lp(0, WRAP, 1f))
        row.addView(sep(":"))
        row.addView(fs, lp(0, WRAP, 1f))
        row.addView(sep("."))
        row.addView(fms, lp(0, WRAP, 1.3f))
        val getter: () -> Long = {
            (fh.text.toString().toLongOrNull() ?: 0L) * 3600000L +
                (fm.text.toString().toLongOrNull() ?: 0L) * 60000L +
                (fs.text.toString().toLongOrNull() ?: 0L) * 1000L +
                (fms.text.toString().toLongOrNull() ?: 0L)
        }
        return Pair(row, getter)
    }

    private fun openEdit(ti: Int, ci: Int, isNew: Boolean) {
        val t = tracks.getOrNull(ti) ?: return
        val cue = t.cues.getOrNull(ci) ?: return
        val et = EditText(this).apply {
            setText(cue.text)
            setSelection(cue.text.length)
            hint = "সাবটাইটেলের লেখা"
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        }
        val (startRow, getStart) = timeRow(cue.startMs)
        val (endRow, getEnd) = timeRow(cue.endMs)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        box.addView(et, lp(MATCH, WRAP))
        box.addView(smallLabel("Start"))
        box.addView(startRow, lp(MATCH, WRAP))
        box.addView(smallLabel("End"))
        box.addView(endRow, lp(MATCH, WRAP))
        val sv = ScrollView(this).apply { addView(box) }

        val dlg = AlertDialog.Builder(this)
            .setTitle(if (isNew) "নতুন সাবটাইটেল" else "Edit subtitle")
            .setView(sv)
            .setNegativeButton("Cancel") { _, _ -> if (isNew) cancelNew() }
            .setPositiveButton("Save", null)
            .create()
        dlg.setOnCancelListener { if (isNew) cancelNew() }
        dlg.setOnShowListener {
            dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = et.text.toString().trim()
                val s0 = getStart()
                val e0 = getEnd()
                if (text.isEmpty()) {
                    toast("লেখা ফাঁকা রাখা যাবে না")
                } else if (e0 <= s0) {
                    toast("End সময় Start-এর পরে হতে হবে")
                } else {
                    if (!isNew) pushUndo()
                    cue.text = text
                    cue.startMs = s0
                    cue.endMs = e0
                    t.cues.sortBy { it.startMs }
                    timeline.select(ti, t.cues.indexOf(cue))
                    showCueToolbar(true)
                    timeline.invalidate()
                    updateOverlay()
                    dlg.dismiss()
                }
            }
        }
        dlg.show()
        dlg.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        et.requestFocus()
    }

    private fun editMenu() {
        val items = arrayOf("এই জায়গার সাবটাইটেল এডিট", "নতুন সাবটাইটেল যোগ", "খুঁজুন ও বদলান")
        AlertDialog.Builder(this)
            .setTitle("Edit")
            .setItems(items) { _, i ->
                when (i) {
                    0 -> editAtPlayhead()
                    1 -> addTextAtPlayhead()
                    else -> findDialog()
                }
            }
            .show()
    }

    private fun editAtPlayhead() {
        val ti = activeSubTrack()
        if (ti < 0) {
            toast("কোনো সাবটাইটেল ট্র্যাক নেই, নতুন সাবটাইটেল যোগ করুন")
            return
        }
        val t = tracks[ti]
        val ci = t.cues.indexOfFirst { posMs >= it.startMs && posMs < it.endMs }
        if (ci < 0) {
            toast("এই জায়গায় কোনো সাবটাইটেল নেই")
            return
        }
        timeline.select(ti, ci)
        showCueToolbar(true)
        openEdit(ti, ci, false)
    }

    // প্লেহেডের জায়গায় ২ সেকেন্ডের নতুন ব্লক। সাবটাইটেল ট্র্যাক না থাকলে নতুন ট্র্যাক বানায়।
    private fun addTextAtPlayhead() {
        if (videoUri == null) {
            toast("আগে ভিডিও বাছুন")
            return
        }
        var ti = timeline.selTrack
        if (ti < 0 || ti >= tracks.size || tracks[ti].kind != Kind.SUB) ti = activeSubTrack()
        if (ti < 0) {
            val nt = Track(Kind.SUB, "New subtitle", "SRT", -1)
            nt.loaded = true
            tracks = tracks + nt
            timeline.tracks = tracks
            ti = tracks.size - 1
        }
        val t = tracks[ti]
        val start = posMs
        val end = if (durationMs > 0) minOf(posMs + 2000L, durationMs) else posMs + 2000L
        if (end - start < 300L) {
            toast("এখানে সাবটাইটেল বসানোর জায়গা নেই")
            return
        }
        pushUndo()
        val cue = Cue(start, end, "")
        t.cues.add(cue)
        t.cues.sortBy { it.startMs }
        val ci = t.cues.indexOf(cue)
        overlayTrack = ti
        timeline.select(ti, ci)
        showCueToolbar(true)
        openEdit(ti, ci, true)
    }

    // প্লেহেডের জায়গায় বাছা ব্লক দুই ভাগ। দুই লাইনের লেখা হলে প্রথম লাইন প্রথম ভাগে, বাকি দ্বিতীয় ভাগে।
    private fun splitSelected() {
        val sel = selectedCue()
        if (sel == null) {
            toast("আগে একটি ব্লক বাছুন")
            return
        }
        val t = sel.first
        val ci = sel.second
        val c = t.cues[ci]
        if (posMs <= c.startMs + 100L || posMs >= c.endMs - 100L) {
            toast("প্লেহেডটি ব্লকের ভেতরে আনুন")
            return
        }
        pushUndo()
        val lines = c.text.split("\n")
        val first: String
        val second: String
        if (lines.size >= 2) {
            first = lines[0]
            second = lines.drop(1).joinToString("\n")
        } else {
            first = c.text
            second = c.text
        }
        val tail = Cue(posMs, c.endMs, second)
        c.endMs = posMs
        c.text = first
        t.cues.add(ci + 1, tail)
        timeline.select(timeline.selTrack, ci)
        timeline.invalidate()
        updateOverlay()
    }

    // বাছা ব্লক আর তার পরের ব্লক জোড়া
    private fun joinSelected() {
        val sel = selectedCue()
        if (sel == null) {
            toast("আগে একটি ব্লক বাছুন")
            return
        }
        val t = sel.first
        val ci = sel.second
        val next = t.cues.getOrNull(ci + 1)
        if (next == null) {
            toast("এর পরে আর কোনো ব্লক নেই")
            return
        }
        pushUndo()
        val c = t.cues[ci]
        c.endMs = maxOf(c.endMs, next.endMs)
        c.text = c.text + "\n" + next.text
        t.cues.removeAt(ci + 1)
        timeline.select(timeline.selTrack, ci)
        timeline.invalidate()
        updateOverlay()
    }

    private fun deleteSelected() {
        val sel = selectedCue()
        if (sel == null) {
            toast("আগে একটি ব্লক বাছুন")
            return
        }
        pushUndo()
        sel.first.cues.removeAt(sel.second)
        timeline.clearSelection()
        showCueToolbar(false)
        timeline.invalidate()
        updateOverlay()
    }

    // ---------- খুঁজুন ও বদলান ----------

    private fun findDialog() {
        if (videoUri == null) {
            toast("আগে ভিডিও বাছুন")
            return
        }
        val ti = activeSubTrack()
        if (ti < 0 || tracks[ti].cues.isEmpty()) {
            toast("খোঁজার মতো সাবটাইটেল ট্র্যাক নেই")
            return
        }
        val t = tracks[ti]
        val etFind = EditText(this).apply {
            hint = "যা খুঁজবেন"
            setText(lastFind)
            setSingleLine(true)
        }
        val etRep = EditText(this).apply {
            hint = "যা বসাবেন (ফাঁকা = মুছে ফেলা)"
            setText(lastReplace)
            setSingleLine(true)
        }

        fun query(): String {
            lastFind = etFind.text.toString()
            lastReplace = etRep.text.toString()
            return lastFind
        }

        fun findNext(fromMs: Long, inclusive: Boolean): Boolean {
            val q = query()
            if (q.isEmpty()) {
                toast("খোঁজার লেখা দিন")
                return false
            }
            var idx = t.cues.indexOfFirst {
                (if (inclusive) it.startMs >= fromMs else it.startMs > fromMs) &&
                    it.text.contains(q, ignoreCase = true)
            }
            if (idx < 0) idx = t.cues.indexOfFirst { it.text.contains(q, ignoreCase = true) }
            if (idx < 0) {
                toast("পাওয়া যায়নি")
                return false
            }
            val cue = t.cues[idx]
            overlayTrack = ti
            timeline.select(ti, idx)
            showCueToolbar(true)
            userSeek(cue.startMs + 1L)
            timeline.setPos(cue.startMs + 1L)
            return true
        }

        fun replaceOne() {
            val q = query()
            if (q.isEmpty()) {
                toast("খোঁজার লেখা দিন")
                return
            }
            val sel = selectedCue()
            if (sel != null && sel.first === t && sel.first.cues[sel.second].text.contains(q, ignoreCase = true)) {
                pushUndo()
                val c = sel.first.cues[sel.second]
                c.text = c.text.replace(q, lastReplace, ignoreCase = true)
                timeline.invalidate()
                updateOverlay()
                findNext(c.startMs, false)
            } else {
                findNext(posMs, true)
            }
        }

        fun replaceAll() {
            val q = query()
            if (q.isEmpty()) {
                toast("খোঁজার লেখা দিন")
                return
            }
            val n = t.cues.count { it.text.contains(q, ignoreCase = true) }
            if (n == 0) {
                toast("পাওয়া যায়নি")
                return
            }
            pushUndo()
            for (c in t.cues) {
                if (c.text.contains(q, ignoreCase = true)) {
                    c.text = c.text.replace(q, lastReplace, ignoreCase = true)
                }
            }
            timeline.invalidate()
            updateOverlay()
            toast("$n টি লাইনে বদলেছে")
        }

        fun btn(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = label
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(T.accent)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), T.accent)
            }
            setPadding(dp(6), dp(11), dp(6), dp(11))
            setOnClickListener { onClick() }
        }

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row.addView(btn("Find next") { findNext(posMs, false) }, lp(0, WRAP, 1f))
        row.addView(btn("Replace") { replaceOne() }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })
        row.addView(btn("Replace all") { replaceAll() }, lp(0, WRAP, 1f).apply { leftMargin = dp(8) })

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(4))
        }
        box.addView(etFind, lp(MATCH, WRAP))
        box.addView(etRep, lp(MATCH, WRAP))
        box.addView(row, lp(MATCH, WRAP).apply { topMargin = dp(14) })

        val dlg = AlertDialog.Builder(this)
            .setTitle("খুঁজুন ও বদলান: " + t.name)
            .setView(box)
            .setNegativeButton("Close", null)
            .create()
        dlg.setCanceledOnTouchOutside(false)
        dlg.show()
        dlg.window?.apply {
            setGravity(Gravity.BOTTOM)
            setDimAmount(0.1f)
        }
    }

    // ---------- Export / Extract ----------

    private fun updateFmtPill() {
        fmtPill.text = "$exportFmt  ▾"
    }

    private fun pickFormat() {
        val opts = arrayOf("SRT", "VTT")
        AlertDialog.Builder(this)
            .setTitle("Export format")
            .setItems(opts) { _, i ->
                exportFmt = opts[i]
                getSharedPreferences("app", MODE_PRIVATE).edit().putString("fmt", exportFmt).apply()
                updateFmtPill()
            }
            .show()
    }

    private fun safeName(s: String): String =
        s.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "subtitle" }

    private fun exportDialog() {
        if (videoUri == null) {
            toast("আগে ভিডিও বাছুন")
            return
        }
        val subs = tracks.filter { it.kind == Kind.SUB && it.cues.isNotEmpty() }
        if (subs.isEmpty()) {
            val anyBitmap = tracks.any { it.kind == Kind.SUB && it.bitmap }
            toast(
                if (anyBitmap) "ছবি-ধরনের সাবটাইটেল এখনো সেভ করা যায় না (OCR পরের ধাপে)"
                else "সেভ করার মতো সাবটাইটেল ট্র্যাক নেই"
            )
            return
        }
        val names = subs.map { it.name + "  (" + it.cues.size + " লাইন)" }.toTypedArray()
        val checked = BooleanArray(subs.size) { true }
        AlertDialog.Builder(this)
            .setTitle("Save as $exportFmt")
            .setMultiChoiceItems(names, checked) { _, i, c -> checked[i] = c }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                val chosen = subs.filterIndexed { i, _ -> checked[i] }
                if (chosen.isEmpty()) toast("কোনো ট্র্যাক বাছা হয়নি") else saveTracks(chosen)
            }
            .show()
    }

    private fun saveTracks(list: List<Track>) {
        val fmt = exportFmt
        val base = safeName(videoName.substringBeforeLast('.', videoName))
        Thread {
            var ok = 0
            for (t in list) {
                try {
                    val text = if (fmt == "VTT") SubIo.toVtt(t.cues) else SubIo.toSrt(t.cues)
                    val fileName = base + "." + safeName(t.name) + "." + fmt.lowercase()
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                        put(MediaStore.MediaColumns.MIME_TYPE, "application/octet-stream")
                        put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/SubStudio")
                    }
                    val u = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    if (u != null) {
                        contentResolver.openOutputStream(u)?.use {
                            it.write(text.toByteArray(Charsets.UTF_8))
                        }
                        ok++
                    }
                } catch (_: Throwable) {
                }
            }
            runOnUiThread {
                toast(
                    if (ok > 0) "$ok টি ফাইল সেভ হয়েছে: Download/SubStudio"
                    else "সেভ করা যায়নি"
                )
            }
        }.start()
    }

    // ---------- ক্ষমতা পরীক্ষা (Box ধাপের আগে) ----------

    private fun showCapabilities() {
        val wait = showWait("পরীক্ষা চলছে…")
        Thread {
            val text = MediaProbe.capabilities()
            runOnUiThread {
                try { wait.dismiss() } catch (_: Throwable) {}
                AlertDialog.Builder(this)
                    .setTitle("Box: ক্ষমতা পরীক্ষা")
                    .setMessage(text)
                    .setPositiveButton("OK", null)
                    .show()
            }
        }.start()
    }
}
