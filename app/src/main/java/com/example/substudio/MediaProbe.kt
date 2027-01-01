package com.example.substudio

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFprobeKit
import com.arthenica.ffmpegkit.ReturnCode
import java.io.File

class MediaInfo(
    val durationMs: Long,
    val hasVideo: Boolean,
    val width: Int,
    val height: Int,
    val audio: List<Track>,
    val subs: List<Track>
)

object MediaProbe {

    private val langNames = mapOf(
        "eng" to "English", "ben" to "Bangla", "bn" to "Bangla", "hin" to "Hindi",
        "jpn" to "Japanese", "kor" to "Korean", "chi" to "Chinese", "zho" to "Chinese",
        "ara" to "Arabic", "rus" to "Russian", "tha" to "Thai", "spa" to "Spanish",
        "fre" to "French", "fra" to "French", "ger" to "German", "deu" to "German",
        "por" to "Portuguese", "ita" to "Italian", "tur" to "Turkish", "ind" to "Indonesian",
        "may" to "Malay", "msa" to "Malay", "vie" to "Vietnamese", "urd" to "Urdu",
        "tam" to "Tamil", "tel" to "Telugu", "nep" to "Nepali", "fil" to "Filipino"
    )

    private val bitmapCodecs = setOf("hdmv_pgs_subtitle", "dvd_subtitle", "dvb_subtitle", "xsub")

    private fun codecLabel(c: String): String = when (c) {
        "subrip", "srt" -> "SRT"
        "ass" -> "ASS"
        "ssa" -> "SSA"
        "mov_text" -> "MOV_TEXT"
        "webvtt" -> "VTT"
        "hdmv_pgs_subtitle" -> "PGS (ছবি)"
        "dvd_subtitle" -> "DVD (ছবি)"
        "dvb_subtitle" -> "DVB (ছবি)"
        else -> c.uppercase()
    }

