package com.yelbi.miku.brain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuietRequestTest {

    @Test
    fun `asking her to settle down is recognised`() {
        listOf(
            "siéntate",
            "sientate ahí",
            "quédate quieta",
            "no te muevas",
            "deja de moverte",
            "deja de caminar por la pantalla",
        ).forEach { assertTrue(QuietRequest.isSettling(it), "debería sentarse con: $it") }
    }

    @Test
    fun `asking her to move again is recognised`() {
        listOf("ya puedes moverte", "muévete", "levántate", "camina otra vez")
            .forEach { assertTrue(QuietRequest.isRoaming(it), "debería moverse con: $it") }
    }

    @Test
    fun `asking for quiet is recognised`() {
        listOf(
            "no hables",
            "no me interrumpas",
            "déjame trabajar",
            "déjame en paz",
            "cállate",
            "no me molestes",
        ).forEach { assertTrue(QuietRequest.isHushing(it), "debería callarse con: $it") }
    }

    @Test
    fun `ordinary conversation is left alone`() {
        listOf("háblame de ti", "¿te puedes mover?", "me gusta hablar contigo").forEach {
            assertFalse(QuietRequest.isSettling(it), "no debería sentarse con: $it")
            assertFalse(QuietRequest.isHushing(it), "no debería callarse con: $it")
        }
    }

    @Test
    fun `a time can be given, and is read in seconds`() {
        assertEquals(30 * 60, QuietRequest.durationSeconds("cállate 30 minutos"))
        assertEquals(15 * 60, QuietRequest.durationSeconds("no hables en 15 min"))
        assertEquals(2 * 3600, QuietRequest.durationSeconds("déjame trabajar 2 horas"))
        assertEquals(3600, QuietRequest.durationSeconds("silencio 1 h"))
    }

    @Test
    fun `no time given means until she is told otherwise`() {
        assertNull(QuietRequest.durationSeconds("cállate"))
        assertNull(QuietRequest.durationSeconds("déjame en paz"))
    }
}
