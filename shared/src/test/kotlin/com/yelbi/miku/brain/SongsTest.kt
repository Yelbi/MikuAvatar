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

class LyricsTest {

    private val sample = """
        [ti:Prueba]
        [ar:Miku]
        [00:05.00]Primera línea
        [00:12.50]Segunda línea
        [01:03.25]Tercera línea
    """.trimIndent()

    @Test
    fun `timestamps become seconds`() {
        val lyrics = Lyrics.parse(sample)
        assertEquals(3, lyrics.lines.size)
        assertEquals(5.0, lyrics.lines[0].at)
        assertEquals(12.5, lyrics.lines[1].at)
        assertEquals(63.25, lyrics.lines[2].at)
    }

    @Test
    fun `the line showing is the last one that has started`() {
        val lyrics = Lyrics.parse(sample)
        assertNull(lyrics.at(0.0))
        assertEquals("Primera línea", lyrics.at(6.0))
        assertEquals("Segunda línea", lyrics.at(20.0))
        assertEquals("Tercera línea", lyrics.at(300.0))
    }

    @Test
    fun `metadata tags are not sung`() {
        val lyrics = Lyrics.parse(sample)
        assertTrue(lyrics.lines.none { it.text.startsWith("[") })
    }

    @Test
    fun `a line repeated at several times appears at each of them`() {
        val lyrics = Lyrics.parse("[00:10.00][00:40.00]Estribillo")
        assertEquals(2, lyrics.lines.size)
        assertEquals("Estribillo", lyrics.at(11.0))
        assertEquals("Estribillo", lyrics.at(41.0))
    }

    @Test
    fun `a file without timestamps yields nothing`() {
        assertTrue(Lyrics.parse("solo texto suelto\nsin marcas").isEmpty)
    }
}

class StopRequestTest {

    @Test
    fun `asking her to stop the song is recognised`() {
        listOf(
            "para la música",
            "para la canción",
            "deja de cantar",
            "para de cantar",
            "ya no cantes",
            "detente",
            "basta",
            "silencio",
            "cállate",
            "quita la música",
        ).forEach { assertTrue(SingRequest.isStopping(it), "debería parar con: $it") }
    }

    @Test
    fun `everyday uses of para are not commands`() {
        listOf(
            "esto es para ti",
            "¿para qué sirve?",
            "una canción para el verano",
            "lo dejo para mañana",
            "me gusta la música",
        ).forEach { assertFalse(SingRequest.isStopping(it), "no debería parar con: $it") }
    }

    @Test
    fun `stopping is not mistaken for asking her to sing`() {
        assertTrue(SingRequest.isStopping("para de cantar"))
        assertFalse(SingRequest.isStopping("canta algo"))
    }
}

class SongPickingTest {

    private fun folderWith(vararg names: String): File {
        val folder = File.createTempFile("miku-songs", "").let { it.delete(); it.mkdirs(); it }
        names.forEach { File(folder, it).writeText("x") }
        return folder
    }

    @Test
    fun `a song is found by name, however it is typed`() {
        val folder = folderWith("World is Mine.mp3", "Senbonzakura.mp3")
        val songbook = Songbook(folder)

        assertEquals("World is Mine", songbook.matching("canta world is mine")?.title)
        assertEquals("World is Mine", songbook.matching("CANTA WORLD IS MINE")?.title)
        assertEquals("Senbonzakura", songbook.matching("ponme senbonzakura por favor")?.title)

        folder.deleteRecursively()
    }

    @Test
    fun `accents do not have to be typed`() {
        val folder = folderWith("Canción de Miku.mp3")
        assertEquals("Canción de Miku", Songbook(folder).matching("canta cancion de miku")?.title)
        folder.deleteRecursively()
    }

    @Test
    fun `the longer title wins when one contains the other`() {
        val folder = folderWith("Miku Miku.mp3", "Miku Miku ni Shite Ageru.mp3")
        val found = Songbook(folder).matching("canta miku miku ni shite ageru")
        assertEquals("Miku Miku ni Shite Ageru", found?.title)
        folder.deleteRecursively()
    }

    @Test
    fun `asking for nothing in particular matches nothing`() {
        val folder = folderWith("World is Mine.mp3")
        assertNull(Songbook(folder).matching("canta algo"))
        folder.deleteRecursively()
    }
}
