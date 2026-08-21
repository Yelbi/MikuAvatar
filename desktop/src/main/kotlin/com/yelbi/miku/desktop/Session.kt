package com.yelbi.miku.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yelbi.miku.brain.BrainConfigLoader
import com.yelbi.miku.brain.Document
import com.yelbi.miku.brain.Keepsake
import java.io.File
import com.yelbi.miku.brain.MikuBrain
import com.yelbi.miku.brain.NoteRequest
import com.yelbi.miku.brain.QuietRequest
import com.yelbi.miku.brain.Reply
import com.yelbi.miku.brain.SingRequest
import com.yelbi.miku.brain.Song
import com.yelbi.miku.brain.Songbook
import com.yelbi.miku.core.AvatarEngine
import com.yelbi.miku.core.Frame
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Everything the avatar is and does, apart from how she is drawn.
 *
 * Her brain, her voice, her ears, the concert, what she remembers — all of it used to live
 * inside the window composable, where each new capability made the next one harder to add
 * without disturbing something else. Pulling it out means the window is only responsible for
 * putting pixels on screen, and this is testable without one.
 *
 * State is held in Compose's own observables so the window can simply read it.
 */
class Session(private val scope: CoroutineScope) {

    private val keepsake = Keepsake(Platform.memoryFile)
    private val memory = keepsake.load()

    /**
     * Where she is, for picking the monitor she lives on.
     *
     * The environment needs her position and she needs the environment, so the answer is
     * given through a holder that is filled a moment later.
     */
    private var here: Point? = null

    val environment = DesktopEnvironment { here }
    val sprites: SpriteCache = SpriteCache.load(environment.spriteScale)

    val engine: AvatarEngine = run {
        val area = environment.screen
        val savedX = memory.x
        val savedY = memory.y
        val start = if (savedX != null && savedY != null) {
            // Back where she was when the app last closed
            Point(savedX, savedY)
        } else {
            Point(area.left + area.width / 2f, area.top.toFloat())
        }
        here = start
        AvatarEngine(environment, start)
    }

    private val voice = Voice()
    private val ears = Ears()
    private val stage = Stage()
    private val songbook = Songbook(stage.songs)
    private val brain = BrainConfigLoader.load(Platform.settingsFile)?.let { MikuBrain(it, memory) }

    // ---------------------------------------------------------------- what the window reads

    /** The frame to draw right now. */
    var frame: Frame by mutableStateOf(engine.avatar.frame)
        private set

    /** The line in her bubble, or null when there is none. */
    var speech: String? by mutableStateOf(null)
        private set

    /** Where the bubble should sit; only moves when she does. */
    var anchor: Point by mutableStateOf(engine.avatar.position)
        private set

    var status: String by mutableStateOf(
        when {
            brain == null ->
                "Sin API key: pon ollama.apiKey en ~/.config/miku-avatar/config.properties"

            !ears.available -> "Lista. Sin micrófono: falta el entorno en ~/.local/opt/miku-stt"
            else -> "Lista para hablar"
        },
    )
        private set

    var busy: Boolean by mutableStateOf(false)
        private set

    var lastSaid: String? by mutableStateOf(null)
        private set

    var chatOpen: Boolean by mutableStateOf(false)

    /**
     * Whether she listens again as soon as she has finished answering.
     *
     * On by default: a conversation where you press a button before every sentence is not a
     * conversation. The chain stops when a turn comes back empty, so saying nothing ends it
     * rather than leaving the microphone open forever.
     */
    var continuous: Boolean by mutableStateOf(true)

    val listeningAvailable: Boolean get() = ears.available
    val voiceDescription: String get() = voice.description
    val songsFolder: File get() = stage.songs

    fun songs(): List<Song> = songbook.songs()

    // ---------------------------------------------------------------- the concert

    /** The rest of tonight's setlist, and what is on stage right now. */
    private val setlist = mutableStateListOf<Song>()
    private var onStage: Song? by mutableStateOf(null)

    /** Shown in the bubble while she performs, instead of whatever the engine is saying. */
    private var banner: String? by mutableStateOf(null)

    fun endConcert(closing: String? = null) {
        onStage = null
        setlist.clear()
        stage.stop()
        engine.stopSinging()
        banner = null
        closing?.let { engine.say(it) }
    }

    private fun playNext() {
        val next = setlist.removeFirstOrNull()
        if (next == null) {
            endConcert(CONCERT_CLOSERS.random())
            return
        }

        onStage = next
        banner = "♪ ${next.title}"
        status = "Cantando ${next.title}"

        val started = stage.play(next.file) {
            // Playback thread: hand the next song back to the UI side
            scope.launch {
                if (onStage != null) {
                    delay(BETWEEN_SONGS_MS)
                    playNext()
                }
            }
        }

        if (!started) {
            status = "No hay salida de audio para reproducir ${next.title}"
            endConcert()
            return
        }

        // Start moving straight away, then tighten to the real tempo once it is known
        engine.sing(UNKNOWN_LENGTH_SECONDS)
        scope.launch {
            val track = withContext(Dispatchers.IO) { stage.analyse(next.file) }
            if (onStage === next && stage.isPlaying) {
                val left = (track.duration ?: UNKNOWN_LENGTH_SECONDS) - stage.elapsed
                engine.sing(left.coerceAtLeast(1.0), track.bpm)
            }
        }
    }

