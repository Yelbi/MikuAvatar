package com.yelbi.miku.core

/**
 * One drawable frame of the avatar.
 *
 * The art is pixel art on a fixed [CELL_WIDTH] x [CELL_HEIGHT] grid, sliced out of classic
 * character sheets, so every frame shares one canvas and one anchor: the bottom centre of the
 * cell, which is where her feet are.
 *
 * Unlike a mirrored sprite set, left and right are drawn separately, so nothing is flipped at
 * render time.
 */
enum class Sprite(val file: String) {
    // Standing still. Kept from the original sheet because every frame of the walk and run
    // cycles is mid-stride, and one of those as a resting pose looks like a freeze-frame.
    STAND_LEFT("stand_left.png"),
    STAND_RIGHT("stand_right.png"),

    // Walking, one row of the character sheet per direction
    WALK_FRONT_0("walk_front_0.png"),
    WALK_FRONT_1("walk_front_1.png"),
    WALK_FRONT_2("walk_front_2.png"),
    WALK_FRONT_3("walk_front_3.png"),

    WALK_LEFT_0("walk_left_0.png"),
    WALK_LEFT_1("walk_left_1.png"),
    WALK_LEFT_2("walk_left_2.png"),
    WALK_LEFT_3("walk_left_3.png"),

    WALK_RIGHT_0("walk_right_0.png"),
    WALK_RIGHT_1("walk_right_1.png"),
    WALK_RIGHT_2("walk_right_2.png"),
    WALK_RIGHT_3("walk_right_3.png"),

    WALK_BACK_0("walk_back_0.png"),
    WALK_BACK_1("walk_back_1.png"),
    WALK_BACK_2("walk_back_2.png"),
    WALK_BACK_3("walk_back_3.png"),

    // Running: the same four beats, leaning into it
    RUN_LEFT_0("run_left_0.png"),
    RUN_LEFT_1("run_left_1.png"),
    RUN_LEFT_2("run_left_2.png"),
    RUN_LEFT_3("run_left_3.png"),

    RUN_RIGHT_0("run_right_0.png"),
    RUN_RIGHT_1("run_right_1.png"),
    RUN_RIGHT_2("run_right_2.png"),
    RUN_RIGHT_3("run_right_3.png"),

    // Hanging onto the top edge of a window, only her head and hands showing
    PERCH_0("perch_0.png"),
    PERCH_1("perch_1.png"),
    PERCH_2("perch_2.png"),
    PERCH_3("perch_3.png"),
    PERCH_4("perch_4.png"),
    PERCH_5("perch_5.png"),

    // Having a snack, facing the user
    EAT_0("eat_0.png"),
    EAT_1("eat_1.png"),

    // Startled: falling, and being picked up
    SURPRISE_FRONT_0("surprise_front_0.png"),
    SURPRISE_FRONT_1("surprise_front_1.png"),
    SURPRISE_FRONT_2("surprise_front_2.png"),

    SURPRISE_LEFT_0("surprise_left_0.png"),
    SURPRISE_LEFT_1("surprise_left_1.png"),
    SURPRISE_LEFT_2("surprise_left_2.png"),

    // Arms up, for the occasional flourish while idle
    CHEER_FRONT_0("cheer_front_0.png"),
    CHEER_FRONT_1("cheer_front_1.png"),
    CHEER_FRONT_2("cheer_front_2.png"),
    CHEER_FRONT_3("cheer_front_3.png"),

    // Sitting, with a different expression per frame
    SIT_0("sit_0.png"),
    SIT_1("sit_1.png"),
    SIT_2("sit_2.png"),
    SIT_3("sit_3.png"),

    // Mouth open, for talking
    TALK_0("talk_0.png"),
    TALK_1("talk_1.png"),

    // Singing: arms up, mouth open, eyes shut on the last two
    SING_0("sing_0.png"),
    SING_1("sing_1.png"),
    SING_2("sing_2.png"),
    SING_3("sing_3.png"),
    SING_4("sing_4.png"),
    SING_5("sing_5.png"),

