package com.yelbi.miku.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** What came of listening: either words, or why there were none. */
sealed interface Heard {
    data class Words(val text: String) : Heard
    data class Nothing(val reason: String) : Heard
}

/**
 * Listens to the microphone and returns what was said.
 *
 * The work happens in `listen.py`, running under its own virtualenv: recording and Whisper both
 * want Python, and shelling out keeps that dependency at arm's length.
 *
 * Failures come back with the script's own explanation attached. Swallowing them and returning
 * "no te oí" was actively misleading — a missing audio server and a quiet room looked identical.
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

    /** Records one spoken turn and transcribes it. */
    suspend fun listen(): Heard = withContext(Dispatchers.IO) {
        if (!available) {
            return@withContext Heard.Nothing("Falta el entorno de voz en ${python.parentFile?.parent}")
        }

        try {
            val process = ProcessBuilder(python.absolutePath, script.absolutePath).start()

            // Drain both pipes before waiting, or a chatty script fills one and hangs
            val transcript = process.inputStream.bufferedReader().readText().trim()
            val log = process.errorStream.bufferedReader().readText().trim()

            if (!process.waitFor(MAX_WAIT_SECONDS, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return@withContext Heard.Nothing("El micrófono tardó demasiado")
            }

            when {
                transcript.isNotBlank() -> Heard.Words(transcript)
                process.exitValue() != 0 -> Heard.Nothing(summarise(log) ?: "El micrófono falló")
                else -> Heard.Nothing(summarise(log) ?: "No se oyó nada")
            }
        } catch (e: Exception) {
            Heard.Nothing(e.message ?: "No se pudo abrir el micrófono")
        }
    }

    /**
     * Measures the microphone and returns the script's verdict, without transcribing.
     *
     * Exists because "el micrófono no funciona" covers a muted input, a microphone too quiet
     * for the threshold and a missing audio server, and the numbers tell them apart.
     */
    suspend fun diagnose(): String = withContext(Dispatchers.IO) {
        if (!available) return@withContext "Falta el entorno de voz en ${python.parentFile?.parent}"

        try {
            val process = ProcessBuilder(python.absolutePath, script.absolutePath, "--diagnose")
                .start()
            process.inputStream.bufferedReader().readText()
            val report = process.errorStream.bufferedReader().readText().trim()
            process.waitFor(MAX_WAIT_SECONDS, TimeUnit.SECONDS)

            report.lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != "escuchando..." }
                .joinToString("  ·  ")
                .ifBlank { "El micrófono no dijo nada" }
        } catch (e: Exception) {
            e.message ?: "No se pudo probar el micrófono"
        }
    }

    /** The script's last line of stderr is the useful one; the rest is library noise. */
    private fun summarise(log: String): String? =
        log.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .lastOrNull()
            ?.takeLast(140)

    private companion object {
        /** Long enough for the recording, the silence timeout and a cold model load. */
        const val MAX_WAIT_SECONDS = 120L
    }
}
