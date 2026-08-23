package com.yelbi.miku.brain

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KeepsakeTest {

    private fun scratch(): File =
        File.createTempFile("miku-memory", ".json").also { it.delete() }

    @Test
    fun `what she knew survives a restart`() {
        val file = scratch()
        Keepsake(file).save(
            Remembered(
                conversation = listOf(Turn("user", "hola"), Turn("assistant", "¡hola!")),
                memories = listOf(Note("se llama Yelbi")),
                x = 400f,
                y = 900f,
            ),
        )

        val again = Keepsake(file).load()
        assertEquals(2, again.conversation.size)
        assertEquals(listOf("se llama Yelbi"), again.everythingKnown().map { it.text })
        assertEquals(400f, again.x)
        file.delete()
    }

    @Test
    fun `a missing or broken file is simply an empty memory`() {
        assertEquals(Remembered(), Keepsake(scratch()).load())

        val broken = scratch().also { it.writeText("{ esto no es json") }
        assertEquals(Remembered(), Keepsake(broken).load())
        broken.delete()
    }

    @Test
    fun `being asked to remember something is recognised`() {
        assertEquals("me llamo Yelbi", NoteRequest.extract("recuerda que me llamo Yelbi"))
        assertEquals("odio el café", NoteRequest.extract("Acuérdate: odio el café."))
        assertEquals("trabajo de noche", NoteRequest.extract("no olvides que trabajo de noche"))
    }

    @Test
    fun `ordinary sentences are not notes`() {
        assertNull(NoteRequest.extract("¿qué recuerdas de ayer?"))
        assertNull(NoteRequest.extract("canta algo"))
        assertNull(NoteRequest.extract("recuerda"))
    }

    @Test
    fun `the same note is not kept twice, whatever the capitals`() {
        val brain = MikuBrain(BrainConfig(apiKey = "x"))
        brain.remember("me llamo Yelbi")
        brain.remember("odio el café")
        brain.remember("ME LLAMO YELBI")

        assertEquals(listOf("me llamo Yelbi", "odio el café"), brain.notesKept)
    }

    @Test
    fun `notes do not pile up forever`() {
        val brain = MikuBrain(BrainConfig(apiKey = "x"))
        repeat(Keepsake.MAX_LASTING + 15) { brain.remember("dato número $it") }

        assertEquals(Keepsake.MAX_LASTING, brain.notesKept.size)
        // The oldest fall off, the newest stay
        assertTrue(brain.notesKept.last().endsWith("${Keepsake.MAX_LASTING + 14}"))
    }

    /**
     * The whole point of the split: what she is called must not be pushed out by what someone
     * happens to be busy with. Both kinds are bounded, but separately.
     */
    @Test
    fun `what passes never crowds out what lasts`() {
        val brain = MikuBrain(BrainConfig(apiKey = "x"))
        brain.remember("se llama Yelbi", lasting = true)
        repeat(Keepsake.MAX_PASSING + 30) { brain.remember("esta semana con la cosa $it", lasting = false) }

        assertTrue(brain.notesKept.contains("se llama Yelbi"), "el nombre sigue ahí")
        assertEquals(
            Keepsake.MAX_PASSING,
            brain.whatSheKnows.count { !it.lasting },
            "y lo pasajero está acotado por su cuenta",
        )
    }

    @Test
    fun `an older file without kinds still loads, as things that last`() {
        // Un fichero de antes de que las notas tuvieran tipo: solo la lista plana
        val old = Remembered(notes = listOf("se llama Yelbi", "odia madrugar"))
        val known = old.everythingKnown()

        assertEquals(2, known.size)
        assertTrue(known.all { it.lasting }, "sin kind, se asume que dura")
    }
}

class MergingMemoriesTest {

    @Test
    fun `two devices become one story, in order`() {
        val laptop = Remembered(
            conversation = listOf(
                Turn("user", "hola desde el portátil", at = 100),
                Turn("assistant", "¡hola!", at = 110),
            ),
            memories = listOf(Note("me llamo Yelbi")),
        )
        val phone = Remembered(
            conversation = listOf(
                Turn("user", "hola desde el móvil", at = 200),
                Turn("assistant", "¡otra vez hola!", at = 210),
            ),
            memories = listOf(Note("odio el café")),
        )

        val both = Keepsake.merge(laptop, phone)

        assertEquals(
            listOf("hola desde el portátil", "¡hola!", "hola desde el móvil", "¡otra vez hola!"),
            both.conversation.map { it.content },
        )
        assertEquals(
            listOf("me llamo Yelbi", "odio el café"),
            both.everythingKnown().map { it.text },
        )
    }

    @Test
    fun `syncing twice does not duplicate anything`() {
        val one = Remembered(
            conversation = listOf(Turn("user", "hola", at = 100)),
            memories = listOf(Note("me llamo Yelbi")),
        )

        val once = Keepsake.merge(one, one)
        val twice = Keepsake.merge(once, once)

        assertEquals(1, twice.conversation.size)
        assertEquals(1, twice.everythingKnown().size)
    }

    @Test
    fun `where she stands is not carried between devices`() {
        val laptop = Remembered(x = 500f, y = 1080f)
        val phone = Remembered(x = 200f, y = 2400f)

        assertEquals(500f, Keepsake.merge(laptop, phone).x)
        assertEquals(200f, Keepsake.merge(phone, laptop).x)
    }

    @Test
    fun `a merged memory stays bounded`() {
        val many = Remembered(
            conversation = (1..100).map { Turn("user", "línea $it", at = it.toLong()) },
            memories = (1..100).map { Note("nota $it", lasting = true, at = it.toLong()) },
        )

        val merged = Keepsake.merge(many, many, keepTurns = 24)
        assertEquals(24, merged.conversation.size)
        assertTrue(merged.memories.size <= Keepsake.MAX_LASTING + Keepsake.MAX_PASSING)
        // The tail is kept, so the most recent survives
        assertEquals("línea 100", merged.conversation.last().content)
    }
}
