package com.yelbi.miku.android

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View

/**
 * Draws a single avatar frame, blown up from the 32x36 pixel-art grid to something visible on a
 * phone. The view is exactly one sprite tile; the service moves it around the screen.
 *
 * The paint deliberately has no filtering flags: pixel art has to be scaled by nearest
 * neighbour or it turns into a smear.
 */
@SuppressLint("ViewConstructor")
class AvatarView(
    context: Context,
    private val onTouchAction: (action: Int, rawX: Float, rawY: Float) -> Unit,
) : View(context) {

    private val paint = Paint()
    private val destination = Rect()

    var bitmap: Bitmap? = null
        set(value) {
            field = value
            invalidate()
        }

    override fun onDraw(canvas: Canvas) {
        val image = bitmap ?: return
        destination.set(0, 0, width, height)
        canvas.drawBitmap(image, null, destination, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        onTouchAction(event.actionMasked, event.rawX, event.rawY)
        return true
    }
}
