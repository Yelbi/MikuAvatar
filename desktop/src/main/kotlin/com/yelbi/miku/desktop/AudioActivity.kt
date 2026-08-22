package com.yelbi.miku.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Tells whether anything else on the machine is playing sound.
 *
 * PipeWire keeps a PulseAudio-compatible interface, so one `pactl` call is enough: a sink input
 * that is not corked is a stream actually making noise. Her own voice is ignored, otherwise she
 * would silence herself the moment she started a sentence.
 *
 * Asked on every tick, so the asking happens on a thread of its own and the clock only ever
 * reads the last answer. A `pactl` that takes its time is not allowed to stop her animating.
 */
class AudioActivity(interval: Long = 2_000) {

    private val pactl: String? = which("pactl")

    private val answer = Refreshed(false, interval, "audio-activity") { check() }

    val playing: Boolean get() = answer.current

    private fun check(): Boolean {
        val binary = pactl ?: return false
        return try {
            val process = ProcessBuilder(binary, "list", "sink-inputs")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(3, TimeUnit.SECONDS)

            // Each stream is a block; one that is playing says "Corked: no"
            output.split("Sink Input #")
                .drop(1)
                .filter { block -> block.contains("Corked: no") }
                .any { block -> !block.contains(OUR_OWN_PLAYER, ignoreCase = true) }
        } catch (e: Exception) {
            false
        }
    }

    private companion object {
        /** Her own voice goes out through these, and must not count as "something else". */
        const val OUR_OWN_PLAYER = "miku"

        fun which(binary: String): String? =
            System.getenv("PATH")?.split(':')
                ?.map { File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}
