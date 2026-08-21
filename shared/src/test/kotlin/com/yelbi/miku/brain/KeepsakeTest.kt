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
                notes = listOf("se llama Yelbi"),
                x = 400f,
                y = 900f,
            ),
        )

        val again = Keepsake(file).load()
        assertEquals(2, again.conversation.size)
        assertEquals(listOf("se llama Yelbi"), again.notes)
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
        repeat(Keepsake.MAX_NOTES + 15) { brain.remember("dato número $it") }

        assertEquals(Keepsake.MAX_NOTES, brain.notesKept.size)
        // The oldest fall off, the newest stay
        assertTrue(brain.notesKept.last().endsWith("${Keepsake.MAX_NOTES + 14}"))
    }
}
