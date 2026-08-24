package com.yelbi.miku.core

import kotlin.math.abs
import kotlin.math.sign
import kotlin.random.Random

/**
 * One thing the avatar is currently doing. A behaviour owns an animation and decides, tick by
 * tick, whether to hand over to another behaviour.
 */
sealed class Behavior {
    protected var age: Int = 0

    protected abstract val animation: Animation

    fun currentFrame(facing: Facing): Frame = animation.frameAt(age, facing)

    /** Advances one tick and returns the behaviour to switch to, or null to carry on. */
    fun advance(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val next = step(avatar, environment, random)
        age++
        return next
    }

    protected abstract fun step(avatar: Avatar, environment: Environment, random: Random): Behavior?
}

// ---------------------------------------------------------------------------
// Shared animations
// ---------------------------------------------------------------------------

private fun frames(vararg sprites: Sprite, hold: Int) = sprites.map { Frame(it, hold) }

/**
 * The ledge holding her up at this point, if any.
 *
 * Walking only ever moves her sideways, so without this she keeps whatever height she had:
 * step off the end of a window and she carries on through the air at window height, treating
 * the top edge as a floor that extends across the whole screen.
 */
private fun Environment.floorUnder(x: Float, y: Float): Ledge? =
    ledges.firstOrNull { it.holds(x) && abs(it.y - y) <= Ledge.DRIFT }

/** True when she is standing on nothing: above the floor, with no ledge beneath her. */
private fun Environment.overThinAir(x: Float, y: Float): Boolean =
    y < walkableArea().maxY - 1f && floorUnder(x, y) == null

/** The four-step walk cycle, with its own artwork for each direction. */
private val walkCycle = Animation(
    left = frames(Sprite.WALK_LEFT_0, Sprite.WALK_LEFT_1, Sprite.WALK_LEFT_2, Sprite.WALK_LEFT_3, hold = 5),
    right = frames(Sprite.WALK_RIGHT_0, Sprite.WALK_RIGHT_1, Sprite.WALK_RIGHT_2, Sprite.WALK_RIGHT_3, hold = 5),
)

/**
 * Standing still.
 *
 * Four frames of barely moving, which is a different thing from four frames of walking. The
 * first attempt at this used a row that turned out to be a second walk cycle, and the result
 * was exactly what it sounds like: she moved her legs without going anywhere, on the spot,
 * for a second and a half at a time.
 */
private val idlePose = Animation(
    left = frames(Sprite.IDLE_LEFT_0, Sprite.IDLE_LEFT_1, Sprite.IDLE_LEFT_2,
                  Sprite.IDLE_LEFT_3, hold = 16),
    right = frames(Sprite.IDLE_RIGHT_0, Sprite.IDLE_RIGHT_1, Sprite.IDLE_RIGHT_2,
                   Sprite.IDLE_RIGHT_3, hold = 16),
)

/** Carrying something about, and then sitting down with it. */
private val carryCycle = Animation(
    left = frames(Sprite.CARRY_LEFT_0, Sprite.CARRY_LEFT_1, Sprite.CARRY_LEFT_2,
                  Sprite.CARRY_LEFT_3, hold = 6),
    right = frames(Sprite.CARRY_RIGHT_0, Sprite.CARRY_RIGHT_1, Sprite.CARRY_RIGHT_2,
                   Sprite.CARRY_RIGHT_3, hold = 6),
)

private val holdPose = Animation(
    frames(Sprite.HOLD_SIT_0, Sprite.HOLD_SIT_1, Sprite.HOLD_SIT_2, hold = 26),
)

/** Facing you, doing nothing much. Used when you have the pointer right on her. */
private val idleFront = Animation(
    frames(Sprite.IDLE_FRONT_0, Sprite.IDLE_FRONT_1, Sprite.IDLE_FRONT_2,
           Sprite.IDLE_FRONT_3, hold = 18),
)

/** Hands up, thoroughly put out. For when she has been asked for something she cannot do. */
private val worried = Animation(
    frames(Sprite.WORRY_FRONT_0, Sprite.WORRY_FRONT_1, Sprite.WORRY_FRONT_2, hold = 9),
)

