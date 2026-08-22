package com.yelbi.miku.desktop

import com.yelbi.miku.core.Bounds
import com.yelbi.miku.core.Environment
import com.yelbi.miku.core.Point
import java.awt.GraphicsEnvironment
import java.awt.MouseInfo
import java.awt.Toolkit

/**
 * Screen and pointer information for the machine this is running on.
 *
 * The walkable area is the screen minus whatever the desktop reserves for panels and docks, so
 * the avatar stands on top of a taskbar instead of behind it.
 */
class DesktopEnvironment(
    /** Where she is, so the right monitor can be picked. Null before she exists. */
    private val locate: () -> Point? = { null },
) : Environment {

    /**
     * The monitor she is standing on, rather than whichever one the system calls default.
     *
     * With several screens she lives on one at a time: drag her across and that becomes her
     * world. Treating them as one big rectangle instead would let her walk into the dead
     * space between monitors of different heights.
     */
    override val screen: Bounds
        get() {
            val here = locate()
            val devices = GraphicsEnvironment.getLocalGraphicsEnvironment().screenDevices

            val config = devices
                .map { it.defaultConfiguration }
                .firstOrNull { candidate ->
                    here != null && candidate.bounds.contains(here.x.toDouble(), here.y.toDouble())
                }
                ?: GraphicsEnvironment.getLocalGraphicsEnvironment()
                    .defaultScreenDevice.defaultConfiguration

            val rect = config.bounds
            val insets = Toolkit.getDefaultToolkit().getScreenInsets(config)
            return Bounds(
                left = rect.x + insets.left,
                top = rect.y + insets.top,
                right = rect.x + rect.width - insets.right,
                bottom = rect.y + rect.height - insets.bottom,
            )
        }

    override val pointer: Point?
        get() = MouseInfo.getPointerInfo()?.location?.let { Point(it.x.toFloat(), it.y.toFloat()) }

    /** The art is 32x36 pixel art, so it is blown up by a whole number to stay crisp. */
    override val spriteScale: Float = 4f

    private val awareness = Awareness()

    /**
     * Her usual lines plus whatever fits right now.
     *
     * Read fresh each time rather than fixed at startup: the hour changes, and so does what
     * you are doing.
     */
    override val smallTalk: List<String>
        get() = SMALL_TALK + awareness.remarks()

    private val windows = WindowLedges()

    override val ledges: List<com.yelbi.miku.core.Ledge> get() = windows.ledges

    /**
     * Past one in the morning and before six.
     *
     * She is company, not an alarm: at that hour a character pacing across the screen is a
     * distraction, so she mostly dozes instead.
     */
    override val isLateNight: Boolean
        get() = java.time.LocalTime.now().hour in 1..5

    private val audio = AudioActivity()

    override val otherAudioPlaying: Boolean
        get() = audio.playing
}
