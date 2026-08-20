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
 * The answer is cached briefly because this is consulted on every tick and spawning a process
 * twenty-five times a second would be absurd.
 */
class AudioActivity(private val cacheMillis: Long = 2_000) {

    private val pactl: String? = which("pactl")

    @Volatile
    private var lastAnswer = false

    @Volatile
    private var lastChecked = 0L

    val playing: Boolean
        get() {
            val now = System.currentTimeMillis()
            if (now - lastChecked < cacheMillis) return lastAnswer
            lastChecked = now
            lastAnswer = check()
            return lastAnswer
        }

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
