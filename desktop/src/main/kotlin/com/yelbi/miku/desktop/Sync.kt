package com.yelbi.miku.desktop

import com.yelbi.miku.brain.Agenda
import com.yelbi.miku.brain.Keepsake
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Weaves two memory files into one, so she is the same person on both screens.
 *
 * Run as `sync <a.json> <b.json> <out.json>`, or `sync --agenda <a> <b> <out>` for what she
 * owes you. Kept as its own entry point rather than done in the shell script because the merge
 * is real logic with real edge cases — ordering, de-duplication, bounds, and which side of a
 * reminder's life is further along — and it is already written and tested once in the shared
 * module.
 */
fun main(args: Array<String>) {
    if (args.firstOrNull() == "--agenda") {
        mergeAgendas(args.drop(1))
        return
    }

    if (args.size < 3) {
        println("uso: sync [--agenda] <a.json> <b.json> <salida.json>")
        return
    }

    val here = Keepsake(File(args[0])).load()
    val there = Keepsake(File(args[1])).load()
    val both = Keepsake.merge(here, there)

    Keepsake(File(args[2])).save(both)

    println(
        "fusionadas: ${both.conversation.size} turnos, ${both.everythingKnown().size} notas " +
            "(portátil ${here.conversation.size}+${here.everythingKnown().size}, " +
            "móvil ${there.conversation.size}+${there.everythingKnown().size})",
    )
}

/**
 * The same, for reminders.
 *
 * Read and written here rather than through [com.yelbi.miku.brain.Diary] because that writes a
 * calendar file alongside, and a merge running in a temporary directory has no business
 * leaving one there.
 */
private fun mergeAgendas(args: List<String>) {
    if (args.size < 3) {
        println("uso: sync --agenda <agenda-a.json> <agenda-b.json> <salida.json>")
        return
    }

    val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    fun read(path: String): Agenda = runCatching {
        val file = File(path)
        if (file.isFile) json.decodeFromString(Agenda.serializer(), file.readText()) else Agenda()
    }.getOrDefault(Agenda())

    val here = read(args[0])
    val there = read(args[1])
    val both = com.yelbi.miku.brain.Diary.merge(here, there)

    File(args[2]).writeText(json.encodeToString(Agenda.serializer(), both))
    println(
        "recordatorios: ${both.reminders.size} en total " +
            "(portátil ${here.reminders.size}, móvil ${there.reminders.size})",
    )
}
