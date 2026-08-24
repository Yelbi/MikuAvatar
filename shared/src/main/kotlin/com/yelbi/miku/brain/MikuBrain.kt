package com.yelbi.miku.brain

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** Where the brain talks to, which model it uses, and how much of the conversation it keeps. */
data class BrainConfig(
    val apiKey: String,
    val model: String = DEFAULT_MODEL,
    val endpoint: String = DEFAULT_ENDPOINT,
    val personality: String = MIKU_PERSONALITY,
    /** How many past turns to send back. Older ones are dropped so requests stay small. */
    val historyTurns: Int = 12,
) {
    companion object {
        /** Multimodal and quick to answer, which matters when she replies out loud. */
        const val DEFAULT_MODEL = "gemma4:31b"
        const val DEFAULT_ENDPOINT = "https://ollama.com/api/chat"
    }
}

/** A file she has been shown, already turned into text by the platform. */
data class Document(val name: String, val text: String)

/** What came back from a request: either something to say, or why nothing did. */
sealed interface Reply {
    data class Said(val text: String) : Reply
    data class Failed(val reason: String) : Reply
}

@Serializable
private data class WireMessage(
    val role: String,
    val content: String,
    val images: List<String>? = null,
)

@Serializable
private data class WireRequest(
    val model: String,
    val messages: List<WireMessage>,
    val stream: Boolean = false,
    val options: WireOptions? = null,
)

@Serializable
private data class WireOptions(val temperature: Double)

/** The outermost {...} in a reply, fences and chatter included. */
private val OBJECT = Regex("""\{.*}""", RegexOption.DOT_MATCHES_ALL)

/** What came of asking for JSON: the object, or why there is not one. */
sealed interface JsonAnswer {
    data class Said(val json: String) : JsonAnswer
    data class Failed(val reason: String) : JsonAnswer
}

@Serializable
private data class WireResponse(
    val message: WireMessage? = null,
    val error: String? = null,
    @SerialName("done") val done: Boolean = false,
)

/**
 * Miku's conversational side: she remembers the conversation, can be shown pictures and
 * documents, and answers in character.
 *
 * Kept separate from [com.yelbi.miku.core.AvatarEngine] on purpose — the engine is what makes
 * her move and must never block, while this waits on the network. The platform layer joins the
 * two by feeding a reply into `engine.say()`.
 */
