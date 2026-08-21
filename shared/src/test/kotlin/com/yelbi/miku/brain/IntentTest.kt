package com.yelbi.miku.brain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntentTest {

    @Test
    fun `asking her to sing is recognised, with or without accents`() {
        listOf(
            "canta algo",
            "cántame una canción",
            "cantame algo bonito",
            "¿me cantas una canción?",
            "quiero que cantes",
            "ponme música",
            "CANTA",
        ).forEach { assertEquals(Intent.Sing(null), Intent.parse(it), "debería cantar: $it") }
    }

    @Test
    fun `merely mentioning music is not an order`() {
        listOf(
            "me gusta la música",
            "¿qué tal tu día?",
            "encantado de conocerte",
            "el cantante era bueno",
            "háblame de tu último concierto",
        ).forEach { assertNull(Intent.parse(it), "no debería ser una orden: $it") }
    }

    @Test
    fun `a stop aimed at the music beats the word cantar inside it`() {
        // The trap: "para de cantar" contains "cantar", and matching that first would start
        // a song when she was being asked to stop one
        listOf(
            "para de cantar",
            "deja de cantar ya",
            "quita la música",
            "ya no cantes",
            "apaga esa canción",
        ).forEach {
            assertEquals(Intent.StopSinging, Intent.parse(it, singing = true), "parar: $it")
            assertEquals(Intent.StopSinging, Intent.parse(it, singing = false), "parar: $it")
        }
    }

    @Test
    fun `a bare stop means the music while she sings and silence while she does not`() {
        listOf("basta", "cállate", "silencio", "ya está").forEach {
            assertEquals(Intent.StopSinging, Intent.parse(it, singing = true), "cantando: $it")
            assertTrue(Intent.parse(it, singing = false) is Intent.Hush, "callada: $it")
        }
    }

    @Test
    fun `being asked for quiet is recognised, with the time when one is given`() {
        assertEquals(Intent.Hush(30 * 60), Intent.parse("cállate 30 minutos"))
        assertEquals(Intent.Hush(15 * 60), Intent.parse("no me hables en 15 min"))
        assertEquals(Intent.Hush(2 * 3600), Intent.parse("déjame trabajar 2 horas"))
        assertEquals(Intent.Hush(null), Intent.parse("déjame en paz"))
        assertEquals(Intent.Hush(null), Intent.parse("no me molestes"))
    }

    @Test
    fun `sitting still and wandering again are told apart`() {
        listOf("siéntate", "quédate quieta", "no te muevas", "deja de moverte", "estate quieta")
            .forEach { assertEquals(Intent.Settle, Intent.parse(it), "sentarse: $it") }

        listOf("ya puedes moverte", "muévete", "levántate", "camina otra vez")
            .forEach { assertEquals(Intent.Roam, Intent.parse(it), "pasear: $it") }
    }

    @Test
    fun `letting her talk again needs more than the word hablar`() {
        listOf("ya puedes hablar", "vuelve a hablarme", "ya terminé")
            .forEach { assertEquals(Intent.Speak, Intent.parse(it), "hablar: $it") }
    }

    @Test
    fun `the rest of the orders are recognised`() {
        assertEquals(Intent.ComeHere, Intent.parse("ven aquí"))
        assertEquals(Intent.ComeHere, Intent.parse("acércate"))
        assertEquals(Intent.Dance, Intent.parse("baila un poco"))
        assertEquals(Intent.Repeat, Intent.parse("repítelo"))
        assertEquals(Intent.Repeat, Intent.parse("¿qué has dicho?"))
        assertEquals(Intent.ListSongs, Intent.parse("¿qué canciones tienes?"))
        assertEquals(Intent.ListSongs, Intent.parse("cuál es tu repertorio"))
    }

    @Test
    fun `skipping a track only counts while one is playing`() {
        assertEquals(Intent.NextSong, Intent.parse("pon otra canción", singing = true))
        assertEquals(Intent.NextSong, Intent.parse("sáltate esta canción", singing = true))
        // With nothing playing the same words are just a request for music
        assertEquals(Intent.Sing(null), Intent.parse("pon otra canción", singing = false))
    }

    // ---------------------------------------------------------------- what her brain asks for

    @Test
    fun `a tag is lifted out of the reply and leaves the words behind`() {
        val (said, asked) = Intent.readTags("Vale, me siento aquí. [[sentarse]]")
        assertEquals("Vale, me siento aquí.", said)
        assertEquals(listOf(Intent.Settle), asked)
    }

    @Test
    fun `a tag can carry a song title or a number of minutes`() {
        assertEquals(
            listOf(Intent.Sing("Senbonzakura")),
            Intent.readTags("¡Esa me encanta! [[cantar: Senbonzakura]]").second,
        )
        assertEquals(
            listOf(Intent.Hush(10 * 60)),
            Intent.readTags("Vale, diez minutos. [[callar:10]]").second,
        )
    }

    @Test
    fun `an invented tag disappears instead of leaking into the conversation`() {
        val (said, asked) = Intent.readTags("Ahora mismo voy. [[saltar]]")
        assertEquals("Ahora mismo voy.", said)
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `an ordinary reply comes back untouched`() {
        val reply = "Estoy bien, ¿y tú? Hoy tengo el día tranquilo."
        val (said, asked) = Intent.readTags(reply)
        assertEquals(reply, said)
        assertEquals(emptyList(), asked)
    }
}
