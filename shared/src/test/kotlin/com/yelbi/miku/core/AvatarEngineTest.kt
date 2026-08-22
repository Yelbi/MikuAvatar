package com.yelbi.miku.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AvatarEngineTest {

    private val screen = Bounds(left = 0, top = 0, right = 1920, bottom = 1080)

    private class FixedEnvironment(
        override val screen: Bounds,
        override var pointer: Point? = null,
        override val spriteScale: Float = 4f,
        override val smallTalk: List<String> = emptyList(),
        override val otherAudioPlaying: Boolean = false,
    ) : Environment

    private fun engine(seed: Int = 1) = AvatarEngine(
        FixedEnvironment(screen),
        Point(960f, 0f),
        Random(seed),
    )

    @Test
    fun `falls to the floor and settles there`() {
        val engine = engine()
        repeat(300) { engine.tick() }

        assertEquals(screen.bottom.toFloat(), engine.avatar.position.y)
        assertTrue(engine.avatar.behavior !is Falling, "should have stopped falling")
    }

    @Test
    fun `keeps her whole sprite on screen while going about her business`() {
        val engine = engine()
        val scale = 4f
        val half = Sprite.CELL_WIDTH * scale / 2f
        val height = Sprite.CELL_HEIGHT * scale

        repeat(20_000) {
            engine.tick()
            val position = engine.avatar.position
            assertTrue(
                position.x - half >= screen.left && position.x + half <= screen.right,
                "part of the sprite hung off the side at x=${position.x}",
            )
            assertTrue(position.y <= screen.bottom, "sank below the floor to ${position.y}")
            assertTrue(position.y - height >= screen.top, "her head went off the top at y=${position.y}")
        }
    }

    @Test
    fun `dragging past the edge slides her along it instead of off it`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, screen.bottom.toFloat()), Random(3))
        val half = Sprite.CELL_WIDTH * environment.spriteScale / 2f

        engine.startDrag()
        // Far outside the screen on both axes
        environment.pointer = Point(-5000f, -5000f)
        repeat(10) { engine.tick() }

        assertTrue(
            engine.avatar.position.x - half >= screen.left,
            "dragged off the left edge to ${engine.avatar.position.x}",
        )
        assertTrue(
            engine.avatar.position.y - Sprite.CELL_HEIGHT * environment.spriteScale >= screen.top,
            "dragged off the top edge to ${engine.avatar.position.y}",
        )
    }

    @Test
    fun `a violent flick is damped instead of launching her`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, 500f), Random(4))

        engine.startDrag()
        engine.endDrag(Point(900f, -900f))

        val cap = Physics.MAX_THROW_SPEED * environment.spriteScale
        val speed = kotlin.math.hypot(engine.avatar.velocity.x, engine.avatar.velocity.y)
        assertTrue(speed <= cap + 0.01f, "throw speed $speed exceeded the cap of $cap")
    }

    @Test
    fun `walking uses the artwork for the direction it is going`() {
        val environment = FixedEnvironment(screen)
        val avatar = Avatar(Point(960f, screen.bottom.toFloat()))
        val walking = Walking(Physics.WALK_SPEED, duration = 500)

        avatar.facing = Facing.LEFT
        assertTrue(
            walking.currentFrame(Facing.LEFT).sprite.file.contains("left"),
            "walking left should use the left-facing frames",
        )
        assertTrue(
            walking.currentFrame(Facing.RIGHT).sprite.file.contains("right"),
            "walking right should use the right-facing frames",
        )
    }

    @Test
    fun `turns around instead of walking off the edge`() {
        val environment = FixedEnvironment(screen)
        val avatar = Avatar(Point(screen.left + 2f, screen.bottom.toFloat()))
        avatar.facing = Facing.LEFT
        val walking = Walking(Physics.RUN_SPEED, duration = 500)

        repeat(10) { walking.advance(avatar, environment, Random(0)) }

        assertEquals(Facing.RIGHT, avatar.facing, "should have turned around at the left edge")
        assertTrue(avatar.position.x >= screen.left)
    }

    @Test
    fun `dragging follows the pointer and releasing throws`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, screen.bottom.toFloat()), Random(2))

        environment.pointer = Point(300f, 400f)
        engine.startDrag()
        engine.tick()

        val hang = Sprite.CELL_HEIGHT * environment.spriteScale * Physics.DRAG_HANG_FRACTION
        assertTrue(engine.avatar.held)
        assertEquals(300f, engine.avatar.position.x)
        assertEquals(400f + hang, engine.avatar.position.y)

        engine.endDrag(Point(12f, -4f))
        assertTrue(!engine.avatar.held)
        assertTrue(engine.avatar.behavior is Falling, "a thrown avatar should be falling")
    }

    @Test
    fun `saying a line moves her mouth and reports the text`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, screen.bottom.toFloat()), Random(5))

        engine.say("Hola, soy Miku")
        assertEquals("Hola, soy Miku", engine.speech)

        val mouths = (0 until 20).map {
            engine.tick()
            engine.avatar.frame.sprite
        }.toSet()
        assertEquals(setOf(Sprite.TALK_0, Sprite.TALK_1), mouths, "her mouth should be moving")
    }

    @Test
    fun `she stops talking once the line has been read`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, screen.bottom.toFloat()), Random(6))

        val line = "Una frase corta"
        engine.say(line)
        repeat(Speaking.ticksToRead(line) + 2) { engine.tick() }

        assertEquals(null, engine.speech, "should have gone quiet")
    }

    @Test
    fun `blank lines and held avatars are not made to talk`() {
        val environment = FixedEnvironment(screen)
        val engine = AvatarEngine(environment, Point(960f, screen.bottom.toFloat()), Random(7))

        engine.say("   ")
        assertEquals(null, engine.speech, "whitespace is not a line")

        engine.startDrag()
        engine.say("No deberia hablar")
        assertEquals(null, engine.speech, "should not talk while held")
    }

    @Test
    fun `she only chatters when the platform gives her something to say`() {
        val quiet = AvatarEngine(FixedEnvironment(screen), Point(960f, 0f), Random(8))
        repeat(5_000) { quiet.tick() }
        assertEquals(null, quiet.speech, "with no phrases she should stay silent")

        val chatty = AvatarEngine(
            FixedEnvironment(screen, smallTalk = listOf("Hola")),
            Point(960f, 0f),
            Random(8),
        )
        var spoke = false
        repeat(5_000) {
            chatty.tick()
            if (chatty.speech != null) spoke = true
        }
        assertTrue(spoke, "with phrases available she should eventually say one")
    }

    @Test
    fun `she does not chatter over music`() {
        val quiet = AvatarEngine(
            FixedEnvironment(screen, smallTalk = listOf("Hola"), otherAudioPlaying = true),
            Point(960f, 0f),
            Random(9),
        )
        repeat(5_000) {
            quiet.tick()
            assertEquals(null, quiet.speech, "should not start talking while audio is playing")
        }

        // The same seed with nothing playing does get her talking, so the test has teeth
        val chatty = AvatarEngine(
            FixedEnvironment(screen, smallTalk = listOf("Hola")),
            Point(960f, 0f),
            Random(9),
        )
        var spoke = false
        repeat(5_000) {
            chatty.tick()
            if (chatty.speech != null) spoke = true
        }
        assertTrue(spoke, "control case should have spoken")
    }

    @Test
    fun `every sprite the engine can ask for has a distinct file`() {
        val files = Sprite.entries.map { it.file }
        assertEquals(files.size, files.toSet().size, "two sprites share a file name")
        // A tripwire for frames going missing, not a target. Run scripts/slice.py --check
        // after changing it: that is what verifies the files are actually there.
        assertEquals(107, files.size)
    }
}

