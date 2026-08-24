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
    val songs: File = Platform.songsFolder,
    private val python: File = Platform.listener,
) {
    private val audio = Audio()
    private val json = Json { ignoreUnknownKeys = true }
    private val analysed = ConcurrentHashMap<String, Track>()

    private var playing: Boolean = false
    private var startedAt: Long = 0

    val canPlay: Boolean get() = audio.canPlayCompressed

    /** Seconds since the current track started, or 0 when nothing is playing. */
    val elapsed: Double
        get() = if (!playing) 0.0 else (System.currentTimeMillis() - startedAt) / 1000.0

    /** Starts [track]. Returns false when there is no way to play audio at all. */
    fun play(track: File, onFinished: () -> Unit): Boolean {
        stop()
        startedAt = System.currentTimeMillis()
        playing = true

        val started = audio.play(track) {
            if (playing) {
                playing = false
                onFinished()
            }
        }
        if (!started) playing = false
        return started
    }

    fun stop() {
        // Before audio.stop(), not after. Stopping a running Clip raises its own STOP event,
        // and the listener behind it is the one that says "the song ended, start the next".
        // With the flag still set it believed that, and a skip put on the track after the one
        // you asked for, two and a half seconds in.
        playing = false
        audio.stop()
    }

    val isPlaying: Boolean get() = playing && audio.isPlaying

    /**
     * Tempo and length of [track], measured once and remembered.
     *
     * This decodes the whole file, so it belongs off the UI thread and behind the music
     * rather than in front of it.
     */
    fun analyse(track: File): Track {
        analysed[track.absolutePath]?.let { return it }

        val script = resourceScript ?: return Track()

        val result = runCatching {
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

    /**
     * Carried as a resource so a packaged build works without the repository present.
     *
     * Written under her own data directory and rewritten on every launch, the way [Ears] does
     * it. It used to go to the shared system temp directory and be left alone if something was
     * already there — which on a machine with more than one account means running whatever
     * that turned out to be, through Python, as her.
     */
    private val resourceScript: File? by lazy {
        val target = File(Platform.data, "miku-avatar/tempo.py")
        val source = Stage::class.java.getResourceAsStream("/tempo.py")
            ?: return@lazy null
        runCatching {
            target.parentFile?.mkdirs()
            source.use { input -> target.outputStream().use { input.copyTo(it) } }
            target
        }.getOrNull()
    }
}