    /**
     * Puts on a show: the whole folder, shuffled, or one song asked for by name. With no
     * tracks she improvises a verse instead, so asking her to sing works from the first run.
     */
    fun perform(chosen: Song? = null) {
        stage.stop()
        val tracks = songbook.songs()

        if (chosen != null) {
            setlist.clear()
            setlist.addAll(tracks.filter { it.file != chosen.file }.shuffled())
            setlist.add(0, chosen)
            playNext()
            return
        }

        if (tracks.isNotEmpty()) {
            setlist.clear()
            setlist.addAll(tracks.shuffled())
            playNext()
            return
        }

        val thinking = brain ?: run {
            status = "Pon canciones en ${stage.songs} para que cante"
            return
        }

        busy = true
        status = "Buscando qué cantar…"
        scope.launch {
            val reply = thinking.ask(
                "Cántame algo. Inventa una estrofa corta y original, tuya, de cuatro versos " +
                    "como mucho. Responde solo con la letra, sin comillas ni explicaciones.",
            )
            busy = false
            when (reply) {
                is Reply.Said -> {
                    banner = reply.text
                    lastSaid = reply.text
                    engine.sing(reply.text.length * SECONDS_PER_CHARACTER)
                    if (!environment.otherAudioPlaying) voice.say(reply.text)
                    status = "Improvisando (no hay canciones en ${stage.songs})"
                }

                is Reply.Failed -> status = "No se le ocurrió nada: ${reply.reason}"
            }
        }
    }

    // ---------------------------------------------------------------- talking

    // ---------------------------------------------------------------- staying out of the way

    val settled: Boolean get() = engine.isSettled
    val quiet: Boolean get() = engine.isQuiet

    /** Has her sit down and stay put, or lets her wander again. */
    fun settle(stay: Boolean) {
        engine.settle(stay)
        status = if (stay) "Sentada, sin moverse" else "Otra vez suelta por la pantalla"
        if (!engine.isQuiet) engine.say(if (stay) "Vale, aquí me quedo." else "¡Libre otra vez!")
    }

    /** Stops her starting conversations, for a while or until told otherwise. */
    fun hush(seconds: Int?) {
        // The acknowledgement goes out before the silence starts, or she would swallow it
        engine.say(
            when {
                seconds == null -> "Vale, me callo. Dime cuando quieras."
                seconds >= 3600 -> "Callada ${seconds / 3600} h. Si me necesitas, pregúntame."
                else -> "Callada ${seconds / 60} min. Si me necesitas, pregúntame."
            },
        )
        engine.hush(seconds)
        status = if (seconds == null) "Callada hasta nuevo aviso" else "Callada un rato"
    }

    /** Lets her chatter again. */
    fun unhush() {
        engine.unhush()
        status = "Otra vez habladora"
        engine.say("¡Ya era hora! ¿Qué me he perdido?")
    }

    /** Sends a turn to her brain and lets her answer out loud. */
    fun talk(text: String, files: List<File> = emptyList()) = talk(text, files, spoken = false)

    private fun talk(text: String, files: List<File>, spoken: Boolean) {
        // Asking for a song, for silence, or to be left alone has to change what the app
        // does rather than only what she replies
        if (files.isEmpty() && onStage != null && SingRequest.isStopping(text)) {
            endConcert("Vale, lo dejo.")
            return
        }
        if (files.isEmpty()) {
            when {
                QuietRequest.isSettling(text) -> return settle(true)
                QuietRequest.isRoaming(text) -> return settle(false)
                QuietRequest.isSpeakingAgain(text) -> return unhush()
                QuietRequest.isHushing(text) -> return hush(QuietRequest.durationSeconds(text))
            }
        }
        if (files.isEmpty() && SingRequest.isAsking(text)) {
            perform(songbook.matching(text))
            return
        }

        val thinking = brain ?: run {
            status = "No tengo cerebro conectado todavía"
            return
        }

        // A note she is asked to keep is stored here, not left to the model: it has to
        // survive both the history being trimmed and the app being closed
        NoteRequest.extract(text)?.let {
            thinking.remember(it)
            saveMemory()
        }

        val (images, documents) = DocumentReader.split(files)
        busy = true
        status = "Pensando..."
        scope.launch {
            val reply = thinking.ask(
                text = text,
                images = images.map { it.readBytes() },
                documents = documents.map { Document(it.name, DocumentReader.read(it)) },
            )
            busy = false
            when (reply) {
                is Reply.Said -> {
                    lastSaid = reply.text
                    engine.say(reply.text)
                    status = voice.lastError ?: "Lista"
                    if (spoken) listenAgain()
                }

                is Reply.Failed -> status = "No pudo responder: ${reply.reason}"
            }
        }
    }

