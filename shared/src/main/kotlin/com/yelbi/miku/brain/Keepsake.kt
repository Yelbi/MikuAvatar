package com.yelbi.miku.brain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * One side of an exchange, kept so a conversation survives a restart.
 *
 * [at] is when it was said, in epoch milliseconds. It exists so two devices can have their
 * memories merged into one story rather than one overwriting the other; older files without it
 * simply sort to the beginning.
 */
@Serializable
data class Turn(val role: String, val content: String, val at: Long = 0)

/**
 * One thing she knows about the person she lives with.
 *
 * [lasting] is the difference between "se llama Yelbi" and "esta semana anda con el proyecto
 * del avatar". Both are worth knowing and only one is worth knowing next year, and when the
 * list has to be trimmed it matters enormously which goes first. Everything used to be the
 * same kind of fact, ageing out oldest-first, so her name competed for space with what she was
 * busy with in March.
 */
@Serializable
data class Note(
    val text: String,
    val lasting: Boolean = true,
    /** When she learned it, in epoch millis. Only the passing ones are aged out by it. */
    val at: Long = 0,
)

/** Everything she carries from one session to the next. */
@Serializable
data class Remembered(
    /** The tail of the conversation, oldest first. */
    val conversation: List<Turn> = emptyList(),
    /**
     * What she knows, from before notes had kinds.
     *
     * Kept only so an older file still loads: everything here is read as lasting and written
     * back out in [memories].
     */
    val notes: List<String> = emptyList(),
    /** What she knows, with its kind. */
    val memories: List<Note> = emptyList(),
    /** Where she was standing, so she comes back to the same spot. */
    val x: Float? = null,
    val y: Float? = null,
) {
    /** Everything she knows, whichever shape the file was written in. */
    fun everythingKnown(): List<Note> =
        memories + notes.filterNot { old -> memories.any { it.text == old } }
            .map { Note(it, lasting = true) }
}

/**
 * Her long memory, on disk.
 *
 * Without this she meets you again from scratch every time the app restarts, which is the
 * single thing that most gives away that she is a program being launched rather than someone
 * who lives there.
 *
 * Written atomically — a half-written file would lose everything she knows, and losing it
 * quietly would be worse than never having had it.
 */
class Keepsake(private val file: File) {

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun load(): Remembered = runCatching {
        if (file.isFile) json.decodeFromString(Remembered.serializer(), file.readText())
        else Remembered()
    }.getOrDefault(Remembered())

    fun save(remembered: Remembered) {
        runCatching {
            file.parentFile?.mkdirs()
            val scratch = File(file.parentFile, file.name + ".new")
            scratch.writeText(json.encodeToString(Remembered.serializer(), remembered))
            scratch.renameTo(file)
        }
    }

    companion object {
        fun default(home: String = System.getProperty("user.home")): Keepsake =
            Keepsake(File(home, ".local/share/miku-avatar/memory.json"))

        /**
         * Weaves two memories of the same person into one.
         *
         * She is one character living on two screens, so talking to her on the phone should
         * not be a separate life. Turns are ordered by when they were said and de-duplicated;
         * notes are a union, since a note is a fact rather than a moment.
         *
         * Position is deliberately not merged: where she stands on a laptop means nothing on a
         * phone, so each device keeps its own.
         */
        fun merge(one: Remembered, other: Remembered, keepTurns: Int = 24): Remembered {
            val conversation = (one.conversation + other.conversation)
                .distinctBy { it.role to it.content }
                .sortedBy { it.at }
                .takeLast(keepTurns)

            // A fact learned on one device is a fact on both, so these are a union rather
            // than a choice. The lasting ones survive the trim; the passing ones do not, which
            // is the whole reason they are told apart.
            val known = (one.everythingKnown() + other.everythingKnown())
                .distinctBy { it.text.lowercase() }

            val lasting = known.filter { it.lasting }.sortedBy { it.at }.takeLast(MAX_LASTING)
            val passing = known.filterNot { it.lasting }.sortedBy { it.at }.takeLast(MAX_PASSING)

            return Remembered(
                conversation = conversation,
                memories = lasting + passing,
                x = one.x,
                y = one.y,
            )
        }

        /** How many things about someone are worth keeping for good. */
        const val MAX_LASTING = 60

        /** And how many about right now. Fewer, because they stop being true. */
        const val MAX_PASSING = 20

    }
}

/**
 * Recognises being asked to remember something.
 *
 * Kept out of the model on purpose: a note she is explicitly told to keep should survive
 * restarts whatever the model decides to do with it.
 */
object NoteRequest {

    private val ASKING = Regex(
        """\b(recuerda|acu[ée]rdate|ap[úu]ntate|no olvides|ten en cuenta)\b[:,]?\s*(que\s+)?(.+)""",
        RegexOption.IGNORE_CASE,
    )

    /** The thing to remember, or null when [text] is not asking for anything to be kept. */
    fun extract(text: String): String? {
        val note = ASKING.find(text)?.groupValues?.get(3)?.trim()?.trimEnd('.', '!', '?')
        return note?.takeIf { it.length in 3..300 }
    }
}