/** A second walk cycle, so a long stroll does not repeat the same four frames all the way. */
private val strollCycle = Animation(
    left = frames(Sprite.STROLL_LEFT_0, Sprite.STROLL_LEFT_1, Sprite.STROLL_LEFT_2,
                  Sprite.STROLL_LEFT_3, hold = 6),
    right = frames(Sprite.STROLL_RIGHT_0, Sprite.STROLL_RIGHT_1, Sprite.STROLL_RIGHT_2,
                   Sprite.STROLL_RIGHT_3, hold = 6),
)

/** The running cycle plays faster as well as looking different. */
private val runCycle = Animation(
    left = frames(Sprite.RUN_LEFT_0, Sprite.RUN_LEFT_1, Sprite.RUN_LEFT_2, Sprite.RUN_LEFT_3, hold = 3),
    right = frames(Sprite.RUN_RIGHT_0, Sprite.RUN_RIGHT_1, Sprite.RUN_RIGHT_2, Sprite.RUN_RIGHT_3, hold = 3),
)

/** Startled, facing the user. Used whenever she is not in control of where she is going. */
private val startled = Animation(
    frames(Sprite.SURPRISE_FRONT_0, Sprite.SURPRISE_FRONT_1, Sprite.SURPRISE_FRONT_2, hold = 4),
)

// ---------------------------------------------------------------------------
// Falling and landing
// ---------------------------------------------------------------------------

/** Gravity, until she reaches the floor. Also used for being thrown, via [Avatar.velocity]. */
class Falling : Behavior() {
    override val animation = startled

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val area = environment.walkableArea()
        val scale = environment.spriteScale

        val vy = (avatar.velocity.y + Physics.GRAVITY * scale)
            .coerceAtMost(Physics.TERMINAL_SPEED * scale)
        var vx = avatar.velocity.x
        var x = avatar.position.x + vx
        val y = avatar.position.y + vy

        // Bounce off the sides rather than sliding off the screen. The limits are where her
        // whole sprite still fits, not the raw screen edge.
        if (x < area.minX) {
            x = area.minX
            vx = -vx * Physics.BOUNCE_DAMPING
        } else if (x > area.maxX) {
            x = area.maxX
            vx = -vx * Physics.BOUNCE_DAMPING
        }

        // Catch a window edge on the way past, before checking the floor below it
        environment.ledges
            .firstOrNull { it.holds(x) && avatar.position.y <= it.y && y >= it.y }
            ?.let { ledge ->
                avatar.position = Point(x, ledge.y.toFloat())
                avatar.velocity = Point(0f, 0f)
                return Perched(ledge)
            }

        if (y >= area.maxY) {
            avatar.position = Point(x, area.maxY)
            avatar.velocity = Point(0f, 0f)
            return Landing()
        }

        avatar.position = Point(x, y.coerceAtLeast(area.minY))
        avatar.velocity = Point(vx, vy)
        return null
    }
}

/** A moment of shock on hitting the floor, before she carries on. */
class Landing : Behavior() {
    override val animation = Animation(
        frames(Sprite.SURPRISE_FRONT_1, Sprite.SURPRISE_FRONT_2, Sprite.SURPRISE_FRONT_0, hold = 6),
        loop = false,
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (animation.isFinished(age)) pickIdle(random, environment, avatar) else null
}

// ---------------------------------------------------------------------------
// Resting
// ---------------------------------------------------------------------------

/** Standing still for a while, then deciding what to do next. */
class Standing(private val duration: Int) : Behavior() {
    override val animation = idlePose

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        // Turn towards the cursor. She has exactly two facings and one of them is nearly
        // always the wrong one; costing nothing to fix, and a character who looks at what you
        // are doing reads as awake in a way no amount of walking about does.
        environment.pointer?.let { pointer ->
            val gap = pointer.x - avatar.position.x
            // Pointer right on top of her: she turns to face you instead of standing side on
            if (abs(gap) < TURN_DEADZONE && age > TURN_DEADZONE.toInt()) {
                return Attending.random(random)
            }
            if (abs(gap) > TURN_DEADZONE) {
                avatar.facing = if (gap < 0) Facing.LEFT else Facing.RIGHT
            }
        }
        return if (age >= duration) pickIdle(random, environment, avatar) else null
    }