    /**
     * Waits for her to stop talking, then listens again.
     *
     * The wait matters: an open microphone while she is speaking transcribes her own voice
     * back to her, and she ends up in a conversation with herself.
     */
    private fun listenAgain() {
        if (!continuous || !ears.available) return
        scope.launch {
            while (engine.speech != null) delay(SPEECH_POLL_MS)
            delay(BREATH_MS)
            if (continuous && !busy && onStage == null) listen(chained = true)
        }
    }

    /** Says a line without asking her brain for one. */
    fun say(line: String) = engine.say(line)

    // ---------------------------------------------------------------- listening

    /** Records one spoken turn and hands it straight to her. */
    fun listen(chained: Boolean = false) {
        if (busy) return
        busy = true
        status = if (chained) "Te escucho…" else "Escuchando..."
        scope.launch {
            when (val heard = ears.listen()) {
                is Heard.Words -> {
                    busy = false
                    status = "Oí: \"${heard.text}\""
                    talk(heard.text, emptyList(), spoken = true)
                }

                is Heard.Nothing -> {
                    busy = false
                    // A chained turn that hears nothing ends the exchange rather than
                    // holding the microphone open waiting for a room that has gone quiet
                    status = if (chained) "Aquí sigo si quieres seguir." else heard.reason
                }
            }
        }
    }

    /** Measures the microphone and reports what it found, without involving her. */
    fun testMicrophone() {
        busy = true
        status = "Midiendo el micrófono, habla ahora..."
        scope.launch {
            val report = ears.diagnose()
            busy = false
            status = report
        }
    }

    // ---------------------------------------------------------------- the clock

    /** Where her window's top-left belongs, in whole pixels. */
    private var placed: Pair<Int, Int> = Int.MIN_VALUE to Int.MIN_VALUE

    /**
     * One step of her clock. Returns true when she has moved far enough that the window
     * would land somewhere else, which is the caller's cue to move it.
     *
     * Whole pixels on purpose: she drifts by fractions every tick, and repositioning a window
     * through the compositor for a third of a pixel is work nobody can see.
     */
    fun tick(): Boolean {
        engine.tick()
        val avatar = engine.avatar
        here = avatar.position

        if (avatar.frame != frame) frame = avatar.frame

        // While a track plays, the bubble follows its lyrics
        onStage?.let { song ->
            val next = song.lyrics?.at(stage.elapsed) ?: "♪ ${song.title}"
            if (next != banner) banner = next
        }

        val line = banner ?: engine.speech
        if (line != speech) {
            speech = line
            if (line != null && banner == null) {
                // Something else is already playing: let her answer in the bubble rather
                // than talk over the music
                if (environment.otherAudioPlaying) {
                    status = "Hay audio sonando, contesta en silencio"
                } else {
                    voice.say(line)
                    voice.lastError?.let { status = it }
                }
            } else if (line == null) {
                voice.stop()
            }
        }

        val scale = environment.spriteScale
        val where = (avatar.position.x - Sprite.ANCHOR_X * scale).toInt() to
            (avatar.position.y - Sprite.ANCHOR_Y * scale).toInt()

        if (where == placed) return false
        placed = where
        anchor = avatar.position
        return true
    }

    /** The window's top-left for the frame just ticked. */
    val windowPosition: Pair<Int, Int> get() = placed

    // ---------------------------------------------------------------- memory

    /** Writes down what she knows, so a restart does not start from nothing. */
    fun saveMemory() {
        val at = engine.avatar.position
        keepsake.save(
            brain?.keepsake(at.x, at.y) ?: memory.copy(x = at.x, y = at.y),
        )
    }

    /** Lets go of the microphone helper and anything else still running. */
    fun shutdown() {
        saveMemory()
        stage.stop()
        voice.stop()
        ears.shutdown()
    }

    private companion object {
        /** How often to check whether she has stopped talking. */
        const val SPEECH_POLL_MS = 120L

        /** A beat between her finishing and the microphone opening. */
        const val BREATH_MS = 350L

        /** Assumed song length until the real one has been measured. */
        const val UNKNOWN_LENGTH_SECONDS = 300.0

        /** A breath between numbers, as at any concert. */
        const val BETWEEN_SONGS_MS = 2_500L

        /** Roughly how long an improvised verse takes to sing, per character. */
        const val SECONDS_PER_CHARACTER = 0.12

        /** What she says when the setlist runs out. */
        val CONCERT_CLOSERS = listOf(
            "¡Gracias por escucharme! 🎤",
            "Se acabó el concierto… ¿otra ronda?",
            "Uf, me he quedado sin voz. ¡Ha estado genial!",
        )
    }
}
