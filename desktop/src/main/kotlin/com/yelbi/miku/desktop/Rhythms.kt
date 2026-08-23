package com.yelbi.miku.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** How often a given thing has been seen at a given point of the week. */
@Serializable
data class Sighting(val slot: String, val app: String, val times: Int = 0)

@Serializable
data class Habits(val seen: List<Sighting> = emptyList(), val total: Int = 0)

/**
 * What she notices about how your week goes, without being told any of it.
 *
 * She already knew the hour and which application had focus, and threw both away every ten
 * seconds. Keeping a tally instead costs a few kilobytes and turns "¿otra vez picando código?"
 * — which is true of any hour of any day — into something that is only said when it is
 * actually true of *this* hour of *this* day.
 *
 * Nothing here leaves the machine and nothing here is a window title: the same rule as
 * [Awareness]. A tally of "code-oss on Tuesday evenings" says you have a routine. A tally of
 * what you had open says rather more than that.
 */
class Rhythms(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    @Volatile
    private var habits: Habits = runCatching {
        if (file.isFile) json.decodeFromString(Habits.serializer(), file.readText()) else Habits()
    }.getOrDefault(Habits())

    /**
     * The point of the week something happened at.
     *
     * Three-hour blocks rather than the hour: nobody sits down at exactly nine every Tuesday,
     * and at hour resolution the same routine scatters across neighbouring slots and never
     * looks like a routine at all.
     */
    private fun slotOf(moment: LocalDateTime): String =
        "${moment.dayOfWeek.value}-${moment.hour / 3}"

    /** Notes that [app] had focus. Called on a timer, not on every change. */
    @Synchronized
    fun saw(app: String, moment: LocalDateTime = LocalDateTime.now()) {
        val slot = slotOf(moment)
        val existing = habits.seen.firstOrNull { it.slot == slot && it.app == app }

        val seen = if (existing == null) {
            habits.seen + Sighting(slot, app, 1)
        } else {
            habits.seen.map {
                if (it === existing) it.copy(times = it.times + 1) else it
            }
        }

        habits = habits.copy(seen = seen.takeLast(MAX_SIGHTINGS), total = habits.total + 1)
        if (habits.total % SAVE_EVERY == 0) save()
    }

    /** How many times [app] has been seen at this point of the week. */
    private fun timesAt(app: String, moment: LocalDateTime): Int =
        habits.seen.firstOrNull { it.slot == slotOf(moment) && it.app == app }?.times ?: 0

    /** Everything she has seen at this point of the week, whatever it was. */
    private fun anythingAt(moment: LocalDateTime): Int =
        habits.seen.filter { it.slot == slotOf(moment) }.sumOf { it.times }

    /**
     * Something to say about the shape of your week, or nothing.
     *
     * Nothing is the usual answer, and deliberately: a companion who announces a pattern every
     * time she spots one is a companion who is wrong in public several times an hour. She only
     * speaks once she has watched for a while, and only about the two cases that are actually
     * interesting — this is what you always do now, or this is not.
     */
    fun remark(app: String?, moment: LocalDateTime = LocalDateTime.now()): String? {
        if (app == null || habits.total < ENOUGH_TO_KNOW) return null

        val here = timesAt(app, moment)
        val anything = anythingAt(moment)
        if (anything < ENOUGH_FOR_A_SLOT) return null

        val when_ = timeOfWeek(moment)

        return when {
            // The thing you almost always do at this point of the week
            here >= REGULAR && here.toDouble() / anything > 0.6 -> listOf(
                "Lo de siempre $when_, ¿eh?",
                "Ya te tocaba esto $when_.",
                "$when_ y aquí estamos otra vez. Me gusta que seas de costumbres.",
            ).random()

            // Somewhere she has watched you plenty and never seen this
            here == 0 -> listOf(
                "Hoy vas por otro lado de lo normal.",
                "Anda, esto no es lo que sueles hacer $when_.",
            ).random()

            else -> null
        }
    }

    private fun timeOfWeek(moment: LocalDateTime): String {
        val day = moment.dayOfWeek.getDisplayName(TextStyle.FULL, SPANISH)
        val part = when (moment.hour) {
            in 5..11 -> "por la mañana"
            in 12..14 -> "al mediodía"
            in 15..20 -> "por la tarde"
            else -> "a estas horas"
        }
        return "los $day $part"
    }

    @Synchronized
    fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val scratch = File(file.parentFile, file.name + ".new")
            scratch.writeText(json.encodeToString(Habits.serializer(), habits))
            scratch.renameTo(file)
        }
    }

    /** How much she has watched, for showing back. */
    val watched: Int get() = habits.total

    private companion object {
        val SPANISH: Locale = Locale.forLanguageTag("es")

        /** Roughly two days of watching before she claims to know anything. */
        const val ENOUGH_TO_KNOW = 200

        /** And this much about one point of the week before she says anything about it. */
        const val ENOUGH_FOR_A_SLOT = 12

        /** How many sightings make something a habit rather than a coincidence. */
        const val REGULAR = 8

        /** A cap, so the file cannot grow without bound on a busy machine. */
        const val MAX_SIGHTINGS = 400

        /** Writing every sighting would be a write every few minutes for ever. */
        const val SAVE_EVERY = 20
    }
}
