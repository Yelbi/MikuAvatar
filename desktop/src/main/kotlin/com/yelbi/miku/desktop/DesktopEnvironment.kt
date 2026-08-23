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
    /** What she has learned about the shape of your week, when anything is being kept. */
    rhythms: Rhythms? = null,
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

    private val awareness = Awareness(rhythms)

    /**
     * Her usual lines plus whatever fits right now.
     *
     * Read fresh each time rather than fixed at startup: the hour changes, and so does what
     * you are doing.
     */
    override val smallTalk: List<String>
        get() = SMALL_TALK + awareness.remarks()

    /** When someone last said something to her, in epoch millis. */
    @Volatile
    private var lastSpokenTo: Long = System.currentTimeMillis()

    /** Called whenever a person says anything to her, however they said it. */
    fun heardFromYou() {
        lastSpokenTo = System.currentTimeMillis()
    }

    override val ignoredFor: Long
        get() = (System.currentTimeMillis() - lastSpokenTo) / 1000

    /** Notes what has focus, for her tally of how your week goes. */
    fun watch() = awareness.watch()

    /**
     * Longer than it looks safe, on purpose. It used to expire on a 700 ms timer because
     * nothing would ever tell it otherwise — a subprocess one and a half times a second,
     * for ever. The compositor's event stream now invalidates it the moment anything moves,
     * so the timer is only there for a compositor that does not talk to us.
     */
    val windows = WindowLedges(cacheMillis = 5_000)

    override val ledges: List<com.yelbi.miku.core.Ledge> get() = windows.ledges

    /**
     * The small hours.
     *
     * She is company, not an alarm: at that hour a character pacing across the screen is a
     * distraction. It starts at two rather than one, because someone still working at one in
     * the morning has not gone to bed yet, and an avatar that goes still the moment midnight
     * passes reads as broken rather than considerate.
     */
    override val isLateNight: Boolean
        get() = java.time.LocalTime.now().hour in 2..5

    private val audio = AudioActivity()

    override val otherAudioPlaying: Boolean
        get() = audio.playing
}
