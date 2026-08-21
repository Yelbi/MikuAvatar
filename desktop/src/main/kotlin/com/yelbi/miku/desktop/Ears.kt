package com.yelbi.miku.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.TimeUnit

/** What came of listening: either words, or why there were none. */
sealed interface Heard {
    data class Words(val text: String) : Heard
    data class Nothing(val reason: String) : Heard
}

@Serializable
private data class Turn(val text: String = "", val reason: String = "")

/**
 * Listens to the microphone and returns what was said.
 *
 * The helper is kept **resident** with Whisper already loaded. Starting it fresh for every
 * sentence spent several seconds loading the model before recording had even begun, which is
 * what made talking to her feel like waiting on a form rather than a conversation. It is
 * started on first use and reused after that.
 */
class Ears(
    private val python: File = Platform.listener,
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

    private val json = Json { ignoreUnknownKeys = true }

    private var helper: Process? = null
    private var toHelper: BufferedWriter? = null
    private var fromHelper: BufferedReader? = null

    init {
        // The helper is a child process and would outlive the app otherwise, holding the
        // microphone open and a few hundred megabytes of model with it
        Runtime.getRuntime().addShutdownHook(Thread(::shutdown))
    }

    /** Records one spoken turn and transcribes it. */
    suspend fun listen(): Heard = withContext(Dispatchers.IO) {
        if (!available) {
            return@withContext Heard.Nothing("Falta el entorno de voz en ${python.parentFile?.parent}")
        }

        try {
            val ready = session() ?: return@withContext Heard.Nothing("No pude abrir el micrófono")

            ready.first.write("listen\n")
            ready.first.flush()

            val line = ready.second.readLine()
                ?: run {
                    // The helper died; drop it so the next attempt starts a fresh one
                    shutdown()
                    return@withContext Heard.Nothing("El micrófono se cerró solo")
                }

            val turn = json.decodeFromString(Turn.serializer(), line)
            if (turn.text.isNotBlank()) Heard.Words(turn.text) else Heard.Nothing(
                turn.reason.ifBlank { "No se oyó nada" },
            )
        } catch (e: Exception) {
            shutdown()
            Heard.Nothing(e.message ?: "No se pudo usar el micrófono")
        }
    }

    /** Measures the microphone and explains what it found, without transcribing. */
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

    /** Stops the resident helper. Safe to call when there is none. */
    fun shutdown() {
        runCatching { toHelper?.write("quit\n"); toHelper?.flush() }
        runCatching { helper?.destroy() }
        helper = null
        toHelper = null
        fromHelper = null
    }

    /** The running helper, started and waited for the first time it is needed. */
    private fun session(): Pair<BufferedWriter, BufferedReader>? {
        helper?.takeIf { it.isAlive }?.let {
            val writer = toHelper
            val reader = fromHelper
            if (writer != null && reader != null) return writer to reader
        }

        // Cuánto silencio cierra la frase. Corto para que conteste en cuanto callas; si te
        // corta a media pausa, súbelo en la configuración.
        val silence = runCatching {
            java.util.Properties().apply {
                if (Platform.settingsFile.isFile) {
                    Platform.settingsFile.inputStream().use { load(it) }
                }
            }.getProperty("mic.silence")
        }.getOrNull() ?: DEFAULT_SILENCE

        val process = ProcessBuilder(
            python.absolutePath, script.absolutePath, "--serve", "--silence", silence,
        ).start()
        val writer = process.outputStream.bufferedWriter()
        val reader = process.inputStream.bufferedReader()
        val errors = process.errorStream.bufferedReader()

        // The helper announces itself once the model is in memory
        val greeting = errors.readLine()
        if (greeting == null || !process.isAlive) {
            process.destroy()
            return null
        }

        // Nothing reads the rest of stderr, so it has to be drained or it will fill and block
        Thread {
            runCatching { errors.forEachLine { } }
        }.apply { isDaemon = true }.start()

        helper = process
        toHelper = writer
        fromHelper = reader
        return writer to reader
    }

    private companion object {
        /** Seconds of quiet that end a turn. Short, so she answers as soon as you stop. */
        const val DEFAULT_SILENCE = "0.7"

        const val MAX_WAIT_SECONDS = 120L
    }
}
