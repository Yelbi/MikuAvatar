package com.yelbi.miku.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/** What a track turned out to be: how long it runs, and how fast it moves. */
@Serializable
data class Track(val bpm: Double? = null, val duration: Double? = null)

/**
 * Plays her songs and works out how to move to them.
 *
 * Tracks live in a folder the user fills; nothing is bundled, because her repertoire is a
 * matter of taste and shipping someone else's music is not ours to give away.
 *
 * Playback starts immediately and the tempo is worked out alongside it. Waiting for the
 * analysis first would put a couple of silent seconds between asking for a song and hearing
 * one, which is exactly the wrong place to spend them.
 */
class Stage(
    val songs: File = File(System.getProperty("user.home"), ".local/share/miku-songs"),
    private val python: File = File(System.getProperty("user.home"), ".local/opt/miku-stt/bin/python"),
) {
    private val player: String? = which("pw-play") ?: which("paplay") ?: which("aplay")
    private val json = Json { ignoreUnknownKeys = true }
    private val analysed = ConcurrentHashMap<String, Track>()

    private var playing: Process? = null
    private var startedAt: Long = 0

    val canPlay: Boolean get() = player != null

    /** Seconds since the current track started, or 0 when nothing is playing. */
    val elapsed: Double
        get() = if (playing == null) 0.0 else (System.currentTimeMillis() - startedAt) / 1000.0

    /** Starts [track]. Returns false when there is no way to play audio at all. */
    fun play(track: File, onFinished: () -> Unit): Boolean {
        stop()
        val binary = player ?: return false

        val process = ProcessBuilder(binary, track.absolutePath)
            .redirectErrorStream(true)
            .start()
        playing = process
        startedAt = System.currentTimeMillis()

        Thread {
            process.inputStream.bufferedReader().readText()
            runCatching { process.waitFor() }
            if (playing === process) {
                playing = null
                onFinished()
            }
        }.apply { isDaemon = true }.start()

        return true
    }

    fun stop() {
        playing?.let { runCatching { it.destroy() } }
        playing = null
    }

    val isPlaying: Boolean get() = playing?.isAlive == true

    /**
     * Tempo and length of [track], measured once and remembered.
     *
     * This decodes the whole file, so it belongs off the UI thread and behind the music
     * rather than in front of it.
     */
    fun analyse(track: File): Track {
        analysed[track.absolutePath]?.let { return it }

        val result = runCatching {
            val script = resourceScript()
            val process = ProcessBuilder(python.absolutePath, script.absolutePath, track.absolutePath)
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()

            val output = process.inputStream.bufferedReader().readText().trim()
            process.waitFor(120, TimeUnit.SECONDS)
            json.decodeFromString(Track.serializer(), output)
        }.getOrDefault(Track())

        analysed[track.absolutePath] = result
        return result
    }

    /** Carried as a resource so a packaged build works without the repository present. */
    private fun resourceScript(): File {
        val target = File(System.getProperty("java.io.tmpdir"), "miku-tempo.py")
        if (!target.isFile) {
            Stage::class.java.getResourceAsStream("/tempo.py")?.use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
        }
        return target
    }

    private companion object {
        fun which(binary: String): String? =
            System.getenv("PATH")?.split(':')
                ?.map { File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}
