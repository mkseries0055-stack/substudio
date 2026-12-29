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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.widget.VideoView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity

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
    private val mainItems = ArrayList<View>()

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
        top.addView(iconButton(Ic.SEARCH) { toast("খোঁজা Edit ধাপে আসছে") })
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
        val undo = iconButton(Ic.UNDO, 40) { toast("আনডু Edit ধাপে আসছে") }
        val redo = iconButton(Ic.REDO, 40) { toast("রিডু Edit ধাপে আসছে") }
        undo.alpha = 0.35f
        redo.alpha = 0.35f
        right.addView(undo)
        right.addView(redo)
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
        }
        root.addView(timeline, lp(MATCH, 0, 1f))

        // নিচের টুলবার
        val line = View(this).apply { setBackgroundColor(T.line) }
        root.addView(line, lp(MATCH, dp(1)))

        val bar = FrameLayout(this).apply { setBackgroundColor(T.bg) }
        toolbarMain = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        addMain("Extract", Ic.EXTRACT) { exportDialog() }
        addMain("Edit", Ic.EDIT) { soon("Edit") }
        addMain("Change", Ic.CHANGE) { soon("Change") }
        addMain("Merge", Ic.MERGE) { soon("Merge") }
        addMain("Box", Ic.BOX) { showCapabilities() }
        toolbarCue = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            visibility = View.GONE
        }
        toolbarCue.addView(toolItem("", Ic.BACK2, true) {
            timeline.clearSelection()
            showCueToolbar(false)
        })
        toolbarCue.addView(toolItem("Add text", Ic.ADD_TEXT, true) { soon("Add text") })
        toolbarCue.addView(toolItem("Split", Ic.SPLIT, true) { soon("Split") })
        toolbarCue.addView(toolItem("Style", null, true) { soon("Style") })
        toolbarCue.addView(toolItem("Delete", Ic.TRASH, true) { soon("Delete") })
        bar.addView(toolbarMain, FrameLayout.LayoutParams(MATCH, dp(64)))
        bar.addView(toolbarCue, FrameLayout.LayoutParams(MATCH, dp(64)))
        root.addView(bar, lp(MATCH, WRAP))

        return root
    }

    private fun addMain(label: String, path: String, onClick: () -> Unit) {
        val v = toolItem(label, path, false, onClick)
        mainItems.add(v)
        toolbarMain.addView(v)
    }

    private fun toolItem(label: String, path: String?, alwaysOn: Boolean, onClick: () -> Unit): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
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
        toolbarCue.visibility = if (on) View.VISIBLE else View.GONE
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
            .setMessage("এই ভিডিও বন্ধ করে নতুন করে শুরু করবেন?")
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