    companion object {
        /**
         * How far the cursor has to be before she turns.
         *
         * Without it she flickers between facings whenever the pointer sits near her middle,
         * which is worse than facing the wrong way.
         */
        private const val TURN_DEADZONE = 12f

        fun random(random: Random) = Standing(random.nextInt(25, 100))
    }
}

/** Sitting down facing the user, cycling through her expressions. */
class Sitting(private val duration: Int) : Behavior() {
    override val animation = Animation(
        listOf(
            Frame(Sprite.SIT_0, holdTicks = 45),
            Frame(Sprite.SIT_1, holdTicks = 30),
            Frame(Sprite.SIT_2, holdTicks = 30),
            Frame(Sprite.SIT_3, holdTicks = 45),
        ),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Sitting(random.nextInt(150, 400))
    }
}

/** Stopping for a snack. She eats facing the user, so this reads the same either way. */
class Eating(private val duration: Int) : Behavior() {
    override val animation = Animation(
        frames(Sprite.EAT_0, Sprite.EAT_1, hold = 14),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Eating(random.nextInt(140, 320))
    }
}

/** A short flourish with her arms up, to break up standing around. */
class Cheering(private val duration: Int) : Behavior() {
    override val animation = Animation(
        frames(Sprite.CHEER_FRONT_0, Sprite.CHEER_FRONT_1, Sprite.CHEER_FRONT_2, Sprite.CHEER_FRONT_3, hold = 8),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Cheering(random.nextInt(60, 140))
    }
}

// ---------------------------------------------------------------------------
// Walking
// ---------------------------------------------------------------------------

/** Walking or running along the floor, turning around at the screen edges. */
/** Jumping out of her skin: something happened where she was standing. */
class Startled(private val duration: Int) : Behavior() {
    override val animation = Animation(
        left = frames(Sprite.STARTLE_LEFT_0, Sprite.STARTLE_LEFT_1, Sprite.STARTLE_LEFT_2,
                      hold = 4),
        right = frames(Sprite.STARTLE_RIGHT_0, Sprite.STARTLE_RIGHT_1, Sprite.STARTLE_RIGHT_2,
                       hold = 4),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Startled(random.nextInt(30, 55))
    }
}

/** Caught out, sweat drops and all. */
class Flustered(private val duration: Int) : Behavior() {
    override val animation = Animation(
        frames(Sprite.FLUSTER_FRONT_0, Sprite.FLUSTER_FRONT_1, Sprite.FLUSTER_FRONT_2, hold = 5),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Flustered(random.nextInt(40, 70))
    }
}

/** Turned away, looking at the floor. For when she has been ignored a while. */
class Sulking(private val duration: Int) : Behavior() {
    override val animation = Animation(
        left = frames(Sprite.DOWNCAST_LEFT_0, Sprite.DOWNCAST_LEFT_1, Sprite.DOWNCAST_LEFT_2,
                      Sprite.DOWNCAST_LEFT_3, hold = 14),
        right = frames(Sprite.DOWNCAST_RIGHT_0, Sprite.DOWNCAST_RIGHT_1,
                       Sprite.DOWNCAST_RIGHT_2, Sprite.DOWNCAST_RIGHT_3, hold = 14),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Sulking(random.nextInt(90, 160))
    }
}

/**
 * Asleep, or near enough.
 *
 * Deliberately long and deliberately slow: the point of her sleeping is that the screen stops
 * moving, so anything short enough to keep flicking back to walking would defeat it.
 */
class Dozing(private val duration: Int) : Behavior() {
    override val animation = Animation(
        frames(Sprite.SIT_0, Sprite.SIT_1, Sprite.SIT_2, Sprite.SIT_3, hold = 38),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Dozing(random.nextInt(600, 1400))
    }
}

