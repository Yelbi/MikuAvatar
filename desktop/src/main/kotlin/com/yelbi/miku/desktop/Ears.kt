package com.yelbi.miku.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/** What came of listening: either words, or why there were none. */
sealed interface Heard {
    data class Words(val text: String) : Heard
    data class Nothing(val reason: String) : Heard
}

/** Something the microphone noticed without being asked. */
sealed interface Called {
    /** Her name, and nothing else. She should answer and wait for the rest. */
    data object Name : Called

    /** Her name and a request in the same breath. */
    data class WithRequest(val text: String) : Called
}

@Serializable
private data class Event(
    val event: String = "heard",
    val text: String = "",
    val reason: String = "",
)

/**
 * Listens to the microphone and returns what was said.
 *
 * The helper is kept **resident** with Whisper already loaded. Starting it fresh for every
 * sentence spent several seconds loading the model before recording had even begun, which is
 * what made talking to her feel like waiting on a form rather than a conversation.
 *
 * With [wakeWord] on it also listens the rest of the time, and says when it hears her name.
 * That runs a cheap model over every sentence spoken near the machine and the good one only
 * over the sentences that turn out to be for her. Nothing leaves the machine either way:
 * Whisper is local, and only what she was actually asked reaches her brain.
 */
class Ears(
    private val python: File = Platform.listener,
    private val wakeWord: () -> Boolean = { true },
    private val onCalled: (Called) -> Unit = {},
) {
    val available: Boolean get() = python.canExecute()

    /**
     * The listener script, unpacked next to her data.
     *
     * Carried as a resource so a packaged build does not need the repo around. It used to be
     * written to the system temp directory and the copy was allowed to fail quietly, which is
     * a bad combination: a resource that cannot be found leaves whatever some older build left
     * behind, and the microphone then runs code nobody can account for. Here the file is
     * always rewritten and a missing resource says so.
     */
    private val script: File? by lazy {
        val target = File(Platform.data, "miku-avatar/listen.py")
        val source = Ears::class.java.getResourceAsStream("/listen.py")
        if (source == null) {
            deployment = "No encuentro listen.py dentro de la aplicación"
            return@lazy null
        }
        runCatching {
            target.parentFile?.mkdirs()
            source.use { input -> target.outputStream().use { input.copyTo(it) } }
            target
        }.getOrElse {
            deployment = "No pude escribir ${target.path}: ${it.message}"
            null
        }
    }

    /** What went wrong unpacking the script, if anything did. */
    var deployment: String? = null
        private set

    private val json = Json { ignoreUnknownKeys = true }

    private var helper: Process? = null
    private var toHelper: BufferedWriter? = null

    /** Answers to an explicit turn. One at a time: only one question is ever in flight. */
    private val answers = ArrayBlockingQueue<Heard>(1)

    init {
        // The helper is a child process and would outlive the app otherwise, holding the
        // microphone open and a few hundred megabytes of model with it
        Runtime.getRuntime().addShutdownHook(Thread(::shutdown))
    }

    /** Starts the helper if it is not already up, so she is listening before she is asked. */
    fun warmUp() {
        if (available) runCatching { session() }
    }

    /** Records one spoken turn and transcribes it. */
    suspend fun listen(): Heard = withContext(Dispatchers.IO) {
        if (!available) {
            return@withContext Heard.Nothing("Falta el entorno de voz en ${python.parentFile?.parent}")
        }

        try {
            val writer = session() ?: return@withContext Heard.Nothing("No pude abrir el micrófono")
            answers.clear()
            writer.write("listen\n")
            writer.flush()

            answers.poll(MAX_TURN_SECONDS, TimeUnit.SECONDS)
                ?: Heard.Nothing("Se me hizo largo el silencio")
        } catch (e: Exception) {
            shutdown()
            Heard.Nothing(e.message ?: "No se pudo usar el micrófono")
        }
    }

    /**
     * Stops and restarts the always-on listening.
     *
     * Used while she talks. Her voice comes out of the same speakers the microphone is
     * pointed at, and a wake word she can say herself is a wake word that wakes her up.
     */
    fun pause() = tell("pause")

    fun resume() = tell("resume")

    private fun tell(order: String) {
        runCatching {
            toHelper?.let {
                it.write("$order\n")
                it.flush()
            }
        }
    }

    /** Measures the microphone and explains what it found, without transcribing. */
    suspend fun diagnose(): String = withContext(Dispatchers.IO) {
        if (!available) return@withContext "Falta el entorno de voz en ${python.parentFile?.parent}"

        try {
            val listener = script ?: return@withContext deployment ?: "Falta listen.py"
            val process = ProcessBuilder(python.absolutePath, listener.absolutePath, "--diagnose")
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
        tell("quit")
        runCatching { helper?.destroy() }
        helper = null
        toHelper = null
    }

    /** The running helper, started and waited for the first time it is needed. */
    @Synchronized
    private fun session(): BufferedWriter? {
        helper?.takeIf { it.isAlive }?.let { return toHelper }

        // Cuánto silencio cierra la frase. Corto para que conteste en cuanto callas; si te
        // corta a media pausa, súbelo en la configuración.
        val settings = runCatching {
            java.util.Properties().apply {
                if (Platform.settingsFile.isFile) {
                    Platform.settingsFile.inputStream().use { load(it) }
                }
            }
        }.getOrNull()

        val silence = settings?.getProperty("mic.silence") ?: DEFAULT_SILENCE
        val model = settings?.getProperty("mic.model") ?: DEFAULT_MODEL
        val gate = settings?.getProperty("mic.wakeModel") ?: DEFAULT_WAKE_MODEL

        val listener = script ?: return null

        val command = mutableListOf(
            python.absolutePath, listener.absolutePath,
            "--serve", "--silence", silence, "--model", model,
        )
        if (wakeWord()) command += listOf("--wake", "--wake-model", gate)

        val process = ProcessBuilder(command).start()
        val writer = process.outputStream.bufferedWriter()
        val reader = process.inputStream.bufferedReader()
        val errors = process.errorStream.bufferedReader()

        // The helper announces itself once the model is in memory
        val greeting = errors.readLine()
        if (greeting == null || !process.isAlive) {
            process.destroy()
            return null
        }

        // Stderr has to be drained or the pipe fills and the helper stops. It used to be
        // dropped on the floor, which is how an always-on microphone becomes a black box:
        // when it burns CPU or wakes at the wrong moment there is nothing to read.
        val logFile = File(Platform.data, "miku-avatar/ears.log")
        Thread {
            runCatching {
                logFile.parentFile?.mkdirs()
                logFile.bufferedWriter().use { log ->
                    errors.forEachLine {
                        log.write(it)
                        log.newLine()
                        log.flush()
                    }
                }
            }
        }.apply { isDaemon = true; name = "miku-ears-log" }.start()

        Thread { deliver(reader) }
            .apply { isDaemon = true; name = "miku-ears" }.start()

        helper = process
        toHelper = writer
        return writer
    }

    /**
     * Reads what the helper says, forever.
     *
     * A thread of its own because two kinds of thing now arrive on the same pipe: answers to
     * a turn somebody asked for, and her name being called out of the blue. Reading it inline
     * only worked while the second kind did not exist.
     */
    private fun deliver(reader: BufferedReader) {
        runCatching {
            reader.forEachLine { line ->
                val event = runCatching {
                    json.decodeFromString(Event.serializer(), line)
                }.getOrNull() ?: return@forEachLine

                when (event.event) {
                    "wake" -> onCalled(Called.Name)
                    "command" -> if (event.text.isNotBlank()) {
                        onCalled(Called.WithRequest(event.text))
                    }

                    else -> {
                        val heard = if (event.text.isNotBlank()) {
                            Heard.Words(event.text)
                        } else {
                            Heard.Nothing(event.reason.ifBlank { "No se oyó nada" })
                        }
                        // Drop it if nobody is waiting rather than block the reader
                        answers.offer(heard)
                    }
                }
            }
        }
    }

    private companion object {
        /** Seconds of quiet that end a turn. Short, so she answers as soon as you stop. */
        const val DEFAULT_SILENCE = "0.7"

        /**
         * The model that transcribes what she is actually asked.
         *
         * Measured here on a three-second sentence: tiny 0.30 s, base 0.46 s, small 1.71 s.
         * Small was the default on the grounds that a misheard order is worse than a slow
         * one, and that was the wrong trade: a second and a quarter is most of the wait
         * between finishing a sentence and hearing an answer, and base gets her name and her
         * orders right once Whisper is told who it is listening to.
         *
         * Set `mic.model=small` if you want the accuracy back.
         */
        const val DEFAULT_MODEL = "base"

        /**
         * The model that watches for her name.
         *
         * The same one on purpose. It means one model in memory instead of two — about four
         * hundred megabytes rather than eleven hundred — and it means a sentence that turns
         * out to contain her name does not have to be transcribed a second time by the good
         * model, because the model that heard it already was the good one.
         */
        const val DEFAULT_WAKE_MODEL = "base"

        const val MAX_TURN_SECONDS = 180L
        const val MAX_WAIT_SECONDS = 120L
    }
}
