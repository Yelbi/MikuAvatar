package com.yelbi.miku.desktop

import java.time.LocalTime
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AwarenessTest {

    private fun at(hour: Int) = Awareness(clock = { LocalTime.of(hour, 0) })

    @Test
    fun `what she says fits the hour`() {
        assertTrue(at(8).forTheHour().any { it.contains("días", ignoreCase = true) })
        assertTrue(at(13).forTheHour().any { it.contains("comido") || it.contains("Mediodía") })
        assertTrue(at(3).forTheHour().any { it.contains("madrugada") || it.contains("horas") })
    }

    @Test
    fun `every hour of the day has something to say`() {
        (0..23).forEach { hour ->
            assertTrue(at(hour).forTheHour().isNotEmpty(), "nada que decir a las $hour")
        }
    }

    @Test
    fun `she only mentions how long you have been at it once it is a while`() {
        val hour = 3_600_000L
        val start = 0L

        assertNull(Awareness(startedAt = start, now = { hour }).forHowLongYouHaveBeenAtIt())
        assertTrue(
            Awareness(startedAt = start, now = { 2 * hour })
                .forHowLongYouHaveBeenAtIt()!!.contains("2"),
        )
        assertTrue(
            Awareness(startedAt = start, now = { 5 * hour })
                .forHowLongYouHaveBeenAtIt()!!.contains("5"),
        )
    }
}
