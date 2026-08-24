package com.yelbi.miku.brain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** How often something comes round again. */
enum class Repeats { NEVER, DAILY, WEEKLY }

/**
 * Something she has been asked to remind you about.
 *
 * [at] is a local date and time with no zone attached, on purpose. A reminder for nine in the
 * morning means nine in the morning wherever the laptop is; storing an instant would move it to
 * eight or ten the moment you crossed a border, which is not what anyone meant.
 */
@Serializable
data class Reminder(
    val id: String,
    val what: String,
    val at: String,
    val repeats: Repeats = Repeats.NEVER,
    /** Whether she has already given the day-before warning for this one. */
    val warned: Boolean = false,
    /** Whether the moment itself has been announced. */
    val announced: Boolean = false,
    /** Whether she has followed it up to ask whether it actually happened. */
    val nagged: Boolean = false,
) {
    val moment: LocalDateTime? get() = runCatching { LocalDateTime.parse(at) }.getOrNull()

    /** When to give the heads-up: the same time, the day before. */
    val warningMoment: LocalDateTime? get() = moment?.minusDays(1)

    /** How it reads out loud: "el martes 26 de agosto a las 09:00". */
    fun spoken(): String {
        val when_ = moment ?: return at
        val day = when_.dayOfWeek.getDisplayName(TextStyle.FULL, SPANISH)
        val month = when_.month.getDisplayName(TextStyle.FULL, SPANISH)
        return "el $day ${when_.dayOfMonth} de $month a las " +
            when_.format(DateTimeFormatter.ofPattern("HH:mm"))
    }

    /** Just the clock part: "a las 09:00". */
    fun spokenTime(): String =
        moment?.let { "a las " + it.format(DateTimeFormatter.ofPattern("HH:mm")) } ?: ""

    private companion object {
        val SPANISH: Locale = Locale.forLanguageTag("es")
    }
}

/** Everything she is holding on to for you. */
@Serializable
data class Agenda(val reminders: List<Reminder> = emptyList())

/** Something that has come due: what to say about it, and how it is filed afterwards. */
data class Due(val line: String, val reminder: Reminder)

/**
 * Which reminders have come due, and what she should say about each.
 *
 * A pure function over the whole list on purpose. This used to live in the desktop session,
 * written against `Diary.pending()` — which drops exactly the reminders the follow-up asks
 * about, so that branch could never run. Working from every reminder there is removes the
 * trap, and having it in one place means the phone gets the same behaviour instead of its own
 * slightly different copy.
 */
object Reminders {

    /** How long after the moment to ask whether it actually happened. */
    const val NAG_AFTER_MINUTES = 20L

    fun due(reminders: List<Reminder>, now: LocalDateTime = LocalDateTime.now()): List<Due> =
        reminders.mapNotNull { reminder ->
            val moment = reminder.moment ?: return@mapNotNull null

            // Said a while back and still sitting there: she asks once more rather than
            // assuming that saying it into an empty room counted.
            if (reminder.announced && reminder.repeats == Repeats.NEVER && !reminder.nagged &&
                Duration.between(moment, now).toMinutes() >= NAG_AFTER_MINUTES
            ) {
                return@mapNotNull Due(
                    "¿Llegaste a ${reminder.what}? Te lo dije hace un rato.",
                    reminder.copy(nagged = true),
                )
            }

            if (!reminder.announced && !moment.isAfter(now)) {
                val after = if (reminder.repeats == Repeats.NEVER) {
                    reminder.copy(announced = true)
                } else {
                    val next = when (reminder.repeats) {
                        Repeats.DAILY -> moment.plusDays(1)
                        else -> moment.plusWeeks(1)
                    }
                    reminder.copy(at = next.toString(), warned = false)
                }
                return@mapNotNull Due("Es la hora: ${reminder.what}.", after)
            }

            val warning = reminder.warningMoment ?: return@mapNotNull null
            if (!reminder.warned && !warning.isAfter(now) && moment.isAfter(now)) {
                return@mapNotNull Due(
                    "Recuerda que mañana ${reminder.spokenTime()} tienes ${reminder.what}.",
                    reminder.copy(warned = true),
                )
            }

            null
        }
}

/**
 * What she owes you, on disk.
 *
 * Separate from [Keepsake] because it answers a different question. Her memory is what she
 * knows and can afford to lose a little of; this is what she promised, and a promise that
 * quietly evaporates is worse than never having made one. Written atomically for the same
 * reason.
 */
