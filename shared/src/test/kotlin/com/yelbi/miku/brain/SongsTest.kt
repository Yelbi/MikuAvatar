package com.yelbi.miku.brain

import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SongsTest {

    @Test
    fun `asking her to sing is recognised, with or without accents`() {
        listOf(
            "canta algo",
            "cántame una canción",
            "cantame algo bonito",
            "¿me cantas una canción?",
            "quiero que cantes",
            "CANTA",
        ).forEach { assertTrue(SingRequest.isAsking(it), "debería reconocer: $it") }
    }

    @Test
    fun `an empty folder offers nothing to play`() {
        val empty = File.createTempFile("miku-songs", "").let {
            it.delete(); it.mkdirs(); it
        }
        val songbook = Songbook(empty)
        assertEquals(emptyList(), songbook.songs())
        assertNull(songbook.pick(Random(1)))
        empty.delete()
    }

    @Test
    fun `only playable files count, and the file name becomes the title`() {
        val folder = File.createTempFile("miku-songs", "").let { it.delete(); it.mkdirs(); it }
        File(folder, "world_is-mine.mp3").writeText("x")
        File(folder, "otra cancion.ogg").writeText("x")
        File(folder, "notas.txt").writeText("x")
        File(folder, "portada.png").writeText("x")

        val titles = Songbook(folder).songs().map { it.title }
        assertEquals(listOf("Otra cancion", "World is mine"), titles.sorted())

        folder.deleteRecursively()
    }

    @Test
    fun `merely mentioning music is not a request`() {
        listOf(
            "me gusta la música",
            "¿qué tal tu día?",
            "encantado de conocerte",
            "el cantante era bueno",
        ).forEach { assertFalse(SingRequest.isAsking(it), "no debería reconocer: $it") }
    }
}
