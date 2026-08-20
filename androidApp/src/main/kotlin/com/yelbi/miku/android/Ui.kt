package com.yelbi.miku.android

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.View

/** The palette the phone UI shares with her speech bubble. */
object Palette {
    val BACKDROP = Color.parseColor("#0E0E14")
    val SURFACE = Color.parseColor("#181822")
    val SURFACE_HIGH = Color.parseColor("#22222E")
    val TEAL = Color.parseColor("#39C5BB")
    val PINK = Color.parseColor("#E85C9A")
    val TEXT = Color.parseColor("#E8E8F0")
    val TEXT_DIM = Color.parseColor("#8B8B9C")
    val ON_TEAL = Color.parseColor("#08131A")
}

fun View.dp(value: Int): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

fun Context.dpi(value: Int): Int =
    TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics,
    ).toInt()

/** A rounded block of colour, optionally outlined. */
fun rounded(fill: Int, radiusDp: Float, density: Float, stroke: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = radiusDp * density
        setColor(fill)
        stroke?.let { setStroke((1.5f * density).toInt(), it) }
    }