class Diary(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Volatile
    private var agenda: Agenda = load()

    private fun load(): Agenda = runCatching {
        if (file.isFile) json.decodeFromString(Agenda.serializer(), file.readText()) else Agenda()
    }.getOrDefault(Agenda())

    /** Everything still to come, soonest first. */
    fun pending(): List<Reminder> = agenda.reminders
        .filter { !it.announced || it.repeats != Repeats.NEVER }
        .sortedBy { it.at }

    fun all(): List<Reminder> = agenda.reminders.sortedBy { it.at }

    /**
     * Files a reminder, unless it is one she already has.
     *
     * The same thing at the same time asked for twice is someone repeating themselves, not two
     * appointments — and being told about it twice is worse than not at all.
     */
    @Synchronized
    fun add(reminder: Reminder): Boolean {
        val already = agenda.reminders.any {
            it.at == reminder.at && fold(it.what) == fold(reminder.what)
        }
        if (already) return false

        agenda = agenda.copy(reminders = agenda.reminders + reminder)
        save()
        return true
    }

    /** Removes whichever reminder best matches [hint]. Returns it, or null when none did. */
    @Synchronized
    fun forget(hint: String): Reminder? {
        val folded = fold(hint)
        val match = pending().firstOrNull { fold(it.what).contains(folded) || folded.contains(fold(it.what)) }
            ?: return null
        agenda = agenda.copy(reminders = agenda.reminders.filterNot { it.id == match.id })
        save()
        return match
    }

    @Synchronized
    fun replace(reminder: Reminder) {
        agenda = agenda.copy(
            reminders = agenda.reminders.map { if (it.id == reminder.id) reminder else it },
        )
        save()
    }

    /**
     * Clears out what is long past.
     *
     * A one-off that has been announced is finished, but not immediately: leaving it a day
     * means "¿qué tenía ayer?" still has an answer.
     */
    @Synchronized
    fun tidy(now: LocalDateTime = LocalDateTime.now()) {
        val kept = agenda.reminders.filter { reminder ->
            val moment = reminder.moment ?: return@filter false
            reminder.repeats != Repeats.NEVER ||
                !reminder.announced ||
                Duration.between(moment, now).toHours() < KEEP_PAST_HOURS
        }
        if (kept.size != agenda.reminders.size) {
            agenda = agenda.copy(reminders = kept)
            save()
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val scratch = File(file.parentFile, file.name + ".new")
            scratch.writeText(json.encodeToString(Agenda.serializer(), agenda))
            scratch.renameTo(file)
        }
        runCatching { writeCalendar() }
    }

    /**
     * Writes the same thing again as an `.ics`, next to the JSON.
     *
     * She keeps her own list because she has to reason about it, but a reminder that only
     * exists inside her is a reminder that is gone the moment she is not running. Every
     * calendar on every device reads this format, so hers can be one of them.
     */
    private fun writeCalendar() {
        val target = File(file.parentFile, CALENDAR_NAME)
        val stamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

        val text = buildString {
            append("BEGIN:VCALENDAR\r\n")
            append("VERSION:2.0\r\n")
            append("PRODID:-//MikuAvatar//ES\r\n")
            append("CALSCALE:GREGORIAN\r\n")
            append("X-WR-CALNAME:Miku\r\n")

            agenda.reminders.forEach { reminder ->
                val moment = reminder.moment ?: return@forEach
                append("BEGIN:VEVENT\r\n")
                append("UID:${reminder.id}@miku\r\n")
                append("DTSTAMP:${LocalDateTime.now().format(stamp)}\r\n")
                append("DTSTART:${moment.format(stamp)}\r\n")
                append("DTEND:${moment.plusMinutes(30).format(stamp)}\r\n")
                append("SUMMARY:${escape(reminder.what)}\r\n")
                when (reminder.repeats) {
                    Repeats.DAILY -> append("RRULE:FREQ=DAILY\r\n")
                    Repeats.WEEKLY -> append("RRULE:FREQ=WEEKLY\r\n")
                    Repeats.NEVER -> Unit
                }
                // The same day-before warning she gives out loud, for whatever else reads this
                append("BEGIN:VALARM\r\n")
                append("TRIGGER:-P1D\r\n")
                append("ACTION:DISPLAY\r\n")
                append("DESCRIPTION:${escape(reminder.what)}\r\n")
                append("END:VALARM\r\n")
                append("END:VEVENT\r\n")
            }
            append("END:VCALENDAR\r\n")
        }

        val scratch = File(file.parentFile, "$CALENDAR_NAME.new")
        scratch.writeText(text)
        scratch.renameTo(target)
    }

    /** Where the calendar file ends up, for telling the user where to point their calendar. */
    val calendarFile: File get() = File(file.parentFile, CALENDAR_NAME)

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace(";", "\\;")
        .replace(",", "\\,")
        .replace("\n", "\\n")

    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

    companion object {
        /**
         * Weaves two agendas into one.
         *
         * A reminder is the same reminder on both devices, so they are matched by id and the
         * one that has got further wins: told is told, and a reminder announced on the laptop
         * must not be announced again by the phone an hour later.
         *
         * Anything only one side has, both sides get. That is the whole point — you asked her
         * on the laptop and you want the phone in your pocket to be the one that tells you.
         */
        fun merge(one: Agenda, other: Agenda): Agenda {
            val byId = LinkedHashMap<String, Reminder>()

            (one.reminders + other.reminders).forEach { reminder ->
                val existing = byId[reminder.id]
                byId[reminder.id] = when {
                    existing == null -> reminder
                    // Whichever is further along the same reminder's life
                    existing.announced || reminder.announced ->
                        (if (existing.announced) existing else reminder)
                            .copy(warned = existing.warned || reminder.warned)

                    else -> existing.copy(warned = existing.warned || reminder.warned)
                }
            }

            return Agenda(byId.values.sortedBy { it.at })
        }

        const val CALENDAR_NAME = "miku.ics"

        /** How long a finished reminder stays around so "¿qué tenía ayer?" still works. */
        const val KEEP_PAST_HOURS = 30L

        fun default(home: String = System.getProperty("user.home")): Diary =
            Diary(File(home, ".local/share/miku-avatar/agenda.json"))
    }
}