    private fun readDims(ctx: Context, uri: Uri): Pair<Int, Int> {
        try {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(ctx, uri)
                var w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                var h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
                    ?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) {
                    val t = w
                    w = h
                    h = t
                }
                if (w > 0 && h > 0) return Pair(w, h)
            } finally {
                try { r.release() } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        }
        return Pair(0, 0)
    }

    // ফাইলের ভেতরের ট্র্যাকের তালিকা। ভিডিও না হলে hasVideo = false। পড়া না গেলে null।
    fun probe(ctx: Context, uri: Uri): MediaInfo? {
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val session = FFprobeKit.getMediaInformation("/proc/self/fd/" + pfd.fd)
                val info = session.mediaInformation ?: return null
                val streams = info.streams ?: return null

                var dur = ((info.duration?.toDoubleOrNull() ?: 0.0) * 1000).toLong()
                var hasVideo = false
                val audio = ArrayList<Track>()
                val subs = ArrayList<Track>()

                for (st in streams) {
                    val tags = st.tags
                    val lang = try { tags?.optString("language", "") ?: "" } catch (_: Throwable) { "" }
                    val title = try { tags?.optString("title", "") ?: "" } catch (_: Throwable) { "" }
                    val codec = (st.codec ?: "").lowercase()
                    val langName = if (lang.isNotEmpty() && lang != "und") {
                        langNames[lang.lowercase()] ?: lang.uppercase()
                    } else {
                        ""
                    }
                    when (st.type) {
                        "video" -> {
                            // কভার আর্ট (ছবি) ভিডিও নয়
                            if (codec != "mjpeg" && codec != "png" && codec != "bmp") hasVideo = true
                        }
                        "audio" -> {
                            val n = audio.size + 1
                            val name = when {
                                langName.isNotEmpty() -> langName
                                title.isNotEmpty() -> title
                                else -> "Audio $n"
                            }
                            val detail = codec.uppercase() +
                                (if (title.isNotEmpty() && title != name) "  •  $title" else "")
                            audio.add(Track(Kind.AUDIO, name, detail, n - 1, false, title))
                        }
                        "subtitle" -> {
                            val n = subs.size + 1
                            val name = when {
                                langName.isNotEmpty() -> langName
                                title.isNotEmpty() -> title
                                else -> "Subtitle $n"
                            }
                            val detail = codecLabel(codec) +
                                (if (title.isNotEmpty() && title != name) "  •  $title" else "")
                            subs.add(
                                Track(
                                    Kind.SUB, name, detail, n - 1,
                                    bitmap = bitmapCodecs.contains(codec),
                                    title = title
                                )
                            )
                        }
                    }
                }

                var dims = readDims(ctx, uri)
                if (dims.first <= 0) {
                    for (st in streams) {
                        if (st.type == "video") {
                            val w = (st.width ?: 0L).toInt()
                            val h = (st.height ?: 0L).toInt()
                            if (w > 0 && h > 0) {
                                dims = Pair(w, h)
                                break
                            }
                        }
                    }
                }
                if (dur <= 0) {
                    try {
                        val r = MediaMetadataRetriever()
                        r.setDataSource(ctx, uri)
                        dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                            ?.toLongOrNull() ?: 0L
                        r.release()
                    } catch (_: Throwable) {
                    }
                }
                return MediaInfo(dur, hasVideo, dims.first, dims.second, audio, subs)
            }
        } catch (_: Throwable) {
        }
        return null
    }

    // একটি সফট সাবটাইটেল ট্র্যাক SRT করে পড়ে ট্র্যাকের cues ভরা। সফল হলে true।
    fun extractSubtitle(ctx: Context, uri: Uri, track: Track): Boolean {
        val out = File(ctx.cacheDir, "sub_" + System.nanoTime() + ".srt")
        try {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                val args = arrayOf(
                    "-y", "-i", "/proc/self/fd/" + pfd.fd,
                    "-map", "0:s:" + track.rel,
                    "-c:s", "srt", "-f", "srt",
                    out.absolutePath
                )
                val s = FFmpegKit.executeWithArguments(args)
                if (!ReturnCode.isSuccess(s.returnCode) || !out.exists()) {
                    track.error = "সাবটাইটেল পড়া যায়নি"
                    return false
                }
                val cues = SubIo.parseSrt(out.readText(Charsets.UTF_8))
                track.cues.clear()
                track.cues.addAll(cues)
                if (cues.isEmpty()) track.error = "এই ট্র্যাকে কোনো লেখা নেই"
                return cues.isNotEmpty()
            }
        } catch (t: Throwable) {
            track.error = "সাবটাইটেল পড়া যায়নি"
        } finally {
            try { out.delete() } catch (_: Throwable) {}
        }
        return false
    }

    // FFmpeg লাইব্রেরিতে কী কী ফিল্টার ও এনকোডার আছে তার সারাংশ (বার্ন করার পথ ঠিক করতে)
    fun capabilities(): String {
        fun run(vararg a: String): String = try {
            FFmpegKit.executeWithArguments(arrayOf("-hide_banner", *a)).output ?: ""
        } catch (_: Throwable) {
            ""
        }

        val filters = run("-filters")
        val encoders = run("-encoders")
        fun hasF(n: String) = Regex("\\s" + Regex.escape(n) + "\\s").containsMatchIn(filters)
        fun hasE(n: String) = Regex("\\s" + Regex.escape(n) + "\\s").containsMatchIn(encoders)
        fun yn(b: Boolean) = if (b) "✅ আছে" else "❌ নেই"

        val fontsDir = File("/system/fonts")
        val bengali = try {
            fontsDir.listFiles()?.any { it.name.contains("Bengali", ignoreCase = true) } ?: false
        } catch (_: Throwable) {
            false
        }

        val sb = StringBuilder()
        sb.append("ফিল্টার\n")
        sb.append("• subtitles (libass): ").append(yn(hasF("subtitles"))).append('\n')
        sb.append("• ass: ").append(yn(hasF("ass"))).append('\n')
        sb.append("• drawbox: ").append(yn(hasF("drawbox"))).append('\n')
        sb.append("• boxblur: ").append(yn(hasF("boxblur"))).append('\n')
        sb.append("• overlay: ").append(yn(hasF("overlay"))).append('\n')
        sb.append("• drawtext: ").append(yn(hasF("drawtext"))).append("\n\n")
        sb.append("ভিডিও এনকোডার\n")
        sb.append("• libx264: ").append(yn(hasE("libx264"))).append('\n')
        sb.append("• mpeg4: ").append(yn(hasE("mpeg4"))).append('\n')
        sb.append("• libvpx-vp9: ").append(yn(hasE("libvpx-vp9"))).append("\n\n")
        sb.append("ফোনের সিস্টেমে বাংলা ফন্ট: ").append(yn(bengali))
        return sb.toString()
    }
}