class SingingTempoTest {

    @Test
    fun `faster songs hold each pose for less time`() {
        val slow = Singing.holdFor(90.0)
        val quick = Singing.holdFor(180.0)
        assertTrue(quick < slow, "180 bpm should move twice as fast as 90")
    }

    @Test
    fun `the cycle lands on the beat`() {
        // 120 bpm is half a second a beat, which is 12.5 ticks at 40 ms
        assertEquals(6, Singing.holdFor(120.0))
    }

    @Test
    fun `nonsense tempos fall back instead of freezing or flickering`() {
        assertEquals(Singing.DEFAULT_HOLD, Singing.holdFor(0.0))
        assertEquals(Singing.DEFAULT_HOLD, Singing.holdFor(-40.0))
        assertTrue(Singing.holdFor(10_000.0) >= 2)
    }
}

class PerchingTest {

    private val screen = Bounds(left = 0, top = 0, right = 1920, bottom = 1080)
    private val ledge = Ledge(left = 400, right = 1000, y = 500)

    private class World(
        override val screen: Bounds,
        override var ledges: List<Ledge> = emptyList(),
        override var pointer: Point? = null,
        override val spriteScale: Float = 4f,
    ) : Environment

    @Test
    fun `falling past a window edge catches it`() {
        val world = World(screen, listOf(ledge))
        val engine = AvatarEngine(world, Point(700f, 100f), Random(1))

        repeat(200) { engine.tick() }

        assertTrue(engine.avatar.behavior is Perched, "should be hanging off the window")
        assertEquals(ledge.y.toFloat(), engine.avatar.position.y)
    }

