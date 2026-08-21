package com.yelbi.miku.brain

import java.io.File
import java.util.Locale
import kotlin.random.Random

/** Something she can sing: a track the user dropped in, ready to play. */
data class Song(val title: String, val file: File)

/**
 * The songs available to her.
 *
 * Tracks are whatever the user puts in the folder — nothing is bundled, both because her
 * repertoire is a matter of taste and because shipping someone else's music with an app is not
 * ours to do. With the folder empty she improvises instead, which keeps the feature working
 * from the first run.
 */
class Songbook(private val directory: File) {

    val folder: File get() = directory

    fun songs(): List<Song> =
        directory.listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in PLAYABLE }
            ?.sortedBy { it.name }
            ?.map { Song(title = prettify(it.nameWithoutExtension), file = it) }
            .orEmpty()

    /** A track at random, or null when the folder is empty. */
    fun pick(random: Random = Random.Default): Song? = songs().randomOrNull(random)

    private fun prettify(name: String): String =
        name.replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("\\s+"), " ")
            .trim()
            .replaceFirstChar { it.titlecase(Locale.getDefault()) }

    private companion object {
        val PLAYABLE = setOf("mp3", "ogg", "opus", "wav", "flac", "m4a")
    }
}

/**
 * Recognises being asked for a song.
 *
 * Matched here rather than left to the model because the answer has to change what the app
 * *does* — start audio, run the singing animation — and not merely what she says back.
 */
object SingRequest {

    private val ASKING = Regex(
        """\b(c[áa]nt(a|as|es|ame|anos|ala|ar|arme|arnos)|canci[óo]n(es)?)\b""",
        RegexOption.IGNORE_CASE,
    )

    /** True when [text] is asking her to sing rather than just mentioning music. */
    fun isAsking(text: String): Boolean = ASKING.containsMatchIn(text)
}