/**
 * She has found something and is carrying it around, and then sits down with it.
 *
 * Two phases in one behaviour rather than two behaviours, because the point is the sequence:
 * a character who picks something up and then puts it down has a reason to be walking, and one
 * who simply walks does not.
 */
class Carrying(private val duration: Int) : Behavior() {
    private val walksFor = duration * 2 / 3

    override val animation: Animation
        get() = if (age < walksFor) carryCycle else holdPose

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        if (age < walksFor) {
            val area = environment.walkableArea()
            val step = Physics.WALK_SPEED * environment.spriteScale
            val direction = if (avatar.facing == Facing.LEFT) -1f else 1f
            var x = avatar.position.x + step * direction

            if (x <= area.minX) {
                x = area.minX
                avatar.facing = Facing.RIGHT
            } else if (x >= area.maxX) {
                x = area.maxX
                avatar.facing = Facing.LEFT
            }
            avatar.position = Point(x, avatar.position.y)
            if (environment.overThinAir(x, avatar.position.y)) return Falling()
        }
        return if (age >= duration) pickIdle(random, environment, avatar) else null
    }

    companion object {
        fun random(random: Random) = Carrying(random.nextInt(200, 340))
    }
}

/** Turned towards you, doing nothing in particular. */
class Attending(private val duration: Int) : Behavior() {
    override val animation = idleFront

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Attending(random.nextInt(50, 120))
    }
}

/** Hands up: she was asked for something she has not got. */
class Worried(private val duration: Int) : Behavior() {
    override val animation = worried

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        fun random(random: Random) = Worried(random.nextInt(45, 80))
    }
}

class Walking(
    private val speed: Float,
    private val duration: Int,
    running: Boolean = false,
    stroll: Boolean = false,
) : Behavior() {
    override val animation = when {
        running -> runCycle
        stroll -> strollCycle
        else -> walkCycle
    }

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val area = environment.walkableArea()
        val step = speed * environment.spriteScale
        val direction = if (avatar.facing == Facing.LEFT) -1f else 1f
        var x = avatar.position.x + step * direction

        // Turn around while she is still fully visible, not once she is half off the edge
        if (x <= area.minX) {
            x = area.minX
            avatar.facing = Facing.RIGHT
        } else if (x >= area.maxX) {
            x = area.maxX
            avatar.facing = Facing.LEFT
        }
        avatar.position = Point(x, avatar.position.y)

        // Walked off the end of whatever she was standing on
        if (environment.overThinAir(x, avatar.position.y)) return Falling()

        return if (age >= duration) pickIdle(random, environment, avatar) else null
    }

    companion object {
        fun randomWalk(random: Random) =
            Walking(Physics.WALK_SPEED, random.nextInt(80, 250), stroll = random.nextBoolean())

        fun randomRun(random: Random) =
            Walking(Physics.RUN_SPEED, random.nextInt(40, 120), running = true)
    }
}

/**
 * Hanging onto the top edge of a window, only her head and hands over the rim.
 *
 * She stays there until the window does not: closed, moved or scrolled away, the edge stops
 * being in [Environment.ledges] and she drops. That is simpler and more honest than trying to
 * follow a window around, and it looks the same to anyone watching.
 */
class Perched(private val ledge: Ledge) : Behavior() {
    override val animation = Animation(
        listOf(
            Frame(Sprite.PERCH_0, holdTicks = 50),
            Frame(Sprite.PERCH_1, holdTicks = 20),
            Frame(Sprite.PERCH_2, holdTicks = 25),
            Frame(Sprite.PERCH_0, holdTicks = 60),
            Frame(Sprite.PERCH_3, holdTicks = 18),
            Frame(Sprite.PERCH_4, holdTicks = 18),
            Frame(Sprite.PERCH_5, holdTicks = 22),
        ),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val still = environment.ledges.firstOrNull { it.matches(ledge) }
            ?: return Falling()

        // Ride along if the window moved a little; a big jump counts as gone
        avatar.position = Point(avatar.position.x.coerceIn(still.left.toFloat(), still.right.toFloat()), still.y.toFloat())
        return null
    }
}