    @Test
    fun `an edge she is not above does not catch her`() {
        val world = World(screen, listOf(ledge))
        val engine = AvatarEngine(world, Point(1500f, 100f), Random(1))

        repeat(300) { engine.tick() }

        assertTrue(engine.avatar.behavior !is Perched, "she was nowhere near that window")
        assertEquals(screen.bottom.toFloat(), engine.avatar.position.y)
    }

    @Test
    fun `put down gently on an edge she stays, thrown at one she does not`() {
        // She hangs below the pointer while held, so aiming her feet at the ledge means
        // holding the pointer that much above it
        val hang = Sprite.CELL_HEIGHT * 4f * Physics.DRAG_HANG_FRACTION
        val overLedge = Point(700f, ledge.y - hang)

        val gentle = World(screen, listOf(ledge), pointer = overLedge)
        val engine = AvatarEngine(gentle, Point(700f, 900f), Random(2))
        engine.startDrag()
        engine.tick()
        engine.endDrag(Point(0.5f, 0.5f))
        assertTrue(engine.avatar.behavior is Perched, "a gentle release should stick")

        val thrown = World(screen, listOf(ledge), pointer = overLedge)
        val flung = AvatarEngine(thrown, Point(700f, 900f), Random(2))
        flung.startDrag()
        flung.tick()
        flung.endDrag(Point(40f, -30f))
        assertTrue(flung.avatar.behavior !is Perched, "a fling should not stick to a window")
    }

    @Test
    fun `she drops when the window goes away`() {
        val world = World(screen, listOf(ledge))
        val engine = AvatarEngine(world, Point(700f, 100f), Random(3))
        repeat(200) { engine.tick() }
        assertTrue(engine.avatar.behavior is Perched)

        world.ledges = emptyList()
        engine.tick()
        assertTrue(engine.avatar.behavior is Falling, "nothing left to hang from")
    }

    @Test
    fun `she rides a window that shifts a little`() {
        val world = World(screen, listOf(ledge))
        val engine = AvatarEngine(world, Point(700f, 100f), Random(4))
        repeat(200) { engine.tick() }

        world.ledges = listOf(Ledge(left = 430, right = 1030, y = 530))
        engine.tick()

        assertTrue(engine.avatar.behavior is Perched, "a nudged window is the same window")
        assertEquals(530f, engine.avatar.position.y)
    }
}

class StayingPutTest {

    private val screen = Bounds(left = 0, top = 0, right = 1920, bottom = 1080)

    private class World(
        override val screen: Bounds,
        override val smallTalk: List<String> = listOf("Hola", "¿Qué tal?"),
        override var pointer: Point? = null,
        override val spriteScale: Float = 4f,
    ) : Environment

    @Test
    fun `told to stay put she stops walking off`() {
        val engine = AvatarEngine(World(screen), Point(960f, 1080f), Random(1))
        engine.settle()

        val startedAt = engine.avatar.position.x
        repeat(4_000) { engine.tick() }

        assertEquals(startedAt, engine.avatar.position.x, "no debería haberse movido")
        assertTrue(engine.isSettled)
    }

    @Test
    fun `she can still be put somewhere else and stays there too`() {
        val world = World(screen)
        val engine = AvatarEngine(world, Point(300f, 1080f), Random(2))
        engine.settle()

        world.pointer = Point(1500f, 900f)
        engine.startDrag()
        repeat(5) { engine.tick() }
        engine.endDrag(Point(0f, 0f))
        repeat(2_000) { engine.tick() }

        assertEquals(1500f, engine.avatar.position.x, "debería quedarse donde la dejaron")
    }

