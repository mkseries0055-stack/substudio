package com.example.substudio

import java.util.Locale

// সাবটাইটেল ফাইল পড়া ও লেখা
object SubIo {
    private val timeRe = Regex(
        "(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})"
    )
    private val tagRe = Regex("<[^>]*>")
    private val assRe = Regex("\\{[^}]*\\}")

    private fun ms(h: String, m: String, s: String, f: String): Long {
        val frac = f.padEnd(3, '0').take(3).toLong()
        return h.toLong() * 3600000L + m.toLong() * 60000L + s.toLong() * 1000L + frac
    }

    fun parseSrt(raw: String): List<Cue> {
        val out = ArrayList<Cue>()
        val lines = raw.replace("\uFEFF", "").replace("\r\n", "\n").replace("\r", "\n").split("\n")
        var i = 0
        while (i < lines.size) {
            val m = timeRe.find(lines[i])
            if (m == null) {
                i++
                continue
            }
            val g = m.groupValues
            val start = ms(g[1], g[2], g[3], g[4])
            val end = ms(g[5], g[6], g[7], g[8])
            i++
            val sb = StringBuilder()
            while (i < lines.size && lines[i].isNotBlank()) {
                if (sb.isNotEmpty()) sb.append('\n')
                sb.append(lines[i])
                i++
            }
            var t = sb.toString()
            t = assRe.replace(t, "")
            t = tagRe.replace(t, "").trim()
            if (t.isNotEmpty()) out.add(Cue(start, end, t))
        }
        return out.sortedBy { it.startMs }
    }

    private fun stamp(ms: Long, sep: Char): String {
        val v = ms.coerceAtLeast(0L)
        return String.format(
            Locale.US, "%02d:%02d:%02d%c%03d",
            v / 3600000, (v % 3600000) / 60000, (v % 60000) / 1000, sep, v % 1000
        )
    }

    fun toSrt(cues: List<Cue>): String {
        val sb = StringBuilder()
        for ((i, c) in cues.withIndex()) {
            sb.append(i + 1).append('\n')
            sb.append(stamp(c.startMs, ',')).append(" --> ").append(stamp(c.endMs, ',')).append('\n')
            sb.append(c.text).append("\n\n")
        }
        return sb.toString()
    }

    fun toVtt(cues: List<Cue>): String {
        val sb = StringBuilder("WEBVTT\n\n")
        for (c in cues) {
            sb.append(stamp(c.startMs, '.')).append(" --> ").append(stamp(c.endMs, '.')).append('\n')
            sb.append(c.text).append("\n\n")
        }
        return sb.toString()
    }
}
