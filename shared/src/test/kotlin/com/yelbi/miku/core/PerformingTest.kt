package com.yelbi.miku.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * A song that ends has to actually end.
 *
 * The engine deliberately puts her back to singing after anything that interrupts a track, so
 * that being picked up mid-song does not end the concert. The cost of that was a song which
 * finished on its own being resurrected on the very next tick, for ever.
 */
class PerformingTest {

    private val environment = object : Environment {
        override val screen = Bounds(0, 0, 1000, 800)
        override val pointer: Point? = null
        override val spriteScale = 1f
        override val smallTalk = emptyList<String>()
        override val otherAudioPlaying = false
        override val ledges = emptyList<Ledge>()
    }

    private fun engine() = AvatarEngine(environment, Point(500f, 800f), Random(1))

    @Test
    fun `a song with an end reaches it`() {
        val engine = engine()
        engine.sing(seconds = 1.0)

        repeat(500) { engine.tick() }

        assertFalse(engine.isSinging, "se acabó hace veinte segundos y sigue cantando")
    }

    @Test
    fun `a song without an end keeps going until she is told`() {
        val engine = engine()
        engine.sing()

        repeat(500) { engine.tick() }
        assertTrue(engine.isSinging, "sin duración, canta hasta que se lo digan")

        engine.stopSinging()
        repeat(60) { engine.tick() }
        assertFalse(engine.isSinging)
    }

    @Test
    fun `being picked up mid-song does not end the concert`() {
        val engine = engine()
        engine.sing()
        repeat(20) { engine.tick() }

        engine.startDrag()
        repeat(10) { engine.tick() }
        engine.endDrag(Point(0f, 0f))
        repeat(120) { engine.tick() }

        assertTrue(engine.isSinging, "la canción seguía sonando, ella tiene que volver a ella")
    }
}