class MikuBrain(
    private val config: BrainConfig,
    /** What she already knew when the app started. */
    memory: Remembered = Remembered(),
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    /** The running conversation, oldest first, excluding the system prompt. */
    private val history = mutableListOf<WireMessage>().apply {
        memory.conversation.forEach { add(WireMessage(it.role, it.content)) }
    }

    /** Things she has been told to remember, carried into every system prompt. */
    private val notes = memory.everythingKnown().toMutableList()

    /** When each turn in [history] was said, in step with it. */
    private val spokenAt = memory.conversation.map { it.at }.toMutableList()

    /** Two overlapping questions would otherwise interleave their turns in [history]. */
    private val turnLock = Mutex()

    /**
     * Guards the three lists above, which is a different job from [turnLock].
     *
     * [turnLock] keeps one turn at a time, and has to be a coroutine lock because it is held
     * across a network call. But [keepsake] is read from the periodic save and from the
     * shutdown hook — neither of them a coroutine — while a turn may be appending to exactly
     * those lists. A plain monitor is what those short reads and writes need, and being able
     * to take it from anywhere is the whole point.
     */
    private val lists = Any()

    /**
     * Sends [text] along with anything she is being shown, and returns what she says back.
     *
     * [images] are raw image bytes — PNG or JPEG — and [documents] are files already extracted
     * to plain text by the caller, since PDF and friends are a platform concern.
     */
    suspend fun ask(
        text: String,
        images: List<ByteArray> = emptyList(),
        documents: List<Document> = emptyList(),
    ): Reply = withContext(Dispatchers.IO) {
        turnLock.withLock { askOneTurn(text, images, documents) }
    }

    private suspend fun askOneTurn(
        text: String,
        images: List<ByteArray>,
        documents: List<Document>,
    ): Reply {
        val prompt = buildString {
            documents.forEach { document ->
                append("[Documento: ").append(document.name).append("]\n")
                append(document.text.take(MAX_DOCUMENT_CHARACTERS))
                if (document.text.length > MAX_DOCUMENT_CHARACTERS) append("\n[...recortado]")
                append("\n\n")
            }
            append(text.ifBlank { if (images.isEmpty()) "" else "¿Qué te parece esto?" })
        }

        val outgoing = WireMessage(
            role = "user",
            content = prompt,
            images = images.takeIf { it.isNotEmpty() }
                ?.map { Base64.getEncoder().encodeToString(it) },
        )

        val body = WireRequest(
            model = config.model,
            messages = synchronized(lists) {
                buildList {
                    add(WireMessage("system", systemPrompt()))
                    addAll(history.takeLast(config.historyTurns * 2))
                    add(outgoing)
                }
            },
        )

        return try {
            val response = postWithRetry(json.encodeToString(WireRequest.serializer(), body))
            if (response.status !in 200..299) {
                return Reply.Failed(describe(response.status, response.body))
            }

            val parsed = json.decodeFromString(WireResponse.serializer(), response.body)
            parsed.error?.let { return Reply.Failed(it) }

            val said = parsed.message?.content?.trim().orEmpty()
            if (said.isEmpty()) {
                return Reply.Failed("La respuesta llegó vacía")
            }

            remember(text, documents, said)
            Reply.Said(said)
        } catch (e: Exception) {
            Reply.Failed(e.message ?: e::class.simpleName ?: "Error desconocido")
        }
    }

    private class Response(val status: Int, val body: String)

    /**
     * One POST, and a second go if the first did not get an answer at all.
     *
     * Only for the failures that are worth retrying: a connection that dropped or an edge that
     * answered 502. A refused key or a bad request will be refused again, and asking twice for
     * the same "no" only doubles the wait before she can say so.
     */
    private suspend fun postWithRetry(payload: String): Response {
        val first = runCatching { post(payload) }
        val worthAnotherGo = first.exceptionOrNull() != null ||
            first.getOrNull()?.status in RETRY_ON

        if (!worthAnotherGo) return first.getOrThrow()

        // delay rather than Thread.sleep: the whole path here is a coroutine, and parking the
        // IO thread for it holds a worker nobody else can use for the length of the pause
        delay(RETRY_PAUSE_MS)
        return runCatching { post(payload) }.getOrElse { second ->
            // Both failed: the first reason is the one worth reporting, since the second is
            // usually the same thing said again
            throw first.exceptionOrNull() ?: second
        }
    }

    /**
     * One POST, using [HttpURLConnection].
     *
     * Deliberately not `java.net.http.HttpClient`: that is Java SE only, and Android has never
     * shipped it, so a brain built on it crashes the moment it is constructed on a phone.
     * HttpURLConnection is ancient but present on both, which is what "shared" has to mean here.
     */
    private fun post(payload: String): Response {
        val connection = (URL(config.endpoint).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${config.apiKey}")
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            // Ollama's edge answers Android's default "Dalvik/..." agent with a flat HTML 403,
            // long before the key is ever looked at. Any honest agent gets through.
            setRequestProperty("User-Agent", USER_AGENT)
        }

        return try {
            connection.outputStream.use { it.write(payload.toByteArray()) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            Response(status, body)
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Asks a question that must come back as JSON of a given shape.
     *
     * Nothing to do with the conversation: no personality, no history, no memory of it
     * afterwards. This is the app using the model as a parser, and mixing that into the thread
     * she is having with someone would poison both — she would start answering questions
     * nobody asked and the parser would start being charming.
     *
     * Temperature zero because there is exactly one right answer and creativity is the enemy.
     */
    suspend fun askJson(instructions: String, question: String): JsonAnswer =
        withContext(Dispatchers.IO) {
            val body = WireRequest(
                model = config.model,
                messages = listOf(
                    WireMessage("system", instructions),
                    WireMessage("user", question),
                ),
                options = WireOptions(temperature = 0.0),
            )

            try {
                val response = post(json.encodeToString(WireRequest.serializer(), body))
                if (response.status !in 200..299) {
                    return@withContext JsonAnswer.Failed(
                        "el modelo respondió ${response.status}: ${response.body.take(120)}",
                    )
                }

                val said = json.decodeFromString(WireResponse.serializer(), response.body)
                    .message?.content.orEmpty()

                // The shape is asked for in the prompt rather than declared as a schema,
                // because the schema is quietly ignored: sending one to ollama.com came back
                // with a fenced array of entirely different field names. So the object is
                // fished out of whatever came back, fence and all.
                val braces = OBJECT.find(said)
                    ?: return@withContext JsonAnswer.Failed(
                        "no vino ningún JSON: ${said.take(120)}",
                    )

                JsonAnswer.Said(braces.value)
            } catch (e: Exception) {
                JsonAnswer.Failed(e.message ?: "no se pudo preguntar")
            }
        }

    /**
     * Files what was said, in a form worth carrying forward.
     *
     * Only exchanges that worked are kept, so a failure does not poison the thread. Images and
     * document bodies are replaced by a note: resending a whole PDF on every later turn would
     * cost a fortune and grow without limit, while "le enseñaste informe.pdf" keeps the thread
     * making sense.
     */
    private fun remember(text: String, documents: List<Document>, said: String) {
        val note = buildString {
            if (documents.isNotEmpty()) {
                append("[le enseñaste: ")
                append(documents.joinToString { it.name })
                append("]")
                if (text.isNotBlank()) append(' ')
            }
            append(text.trim())
        }

        synchronized(lists) {
            fileTurn(note.ifBlank { "[una imagen]" }, said)
        }
    }

    /** Files one exchange and keeps the history bounded. Call with [lists] held. */
    private fun fileTurn(heard: String, said: String) {
        val now = System.currentTimeMillis()
        history += WireMessage("user", heard)
        history += WireMessage("assistant", said)
        spokenAt += now
        spokenAt += now

        // Keep the list itself bounded, not just what gets sent
        val cap = config.historyTurns * 2
        while (history.size > cap) {
            history.removeAt(0)
            spokenAt.removeAt(0)
        }
    }

    /**
     * Her personality plus whatever she has been asked to remember.
     *
     * The notes go in the system prompt rather than the conversation so they survive the
     * history being trimmed: "me llamo Yelbi" should not fall off after a dozen exchanges.
     */
    private fun systemPrompt(): String = synchronized(lists) {
        if (notes.isEmpty()) return config.personality

        val lasting = notes.filter { it.lasting }
        val passing = notes.filterNot { it.lasting }

        return buildString {
            append(config.personality)
            if (lasting.isNotEmpty()) {
                append("\n\nLO QUE SABES DE ESTA PERSONA\n")
                append(lasting.joinToString("\n") { "- ${it.text}" })
            }
            if (passing.isNotEmpty()) {
                append("\n\nEN LO QUE ANDA ESTOS DÍAS\n")
                append(passing.joinToString("\n") { "- ${it.text}" })
            }
        }
    }

    /**
     * Files an exchange the app answered by itself, so her memory has no holes in it.
     *
     * Orders like "cállate" are matched in the app and never reach the model, which is what
     * makes them instant. The cost is that without this they would not enter the history
     * either, and she would have no idea why she had spent the last ten minutes silent.
     */
    suspend fun noteAside(said: String, replied: String) {
        val heard = said.trim()
        val answered = replied.trim()
        if (heard.isEmpty() || answered.isEmpty()) return

        turnLock.withLock {
            synchronized(lists) { fileTurn(heard, answered) }
        }
    }

    /**
     * Replaces the last thing she was recorded as saying.
     *
     * Her replies carry tags the app reads and the listener never hears. What was filed was the
     * raw text, tags and all, which then went back to the model on every subsequent turn — both
     * a waste of the context and a lesson that brackets are part of speaking.
     */
    suspend fun reword(raw: String, spoken: String) {
        if (raw == spoken || spoken.isBlank()) return
        turnLock.withLock {
            synchronized(lists) {
                val last = history.indexOfLast { it.role == "assistant" && it.content == raw }
                if (last >= 0) history[last] = history[last].copy(content = spoken)
            }
        }
    }

    /**
     * Keeps something she learned.
     *
     * [lasting] decides what happens when there is no room: what someone is called is kept
     * until they say otherwise, and what they are busy with this week is not.
     */
    fun remember(note: String, lasting: Boolean = true) {
        val trimmed = note.trim()
        if (trimmed.isEmpty()) return

        synchronized(lists) {
            if (notes.any { it.text.equals(trimmed, ignoreCase = true) }) return
            notes += Note(trimmed, lasting, System.currentTimeMillis())
            prune()
        }
    }

    /**
     * Makes room, taking it from the right end.
     *
     * Passing notes go first and by age; lasting ones only when there are far too many of
     * them, and even then oldest-first. The point of the split is that her name is never the
     * thing that gets dropped to make room for a deadline.
     */
    private fun prune() {
        val now = System.currentTimeMillis()
        notes.removeAll { !it.lasting && it.at > 0 && now - it.at > SEASON_MILLIS }

        val passing = notes.count { !it.lasting }
        if (passing > Keepsake.MAX_PASSING) {
            notes.filter { !it.lasting }
                .sortedBy { it.at }
                .take(passing - Keepsake.MAX_PASSING)
                .forEach { notes.remove(it) }
        }

        val lasting = notes.count { it.lasting }
        if (lasting > Keepsake.MAX_LASTING) {
            notes.filter { it.lasting }
                .sortedBy { it.at }
                .take(lasting - Keepsake.MAX_LASTING)
                .forEach { notes.remove(it) }
        }
    }

    /** Everything worth writing to disk. */
    fun keepsake(x: Float? = null, y: Float? = null): Remembered = synchronized(lists) {
        Remembered(
            conversation = history.mapIndexed { index, message ->
                // Turns carry when they happened so two devices can be merged in order. Ones
                // restored from disk keep the time they already had.
                Turn(message.role, message.content, spokenAt.getOrElse(index) { 0L })
            },
            memories = notes.toList(),
            x = x,
            y = y,
        )
    }

    /** Forgets one thing, matched loosely so it can be asked for in the user's own words. */
    fun forgetNote(note: String): Boolean {
        val wanted = note.trim().lowercase()
        return synchronized(lists) {
            val found = notes.firstOrNull {
                it.text.lowercase() == wanted || it.text.lowercase().contains(wanted)
            } ?: return false
            notes.remove(found)
            true
        }
    }

    /** What she has been told to remember, for showing back to the user. */
    val notesKept: List<String> get() = synchronized(lists) { notes.map { it.text } }

    /** What she knows, split the way she thinks about it. */
    val whatSheKnows: List<Note> get() = synchronized(lists) { notes.toList() }

    /** Forgets the conversation so far. Her personality and her notes are unaffected. */
    fun forget() = synchronized(lists) { history.clear() }

    /**
     * Turns a failed response into something worth reading.
     *
     * The server's own words are always appended: a plain "the key is invalid" has been wrong
     * often enough that hiding the detail costs more than the tidiness is worth.
     */
    private fun describe(status: Int, body: String): String {
        // An HTML body means something in front of Ollama answered, not Ollama itself, so
        // blaming the key would send anyone reading this down the wrong path
        val blockedAtTheEdge = body.trimStart().startsWith("<")

        val headline = when {
            status == 403 && blockedAtTheEdge -> "La petición fue bloqueada antes de llegar a Ollama"
            else -> when (status) {
                401, 403 -> "Ollama rechazó la API key"
                402 -> "Ese modelo necesita una suscripción de Ollama"
                404 -> "Ese modelo no existe en Ollama"
                429 -> "Demasiadas peticiones seguidas, espera un momento"
                in 500..599 -> "Ollama está teniendo problemas"
                else -> "Ollama respondió $status"
            }
        }

        val detail = if (blockedAtTheEdge) {
            null
        } else {
            runCatching {
                json.decodeFromString(WireResponse.serializer(), body).error
            }.getOrNull() ?: body.trim().takeIf { it.isNotEmpty() }
        }

        return if (detail.isNullOrBlank()) {
            "$headline ($status)"
        } else {
            "$headline ($status): ${detail.take(180)}"
        }
    }

    private companion object {
        /** Statuses that mean "not now" rather than "no". */
        val RETRY_ON = setOf(408, 429, 500, 502, 503, 504)

        /** Long enough for a blip to pass, short enough not to be felt. */
        const val RETRY_PAUSE_MS = 700L

        /**
         * How long something counts as current.
         *
         * Three weeks: long enough to still know what someone is working on after a holiday,
         * short enough that last month's deadline stops being mentioned.
         */
        const val SEASON_MILLIS = 21L * 24 * 60 * 60 * 1000

        /** Enough for a long article without blowing up the request. */
        const val MAX_DOCUMENT_CHARACTERS = 12_000

        /** Anything but the platform default; see the note where this is set. */
        const val USER_AGENT = "MikuAvatar/1.0"

        const val CONNECT_TIMEOUT_MS = 15_000
        const val READ_TIMEOUT_MS = 90_000
    }
}
