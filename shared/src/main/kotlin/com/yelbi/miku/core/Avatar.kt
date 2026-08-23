package com.yelbi.miku.core

import kotlin.math.abs
import kotlin.math.hypot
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

    /**
     * Things she may say unprompted while idling. The list lives in the platform layer so the
     * engine stays free of wording and language; an empty list turns spontaneous chatter off.
     */
    val smallTalk: List<String>
        get() = emptyList()

    /**
     * Whether something else is already playing audio — music, a video, a call.
     *
     * When it is, she keeps quiet: she does not start chatting on her own, and the platform
     * skips reading her lines aloud. Answering a direct question still works, it just arrives
     * silently in the bubble instead of talking over the song.
     */
    val otherAudioPlaying: Boolean
        get() = false

    /**
     * Top edges of the user's windows, which she can be dropped onto and hang from.
     *
     * Empty by default: a platform that cannot see other windows simply has nowhere to perch,
     * and everything else still works.
     */
    val ledges: List<Ledge>
        get() = emptyList()

    /**
     * How long since anyone last said anything to her, in seconds.
     *
     * She used to sulk at random, five times in a hundred, which reads as moodiness rather
     * than as a reaction. Sulking is only worth anything if it is about being ignored.
     */
    val ignoredFor: Long
        get() = 0

    /**
     * Whether it is late enough that she should be winding down.
     *
     * Given a default because it is a nicety rather than something a platform must answer:
     * a host that does not care simply never gets a sleepy avatar.
     */
    val isLateNight: Boolean
        get() = false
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

    /**
     * She stays where she is put instead of wandering the screen.
     *
     * Still draggable — the point is not to pin her down but to stop her walking across
     * whatever you are reading.
     */
    var stayPut: Boolean = false

    /**
     * Ticks left before she starts conversations of her own again.
     *
     * [QUIET_INDEFINITELY] means until told otherwise. Answering a direct question is never
     * affected: being asked not to interrupt is not the same as being asked to shut up.
     */
    var quietTicks: Int = 0

    val isQuiet: Boolean get() = quietTicks != 0

    companion object {
        const val QUIET_INDEFINITELY = -1
    }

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
     * How much of the pointer's speed becomes throw speed. A fast flick covers a lot of pixels
     * per tick, and handing that straight to the avatar sends her across the screen, so only a
     * fraction of it is passed on.
     */
    const val THROW_DAMPING: Float = 0.3f

    /** An upper bound on throw speed, so even a violent flick stays readable. */
    const val MAX_THROW_SPEED: Float = 4f

    /** Below this release speed she is being put down, not thrown. */
    const val GENTLE_RELEASE: Float = 9f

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
        if (avatar.quietTicks > 0) avatar.quietTicks--

        val doing = avatar.behavior
        val next = doing.advance(avatar, environment, random)
        if (next != null) {
            // A song that reached its own end is over. Without this the resume below sees a
            // performance still in progress and puts her straight back into it, for ever —
            // which is exactly what happened to anyone whose songs folder was empty.
            if (doing is Singing && doing.ranOut) performing = false
            avatar.switchTo(next)
        } else {
            avatar.setFrame(avatar.behavior.currentFrame(avatar.facing))
        }

        // One place where every behaviour is kept on screen, so none of them can escape it —
        // including Dragged, which otherwise follows the pointer straight off the edge.
        //
        // Perching is exempt vertically: hanging off a window near the top of the screen is
        // the whole point, and the sprite for it is drawn to be cut off at the edge anyway.
        val area = environment.walkableArea()
        val perched = avatar.behavior is Perched
        avatar.position = Point(
            area.clampX(avatar.position.x),
            if (perched) avatar.position.y else area.clampY(avatar.position.y),
        )

        // Back to the song once whatever interrupted it has finished. Being picked up and
        // dropped mid-track should not end the performance.
        // Perching is somewhere the user deliberately put her, so it outranks the song;
        // she picks the singing back up when she leaves the ledge.
        if (performing && avatar.behavior.let {
                it !is Singing && it !is Dragged && it !is Falling &&
                    it !is Landing && it !is Perched
            }
        ) {
            avatar.switchTo(Singing(Int.MAX_VALUE))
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

        // Put down gently on a window edge, she stays on it. Thrown at one, she does not:
        // a fling across the screen should not stick to the first thing it passes.
        val gentle = hypot(throwVelocity.x, throwVelocity.y) < Physics.GENTLE_RELEASE
        val ledge = if (gentle) nearbyLedge() else null

        if (ledge != null) {
            avatar.position = Point(avatar.position.x, ledge.y.toFloat())
            avatar.velocity = Point(0f, 0f)
            avatar.switchTo(Perched(ledge))
            return
        }

        avatar.velocity = limitThrow(throwVelocity)
        avatar.switchTo(Falling())
    }

    /** The window edge she was let go over, if she was let go over one. */
    private fun nearbyLedge(): Ledge? = environment.ledges.firstOrNull { ledge ->
        ledge.holds(avatar.position.x, Ledge.CATCH_DISTANCE) &&
            kotlin.math.abs(avatar.position.y - ledge.y) <= Ledge.CATCH_DISTANCE
    }

    /** Damps the pointer's speed and caps it, so a quick flick does not launch her off screen. */
    private fun limitThrow(velocity: Point): Point {
        val damped = Point(
            velocity.x * Physics.THROW_DAMPING,
            velocity.y * Physics.THROW_DAMPING,
        )
        val cap = Physics.MAX_THROW_SPEED * environment.spriteScale
        val speed = hypot(damped.x, damped.y)
        return if (speed <= cap || speed == 0f) {
            damped
        } else {
            Point(damped.x / speed * cap, damped.y / speed * cap)
        }
    }

    /** Send her to the pointer, as the "follow cursor" command does on desktop. */
    fun followPointer() {
        if (!avatar.held) avatar.switchTo(ChasePointer())
    }

    /**
     * Sends her walking [distance] pixels, negative for left.
     *
     * Used to get her out from in front of whatever you are working in. She walks rather than
     * teleports: a character that jumps to a new position reads as a rendering glitch.
     */
    fun walk(distance: Float) {
        if (avatar.held || distance == 0f) return
        avatar.facing = if (distance < 0) Facing.LEFT else Facing.RIGHT
        val ticks = (abs(distance) / (Physics.WALK_SPEED * environment.spriteScale))
            .toInt().coerceIn(6, 400)
        avatar.switchTo(Walking(Physics.WALK_SPEED, ticks))
    }

    /** Jumps out of her skin. */
    fun startle() {
        if (!avatar.held) avatar.switchTo(Startled.random(random))
    }

    /** Caught out, sweat drops and all. */
    fun fluster() {
        if (!avatar.held) avatar.switchTo(Flustered.random(random))
    }

    /** Hands up: she was asked for something she has not got. */
    fun worry() {
        if (!avatar.held) avatar.switchTo(Worried.random(random))
    }

    /** Turns away and looks at the floor. */
    fun sulk() {
        if (!avatar.held) avatar.switchTo(Sulking.random(random))
    }

    /** Curls up and dozes off. */
    fun doze() {
        if (!avatar.held) avatar.switchTo(Dozing.random(random))
    }

    /** A little celebration on the spot, for when she is asked to dance. */
    fun cheer(seconds: Double = 3.0) {
        if (avatar.held) return
        avatar.switchTo(Cheering((seconds * 1000 / Physics.TICK_MS).toInt().coerceAtLeast(1)))
    }

    /**
     * Makes her say something: her mouth moves for as long as the line takes to read, and
     * [speech] carries the text so the platform can draw it in a bubble.
     *
     * Ignored while she is being held, since her mouth animation would be replaced anyway.
     */
    fun say(text: String) {
        val line = text.trim()
        if (line.isEmpty() || avatar.held) return
        avatar.switchTo(Speaking(line))
    }

    /** What she is saying this instant, or null when she is quiet. */
    val speech: String?
        get() = (avatar.behavior as? Speaking)?.text

    /**
     * Starts singing, and keeps her at it.
     *
     * With [seconds] left null she sings until told to stop, which is what a track wants: an
     * estimated length that runs out early leaves her standing there while the music is still
     * going. The platform ends it when playback actually ends.
     */
    fun sing(seconds: Double? = null, bpm: Double? = null) {
        if (avatar.held) return
        performing = true
        val ticks = seconds
            ?.let { (it * 1000 / Physics.TICK_MS).toInt().coerceAtLeast(1) }
            ?: Int.MAX_VALUE
        val hold = bpm?.let { Singing.holdFor(it) } ?: Singing.DEFAULT_HOLD
        avatar.switchTo(Singing(ticks, hold))
    }

    /** Ends a performance, for instance when playback stops or the user asks her to. */
    fun stopSinging() {
        performing = false
        if (avatar.behavior is Singing) avatar.switchTo(Standing.random(random))
    }

    /** Whether she is hanging off the top of one of the user's windows. */
    val isPerched: Boolean get() = avatar.behavior is Perched

    /** Whether she is still on her way down. Nothing she is told to do will survive it. */
    val isAirborne: Boolean
        get() = avatar.behavior is Falling || avatar.behavior is Landing

    /** Whether she is mid-song. */
    val isSinging: Boolean get() = avatar.behavior is Singing

    /**
     * Has her sit down and stay put, or lets her wander again.
     *
     * Sitting takes effect at the next decision rather than snapping her down mid-stride,
     * which looks like a decision instead of a glitch.
     */
    fun settle(stay: Boolean = true) {
        avatar.stayPut = stay
        if (stay && avatar.behavior is Walking) {
            avatar.switchTo(Sitting.random(random))
        }
    }

    val isSettled: Boolean get() = avatar.stayPut

    /**
     * Stops her starting conversations for [seconds], or indefinitely when null.
     *
     * She will still answer anything asked of her; this only silences the small talk she
     * comes out with on her own.
     */
    fun hush(seconds: Int? = null) {
        avatar.quietTicks = seconds
            ?.let { (it * 1000L / Physics.TICK_MS).toInt().coerceAtLeast(1) }
            ?: Avatar.QUIET_INDEFINITELY
    }

    /** Lets her chatter again. */
    fun unhush() {
        avatar.quietTicks = 0
    }

    val isQuiet: Boolean get() = avatar.isQuiet

    /** Roughly how long she has left to stay quiet, in seconds; null when she is not. */
    val quietFor: Int?
        get() = when {
            avatar.quietTicks == Avatar.QUIET_INDEFINITELY -> Int.MAX_VALUE
            avatar.quietTicks > 0 -> (avatar.quietTicks * Physics.TICK_MS / 1000).toInt()
            else -> null
        }

    /**
     * Set while a track is playing.
     *
     * Without it she would wander off into walking or sitting the moment anything interrupted
     * the singing behaviour — landing after being picked up, say — and carry on doing that with
     * the song still playing.
     */
    private var performing: Boolean = false
}
