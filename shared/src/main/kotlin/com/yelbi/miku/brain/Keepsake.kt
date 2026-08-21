package com.yelbi.miku.brain

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** One side of an exchange, kept so a conversation survives a restart. */
@Serializable
data class Turn(val role: String, val content: String)

/** Everything she carries from one session to the next. */
@Serializable
data class Remembered(
    /** The tail of the conversation, oldest first. */
    val conversation: List<Turn> = emptyList(),
    /** Things she has been told to remember about the person she lives with. */
    val notes: List<String> = emptyList(),
    /** Where she was standing, so she comes back to the same spot. */
    val x: Float? = null,
    val y: Float? = null,
)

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

        /** How many notes to keep; older ones fall off rather than growing without bound. */
        const val MAX_NOTES = 40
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
