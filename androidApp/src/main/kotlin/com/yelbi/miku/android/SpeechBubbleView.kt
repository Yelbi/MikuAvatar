package com.yelbi.miku.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/**
 * The little panel that shows what she is saying. It is its own overlay window, sitting just
 * above her head, so the avatar's own window can stay tight around the sprite.
 */
@SuppressLint("ViewConstructor")
class SpeechBubbleView(context: Context) : TextView(context) {

    init {
        setTextColor(Color.parseColor("#EFEFEF"))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        gravity = Gravity.CENTER
        val pad = dp(12)
        setPadding(pad, dp(8), pad, dp(8))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor("#F2101018"))
            // Miku's own teal, so the bubble reads as hers
            setStroke(dp(2), Color.parseColor("#39C5BB"))
        }
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics,
        ).toInt()
}
