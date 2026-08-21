package com.yelbi.miku.desktop

import java.io.File
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.LineEvent

/**
 * Plays a sound file, whatever machine she is on.
 *
 * Uncompressed audio goes through Java's own mixer, which exists everywhere and needs no
 * sample rate or channel count spelled out on a command line — the two mistakes that have
 * silenced her twice already, once for a whole day.
 *
 * Compressed audio still needs a decoder, and the JDK does not ship one for MP3, so songs go
 * out through whichever player is installed. That is the one part of her sound that is not
 * portable by itself.
 */
class Audio {

    private var clip: Clip? = null
    private var external: Process? = null

    @Volatile
    var lastError: String? = null
        private set

    val canPlayCompressed: Boolean get() = externalPlayer != null

    /**
     * Starts [file], calling [onFinished] when it ends on its own.
     *
     * Returns false only when there is no way at all to play it.
     */
    fun play(file: File, onFinished: () -> Unit = {}): Boolean {
        stop()
        lastError = null

        return if (file.extension.lowercase() in NATIVE_FORMATS) {
            playWithJavaSound(file, onFinished)
        } else {
            playWithPlayer(file, onFinished)
        }
    }

    private fun playWithJavaSound(file: File, onFinished: () -> Unit): Boolean = try {
        AudioSystem.getAudioInputStream(file).use { stream ->
            val opened = AudioSystem.getClip()
            opened.addLineListener { event ->
                if (event.type == LineEvent.Type.STOP) {
                    if (clip === opened) {
                        opened.close()
                        clip = null
                        onFinished()
                    }
                }
            }
            opened.open(stream)
            opened.start()
            clip = opened
        }
        true
    } catch (e: Exception) {
        lastError = "No se pudo reproducir ${file.name}: ${e.message}"
        // A machine with no sound card at all still has to keep her walking
        onFinished()
        false
    }

    private fun playWithPlayer(file: File, onFinished: () -> Unit): Boolean {
        val player = externalPlayer ?: run {
            lastError = "Hace falta ffplay (o un reproductor) para ${file.extension}"
            onFinished()
            return false
        }

        return try {
            val process = ProcessBuilder(player + file.absolutePath)
                .redirectErrorStream(true)
                .start()
            external = process

            Thread {
                val log = process.inputStream.bufferedReader().readText()
                val exit = runCatching { process.waitFor() }.getOrDefault(-1)
                if (exit > 0) lastError = "El reproductor falló: ${log.trim().takeLast(120)}"
                if (external === process) {
                    external = null
                    onFinished()
                }
            }.apply { isDaemon = true }.start()

            true
        } catch (e: Exception) {
            lastError = e.message ?: "No se pudo lanzar el reproductor"
            onFinished()
            false
        }
    }

    val isPlaying: Boolean get() = clip?.isRunning == true || external?.isAlive == true

    fun stop() {
        clip?.let { runCatching { it.stop(); it.close() } }
        clip = null
        external?.let { runCatching { it.destroy() } }
        external = null
    }

    private companion object {
        /** What Java's mixer can read on its own, with no decoder installed. */
        val NATIVE_FORMATS = setOf("wav", "au", "aiff", "aif")

        /**
         * The command to play a compressed file, with the path appended.
         *
         * ffplay first: it is the same everywhere and reads everything. The PipeWire and
         * PulseAudio players come next on Linux, since they are usually already there.
         */
        val externalPlayer: List<String>? by lazy {
            Platform.which("ffplay")?.let { return@lazy listOf(it, "-nodisp", "-autoexit", "-loglevel", "error") }
            Platform.which("mpv")?.let { return@lazy listOf(it, "--no-video", "--really-quiet") }
            Platform.which("pw-play", "paplay", "aplay")?.let { return@lazy listOf(it) }
            null
        }
    }
}
