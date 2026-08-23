package com.yelbi.miku.brain

import java.time.DayOfWeek
import java.time.LocalDateTime
import org.junit.jupiter.api.io.TempDir
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Being reminded on the wrong day is the one failure that makes the whole thing worse than not
 * having it, so the arithmetic is checked rather than trusted — especially where it deliberately
 * overrules what the model said.
 */
class SchedulingTest {

    // Un miércoles a media tarde, para que "el sábado" y "el lunes" caigan a distinto lado
    private val now = LocalDateTime.of(2026, 8, 26, 16, 30)

    @Test
    fun `a named weekday wins over whatever date the model returned`() {
        // El modelo se equivoca de día: dice el jueves cuando el mensaje decía sábado
        val order = Order(
            accion = "crear", texto = "médico",
            fecha_hora = "2026-08-27T09:00", hora_dada = false,
        )
        val moment = Scheduling.momentFor(order, "recuérdame que el sábado tengo médico", now)

        assertNotNull(moment)
        assertEquals(DayOfWeek.SATURDAY, moment.dayOfWeek)
        assertEquals(29, moment.dayOfMonth, "el sábado siguiente, no el jueves que dijo el modelo")
    }

    @Test
    fun `without a time it lands at nine in the morning`() {
        val order = Order(accion = "crear", texto = "dentista", fecha_hora = "2026-08-28T14:00")
        val moment = Scheduling.momentFor(order, "recuérdame el dentista el viernes", now)

        assertNotNull(moment)
        assertEquals(9, moment.hour)
        assertEquals(0, moment.minute)
    }

    @Test
    fun `a time that was actually given is kept`() {
        val order = Order(
            accion = "crear", texto = "reunión",
            fecha_hora = "2026-08-28T15:00", hora_dada = true,
        )
        val moment = Scheduling.momentFor(order, "avísame el viernes a las 3 de la tarde", now)

        assertNotNull(moment)
        assertEquals(15, moment.hour)
        assertEquals(DayOfWeek.FRIDAY, moment.dayOfWeek)
    }

    @Test
    fun `relative time counts from now`() {
        val order = Order(accion = "crear", texto = "sacar la ropa", en_minutos = 20.0)
        val moment = Scheduling.momentFor(order, "recuérdame en 20 minutos sacar la ropa", now)

        assertEquals(now.plusMinutes(20), moment)
    }

    @Test
    fun `today's weekday means next week when the time has gone`() {
        // Son las 16:30 del miércoles y pide "el miércoles a las 9"
        val order = Order(
            accion = "crear", texto = "llamar", fecha_hora = "2026-08-26T09:00", hora_dada = true,
        )
        val moment = Scheduling.momentFor(order, "recuérdame el miércoles llamar", now)

        assertNotNull(moment)
        assertEquals(DayOfWeek.WEDNESDAY, moment.dayOfWeek)
        assertTrue(moment.isAfter(now), "las 9 de hoy ya pasaron, toca el miércoles que viene")
        assertEquals(2, moment.dayOfMonth)
    }

    @Test
    fun `a daily reminder starts at the next time it comes round`() {
        val order = Order(
            accion = "crear", texto = "pastilla", fecha_hora = "2026-09-15T22:00",
            hora_dada = true, repetir = "diario",
        )
        val moment = Scheduling.momentFor(order, "recuérdame la pastilla todos los días a las 10 de la noche", now)

        assertNotNull(moment)
        assertEquals(26, moment.dayOfMonth, "hoy mismo, que las 22:00 aún no han pasado")
        assertEquals(22, moment.hour)
    }

    @Test
    fun `it can build a date from the message when the model gives nothing`() {
        val order = Order(accion = "crear", texto = "comprar pan", fecha_hora = "")
        val moment = Scheduling.momentFor(order, "recuérdame mañana comprar pan", now)

        assertNotNull(moment)
        assertEquals(27, moment.dayOfMonth)
        assertEquals(9, moment.hour)
    }

    @Test
    fun `no date anywhere means no reminder`() {
        val order = Order(accion = "crear", texto = "algo", fecha_hora = "")
        assertNull(Scheduling.momentFor(order, "recuérdame algo", now))
    }

    @Test
    fun `two weekdays named is not one weekday`() {
        assertNull(Scheduling.weekdayIn("entre el lunes y el martes"))
        assertEquals(DayOfWeek.SATURDAY, Scheduling.weekdayIn("el sábado por la tarde"))
        assertEquals(DayOfWeek.WEDNESDAY, Scheduling.weekdayIn("el miércoles"))
    }

    @Test
    fun `the day table names today and tomorrow`() {
        val table = Scheduling.dayTable(now.toLocalDate())
        assertTrue(table.startsWith("hoy (miércoles) = 2026-08-26"), table.lines().first())
        assertTrue(table.lines()[1].startsWith("mañana (jueves) = 2026-08-27"), table.lines()[1])
    }