    // Standing still with her hair moving. The old standing pose was a single frame held
    // indefinitely, which reads as a paused video the moment you look at it.
    SWAY_LEFT_0("sway_left_0.png"),
    SWAY_LEFT_1("sway_left_1.png"),
    SWAY_LEFT_2("sway_left_2.png"),
    SWAY_LEFT_3("sway_left_3.png"),

    SWAY_RIGHT_0("sway_right_0.png"),
    SWAY_RIGHT_1("sway_right_1.png"),
    SWAY_RIGHT_2("sway_right_2.png"),
    SWAY_RIGHT_3("sway_right_3.png"),

    // Facing you, doing nothing in particular
    IDLE_FRONT_0("idle_front_0.png"),
    IDLE_FRONT_1("idle_front_1.png"),
    IDLE_FRONT_2("idle_front_2.png"),
    IDLE_FRONT_3("idle_front_3.png"),

    // Caught out: sweat drops flying
    FLUSTER_FRONT_0("fluster_front_0.png"),
    FLUSTER_FRONT_1("fluster_front_1.png"),
    FLUSTER_FRONT_2("fluster_front_2.png"),

    // Hands up, thoroughly put out
    WORRY_FRONT_0("worry_front_0.png"),
    WORRY_FRONT_1("worry_front_1.png"),
    WORRY_FRONT_2("worry_front_2.png"),

    // Jumping out of her skin, motion lines and all
    STARTLE_SIDE_0("startle_side_0.png"),
    STARTLE_SIDE_1("startle_side_1.png"),
    STARTLE_SIDE_2("startle_side_2.png"),

    // Sulking: turned away, looking at the floor
    DOWNCAST_SIDE_0("downcast_side_0.png"),
    DOWNCAST_SIDE_1("downcast_side_1.png"),
    DOWNCAST_SIDE_2("downcast_side_2.png"),
    DOWNCAST_SIDE_3("downcast_side_3.png"),

    // Standing side on with nothing to do
    IDLE_SIDE_0("idle_side_0.png"),
    IDLE_SIDE_1("idle_side_1.png"),
    IDLE_SIDE_2("idle_side_2.png"),
    IDLE_SIDE_3("idle_side_3.png"),

    // Carrying something, sitting down with it and walking with it
    HOLD_SIT_0("hold_sit_0.png"),
    HOLD_SIT_1("hold_sit_1.png"),
    HOLD_SIT_2("hold_sit_2.png"),

    CARRY_SIDE_0("carry_side_0.png"),
    CARRY_SIDE_1("carry_side_1.png"),
    CARRY_SIDE_2("carry_side_2.png"),
    CARRY_SIDE_3("carry_side_3.png");

    companion object {
        const val CELL_WIDTH = 32
        const val CELL_HEIGHT = 36

        /** The pixel inside every frame that is pinned to the avatar's position. */
        const val ANCHOR_X = CELL_WIDTH / 2
        const val ANCHOR_Y = CELL_HEIGHT

        /** Every file an image set must provide for the avatar to run. */
        val requiredFiles: List<String> = entries.map { it.file }
    }
}

/** A frame held for [holdTicks] engine ticks. */
data class Frame(val sprite: Sprite, val holdTicks: Int = 1)

/**
 * A looping or one-shot list of frames, with separate artwork per facing.
 *
 * Animations that look the same whichever way she faces — sitting, falling — simply leave
 * [right] to default to [left].
 */
class Animation(
    private val left: List<Frame>,
    private val right: List<Frame> = left,
    private val loop: Boolean = true,
) {
    init {
        require(left.isNotEmpty()) { "An animation needs at least one frame" }
        require(left.size == right.size) { "Both facings must have the same number of frames" }
    }

    val totalTicks: Int = left.sumOf { it.holdTicks }

    fun frameAt(tick: Int, facing: Facing): Frame {
        val frames = if (facing == Facing.LEFT) left else right
        val t = if (loop) tick % totalTicks else tick.coerceAtMost(totalTicks - 1)
        var elapsed = 0
        for (frame in frames) {
            elapsed += frame.holdTicks
            if (t < elapsed) return frame
        }
        return frames.last()
    }

    fun isFinished(tick: Int): Boolean = !loop && tick >= totalTicks
}
