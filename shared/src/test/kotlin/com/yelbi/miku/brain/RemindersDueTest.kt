package com.yelbi.miku.brain

import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * When she says what she owes you.
 *
 * Filing a reminder and merging two agendas were already tested; deciding that one has come
 * due was not, and that is where the follow-up sat for months in a shape that could never run.
 * Being reminded on the wrong day is the failure that makes this feature worse than not having
 * it, so the deciding deserves tests at least as much as the arithmetic does.
 */
class RemindersDueTest {

    private val monday = LocalDateTime.of(2026, 8, 24, 9, 0)

    private fun reminder(
        at: LocalDateTime,
        repeats: Repeats = Repeats.NEVER,
        warned: Boolean = false,
        announced: Boolean = false,
        nagged: Boolean = false,
    ) = Reminder(
        id = "1",
        what = "el médico",
        at = at.toString(),
        repeats = repeats,
        warned = warned,
        announced = announced,
        nagged = nagged,
    )

    @Test
    fun `the day before, at the same hour`() {
        val due = Reminders.due(listOf(reminder(monday.plusDays(1))), monday)

        assertEquals(1, due.size)
        assertTrue(due.first().line.startsWith("Recuerda que mañana a las 09:00"))
        assertTrue(due.first().reminder.warned)
    }

    @Test
    fun `not twice on the same day`() {
        val warned = reminder(monday.plusDays(1), warned = true)
        assertEquals(emptyList(), Reminders.due(listOf(warned), monday))
    }

    @Test
    fun `the hour itself`() {
        val due = Reminders.due(listOf(reminder(monday, warned = true)), monday)

        assertEquals("Es la hora: el médico.", due.single().line)
        assertTrue(due.single().reminder.announced)
    }

    @Test
    fun `nothing is said before there is anything to say`() {
        assertEquals(emptyList(), Reminders.due(listOf(reminder(monday.plusDays(4))), monday))
    }

    /**
     * The one this whole file exists for.
     *
     * The follow-up was written against `pending()`, which drops announced reminders — that is,
     * exactly the ones it asks about. The condition could not be satisfied, so in the life of
     * the app it never ran once.
     */
    @Test
    fun `she asks later whether it actually happened`() {
        val said = reminder(monday, announced = true)
        val due = Reminders.due(listOf(said), monday.plusMinutes(Reminders.NAG_AFTER_MINUTES))

        assertEquals("¿Llegaste a el médico? Te lo dije hace un rato.", due.single().line)
        assertTrue(due.single().reminder.nagged)
    }

    @Test
    fun `she does not ask straight away, nor twice`() {
        val said = reminder(monday, announced = true)
        assertEquals(emptyList(), Reminders.due(listOf(said), monday.plusMinutes(5)))

        val asked = said.copy(nagged = true)
        assertEquals(emptyList(), Reminders.due(listOf(asked), monday.plusHours(2)))
    }

    @Test
    fun `a daily reminder comes round again instead of being finished`() {
        val due = Reminders.due(listOf(reminder(monday, repeats = Repeats.DAILY)), monday)

        val next = due.single().reminder
        assertEquals(monday.plusDays(1).toString(), next.at)
        assertTrue(!next.announced, "a repeating reminder is never done")
        assertTrue(!next.warned, "and gets its heads-up again next time round")
    }

    @Test
    fun `a weekly one moves a week`() {
        val due = Reminders.due(listOf(reminder(monday, repeats = Repeats.WEEKLY)), monday)
        assertEquals(monday.plusWeeks(1).toString(), due.single().reminder.at)
    }

    @Test
    fun `a reminder with an unreadable date is skipped rather than crashing`() {
        val broken = reminder(monday).copy(at = "el jueves por la tarde")
        assertEquals(emptyList(), Reminders.due(listOf(broken), monday))
    }

    @Test
    fun `each reminder speaks for itself`() {
        val due = Reminders.due(
            listOf(
                reminder(monday).copy(id = "a", what = "el médico"),
                reminder(monday.plusDays(1)).copy(id = "b", what = "llamar a mamá"),
            ),
            monday,
        )

        assertEquals(2, due.size)
        assertTrue(due.any { it.line == "Es la hora: el médico." })
        assertTrue(due.any { it.line.contains("llamar a mamá") })
    }
}
