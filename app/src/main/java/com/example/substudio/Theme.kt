package com.example.substudio

import android.content.Context
import android.graphics.Color

// রঙ ও মাপের সহায়ক (রেফারেন্সের মতো গাঢ় থিম)
object T {
    val bg = Color.parseColor("#121214")
    val panel = Color.parseColor("#1C1C1F")
    val track = Color.parseColor("#222225")
    val label = Color.parseColor("#2E2E32")
    val line = Color.parseColor("#2C2C30")
    val text = Color.WHITE
    val sub = Color.parseColor("#9CA3AF")
    val accent = Color.parseColor("#00C8E0")
    val orange = Color.parseColor("#E8740C")
    val audio = Color.parseColor("#2F6FDE")
    val danger = Color.parseColor("#F87171")

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()
}
