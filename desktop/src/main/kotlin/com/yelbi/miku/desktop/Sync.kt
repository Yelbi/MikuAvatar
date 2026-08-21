package com.yelbi.miku.desktop

import com.yelbi.miku.brain.Keepsake
import java.io.File

/**
 * Weaves two memory files into one, so she is the same person on both screens.
 *
 * Run as `sync <a.json> <b.json> <out.json>`. Kept as its own entry point rather than done in
 * the shell script because the merge is real logic with real edge cases — ordering,
 * de-duplication, bounds — and it is already written and tested once in the shared module.
 */
fun main(args: Array<String>) {
    if (args.size < 3) {
        println("uso: sync <memoria-a.json> <memoria-b.json> <salida.json>")
        return
    }

    val here = Keepsake(File(args[0])).load()
    val there = Keepsake(File(args[1])).load()
    val both = Keepsake.merge(here, there)

    Keepsake(File(args[2])).save(both)

    println(
        "fusionadas: ${both.conversation.size} turnos, ${both.notes.size} notas " +
            "(portátil ${here.conversation.size}+${here.notes.size}, " +
            "móvil ${there.conversation.size}+${there.notes.size})",
    )
}
