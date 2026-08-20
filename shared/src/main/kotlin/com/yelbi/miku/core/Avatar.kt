package com.yelbi.miku.core

import kotlin.random.Random

/** What the platform tells the engine about the world outside it. */
interface Environment {
    /** The area the avatar may walk in, in screen pixels. */
    val screen: Bounds

    /** Where the pointer is, or null when nothing is touching the screen. */
    val pointer: Point?

    /**
     * How many screen pixels one sprite pixel covers. The art is small pixel art, so the
     * platform scales it up; distances and speeds scale with it so she moves at the same
     * apparent pace on a laptop and on a phone.
     */
    val spriteScale: Float
        get() = 1f
}

/**
 * The avatar's mutable state. Position is the anchor point — where she touches the floor —
 * so the renderer must offset by the sprite's anchor when drawing.
 */
class Avatar(start: Point) {
    var position: Point = start
    var facing: Facing = Facing.LEFT
    var velocity: Point = Point(0f, 0f)

    /** Set while the user is holding her, which suspends the normal behaviour loop. */
    var held: Boolean = false

    var behavior: Behavior = Falling()
        private set

    /** The frame to draw this instant. */
    var frame: Frame = Frame(Sprite.SURPRISE_FRONT_0)
        private set

    fun switchTo(next: Behavior) {
        behavior = next
        frame = next.currentFrame(facing)
    }

    internal fun setFrame(f: Frame) {
        frame = f
    }
}

/**
 * Physics and pacing, in sprite pixels per tick. Everything here is multiplied by
 * [Environment.spriteScale] before it is applied, so the numbers stay readable.
 */
object Physics {
    const val TICK_MS: Long = 40L
    const val GRAVITY: Float = 0.55f
    const val TERMINAL_SPEED: Float = 7f
    const val WALK_SPEED: Float = 0.45f
    const val RUN_SPEED: Float = 0.9f

    /** How much of the throw velocity survives a bounce off the side of the screen. */
    const val BOUNCE_DAMPING: Float = 0.35f

    /**
     * How far below the pointer her feet hang while held, as a fraction of her height, so it
     * looks like the user has her by the hair rather than balanced on the cursor.
     */
    const val DRAG_HANG_FRACTION: Float = 0.8f
}

/**
 * Drives one avatar. The platform layer owns the clock and the drawing; it calls [tick] every
 * [Physics.TICK_MS] and then reads [avatar] to paint the result.
 */
class AvatarEngine(
    private val environment: Environment,
    start: Point,
    private val random: Random = Random.Default,
) {
    val avatar = Avatar(start)

    fun tick() {
        val next = avatar.behavior.advance(avatar, environment, random)
        if (next != null) {
            avatar.switchTo(next)
        } else {
            avatar.setFrame(avatar.behavior.currentFrame(avatar.facing))
        }
    }

    /** The user grabbed her. */
    fun startDrag() {
        avatar.held = true
        avatar.switchTo(Dragged())
    }

    /** The user let go, flinging her with [throwVelocity] screen pixels per tick. */
    fun endDrag(throwVelocity: Point) {
        avatar.held = false
        avatar.velocity = throwVelocity
        avatar.switchTo(Falling())
    }

    /** Send her to the pointer, as the "follow cursor" command does on desktop. */
    fun followPointer() {
        if (!avatar.held) avatar.switchTo(ChasePointer())
    }
}