    @Test
    fun `letting her roam again gets her moving`() {
        val engine = AvatarEngine(World(screen), Point(960f, 1080f), Random(3))
        engine.settle()
        repeat(500) { engine.tick() }
        val whileSettled = engine.avatar.position.x

        engine.settle(false)
        repeat(4_000) { engine.tick() }

        assertTrue(engine.avatar.position.x != whileSettled, "debería haberse movido otra vez")
    }
}

class KeepingQuietTest {

    private val screen = Bounds(left = 0, top = 0, right = 1920, bottom = 1080)

    private class World(
        override val screen: Bounds,
        override val smallTalk: List<String> = listOf("Hola"),
        override val pointer: Point? = null,
        override val spriteScale: Float = 4f,
    ) : Environment

    @Test
    fun `hushed she keeps her thoughts to herself`() {
        val engine = AvatarEngine(World(screen), Point(960f, 0f), Random(4))
        engine.hush()

        repeat(8_000) {
            engine.tick()
            assertNull(engine.speech, "no debería hablar sola estando callada")
        }
    }

    @Test
    fun `being asked not to interrupt is not being asked to shut up`() {
        val engine = AvatarEngine(World(screen), Point(960f, 1080f), Random(5))
        engine.hush()

        engine.say("Me han preguntado algo")
        assertEquals("Me han preguntado algo", engine.speech)
    }

    @Test
    fun `quiet for a while, then she comes back`() {
        val engine = AvatarEngine(World(screen), Point(960f, 1080f), Random(6))
        engine.hush(seconds = 2)

        assertTrue(engine.isQuiet)
        repeat(51) { engine.tick() }   // 2 s at 40 ms a tick
        assertTrue(!engine.isQuiet, "debería volver a hablar sola")
    }

    @Test
    fun `told to be quiet indefinitely she stays that way`() {
        val engine = AvatarEngine(World(screen), Point(960f, 1080f), Random(7))
        engine.hush()

        repeat(10_000) { engine.tick() }
        assertTrue(engine.isQuiet)

        engine.unhush()
        assertTrue(!engine.isQuiet)
    }
}

/**
 * Walking only ever moves her sideways, so anything that leaves her above the floor has to put
 * her back down. Otherwise she walks off the end of a window and keeps going through the air at
 * window height, treating the top edge as a floor across the whole screen.
 */
class WalkingOffLedgesTest {

    private fun engineOn(ledges: List<Ledge>, start: Point): AvatarEngine {
        val environment = object : Environment {
            override val screen = Bounds(0, 0, 1000, 800)
            override val pointer: Point? = null
            override val spriteScale = 1f
            override val smallTalk = emptyList<String>()
            override val otherAudioPlaying = false
            override val ledges = ledges
        }
        return AvatarEngine(environment, start, Random(4))
    }

    @Test
    fun `she falls when she walks off the end of a window`() {
        // Un alféizar corto, y ella andando hacia su borde derecho
        val ledge = Ledge(left = 300, right = 400, y = 500)
        val engine = engineOn(listOf(ledge), Point(395f, 500f))
        engine.avatar.facing = Facing.RIGHT
        engine.avatar.switchTo(Walking(4f, 200))

        repeat(20) { engine.tick() }

        assertTrue(engine.avatar.position.y > 500f,
            "debería haberse caído, y sigue a ${engine.avatar.position.y}")
    }

    @Test
    fun `she keeps walking while the window is still under her`() {
        val ledge = Ledge(left = 100, right = 900, y = 500)
        val engine = engineOn(listOf(ledge), Point(300f, 500f))
        engine.avatar.facing = Facing.RIGHT
        engine.avatar.switchTo(Walking(2f, 200))

        repeat(20) { engine.tick() }

        assertEquals(500f, engine.avatar.position.y, "no debería caerse de un alféizar largo")
        assertTrue(engine.avatar.position.x > 300f, "y debería haber avanzado")
    }

    @Test
    fun `on the floor she just walks`() {
        val engine = engineOn(emptyList(), Point(300f, 800f))
        engine.avatar.facing = Facing.RIGHT
        engine.avatar.switchTo(Walking(2f, 200))

        repeat(20) { engine.tick() }

        assertEquals(800f, engine.avatar.position.y)
        assertTrue(engine.avatar.position.x > 300f)
    }
}