    @Test
    fun `it only bothers the model when something sounds like a reminder`() {
        listOf(
            "recuérdame el médico", "avísame mañana", "ponme una alarma",
            "no me dejes olvidar la cita", "¿qué tengo pendiente?", "apunta esto",
        ).forEach { assertTrue(Scheduling.mightBeAsking(it), "debería probar con: $it") }

        listOf("qué tal", "cántame algo", "me gusta el café").forEach {
            assertTrue(!Scheduling.mightBeAsking(it), "no debería molestar al modelo con: $it")
        }
    }
}

/** The day-before warning only makes sense when there is a day before. */
class WarningTest {

    private fun reminder(at: LocalDateTime, warned: Boolean = false) = Reminder(
        id = "x", what = "médico", at = at.toString(), warned = warned,
    )

    @Test
    fun `the warning lands a day early at the same time`() {
        val moment = LocalDateTime.of(2026, 9, 1, 16, 0)
        assertEquals(LocalDateTime.of(2026, 8, 31, 16, 0), reminder(moment).warningMoment)
    }

    @Test
    fun `it reads back as a day and a time`() {
        val r = reminder(LocalDateTime.of(2026, 9, 1, 16, 0))
        assertEquals("el martes 1 de septiembre a las 16:00", r.spoken())
        assertEquals("a las 16:00", r.spokenTime())
    }
}

/** The same thing at the same time is one appointment, however many times it is asked for. */
class DiaryTest {

    @Test
    fun `it does not file the same reminder twice`(@TempDir folder: java.nio.file.Path) {
        val diary = Diary(folder.resolve("agenda.json").toFile())
        val at = LocalDateTime.of(2026, 9, 1, 16, 0).toString()

        assertTrue(diary.add(Reminder(id = "a", what = "médico", at = at)))
        assertTrue(!diary.add(Reminder(id = "b", what = "Médico", at = at)),
            "el mismo a la misma hora, aunque venga con otra id y otras mayúsculas")
        assertEquals(1, diary.pending().size)
    }

    @Test
    fun `the same thing at a different time is a different thing`(@TempDir folder: java.nio.file.Path) {
        val diary = Diary(folder.resolve("agenda.json").toFile())
        assertTrue(diary.add(Reminder(id = "a", what = "médico",
            at = LocalDateTime.of(2026, 9, 1, 16, 0).toString())))
        assertTrue(diary.add(Reminder(id = "b", what = "médico",
            at = LocalDateTime.of(2026, 9, 8, 16, 0).toString())))
        assertEquals(2, diary.pending().size)
    }

    @Test
    fun `it writes a calendar the rest of the world can read`(@TempDir folder: java.nio.file.Path) {
        val diary = Diary(folder.resolve("agenda.json").toFile())
        diary.add(Reminder(id = "a", what = "médico; con coma, y punto y coma",
            at = LocalDateTime.of(2026, 9, 1, 16, 0).toString(), repeats = Repeats.WEEKLY))

        val ics = diary.calendarFile.readText()
        assertTrue(ics.startsWith("BEGIN:VCALENDAR"), ics.take(40))
        assertTrue(ics.contains("DTSTART:20260901T160000"), "la fecha")
        assertTrue(ics.contains("RRULE:FREQ=WEEKLY"), "la repetición")
        assertTrue(ics.contains("TRIGGER:-P1D"), "el aviso de la víspera")
        assertTrue(ics.contains("""médico\; con coma\, y punto y coma"""), "los escapes")
    }
}

/**
 * Two devices, one set of promises. The thing that must not happen is being told twice, so what
 * has already been said wins over what has not.
 */
class MergingAgendasTest {

    private fun at(day: Int, hour: Int) = LocalDateTime.of(2026, 9, day, hour, 0).toString()

    @Test
    fun `what each device has, both end up with`() {
        val laptop = Agenda(listOf(Reminder(id = "a", what = "médico", at = at(1, 16))))
        val phone = Agenda(listOf(Reminder(id = "b", what = "banco", at = at(2, 9))))

        val both = Diary.merge(laptop, phone)
        assertEquals(listOf("médico", "banco"), both.reminders.map { it.what })
    }

    @Test
    fun `a reminder already given is not given again by the other one`() {
        val id = "a"
        val laptop = Agenda(listOf(Reminder(id = id, what = "médico", at = at(1, 16), announced = true)))
        val phone = Agenda(listOf(Reminder(id = id, what = "médico", at = at(1, 16))))

        val both = Diary.merge(laptop, phone)
        assertEquals(1, both.reminders.size)
        assertTrue(both.reminders.single().announced, "ya se dijo en el portátil")
    }

    @Test
    fun `the day-before warning also only happens once`() {
        val id = "a"
        val laptop = Agenda(listOf(Reminder(id = id, what = "médico", at = at(1, 16))))
        val phone = Agenda(listOf(Reminder(id = id, what = "médico", at = at(1, 16), warned = true)))

        assertTrue(Diary.merge(laptop, phone).reminders.single().warned)
    }

    @Test
    fun `merging twice changes nothing the second time`() {
        val laptop = Agenda(listOf(Reminder(id = "a", what = "médico", at = at(1, 16))))
        val phone = Agenda(listOf(Reminder(id = "b", what = "banco", at = at(2, 9))))

        val once = Diary.merge(laptop, phone)
        assertEquals(once, Diary.merge(once, once))
    }
}
