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

/**
 * The positions an avatar's anchor may take while keeping her whole sprite on screen.
 *
 * Her position is the point between her feet, so the sprite reaches half a cell to either side
 * and a full cell above it. Clamping the anchor to the raw screen edges would leave half of her
 * hanging off the side.
 */
class WalkableArea(screen: Bounds, spriteScale: Float) {
    private val halfWidth = Sprite.CELL_WIDTH * spriteScale / 2f
    private val height = Sprite.CELL_HEIGHT * spriteScale

    val minX: Float = screen.left + halfWidth
    val maxX: Float = (screen.right - halfWidth).coerceAtLeast(minX)
    val minY: Float = screen.top + height
    val maxY: Float = screen.bottom.toFloat().coerceAtLeast(minY)

    fun clampX(x: Float): Float = x.coerceIn(minX, maxX)
    fun clampY(y: Float): Float = y.coerceIn(minY, maxY)
}

/** The area this environment's avatar may move within, recomputed as the screen changes. */
fun Environment.walkableArea(): WalkableArea = WalkableArea(screen, spriteScale)
