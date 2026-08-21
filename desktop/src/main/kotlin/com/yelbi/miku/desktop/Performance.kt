package com.yelbi.miku.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Plays her songs.
 *
 * Tracks live in a folder the user fills; nothing is bundled, because her repertoire is a
 * matter of taste and shipping someone else's music is not ours to do. With the folder empty
 * she improvises a verse instead, so asking her to sing works from the first run.
 */
class Stage(
    val songs: File = File(System.getProperty("user.home"), ".local/share/miku-songs"),
) {
    private val player: String? = which("pw-play") ?: which("paplay") ?: which("aplay")
    private val ffprobe: String? = which("ffprobe")

    private var playing: Process? = null

    val canPlay: Boolean get() = player != null

    /**
     * Starts [track] and returns how long it runs, so the animation can match it.
     * Returns null when it could not be played at all.
     */
    fun play(track: File, onFinished: () -> Unit): Double? {
        stop()

        val binary = player ?: return null
        val seconds = duration(track) ?: DEFAULT_SECONDS

        val process = ProcessBuilder(binary, track.absolutePath)
            .redirectErrorStream(true)
            .start()
        playing = process

        Thread {
            process.inputStream.bufferedReader().readText()
            runCatching { process.waitFor() }
            if (playing === process) {
                playing = null
                onFinished()
            }
        }.apply { isDaemon = true }.start()

        return seconds
    }

    fun stop() {
        playing?.let { runCatching { it.destroy() } }
        playing = null
    }

    /** Track length via ffprobe; without it the animation falls back to a sensible guess. */
    private fun duration(track: File): Double? {
        val binary = ffprobe ?: return null
        return runCatching {
            val process = ProcessBuilder(
                binary, "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                track.absolutePath,
            ).redirectErrorStream(false).start()

            val output = process.inputStream.bufferedReader().readText().trim()
            process.waitFor(10, TimeUnit.SECONDS)
            output.toDoubleOrNull()
        }.getOrNull()
    }

    private companion object {
        /** Used when the length cannot be read; she stops early if the track ends first. */
        const val DEFAULT_SECONDS = 180.0

        fun which(binary: String): String? =
            System.getenv("PATH")?.split(':')
                ?.map { File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}
