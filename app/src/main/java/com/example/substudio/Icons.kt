package com.example.substudio

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.graphics.PathParser

object Ic {
    const val CLOSE = "M6,6l12,12M18,6L6,18"
    const val SEARCH = "M11,4a7,7 0 1,0 0,14a7,7 0 1,0 0,-14M20,20l-4,-4"
    const val PLAY = "M7,4l13,8l-13,8z"
    const val PAUSE = "M8,5v14M16,5v14"
    const val EXPAND = "M4,9V4h5M20,9V4h-5M4,15v5h5M20,15v5h-5"
    const val UNDO = "M9,14L4,9l5,-5M4,9h10a6,6 0 0 1 0,12h-3"
    const val REDO = "M15,14l5,-5l-5,-5M20,9H10a6,6 0 0 0 0,12h3"
    const val PLUS = "M12,5v14M5,12h14"
    const val DOWN = "M6,9l6,6l6,-6"
    const val NOTE = "M9,18V6l10,-2v12M3,18a3,3 0 1,0 6,0a3,3 0 1,0 -6,0M13,16a3,3 0 1,0 6,0a3,3 0 1,0 -6,0"
    const val CC = "M4,5h16v14H4zM7,12h4M13,12h4M7,15h10"
    const val EXTRACT = "M12,4v10M8,10l4,4l4,-4M5,19h14"
    const val EDIT = "M4,20h4L19,9l-4,-4L4,16zM13.5,6.5l4,4"
    const val CHANGE = "M4,8h13l-3,-3M20,16H7l3,3"
    const val MERGE = "M5,5l7,7v7M19,5l-7,7"
    const val BOX = "M4,6h16v12H4zM8,14h8"
    const val ADD_TEXT = "M4,6h10M9,6v12M17,13v6M14,16h6"
    const val SPLIT = "M9,4H6v16h3M15,4h3v16h-3"
    const val TRASH = "M4,7h16M9,7V4h6v3M6,7l1,13h10l1,-13M10,11v6M14,11v6"
    const val JOIN = "M3,8h7v8H3zM14,8h7v8h-7zM10,12h4"
    const val BACK2 = "M13,6l-6,6l6,6M19,6l-6,6l6,6"
}

class PathIcon(pathData: String, color: Int, private val strokeW: Float = 1.9f) : Drawable() {
    private val path: Path = try {
        PathParser.createPathFromPathData(pathData)
    } catch (_: Throwable) {
        Path()
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = strokeW
    }

    init {
        paint.color = color
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val sc = minOf(b.width(), b.height()) / 24f
        if (sc <= 0f) return
        canvas.save()
        canvas.translate(
            b.left + (b.width() - 24f * sc) / 2f,
            b.top + (b.height() - 24f * sc) / 2f
        )
        canvas.scale(sc, sc)
        canvas.drawPath(path, paint)
        canvas.restore()
    }

    fun setColor(c: Int) {
        paint.color = c
        invalidateSelf()
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = alpha
    }

    override fun setColorFilter(cf: ColorFilter?) {
        paint.colorFilter = cf
    }

    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

fun lineIcon(ctx: Context, path: String, color: Int, sizeDp: Int): ImageView {
    val px = (sizeDp * ctx.resources.displayMetrics.density).toInt()
    return ImageView(ctx).apply {
        setImageDrawable(PathIcon(path, color))
        layoutParams = LinearLayout.LayoutParams(px, px)
    }
}
