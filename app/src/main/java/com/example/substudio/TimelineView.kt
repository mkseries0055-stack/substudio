package com.example.substudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

// টাইমলাইন: ওপরে সময়ের দাগ, নিচে অডিও ও সাবটাইটেল ট্র্যাক। প্লেহেড মাঝখানে স্থির, টাইমলাইন সরে।
class TimelineView(ctx: Context) : View(ctx) {

    var tracks: List<Track> = emptyList()
        set(v) {
            field = v
            vOffset = 0f
            invalidate()
        }
    var durationMs = 0L
        set(v) {
            field = v
            invalidate()
        }
    var hint = ""
    var selTrack = -1
    var selCue = -1
    var onSeek: ((Long) -> Unit)? = null
    var onSelect: ((Int, Int) -> Unit)? = null
    var onLabelTap: ((Int) -> Unit)? = null
    var onEditBegin: (() -> Unit)? = null
    var onEditEnd: (() -> Unit)? = null
    var onCueDoubleTap: ((Int, Int) -> Unit)? = null

    var posMs = 0L
        private set

    private val dn = resources.displayMetrics.density
    private val sp = resources.displayMetrics.scaledDensity

    private val rulerH = 32 * dn
    private val rowH = 50 * dn
    private val gap = 8 * dn
    private val labelLeft = 6 * dn
    private val labelW = 92 * dn

    private var pxPerSec = 50 * dn
    private val minPx = 5 * dn
    private val maxPx = 400 * dn
    private var vOffset = 0f

    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pText = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private val iconAudio = PathIcon(Ic.NOTE, Color.WHITE, 2f)
    private val iconSub = PathIcon(Ic.CC, Color.WHITE, 2f)

    private val steps = longArrayOf(1, 2, 5, 10, 15, 30, 60, 120, 300, 600, 1800, 3600)

    // 0 = ঠিক হয়নি, 1 = আড়াআড়ি (সময়), 2 = ওপর-নিচ (ট্র্যাক),
    // 3 = ব্লকের শুরু টানা, 4 = ব্লকের শেষ টানা, 5 = ব্লক সরানো
    private var dragMode = 0
    private var pendingEdit = 0
    private var editing = false

