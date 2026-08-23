package com.yelbi.miku.brain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** What a message turned out to be asking for. */
enum class Wanted { CREATE, LIST, DELETE, NONE }

/** The structured reading of a message about reminders. */
@Serializable
data class Order(
    val accion: String = "ninguna",
    val texto: String = "",
    val fecha_hora: String = "",
    val en_minutos: Double = 0.0,
    val hora_dada: Boolean = false,
    val repetir: String = "no",
) {
    val wanted: Wanted
        get() = when (accion.lowercase()) {
            "crear" -> Wanted.CREATE
            "listar" -> Wanted.LIST
            "borrar" -> Wanted.DELETE
            else -> Wanted.NONE
        }

    val repeats: Repeats
        get() = when (repetir.lowercase()) {
            "diario" -> Repeats.DAILY
            "semanal" -> Repeats.WEEKLY
            else -> Repeats.NEVER
        }
}

/**
 * Turns "recuérdame el sábado que tengo médico" into a date.
 *
 * The model does the reading and the arithmetic is done here, which is the opposite of the
 * obvious split and the reason this works at all. Language models are poor at working out what
 * date next Saturday is and very good at spotting that someone said "Saturday", so they are
 * handed a table of the coming week and asked to look it up rather than count.
 *
 * Everything it returns is then checked against the message itself. A named weekday anchors the
 * date no matter what came back; a missing time becomes nine in the morning and she says so.
 */
object Scheduling {

    private val SPANISH: Locale = Locale.forLanguageTag("es")
    private val ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm")

    /**
     * Whether it is even worth asking the model.
     *
     * A round trip per message would be a round trip per message. Almost every real request
     * carries one of these words.
     */
    private val ASKING = Regex(
        """recu[eé]rd|record[aá]|recordatori|av[ií]s[ao]|alarma|agend|apunta|""" +
            """no me dejes olvidar|pendiente|tengo que|ten[ée]s que|qu[ée] tengo""",
        RegexOption.IGNORE_CASE,
    )

    fun mightBeAsking(text: String): Boolean = ASKING.containsMatchIn(text)

    /** The next eight days, spelled out, so the model looks a date up instead of counting to it. */
    fun dayTable(today: LocalDate = LocalDate.now()): String = (0 until 8).joinToString("\n") { i ->
        val day = today.plusDays(i.toLong())
        val name = day.dayOfWeek.getDisplayName(TextStyle.FULL, SPANISH)
        val label = when (i) {
            0 -> "hoy ($name)"
            1 -> "mañana ($name)"
            else -> name
        }
        "$label = $day"
    }

    /**
     * What to tell the model, shape included.
     *
     * The shape is described here rather than declared as a JSON schema because the schema is
     * ignored: sending one to ollama.com came back with a fenced array of entirely different
     * field names. Asking in the prompt works, and was right five times out of five.
     */
    fun instructions(now: LocalDateTime = LocalDateTime.now()): String = """
Extraes órdenes de recordatorio de mensajes en español.
Responde ÚNICAMENTE con un objeto JSON, sin texto alrededor y sin ```.

Ahora mismo son las ${now.format(DateTimeFormatter.ofPattern("HH:mm"))} del
${now.dayOfWeek.getDisplayName(TextStyle.FULL, SPANISH)} ${now.toLocalDate()}.

Fechas de los próximos días (NO las calcules, búscalas aquí):
${dayTable(now.toLocalDate())}

- accion: "crear" si pide que le recuerdes o le avises de algo, aunque sea de refilón
  ("recuérdame que el sábado tengo médico" = crear). "listar" si pregunta qué tiene pendiente.
  "borrar" si pide cancelar o quitar uno. "ninguna" SOLO si menciona un plan sin pedirte nada.
- texto: QUÉ hay que recordar, breve, sin la palabra "recuérdame". Para borrar, una pista.
- Tiempo relativo ("en 20 minutos", "en dos horas"): usa en_minutos.
- Día u hora concretos: fecha_hora "YYYY-MM-DDTHH:MM", con la fecha EXACTA de la tabla.
  "De la tarde" y "de la noche" en formato 24 horas: las 3 de la tarde son las 15:00.
- Si accion es "crear", fecha_hora no puede ir vacía salvo que uses en_minutos.
- hora_dada: true solo si dijo una hora concreta. Si no la dijo, false y pon 09:00.
- repetir: "diario", "semanal", o "no".

El objeto tiene exactamente estas claves:
{"accion":"crear|listar|borrar|ninguna","texto":"","fecha_hora":"YYYY-MM-DDTHH:MM","en_minutos":0,"hora_dada":false,"repetir":"no|diario|semanal"}
""".trimIndent()

    private val WEEKDAYS = mapOf(
        "lunes" to DayOfWeek.MONDAY, "martes" to DayOfWeek.TUESDAY,
        "miercoles" to DayOfWeek.WEDNESDAY, "jueves" to DayOfWeek.THURSDAY,
        "viernes" to DayOfWeek.FRIDAY, "sabado" to DayOfWeek.SATURDAY,
        "domingo" to DayOfWeek.SUNDAY,
    )

    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")

    /** The single weekday named in [text], or null when none or several are. */
    fun weekdayIn(text: String): DayOfWeek? {
        val plain = fold(text)
        val found = WEEKDAYS.filterKeys { Regex("""\b${it}s?\b""").containsMatchIn(plain) }
        return found.values.singleOrNull()
    }

    /**
     * Works out when, from the order and the message it came from.
     *
     * The message is consulted as well as the order because the model gets weekdays wrong often
     * enough to matter, and being reminded on the wrong day is the one failure that makes the
     * whole feature worse than useless.
     */
    fun momentFor(
        order: Order,
        message: String,
        now: LocalDateTime = LocalDateTime.now(),
    ): LocalDateTime? {
        if (order.en_minutos > 0) return now.plusMinutes(order.en_minutos.toLong())

        var moment = runCatching { LocalDateTime.parse(order.fecha_hora, ISO) }.getOrNull()
            ?: runCatching { LocalDateTime.parse(order.fecha_hora) }.getOrNull()

        // Nothing usable came back: build it from the message alone
        if (moment == null) {
            val plain = fold(message)
            moment = when {
                weekdayIn(message) != null -> now.withHour(9).withMinute(0)
                Regex("""\bmanana\b""").containsMatchIn(plain) ->
                    now.plusDays(1).withHour(9).withMinute(0)
                Regex("""\bhoy\b""").containsMatchIn(plain) -> now.withHour(9).withMinute(0)
                else -> return null
            }
        }

        if (!order.hora_dada) moment = moment.withHour(9).withMinute(0)
        moment = moment.withSecond(0).withNano(0)

        if (order.repeats == Repeats.DAILY) {
            // A daily reminder starts at the next occurrence of that time, not on whatever
            // day the model happened to name
            moment = now.withHour(moment.hour).withMinute(moment.minute).withSecond(0).withNano(0)
        } else {
            weekdayIn(message)?.let { moment = nextSuch(it, moment, now) }
        }

        if (moment.isBefore(now)) moment = moment.plusDays(1)
        return moment
    }

    /** [moment]'s time of day, moved to the next [day] that has not happened yet. */
    private fun nextSuch(day: DayOfWeek, moment: LocalDateTime, now: LocalDateTime): LocalDateTime {
        var candidate = now.withHour(moment.hour).withMinute(moment.minute).withSecond(0).withNano(0)
        var jump = (day.value - candidate.dayOfWeek.value + 7) % 7
        if (jump == 0 && !candidate.isAfter(now)) jump = 7
        candidate = candidate.plusDays(jump.toLong())
        return candidate
    }
}
