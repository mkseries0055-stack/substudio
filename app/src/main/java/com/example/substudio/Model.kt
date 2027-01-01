package com.example.substudio

import java.util.Locale

class Cue(var startMs: Long, var endMs: Long, var text: String)

object Kind {
    const val SUB = 0
    const val AUDIO = 1
}

// একটি ট্র্যাক: অডিও বা সাবটাইটেল (ভিডিও ট্র্যাক এই অ্যাপে দেখানো হয় না)
class Track(
    val kind: Int,
    val name: String,
    val detail: String,
    val rel: Int,
    val bitmap: Boolean = false,
    val title: String = ""
) {
    val cues = ArrayList<Cue>()
    var loaded = kind == Kind.AUDIO
    var error = ""
}

// ০০:০৮ / ২২:৫৭ ধরনের সময়
fun fmtClock(ms: Long, withHours: Boolean = false): String {
    val s = (ms.coerceAtLeast(0L)) / 1000
    return if (withHours || s >= 3600) {
        String.format(Locale.US, "%d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    } else {
        String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }
}
