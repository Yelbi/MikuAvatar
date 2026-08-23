package com.yelbi.miku.desktop

import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** One thing she decided, and when. */
data class Entry(val at: LocalTime, val what: String)

/**
 * The last few things she decided, kept so they can be looked at.
 *
 * Every time she has behaved oddly, working out why has meant reading the source: the app knew
 * exactly what it had decided and where, and threw it away a line later. Two of the worst bugs
 * in this project — a song that never ended and a speech bubble that never cleared — would have
 * been obvious in ten seconds with this open.
 *
 * In memory only, and small. This is for answering "what just happened", not for keeping
 * records: what she says and what she promises are written to disk elsewhere, on purpose.
 */
class Journal(private val keep: Int = 60) {

    private val entries = ArrayDeque<Entry>()

    @Synchronized
    fun record(what: String) {
        entries.addLast(Entry(LocalTime.now(), what))
        while (entries.size > keep) entries.removeFirst()
    }

    /** Newest first, which is the order anyone reads this in. */
    @Synchronized
    fun recent(): List<Entry> = entries.reversed()

    @Synchronized
    fun asText(): String = recent().joinToString("\n") {
        "${it.at.format(CLOCK)}  ${it.what}"
    }.ifBlank { "Todavía no ha hecho nada digno de mención." }

    private companion object {
        val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
    }
}
