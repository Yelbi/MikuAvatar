package com.yelbi.miku.brain

import kotlin.test.Test
import kotlin.test.assertEquals

class SpokenTest {

    @Test
    fun `emoji are left for the bubble, not read out`() {
        assertEquals("Hola, soy Miku", spokenForm("Hola, soy Miku 🎵"))
        assertEquals("Me encantan los puerros", spokenForm("Me encantan los puerros 🥬✨"))
    }

    @Test
    fun `emoji built from several code points disappear whole`() {
        assertEquals("Familia", spokenForm("Familia 👩‍👩‍👧‍👦"))
        assertEquals("Bandera", spokenForm("Bandera 🇪🇸"))
    }

    @Test
    fun `stray markdown does not get spelled out`() {
        assertEquals("muy importante", spokenForm("**muy importante**"))
        assertEquals("un titulo", spokenForm("## un titulo"))
    }

    @Test
    fun `ordinary punctuation and accents survive`() {
        assertEquals(
            "¿Qué tal? ¡Muy bien! Café, año, señor.",
            spokenForm("¿Qué tal? ¡Muy bien! Café, año, señor."),
        )
    }

    @Test
    fun `a line that is nothing but emoji still says something`() {
        assertEquals("🎵🎶", spokenForm("🎵🎶"))
    }
}
