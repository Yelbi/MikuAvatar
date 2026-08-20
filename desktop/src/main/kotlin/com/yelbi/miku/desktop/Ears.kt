package com.yelbi.miku.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Listens to the microphone and returns what was said.
 *
 * The work happens in `listen.py`, running under its own virtualenv: recording and Whisper both
 * want Python, and shelling out keeps that dependency at arm's length. If the virtualenv is
 * missing, [available] is false and the app simply offers no microphone.
 */
class Ears(
    private val python: File = File(System.getProperty("user.home"), ".local/opt/miku-stt/bin/python"),
) {
    val available: Boolean get() = python.canExecute()

    /** The script is carried as a resource so a packaged build does not need the repo around. */
    private val script: File by lazy {
        val target = File(System.getProperty("java.io.tmpdir"), "miku-listen.py")
        Ears::class.java.getResourceAsStream("/listen.py")?.use { input ->
            target.outputStream().use { input.copyTo(it) }
        }
        target
    }

    /**
     * Records one spoken turn and transcribes it. Returns null when nothing was heard, the
     * microphone is unavailable, or transcription produced nothing.
     */
    suspend fun listen(): String? = withContext(Dispatchers.IO) {
        if (!available) return@withContext null

        try {
            val process = ProcessBuilder(python.absolutePath, script.absolutePath)
                // The script narrates progress on stderr and Whisper adds its own; that pipe
                // is never read, so it has to go somewhere that cannot fill up
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()

            val heard = process.inputStream.bufferedReader().readText().trim()
            if (!process.waitFor(MAX_WAIT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@withContext null
            }
            heard.ifBlank { null }
        } catch (e: Exception) {
            null
        }
    }

    private companion object {
        /** Long enough for the recording, the silence timeout and a cold model load. */
        const val MAX_WAIT_SECONDS = 120L
    }
}
