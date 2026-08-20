package com.yelbi.miku.core

/**
 * A point in screen pixels. The avatar's own position is its anchor: the point that sits on
 * the floor between her feet, not the top-left of her sprite.
 */
data class Point(val x: Float, val y: Float) {
    operator fun plus(other: Point) = Point(x + other.x, y + other.y)
}

/** The rectangle the avatar is allowed to live in. */
data class Bounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

enum class Facing { LEFT, RIGHT }