// ---------------------------------------------------------------------------
// Reacting to the user
// ---------------------------------------------------------------------------

/** Held by the pointer: she dangles from wherever the user grabbed her, looking startled. */
class Dragged : Behavior() {
    override val animation = startled

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val hang = Sprite.CELL_HEIGHT * environment.spriteScale * Physics.DRAG_HANG_FRACTION
        // The engine clamps the result, so dragging towards an edge slides her along it
        // instead of carrying her off the screen.
        environment.pointer?.let { avatar.position = Point(it.x, it.y + hang) }
        // Only endDrag() ends this behaviour, so a lost pointer does not drop her
        return null
    }
}

/** Walks over to the pointer, then sits down and watches it. */
class ChasePointer : Behavior() {
    override val animation = walkCycle

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        val target = environment.pointer ?: return Standing.random(random)
        val step = Physics.RUN_SPEED * environment.spriteScale
        val dx = target.x - avatar.position.x

        if (abs(dx) < step) {
            return Sitting.random(random)
        }
        avatar.facing = if (dx < 0) Facing.LEFT else Facing.RIGHT
        avatar.position = Point(avatar.position.x + step * sign(dx), avatar.position.y)

        // Give up if she cannot get there in a reasonable time
        return if (age > 600) Standing.random(random) else null
    }
}

// ---------------------------------------------------------------------------
// Talking
// ---------------------------------------------------------------------------

/**
 * Saying a line out loud: her mouth alternates between the two open-mouth frames for as long
 * as the line takes to read, and [text] is what the platform draws in the speech bubble.
 */
class Speaking(val text: String) : Behavior() {
    override val animation = Animation(
        frames(Sprite.TALK_0, Sprite.TALK_1, hold = 5),
    )

    private val duration: Int = ticksToRead(text)

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? =
        if (age >= duration) pickIdle(random, environment, avatar) else null

    companion object {
        /** Roughly how long a line stays up: a reading pace, with a floor for very short lines. */
        fun ticksToRead(text: String): Int = (text.length * TICKS_PER_CHARACTER).coerceIn(45, 400)

        /** At 40 ms a tick, three ticks per character is about 120 ms each. */
        private const val TICKS_PER_CHARACTER = 3
    }
}

/**
 * Performing a song: arms up, mouth open, eyes shut for the big notes.
 *
 * The length comes from the platform, because only the platform knows how long the track it is
 * playing actually runs. [Singing] can also be cut short with `AvatarEngine.stopSinging`.
 */
class Singing(private val duration: Int, hold: Int = DEFAULT_HOLD) : Behavior() {

    /**
     * Whether this song reached its own end rather than being interrupted.
     *
     * The engine puts her back to singing after anything that took her away mid-track — being
     * picked up, being put on a window — and it cannot tell "the song was interrupted" from
     * "the song finished" by looking at what she is doing now. So the song says which it was.
     */
    var ranOut: Boolean = false
        private set

    override val animation = Animation(
        frames(
            Sprite.SING_0, Sprite.SING_1, Sprite.SING_2,
            Sprite.SING_3, Sprite.SING_4, Sprite.SING_5,
            hold = hold.coerceIn(2, 30),
        ),
    )

    override fun step(avatar: Avatar, environment: Environment, random: Random): Behavior? {
        if (age < duration) return null
        ranOut = true
        return pickIdle(random, environment, avatar)
    }

    companion object {
        /** Used when the tempo of the track is unknown. */
        const val DEFAULT_HOLD = 8

        /** Two poses per beat: enough to read as moving to the music without blurring. */
        const val POSES_PER_BEAT = 2

        /** How long to hold each pose so the cycle lands on the beat of a [bpm] track. */
        fun holdFor(bpm: Double): Int {
            if (bpm <= 0) return DEFAULT_HOLD
            val ticksPerBeat = 60_000.0 / bpm / Physics.TICK_MS
            return (ticksPerBeat / POSES_PER_BEAT).toInt().coerceAtLeast(2)
        }
    }
}

