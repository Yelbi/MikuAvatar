package com.yelbi.miku.android

import com.yelbi.miku.core.Bounds
import com.yelbi.miku.core.Environment
import com.yelbi.miku.core.Point

/**
 * The world as the overlay sees it.
 *
 * A phone has no pointer hovering around, so [pointer] is only set while a finger is actually
 * down; the rest of the time it stays null and the avatar just gets on with her own thing.
 */
class AndroidEnvironment(
    override var screen: Bounds,
    override val spriteScale: Float,
) : Environment {
    override var pointer: Point? = null
}
