package com.yelbi.miku.desktop

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Getting out from in front of the window you are working in.
 *
 * The live half of this — an event arriving, her own windows being ignored — can be watched in
 * the log. The arithmetic cannot, and it is the half that decides whether she steps aside
 * politely or walks off the edge of the screen.
 */
class AreaTest {

    private val window = Area(left = 400, top = 100, right = 900, bottom = 700)

    @Test
    fun `she is only in the way when she is actually inside it`() {
        assertTrue(window.holds(650f, 400f), "en el centro")
        assertTrue(window.holds(400f, 100f), "justo en la esquina")
        assertFalse(window.holds(399f, 400f), "un pixel a la izquierda")
        assertFalse(window.holds(650f, 701f), "por debajo del borde")
        assertFalse(window.holds(1200f, 400f), "en la otra punta")
    }

    @Test
    fun `standing clear of it, she does not move`() {
        assertEquals(0f, window.escapeFrom(100f))
        assertEquals(0f, window.escapeFrom(1500f))
    }

    @Test
    fun `she leaves by the nearer edge`() {
        // Cerca del borde izquierdo: sale por la izquierda, y con margen
        val left = window.escapeFrom(450f)
        assertTrue(left < 0, "debería ir a la izquierda, no $left")
        assertTrue(450f + left < 400f, "tiene que quedar fuera del todo")

        val right = window.escapeFrom(850f)
        assertTrue(right > 0, "debería ir a la derecha, no $right")
        assertTrue(850f + right > 900f, "tiene que quedar fuera del todo")
    }

    @Test
    fun `from the middle she still commits to one side`() {
        val middle = window.escapeFrom(650f)
        assertTrue(middle != 0f, "quieta en medio es justo lo que no queremos")
        val landing = 650f + middle
        assertTrue(landing < 400f || landing > 900f, "acabó en $landing, todavía dentro")
    }
}