    private val scaler = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            pxPerSec = (pxPerSec * d.scaleFactor).coerceIn(minPx, maxPx)
            invalidate()
            return true
        }
    })

    private val gestures = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            dragMode = 0
            editing = false
            pendingEdit = hitSelected(e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            if (dragMode == 0) {
                dragMode = if (pendingEdit != 0) pendingEdit else if (abs(dx) >= abs(dy)) 1 else 2
            }
            when (dragMode) {
                1 -> {
                    val d = (dx / pxPerSec * 1000f).toLong()
                    val np = (posMs + d).coerceIn(0L, max(durationMs, 0L))
                    if (np != posMs) {
                        posMs = np
                        onSeek?.invoke(np)
                        invalidate()
                    }
                }
                2 -> {
                    vOffset = (vOffset + dy).coerceIn(0f, maxV())
                    invalidate()
                }
                else -> editDrag(e2.x, dx)
            }
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            tap(e.x, e.y)
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            val hit = hitCue(e.x, e.y)
            if (hit != null) {
                selTrack = hit.first
                selCue = hit.second
                onSelect?.invoke(hit.first, hit.second)
                onCueDoubleTap?.invoke(hit.first, hit.second)
                invalidate()
            }
            return true
        }
    })

    fun setPos(ms: Long) {
        posMs = ms.coerceIn(0L, max(durationMs, 0L))
        invalidate()
    }

    private fun maxV(): Float {
        val content = gap + tracks.size * (rowH + gap)
        return max(0f, content - (height - rulerH))
    }

    private fun xOf(ms: Long, cx: Float): Float = cx + (ms - posMs) / 1000f * pxPerSec

    private fun rowTop(i: Int): Float = rulerH + gap + i * (rowH + gap) - vOffset

    private fun round(c: Canvas, l: Float, t: Float, r: Float, b: Float, rad: Float, color: Int) {
        pFill.color = color
        rect.set(l, t, r, b)
        c.drawRoundRect(rect, rad, rad, pFill)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        c.drawColor(T.bg)

        if (tracks.isEmpty()) {
            if (hint.isNotEmpty()) {
                pText.color = T.sub
                pText.textSize = 13 * sp
                pText.typeface = Typeface.DEFAULT
                pText.textAlign = Paint.Align.CENTER
                c.drawText(hint, cx, rulerH + (h - rulerH) / 2f, pText)
                pText.textAlign = Paint.Align.LEFT
            }
        } else {
            c.save()
            c.clipRect(0f, rulerH, w, h)
            for (i in tracks.indices) {
                val y = rowTop(i)
                if (y + rowH < rulerH || y > h) continue
                round(c, 0f, y, w, y + rowH, 0f, T.track)
                drawTrack(c, tracks[i], i, y, cx, w)
            }
            for (i in tracks.indices) {
                val y = rowTop(i)
                if (y + rowH < rulerH || y > h) continue
                drawLabel(c, tracks[i], y)
            }
            c.restore()
        }

        drawRuler(c, cx, w)

        pFill.color = Color.WHITE
        c.drawRect(cx - 1f * dn, 0f, cx + 1f * dn, h, pFill)
    }

    private fun drawTrack(c: Canvas, t: Track, ti: Int, y: Float, cx: Float, w: Float) {
        val top = y + 4 * dn
        val bottom = y + rowH - 4 * dn

        if (t.kind == Kind.AUDIO) {
            val l = xOf(0L, cx)
            val r = xOf(durationMs, cx)
            round(c, l, top, r, bottom, 6 * dn, T.audio)
            c.save()
            c.clipRect(max(l, 0f), top, min(r, w), bottom)
            pText.color = Color.WHITE
            pText.textSize = 12 * sp
            pText.typeface = Typeface.DEFAULT_BOLD
            c.drawText(t.title.ifEmpty { t.name }, max(l, labelLeft + labelW) + 10 * dn, y + rowH / 2f + 4 * sp, pText)
            c.restore()
            return
        }

        if (t.bitmap || !t.loaded || t.cues.isEmpty()) {
            val msg = when {
                t.bitmap -> "ছবি-ধরনের সাবটাইটেল (OCR পরের ধাপে)"
                !t.loaded -> "লোড হচ্ছে…"
                t.error.isNotEmpty() -> t.error
                else -> "কোনো লেখা নেই"
            }
            pText.color = T.sub
            pText.textSize = 11 * sp
            pText.typeface = Typeface.DEFAULT
            c.drawText(msg, labelLeft + labelW + 12 * dn, y + rowH / 2f + 4 * sp, pText)
            return
        }

        for ((j, cue) in t.cues.withIndex()) {
            val l = xOf(cue.startMs, cx)
            var r = xOf(cue.endMs, cx)
            if (r < 0f || l > w) continue
            if (r - l < 4 * dn) r = l + 4 * dn
            val selected = ti == selTrack && j == selCue
            if (selected) {
                round(c, l, y + 2 * dn, r, y + rowH - 2 * dn, 7 * dn, Color.WHITE)
                val hw = min(10 * dn, (r - l) / 4f)
                round(c, l + hw, top, r - hw, bottom, 5 * dn, T.orange)
                // দুই পাশের ধরার দাগ
                round(c, l + hw * 0.3f, y + rowH / 2f - 7 * dn, l + hw * 0.3f + 2.5f * dn, y + rowH / 2f + 7 * dn, 2 * dn, Color.parseColor("#9CA3AF"))
                round(c, r - hw * 0.3f - 2.5f * dn, y + rowH / 2f - 7 * dn, r - hw * 0.3f, y + rowH / 2f + 7 * dn, 2 * dn, Color.parseColor("#9CA3AF"))
                drawCueText(c, cue.text, l + hw + 4 * dn, r - hw - 4 * dn, y)
            } else {
                round(c, l + 1 * dn, top, r - 1 * dn, bottom, 5 * dn, T.orange)
                drawCueText(c, cue.text, l + 6 * dn, r - 4 * dn, y)
            }
        }
    }

    private fun drawCueText(c: Canvas, text: String, l: Float, r: Float, y: Float) {
        val avail = r - l
        if (avail < 24 * dn) return
        pText.color = Color.WHITE
        pText.textSize = 12 * sp
        pText.typeface = Typeface.DEFAULT
        val one = text.replace('\n', ' ')
        val s = TextUtils.ellipsize(one, pText, avail, TextUtils.TruncateAt.END).toString()
        c.drawText(s, l, y + rowH / 2f + 4 * sp, pText)
    }

    private fun drawLabel(c: Canvas, t: Track, y: Float) {
        round(c, labelLeft, y + 4 * dn, labelLeft + labelW, y + rowH - 4 * dn, 8 * dn, T.label)
        val icon = if (t.kind == Kind.AUDIO) iconAudio else iconSub
        val ib = (14 * dn).toInt()
        val ix = (labelLeft + 8 * dn).toInt()
        val iy = (y + rowH / 2f - ib / 2f).toInt()
        icon.setBounds(ix, iy, ix + ib, iy + ib)
        icon.draw(c)

        val tx = labelLeft + 8 * dn + ib + 6 * dn
        val maxW = labelLeft + labelW - 6 * dn - tx
        pText.color = Color.WHITE
        pText.textSize = 11 * sp
        pText.typeface = Typeface.DEFAULT_BOLD
        c.drawText(TextUtils.ellipsize(t.name, pText, maxW, TextUtils.TruncateAt.END).toString(), tx, y + rowH * 0.45f, pText)
        pText.color = T.sub
        pText.textSize = 9 * sp
        pText.typeface = Typeface.DEFAULT
        c.drawText(TextUtils.ellipsize(t.detail, pText, maxW, TextUtils.TruncateAt.END).toString(), tx, y + rowH * 0.74f, pText)
    }

    private fun drawRuler(c: Canvas, cx: Float, w: Float) {
        pFill.color = T.bg
        c.drawRect(0f, 0f, w, rulerH, pFill)

        var step = steps.last()
        for (s in steps) {
            if (s * pxPerSec >= 72 * dn) {
                step = s
                break
            }
        }
        val firstSec = floor((posMs / 1000f - cx / pxPerSec) / step).toLong() * step
        val lastSec = (posMs / 1000f + (w - cx) / pxPerSec).toLong() + step
        var t = max(0L, firstSec)
        val total = max(durationMs, 0L)
        while (t <= lastSec) {
            if (t * 1000L > total + step * 1000L) break
            val x = xOf(t * 1000L, cx)
            pText.color = T.sub
            pText.textSize = 11 * sp
            pText.typeface = Typeface.DEFAULT
            pText.textAlign = Paint.Align.CENTER
            c.drawText(fmtClock(t * 1000L, total >= 3600000L), x, rulerH * 0.62f, pText)
            pText.textAlign = Paint.Align.LEFT
            // মাঝখানে ছোট বিন্দু
            val mx = x + step * pxPerSec / 2f
            pFill.color = T.sub
            c.drawCircle(mx, rulerH * 0.52f, 1.5f * dn, pFill)
            t += step
        }

        // বাঁয়ে স্থির: বর্তমান / মোট সময়
        val cur = fmtClock(posMs, total >= 3600000L)
        val tot = " / " + fmtClock(total, total >= 3600000L)
        pText.textSize = 12 * sp
        pText.typeface = Typeface.DEFAULT_BOLD
        val wCur = pText.measureText(cur)
        pText.typeface = Typeface.DEFAULT
        val wTot = pText.measureText(tot)
        pFill.color = T.bg
        c.drawRect(0f, 0f, 16 * dn + wCur + wTot, rulerH, pFill)
        pText.color = Color.WHITE
        pText.typeface = Typeface.DEFAULT_BOLD
        c.drawText(cur, 8 * dn, rulerH * 0.62f, pText)
        pText.color = T.sub
        pText.typeface = Typeface.DEFAULT
        c.drawText(tot, 8 * dn + wCur, rulerH * 0.62f, pText)
    }

    // কোন ট্র্যাকের কোন ব্লকে আঙুল পড়েছে (না পড়লে null)
    private fun hitCue(x: Float, y: Float): Pair<Int, Int>? {
        if (y < rulerH || x < labelLeft + labelW) return null
        val cx = width / 2f
        for (i in tracks.indices) {
            val top = rowTop(i)
            if (y < top || y > top + rowH) continue
            val t = tracks[i]
            if (t.kind != Kind.SUB || !t.loaded) return null
            for ((j, cue) in t.cues.withIndex()) {
                val l = xOf(cue.startMs, cx)
                var r = xOf(cue.endMs, cx)
                if (r - l < 12 * dn) r = l + 12 * dn
                if (x >= l && x <= r) return Pair(i, j)
            }
            return null
        }
        return null
    }

    // বাছা ব্লকের কোন অংশে আঙুল: 3 = শুরুর ধার, 4 = শেষের ধার, 5 = ভেতর, 0 = কোনোটিই না
    private fun hitSelected(x: Float, y: Float): Int {
        if (selTrack < 0 || selCue < 0) return 0
        val t = tracks.getOrNull(selTrack) ?: return 0
        val cue = t.cues.getOrNull(selCue) ?: return 0
        val top = rowTop(selTrack)
        if (y < rulerH || y < top || y > top + rowH) return 0
        val cx = width / 2f
        val l = xOf(cue.startMs, cx)
        val r = max(xOf(cue.endMs, cx), l + 4 * dn)
        if (x < l - 8 * dn || x > r + 8 * dn) return 0
        val zone = min(24 * dn, (r - l) / 3f)
        return when {
            x <= l + zone -> 3
            x >= r - zone -> 4
            else -> 5
        }
    }

    // বাছা ব্লকের ধার টানা বা পুরো ব্লক সরানো
    private fun editDrag(x: Float, dx: Float) {
        val t = tracks.getOrNull(selTrack) ?: return
        val cue = t.cues.getOrNull(selCue) ?: return
        if (!editing) {
            editing = true
            onEditBegin?.invoke()
        }
        val cx = width / 2f
        val msAtX = (posMs + (x - cx) / pxPerSec * 1000f).toLong()
        val dur = max(durationMs, 0L)
        when (dragMode) {
            3 -> cue.startMs = msAtX.coerceIn(0L, max(0L, cue.endMs - 200L))
            4 -> {
                val maxEnd = if (dur > 0) max(dur, cue.startMs + 200L) else Long.MAX_VALUE
                cue.endMs = msAtX.coerceIn(cue.startMs + 200L, maxEnd)
            }
            5 -> {
                val d = (-dx / pxPerSec * 1000f).toLong()
                var ns = cue.startMs + d
                var ne = cue.endMs + d
                if (ns < 0L) {
                    ne -= ns
                    ns = 0L
                }
                if (dur > 0 && ne > dur) {
                    ns -= (ne - dur)
                    ne = dur
                    if (ns < 0L) ns = 0L
                }
                cue.startMs = ns
                cue.endMs = ne
            }
        }
        invalidate()
    }

    private fun tap(x: Float, y: Float) {
        if (y < rulerH) {
            if (durationMs > 0) {
                val cx = width / 2f
                val ms = (posMs + ((x - cx) / pxPerSec * 1000f)).toLong().coerceIn(0L, durationMs)
                posMs = ms
                onSeek?.invoke(ms)
                invalidate()
            }
            return
        }
        if (x < labelLeft + labelW) {
            for (i in tracks.indices) {
                val top = rowTop(i)
                if (y >= top && y <= top + rowH) {
                    onLabelTap?.invoke(i)
                    return
                }
            }
        }
        val hit = hitCue(x, y)
        if (hit != null) {
            selTrack = hit.first
            selCue = hit.second
            onSelect?.invoke(hit.first, hit.second)
            invalidate()
            return
        }
        clearSelection()
        onSelect?.invoke(-1, -1)
    }

    // বাইরে থেকে ব্লক বাছা (যেমন খোঁজার পর)
    fun select(ti: Int, ci: Int) {
        selTrack = ti
        selCue = ci
        invalidate()
    }

    fun clearSelection() {
        selTrack = -1
        selCue = -1
        invalidate()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        scaler.onTouchEvent(e)
        if (!scaler.isInProgress) gestures.onTouchEvent(e)
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
            if (editing) {
                editing = false
                onEditEnd?.invoke()
            }
        }
        return true
    }
}