// ---------------------------------------------------------------------------
// Choosing what to do next
// ---------------------------------------------------------------------------

/**
 * Picks the next idle behaviour, weighted the way Shimeji's Frequency attribute works: a
 * higher weight is drawn more often, and the weights need not add up to anything in particular.
 */
/** How long she has to go unspoken-to before it starts to show. Forty minutes. */
private const val IGNORED_LONG_ENOUGH = 40L * 60

/**
 * One thing she might do next: how likely it is, how to start it, and what it *is*.
 *
 * The kind is carried rather than worked out, because the only reason anything needs to know
 * it is to notice that she just did the same thing. Building a whole behaviour and throwing it
 * away to read its class was seven wasted objects per decision.
 */
private class Option(
    val weight: Int,
    val kind: kotlin.reflect.KClass<out Behavior>,
    val make: (Random) -> Behavior,
)

private fun option(weight: Int, kind: kotlin.reflect.KClass<out Behavior>, make: (Random) -> Behavior) =
    Option(weight, kind, make)

internal fun pickIdle(random: Random, environment: Environment, avatar: Avatar): Behavior {
    // Told to stay put, she does exactly that: sitting wherever she was left, which is the
    // whole point of asking her not to walk across what you are reading
    if (avatar.stayPut) return Sitting.random(random)

    // In the small hours she mostly dozes. Not a mood: a screen that stops moving at two in
    // the morning is the difference between company and a distraction.
    if (environment.isLateNight) {
        // Quieter, not switched off. Dozing most of the time and still up for a wander now
        // and then: an avatar that stops entirely is indistinguishable from a frozen one, and
        // that distinction has cost enough already.
        // No discount for repeating herself here, unlike below: dozing again after dozing is
        // exactly what is wanted at three in the morning.
        return weighted(
            listOf(
                option(38, Dozing::class) { Dozing.random(it) },
                option(20, Sitting::class) { Sitting.random(it) },
                option(16, Standing::class) { Standing.random(it) },
                option(18, Walking::class) { Walking.randomWalk(it) },
                option(8, Carrying::class) { Carrying.random(it) },
            ),
            random,
            justDid = null,
        )
    }

    val choices = mutableListOf(
        option(30, Walking::class) { Walking.randomWalk(it) },
        option(13, Walking::class) { Walking.randomRun(it) },
        option(17, Standing::class) { Standing.random(it) },
        option(22, Sitting::class) { Sitting.random(it) },
        option(9, Cheering::class) { Cheering.random(it) },
        option(10, Eating::class) { Eating.random(it) },
        option(8, Carrying::class) { Carrying.random(it) },
    )

    // Turned away and looking at the floor, but only after a long stretch of being ignored.
    // As a plain one-in-twenty it read as moodiness; the point of it is that it is about you.
    if (environment.ignoredFor > IGNORED_LONG_ENOUGH) {
        choices += option(14, Sulking::class) { Sulking.random(it) }
    }

    // Only offer small talk when there is something to say, nothing else is playing, and she
    // has not been asked to keep quiet
    val lines = environment.smallTalk
    if (lines.isNotEmpty() && !environment.otherAudioPlaying && !avatar.isQuiet) {
        choices += option(8, Speaking::class) { Speaking(lines[it.nextInt(lines.size)]) }
    }

    return weighted(choices, random, avatar.behavior::class)
}

/**
 * Picks one of [choices] by weight, with [justDid] made a third as likely.
 *
 * Without that discount she sat down three times running often enough to look broken rather
 * than idle.
 */
private fun weighted(
    choices: List<Option>,
    random: Random,
    justDid: kotlin.reflect.KClass<out Behavior>?,
): Behavior {
    fun weightOf(option: Option) =
        if (option.kind == justDid) (option.weight / 3).coerceAtLeast(1) else option.weight

    val total = choices.sumOf { weightOf(it) }
    var roll = random.nextInt(total)
    for (option in choices) {
        roll -= weightOf(option)
        if (roll < 0) return option.make(random)
    }
    return Standing.random(random)
}
