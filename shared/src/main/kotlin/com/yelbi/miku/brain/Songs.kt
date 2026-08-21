package com.yelbi.miku.brain

import java.io.File
import java.util.Locale
import kotlin.random.Random

/** One timed line of a song. */
data class LyricLine(val at: Double, val text: String)

/**
 * The words of a song, with the moment each line lands.
 *
 * Read from an `.lrc` file sitting next to the track, which is how lyrics are usually kept.
 * Without one she still sings; there is just nothing to put in the bubble.
 */
class Lyrics(lines: List<LyricLine>) {
    val lines: List<LyricLine> = lines.sortedBy { it.at }

    /** The line that should be showing [seconds] into the song, if any. */
    fun at(seconds: Double): String? =
        lines.lastOrNull { it.at <= seconds + LOOK_AHEAD }?.text

    val isEmpty: Boolean get() = lines.isEmpty()

    companion object {
        /** Lines land better a moment early than a moment late. */
        private const val LOOK_AHEAD = 0.25

        private val TIMESTAMP = Regex("""\[(\d{1,2}):(\d{2})(?:[.:](\d{1,3}))?]""")

        /** Parses an `.lrc`, ignoring the metadata tags it may carry. */
        fun parse(content: String): Lyrics {
            val lines = mutableListOf<LyricLine>()

            content.lineSequence().forEach { raw ->
                val stamps = TIMESTAMP.findAll(raw).toList()
                if (stamps.isEmpty()) return@forEach

                val text = raw.substring(stamps.last().range.last + 1).trim()
                if (text.isEmpty()) return@forEach

                // A line can carry several timestamps when it repeats in the song
                stamps.forEach { stamp ->
                    val (minutes, seconds, fraction) = stamp.destructured
                    val hundredths = fraction.padEnd(2, '0').take(2).toIntOrNull() ?: 0
                    lines += LyricLine(
                        at = minutes.toInt() * 60 + seconds.toInt() + hundredths / 100.0,
                        text = text,
                    )
                }
            }
            return Lyrics(lines)
        }

        /** The `.lrc` beside [track], if there is one. */
        fun beside(track: File): Lyrics? {
            val sidecar = File(track.parentFile, track.nameWithoutExtension + ".lrc")
            return if (sidecar.isFile) parse(sidecar.readText()) else null
        }
    }
}

/** Something she can sing: a track the user dropped in, ready to play. */
data class Song(val title: String, val file: File, val lyrics: Lyrics? = null)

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
            ?.map { Song(prettify(it.nameWithoutExtension), it, Lyrics.beside(it)) }
            .orEmpty()

    /** A track at random, or null when the folder is empty. */
    fun pick(random: Random = Random.Default): Song? = songs().randomOrNull(random)

    /**
     * The song named somewhere in [text], if any.
     *
     * Matched without accents or case, because nobody types "Sekai wa Koi ni Ochiteiru"
     * exactly, and longest-title-first so "Miku Miku" does not win over "Miku Miku ni Shite
     * Ageru" when both are in the folder.
     */
    fun matching(text: String): Song? {
        val haystack = fold(text)
        return songs()
            .sortedByDescending { it.title.length }
            .firstOrNull { haystack.contains(fold(it.title)) }
    }

    private fun fold(text: String): String =
        java.text.Normalizer.normalize(text.lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace(Regex("[^a-z0-9]+"), " ")
            .trim()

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

    /**
     * Asking her to stop.
     *
     * A bare "para" is far too common a word to treat as a command on its own — "para mí",
     * "para qué" — so it only counts when it is aimed at the song. The unambiguous ones stand
     * by themselves.
     */
    private val STOPPING = Regex(
        // Commands that mean only one thing on their own
        """\b(basta|silencio|c[áa]llate|stop|det[ée]n(te|lo)?)\b""" +
            // And the ones that need to be aimed at the song to count as an order
            """|\b(para|deja|d[ée]jalo|quita|apaga)\b[^.!?]{0,25}""" +
            """\b(cantar|cantes|canci[óo]n|m[úu]sica)\b""" +
            """|\bya no cantes\b""",
        RegexOption.IGNORE_CASE,
    )

    /** True when [text] is asking her to sing rather than just mentioning music. */
    fun isAsking(text: String): Boolean = ASKING.containsMatchIn(text)

    /** True when [text] is asking her to stop the song. */
    fun isStopping(text: String): Boolean = STOPPING.containsMatchIn(text)
}
