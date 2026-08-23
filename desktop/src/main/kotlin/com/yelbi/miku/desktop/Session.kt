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
import com.yelbi.miku.brain.Banter
import com.yelbi.miku.brain.Diary
import com.yelbi.miku.brain.Order
import com.yelbi.miku.brain.Reminder
import com.yelbi.miku.brain.Repeats
import com.yelbi.miku.brain.Scheduling
import com.yelbi.miku.brain.Wanted
import com.yelbi.miku.brain.Intent
import com.yelbi.miku.brain.JsonAnswer
import com.yelbi.miku.brain.MIKU_GREETING
import com.yelbi.miku.brain.Reply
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

    /** What she has promised to remind you about. */
    private val diary = Diary(File(Platform.memoryFile.parentFile, "agenda.json"))

    /** The last few things she decided, so "¿por qué hace eso?" has an answer. */
    private val journal = Journal()

    /** The shape of your week, as she has come to know it. */
    private val rhythms = Rhythms(File(Platform.memoryFile.parentFile, "rhythms.json"))

    /** How much of your week she has watched, for showing back. */
    val watchedSlots: Int get() = rhythms.watched
    private val memory = keepsake.load()

    /**
     * Where she is, for picking the monitor she lives on.
     *
     * The environment needs her position and she needs the environment, so the answer is
     * given through a holder that is filled a moment later.
     */
    private var here: Point? = null

    val environment = DesktopEnvironment({ here }, rhythms)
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
    /**
     * Whether she listens for her name the rest of the time.
     *
     * Read from the settings so it can be turned off for good, and mirrored in her menu. A
     * microphone that is always open is a real thing to ask for, even when nothing it hears
     * leaves the machine, so it is one switch away.
     */
    var wakeWord: Boolean by mutableStateOf(
        runCatching {
            java.util.Properties().apply {
                if (Platform.settingsFile.isFile) {
                    Platform.settingsFile.inputStream().use { load(it) }
                }
            }.getProperty("mic.wake")
        }.getOrNull()?.lowercase() != "false",
    )
        private set

    private val ears = Ears(wakeWord = { wakeWord }, onCalled = ::called)

    /** What the compositor is doing, so she reacts to your desktop instead of ignoring it. */
    private val desktopEvents = HyprEvents(::onDesktop)

    /** Set while something is fullscreen, so she can be put back as she was afterwards. */
    private var beforeFullscreen: Pair<Boolean, Boolean>? = null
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

    init {
        desktopEvents.start()

        // Her fixed lines, recorded before anyone asks for them. Every acknowledgement, every
        // "¿sí?" when you call her: said once each in the background at startup, and instant
        // for the rest of the session.
        voice.prewarm(Banter.everything + ANSWERING + HUSHED + CONCERT_CLOSERS + MIKU_GREETING)
        watchTheDiary()
        beCurious()
        watchTheWeek()
    }

    init {
        // Loading Whisper takes a second, and paying it at startup rather than at the first
        // word means her name works from the moment she appears
        if (wakeWord) scope.launch(Dispatchers.IO) { ears.warmUp() }
    }

    val listeningAvailable: Boolean get() = ears.available

    // ---------------------------------------------------------------- the desktop around her

    /**
     * Something happened on the desktop.
     *
     * Called from the event reader's thread, so anything that touches her goes through her own
     * scope rather than being done here.
     */
    private fun onDesktop(event: Desktop) {
        // Her own windows are hers: the avatar and her chat box opening and closing say
        // nothing about your desktop, and reacting to them means reacting to herself
        val mine = when (event) {
            is Desktop.WindowOpened -> event.windowClass.contains(OWN_CLASS, ignoreCase = true)
            is Desktop.FocusChanged -> event.windowClass.contains(OWN_CLASS, ignoreCase = true)
            else -> false
        }
        if (mine) return

        // Whatever it was, what she knew about the window edges is now out of date
        environment.windows.invalidate()

        when (event) {
            // A window landing on top of her is the one thing on a desktop that genuinely
            // happens *to* her, and she used to stand there as if nothing had
            is Desktop.WindowOpened -> stepAside(startled = true)

            is Desktop.FocusChanged -> stepAside(startled = false)

            is Desktop.Fullscreen -> scope.launch { minding(event.on) }

            else -> Unit
        }
    }

    /** The move-out-of-the-way job, so a burst of alt-tabbing does not start twenty of them. */
    private var steppingAside: kotlinx.coroutines.Job? = null

    /**
     * Asks her to step aside, cancelling any earlier ask.
     *
     * Focus changes arrive in bursts. Without this, each one launched its own coroutine and its
     * own `hyprctl`, and several of them could be deciding where to put her at the same time —
     * which reads exactly like her changing her mind twice a second.
     */
    private fun stepAside(startled: Boolean) {
        steppingAside?.cancel()
        steppingAside = scope.launch {
            delay(SETTLE_BEFORE_MOVING_MS)
            getOutOfTheWay(startled)
        }
    }

    /**
     * Steps out from in front of the window you are working in.
     *
     * Only when she is actually over it, and never while she is being held or is on stage:
     * a character that walks off mid-song because you clicked something is worse than one
     * standing in the way.
     */
    private suspend fun getOutOfTheWay(startled: Boolean) {
        if (engine.avatar.held || onStage != null || engine.isAirborne) return

        // Hanging off a window is somewhere she was deliberately put. Walking her off it to
        // uncover the window underneath undoes the one thing the user actually asked for.
        if (engine.isPerched) return

        val area = withContext(Dispatchers.IO) { environment.windows.focusedArea() } ?: return
        val here = engine.avatar.position
        if (!area.holds(here.x, here.y)) return

        // A window that fills the screen leaves nowhere to step to, and walking into the
        // corner to hide from it is worse than staying put. Fullscreen is handled its own way.
        val screen = environment.screen
        if (area.right - area.left > screen.width * MOST_OF_THE_SCREEN) return

        note("le han puesto una ventana encima: $area, ella en ${here.x.toInt()},${here.y.toInt()}")
        if (startled) {
            engine.startle()
            delay(STARTLE_MS)
        }
        engine.walk(area.escapeFrom(here.x))
    }

    /**
     * Fullscreen means someone is watching something, not working.
     *
     * She goes quiet and stops wandering, and is put back exactly as she was afterwards —
     * including staying quiet if that is how she was found.
     */
    private fun minding(fullscreen: Boolean) {
        if (fullscreen) {
            if (beforeFullscreen != null) return
            beforeFullscreen = engine.isSettled to engine.isQuiet
            engine.settle(true)
            engine.hush()
            status = "Algo a pantalla completa: quieta y callada"
            note("pantalla completa: se queda quieta y callada")
            watchForTheEnd()
        } else {
            val (wasSettled, wasQuiet) = beforeFullscreen ?: return
            beforeFullscreen = null
            engine.settle(wasSettled)
            if (!wasQuiet) engine.unhush()
            status = "Lista"
            note("se acabó la pantalla completa: como estaba")
        }
    }

    /**
     * Lets her go when the fullscreen window disappears without saying so.
     *
     * Closing a fullscreen window sends no "not fullscreen any more" event, so waiting for one
     * left her sat down and silent with nothing to explain why and no way back. Asking the
     * compositor directly costs one call every few seconds and only while it matters.
     */
    private fun watchForTheEnd() {
        scope.launch {
            while (beforeFullscreen != null) {
                delay(FULLSCREEN_CHECK_MS)
                val still = withContext(Dispatchers.IO) {
                    runCatching { environment.windows.somethingFullscreen() }.getOrDefault(true)
                }
                if (!still && beforeFullscreen != null) {
                    note("la ventana a pantalla completa se fue sin avisar")
                    minding(false)
                }
            }
        }
    }

    /**
     * What to do when the microphone hears her name.
     *
     * Called from the helper's reader thread, so everything it touches is handed to her own
     * scope rather than done here.
     */
    private fun called(call: Called) {
        scope.launch {
            // Checked inside the coroutine, not before launching it: two "hey Miku" in quick
            // succession both passed the outside check and both went on to answer
            if (busy) return@launch
            when (call) {
                // Her name on its own: answer, then wait for the rest like anyone would
                is Called.Name -> {
                    engine.say(banter.pick(ANSWERING))
                    status = "Te escucho…"
                    untilSheStopsTalking()
                    delay(BREATH_MS)
                    listen(chained = true)
                }

                is Called.WithRequest -> {
                    status = "Oí: \"${call.text}\""
                    talk(call.text, emptyList(), spoken = true)
                }
            }
        }
    }

    /** Turns listening for her name on or off. The helper is restarted to match. */
    fun listenForName(on: Boolean) {
        if (on == wakeWord) return
        wakeWord = on
        status = if (on) "Atenta a su nombre" else "Solo escucha cuando se lo pides"
        ears.shutdown()
        if (on) ears.warmUp()
    }
    val voiceDescription: String get() = voice.description
    val songsFolder: File get() = stage.songs

    fun songs(): List<Song> = songbook.songs()

    // ---------------------------------------------------------------- the concert

    /** Whether the setlist starts again when it runs out, rather than the evening stopping. */
    var encore: Boolean by mutableStateOf(true)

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
        // The end of the setlist is not the end of the music unless you say so: an evening
        // that stops dead after the last track is an evening that needed a button pressed
        if (setlist.isEmpty() && onStage != null && encore) {
            setlist.addAll(songbook.songs().shuffled())
        }

        val next = setlist.removeFirstOrNull()
        if (next == null) {
            endConcert(CONCERT_CLOSERS.random())
            return
        }

        onStage = next
        banner = "♪ ${next.title}"
        status = "Cantando ${next.title}"

        // Starting playback goes through Java Sound, which blocks its caller while it
        // enumerates devices — never from the thread that draws her
        scope.launch {
            val started = withContext(Dispatchers.IO) {
                stage.play(next.file) {
                    // Playback thread: hand the next song back to the UI side
                    scope.launch {
                        if (onStage != null) {
                            delay(BETWEEN_SONGS_MS)
                            playNext()
                        }
                    }
                }
            }
            if (!started) {
                status = "No hay salida de audio para reproducir ${next.title}"
                endConcert()
            }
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
                    val verse = reply.text
                    banner = verse
                    lastSaid = verse
                    val seconds = verse.length * SECONDS_PER_CHARACTER
                    engine.sing(seconds)
                    if (!environment.otherAudioPlaying) {
                        withContext(Dispatchers.IO) { voice.say(verse) }
                    }
                    status = "Improvisando (no hay canciones en ${stage.songs})"

                    // The verse has an end, so the performance needs one too. Without this the
                    // banner stays in her bubble for the rest of the session and she can never
                    // be seen to say anything again.
                    scope.launch {
                        delay((seconds * 1000).toLong().coerceAtLeast(1000L))
                        if (onStage == null && banner == verse) endConcert()
                    }
                }

                is Reply.Failed -> status = "No se le ocurrió nada: ${reply.reason}"
            }
        }
    }

    // ---------------------------------------------------------------- talking

    // ---------------------------------------------------------------- staying out of the way

    val settled: Boolean get() = engine.isSettled
    val quiet: Boolean get() = engine.isQuiet

    /** The lines she uses when she does as she is told. */
    private val banter = Banter()

    /**
     * Has her sit down and stay put, or lets her wander again.
     *
     * [announce] is off when her brain has already said something about it: hearing "vale, me
     * siento" and then "vale, aquí me quedo" back to back is the app talking over her.
     */
    fun settle(stay: Boolean, announce: Boolean = true) {
        engine.settle(stay)
        status = if (stay) "Sentada, sin moverse" else "Otra vez suelta por la pantalla"
        if (announce && !engine.isQuiet) {
            engine.say(banter.forIntent(if (stay) Intent.Settle else Intent.Roam).orEmpty())
        }
    }

    /** Stops her starting conversations, for a while or until told otherwise. */
    fun hush(seconds: Int?, announce: Boolean = true) {
        // The acknowledgement goes out before the silence starts, or she would swallow it
        if (announce) engine.say(
            when {
                seconds == null -> banter.pick(HUSHED)
                seconds >= 3600 -> "Callada ${seconds / 3600} h. Si me necesitas, pregúntame."
                else -> "Callada ${seconds / 60} min. Si me necesitas, pregúntame."
            },
        )
        engine.hush(seconds)
        // Told to be quiet, she is put out about it for a moment before obeying
        if (announce) scope.launch { delay(FLUSTER_DELAY_MS); engine.fluster() }
        status = if (seconds == null) "Callada hasta nuevo aviso" else "Callada un rato"
    }

    /** Lets her chatter again. */
    fun unhush(announce: Boolean = true) {
        engine.unhush()
        status = "Otra vez habladora"
        if (announce) engine.say(banter.forIntent(Intent.Speak).orEmpty())
    }

    // ---------------------------------------------------------------- doing as she is told

    /**
     * Carries out something she was asked to do.
     *
     * Every route into an action comes through here — the menu, a phrase matched in the app,
     * and a tag her brain wrote — so an order behaves the same however it arrived. [heard] is
     * what the person actually said, when there was a person: it goes into her memory so the
     * orders she never sent to the model do not leave holes in the conversation.
     */
    fun run(intent: Intent, heard: String? = null, announce: Boolean = true) {
        note("orden: ${intent::class.simpleName}" + (heard?.let { " · oído: \"$it\"" } ?: ""))
        val reply = when (intent) {
            is Intent.Keep -> {
                // Something she noticed about you, not an order. Nothing to say about it:
                // announcing every fact she files would be unbearable.
                brain?.remember(intent.note, intent.lasting)
                saveMemory()
                status = "Se queda con: ${intent.note}"
                return
            }

            is Intent.Sing -> return sing(intent.title ?: heard, heard)
            is Intent.StopSinging -> stopSinging(announce)
            is Intent.NextSong -> nextSong(announce)
            is Intent.ListSongs -> repertoire()
            is Intent.Settle -> return settle(true, announce).also { file(heard, "[se sienta]") }
            is Intent.Roam -> return settle(false, announce).also { file(heard, "[se levanta]") }
            is Intent.Hush -> return hush(intent.seconds, announce).also { file(heard, "[se calla]") }
            is Intent.Speak -> return unhush(announce).also { file(heard, "[vuelve a hablar]") }
            is Intent.ComeHere -> comeHere(announce)
            is Intent.Dance -> dance(announce)
            is Intent.Repeat -> repeatLast()
        }
        if (reply != null) engine.say(reply)
        file(heard, reply)
    }

    /** Puts an exchange the app handled itself into her memory of the conversation. */
    private fun file(heard: String?, said: String?) {
        val thinking = brain ?: return
        if (heard.isNullOrBlank() || said.isNullOrBlank()) return
        scope.launch { thinking.noteAside(heard, said) }
    }

    /**
     * Starts a song, by name when one was named.
     *
     * The title is looked for in her brain's tag first and in the raw sentence second, so both
     * "canta Senbonzakura" and a tagged `[[cantar:Senbonzakura]]` land on the same track.
     */
    private fun sing(where: String?, heard: String?) {
        val named = where?.let { songbook.matching(it) }
        if (named == null && where != null && songbook.songs().isNotEmpty() &&
            Intent.parse(where, singing = false) == null
        ) {
            // A title her brain invented, or one that is simply not in the folder
            val line = "Esa no la tengo todavía. Ponla en ${stage.songs.name} y te la canto."
            engine.say(line)
            scope.launch { delay(WORRY_DELAY_MS); engine.worry() }
            file(heard, line)
            return
        }
        perform(named)
        file(heard, "[se pone a cantar]")
    }

    private fun stopSinging(announce: Boolean): String? {
        if (onStage == null && !engine.isSinging) return "Si es que no estaba cantando…"
        endConcert(if (announce) banter.forIntent(Intent.StopSinging) else null)
        return null
    }

    /** Skips whatever is playing. With nothing left in the setlist she reshuffles the folder. */
    private fun nextSong(announce: Boolean): String? {
        val current = onStage ?: return "No hay nada sonando ahora mismo."
        if (setlist.isEmpty()) {
            setlist.addAll(songbook.songs().filter { it.file != current.file }.shuffled())
        }
        if (setlist.isEmpty()) return "Es la única que tengo. Ponme más y hago un concierto."

        if (announce) engine.say(banter.forIntent(Intent.NextSong).orEmpty())
        playNext()
        return null
    }

    /** What she can sing, said out loud rather than listed. */
    private fun repertoire(): String {
        val titles = songbook.songs().map { it.title }
        return when {
            titles.isEmpty() -> "No tengo ninguna todavía. Déjame algo en ${stage.songs.name}."
            titles.size == 1 -> "Solo me sé ${titles.first()}. Pero me la sé muy bien."
            titles.size <= 4 -> "Tengo " + titles.dropLast(1).joinToString(", ") +
                " y " + titles.last() + ". ¿Cuál?"

            else -> "Tengo ${titles.size}: " + titles.take(3).joinToString(", ") +
                "… y más. Dime una y la canto."
        }
    }

    private fun comeHere(announce: Boolean): String? {
        engine.followPointer()
        return if (announce) banter.forIntent(Intent.ComeHere) else null
    }

    private fun dance(announce: Boolean): String? {
        // The line first, then the dance: cheering would cut her own bubble short
        if (announce) engine.say(banter.forIntent(Intent.Dance).orEmpty())
        scope.launch {
            untilSheStopsTalking()
            engine.cheer()
        }
        return null
    }

    private fun repeatLast(): String =
        lastSaid ?: "Creo que no había dicho nada todavía."

    // ---------------------------------------------------------------- talking

    // ---------------------------------------------------------------- what she owes you

    /** Where the calendar file lives, for pointing a real calendar at it. */
    val calendarFile: File get() = diary.calendarFile

    fun reminders(): List<Reminder> = diary.pending()

    /**
     * Reads a message that sounded like a reminder, and acts on it.
     *
     * Returns true when it was one, so the message does not also get answered as conversation:
     * "recuérdame el médico el sábado" wants a reminder and an acknowledgement, not an opinion
     * about doctors.
     */
    private suspend fun handleReminder(text: String): Boolean {
        val thinking = brain ?: return false
        if (!Scheduling.mightBeAsking(text)) return false

        val answer = thinking.askJson(Scheduling.instructions(), text)
        if (answer is JsonAnswer.Failed) {
            // Said out loud rather than swallowed: a reminder that silently fails to be a
            // reminder is the worst thing this feature can do
            status = "No pude leer la fecha: ${answer.reason}"
            return false
        }

        val order = runCatching {
            kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
                .decodeFromString(Order.serializer(), (answer as JsonAnswer.Said).json)
        }.getOrElse {
            status = "La fecha vino en un formato que no entiendo"
            return false
        }

        when (order.wanted) {
            Wanted.NONE -> return false

            Wanted.LIST -> {
                val pending = diary.pending()
                confirm(
                    if (pending.isEmpty()) {
                        "[Sistema] No tiene ningún recordatorio pendiente. Díselo tú."
                    } else {
                        "[Sistema] Sus recordatorios pendientes son: " +
                            pending.joinToString("; ") { "\"${it.what}\" ${it.spoken()}" } +
                            ". Léeselos con tus palabras, en una o dos frases."
                    },
                )
                return true
            }

            Wanted.DELETE -> {
                val gone = diary.forget(order.texto)
                confirm(
                    if (gone == null) {
                        "[Sistema] Pidió borrar un recordatorio pero ninguno encaja. Pregúntale cuál."
                    } else {
                        "[Sistema] Borrado el recordatorio \"${gone.what}\". Confírmaselo."
                    },
                )
                return true
            }

            Wanted.CREATE -> {
                val moment = Scheduling.momentFor(order, text)
                if (moment == null) {
                    confirm(
                        "[Sistema] Quiere que le recuerdes algo pero no quedó claro cuándo. " +
                            "Pregúntale con simpatía la fecha y la hora.",
                    )
                    return true
                }

                val reminder = Reminder(
                    id = System.currentTimeMillis().toString(36) + (0..9999).random(),
                    what = order.texto.trim().ifBlank { "eso que me dijiste" },
                    at = moment.withSecond(0).withNano(0).toString(),
                    repeats = order.repeats,
                    // Anything less than a day away has no day before left to warn about.
                    // Without this, "avísame en 25 minutos" immediately produced "recuerda
                    // que mañana a las 16:23...", which is both wrong and unsettling.
                    warned = moment.isBefore(java.time.LocalDateTime.now().plusDays(1)),
                )
                if (!diary.add(reminder)) {
                    confirm(
                        "[Sistema] Ya tenías ese recordatorio apuntado para esa misma hora. " +
                            "Díselo, sin repetirte.",
                    )
                    return true
                }
                status = "Apuntado: ${reminder.what}"

                val repeat = when (reminder.repeats) {
                    Repeats.DAILY -> " Se repite todos los días."
                    Repeats.WEEKLY -> " Se repite cada semana."
                    Repeats.NEVER -> ""
                }
                val assumed = if (!order.hora_dada && order.en_minutos <= 0) {
                    " No dijo hora, así que quedó a las 09:00: díselo y ofrécele cambiarla."
                } else {
                    ""
                }
                confirm(
                    "[Sistema] Apuntado \"${reminder.what}\" para ${reminder.spoken()}.$repeat" +
                        " Confírmaselo con alegría, diciendo el día y la hora.$assumed",
                )
                return true
            }
        }
    }

    /** Hands her a note from the app and lets her put it in her own words. */
    private suspend fun confirm(note: String) {
        val thinking = brain ?: return
        when (val reply = thinking.ask(note)) {
            is Reply.Said -> {
                val (words, _) = Intent.readTags(reply.text)
                lastSaid = words
                engine.say(words)
            }

            is Reply.Failed -> engine.say("Apuntado.")
        }
    }

    /**
     * Checks whether anything is due, and says so.
     *
     * Twice: the day before at the same hour, and at the hour itself. A single warning at the
     * moment something is due is not a reminder, it is a notification of a thing you have
     * already failed to prepare for.
     */
    private fun watchTheDiary() {
        scope.launch {
            while (true) {
                delay(DIARY_CHECK_MS)
                runCatching { checkDiary() }
            }
        }
    }

    private fun checkDiary() {
        val now = java.time.LocalDateTime.now()
        diary.tidy(now)

        diary.pending().forEach { reminder ->
            val moment = reminder.moment ?: return@forEach

            // Announced a while back and still sitting there: she says it once more rather
            // than assuming that saying it into an empty room counted
            if (reminder.announced && reminder.repeats == Repeats.NEVER &&
                !reminder.nagged && java.time.Duration.between(moment, now).toMinutes() >= NAG_AFTER_MINUTES
            ) {
                announce("¿Llegaste a ${reminder.what}? Te lo dije hace un rato.", reminder)
                diary.replace(reminder.copy(nagged = true))
                return@forEach
            }

            if (!reminder.announced && !moment.isAfter(now)) {
                announce("Es la hora: ${reminder.what}.", reminder)
                if (reminder.repeats == Repeats.NEVER) {
                    diary.replace(reminder.copy(announced = true))
                } else {
                    val next = when (reminder.repeats) {
                        Repeats.DAILY -> moment.plusDays(1)
                        else -> moment.plusWeeks(1)
                    }
                    diary.replace(reminder.copy(at = next.toString(), warned = false))
                }
                return@forEach
            }

            val warning = reminder.warningMoment ?: return@forEach
            if (!reminder.warned && !warning.isAfter(now) && moment.isAfter(now)) {
                announce("Recuerda que mañana ${reminder.spokenTime()} tienes ${reminder.what}.", reminder)
                diary.replace(reminder.copy(warned = true))
            }
        }
    }

    /** Says a reminder out loud, and makes sure it is heard. */
    private fun announce(line: String, reminder: Reminder) {
        note("recordatorio: ${reminder.what}")
        alsoOutside(line)
        // A reminder outranks being told to keep quiet: she was asked to interrupt, once,
        // about this exact thing
        engine.unhush()
        engine.say(line)
        status = "Recordatorio: ${reminder.what}"
    }

    // ---------------------------------------------------------------- being curious

    /**
     * Every so often, she asks something about you.
     *
     * A companion who only ever answers is not company; she is a search box with a face. What
     * she already knows goes into the prompt so she does not ask the same thing twice, and what
     * you answer comes back through the ordinary conversation, where her own [Intent.Keep] tag
     * files whatever was worth keeping.
     *
     * Every guard here is about not being the thing that interrupts you: not while you have
     * asked for quiet, not while she is busy or singing, not while something else is playing,
     * and not in the middle of the night.
     */
    private fun beCurious() {
        scope.launch {
            delay(FIRST_QUESTION_MS)
            while (true) {
                delay(BETWEEN_QUESTIONS_MS + (0..CURIOSITY_SPREAD_MS).random())

                val thinking = brain ?: continue
                if (engine.isQuiet || busy || onStage != null || engine.isSinging) continue
                if (environment.otherAudioPlaying || environment.isLateNight) continue
                if (engine.speech != null) continue

                val known = thinking.notesKept
                val question = thinking.ask(
                    buildString {
                        append("[Sistema] Momento tranquilo. Pregúntale algo a esta persona ")
                        append("para conocerla mejor: una sola pregunta, corta, con curiosidad ")
                        append("de verdad, nada de encuesta. ")
                        if (known.isEmpty()) {
                            append("Todavía no sabes nada de ella, así que empieza por algo fácil.")
                        } else {
                            append("Ya sabes esto, así que no lo vuelvas a preguntar: ")
                            append(known.joinToString("; "))
                        }
                    },
                )

                if (question is Reply.Said) {
                    val (words, asked) = Intent.readTags(question.text)
                    if (words.isNotBlank() && !engine.isQuiet) {
                        lastSaid = words
                        engine.say(words)
                        asked.forEach { run(it) }
                    }
                }
            }
        }
    }

    /** Puts a line in her status area, for the menu to report with. */
    fun report(line: String) {
        status = line
    }

    /**
     * Notes what you are working in, every few minutes.
     *
     * On a timer rather than on every focus change: what matters is where you spend an
     * afternoon, and counting every alt-tab would make a busy hour look like a habit.
     */
    private fun watchTheWeek() {
        scope.launch {
            while (true) {
                delay(WATCH_EVERY_MS)
                if (!environment.isLateNight) runCatching { environment.watch() }
            }
        }
    }

    /** What she has picked up about you, for showing back. */
    fun whatSheKnows(): List<String> = brain?.notesKept.orEmpty()

    /**
     * Makes her forget one thing she believes about you.
     *
     * She files what she notices without being asked, so she will sometimes file something
     * wrong, and until now the only way to correct her was editing JSON by hand.
     */
    fun forget(note: String): Boolean {
        val gone = brain?.forgetNote(note) ?: false
        if (gone) {
            saveMemory()
            status = "Se le olvida: $note"
        }
        return gone
    }

    /** Sends a turn to her brain and lets her answer out loud. */
    fun talk(text: String, files: List<File> = emptyList()) = talk(text, files, spoken = false)

    private fun talk(text: String, files: List<File>, spoken: Boolean) {
        // Someone said something to her. That is what "being ignored" is measured against.
        environment.heardFromYou()

        // A reminder is a thing to do, not a thing to have an opinion about
        if (files.isEmpty() && brain != null && Scheduling.mightBeAsking(text)) {
            busy = true
            status = "Mirando la agenda…"
            scope.launch {
                val handled = runCatching { handleReminder(text) }.getOrDefault(false)
                busy = false
                if (!handled) talkOn(text, files, spoken) else if (spoken) listenAgain()
            }
            return
        }
        talkOn(text, files, spoken)
    }

    private fun talkOn(text: String, files: List<File>, spoken: Boolean) {
        // The obvious orders are matched here so they land without a round trip. Everything
        // else goes to her brain, which can ask for the same actions itself — no list of
        // patterns was ever going to cover the way people actually ask for things.
        if (files.isEmpty()) {
            Intent.parse(text, singing = onStage != null)?.let {
                run(it, heard = text)
                if (spoken) listenAgain()
                return
            }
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
                    val (words, asked) = Intent.readTags(reply.text)
                    // What she actually said is what goes in her memory. Filing the raw reply
                    // put her own machinery in the history and sent it back to the model on
                    // every later turn.
                    if (words.isNotEmpty()) {
                        thinking.reword(reply.text, words)
                        lastSaid = words
                        engine.say(words)
                    }
                    // One action per turn: a model that emitted three would have her sitting,
                    // singing and running to the cursor at once
                    asked.firstOrNull()?.let {
                        note("pidió hacer algo: ${it::class.simpleName}")
                        after(words, it)
                    }
                    status = voice.lastError ?: "Lista"
                    if (spoken) listenAgain()
                }

                is Reply.Failed -> {
                    status = "No pudo responder: ${reply.reason}"
                    note("el modelo falló: ${reply.reason}")
                    engine.worry()
                }
            }
        }
    }

    /**
     * Runs an action her brain asked for, once she has finished saying her line.
     *
     * Singing and dancing replace whatever she is doing, and starting either one straight away
     * would cut off the sentence that announced it mid-word.
     */
    private fun after(said: String, intent: Intent) {
        // She has already said her piece, so the app keeps its own acknowledgement to itself
        val announce = said.isEmpty()
        val interrupts = intent is Intent.Sing || intent is Intent.Dance ||
            intent is Intent.ComeHere
        if (said.isEmpty() || !interrupts) {
            run(intent, announce = announce)
            return
        }
        scope.launch {
            untilSheStopsTalking()
            run(intent, announce = announce)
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
            untilSheStopsTalking()
            delay(BREATH_MS)
            if (continuous && !busy && onStage == null) listen(chained = true)
        }
    }

    /**
     * Her entrance: a wave, then hello.
     *
     * In that order, and with a gap. Both at once would have the greeting replace the wave
     * before anyone saw it — speaking is a behaviour like any other and takes her over.
     */
    fun arrive() {
        scope.launch {
            // She drops in from above, and falling owns her until she lands: a wave started
            // mid-air is replaced by the landing on the very next tick and nobody sees it
            var waited = 0
            while (engine.isAirborne && waited < LANDING_WAIT_MS) {
                delay(SPEECH_POLL_MS)
                waited += SPEECH_POLL_MS.toInt()
            }
            engine.cheer()
            delay(WAVE_MS)
            engine.say(MIKU_GREETING)
        }
    }

    /**
     * Arms up: her hello and her goodbye.
     *
     * Not a wave — there is none in the artwork. Row four of the sheet looks like one at a
     * glance and is a second walk cycle, which is a mistake worth leaving written down since it
     * has now been made twice.
     */
    fun wave() = engine.cheer()

    /**
     * Anything worth reading in the log.
     *
     * Deliberately not every desktop event: focus changes alone filled the log with thousands
     * of lines an hour, which is the same as having no log at all.
     */
    private fun note(message: String) {
        journal.record(message)
        println("[miku] $message")
    }

    /** The last few things she decided, for the "¿qué acaba de pasar?" menu. */
    val whatJustHappened: String get() = journal.asText()

    /**
     * Waits until she has stopped talking, or gives up.
     *
     * There were four copies of this loop and none of them had a limit, so anything that left
     * her stuck mid-sentence left a coroutine spinning at eight turns a second for the rest of
     * the session.
     */
    private suspend fun untilSheStopsTalking(limit: Long = LONGEST_SENTENCE_MS) {
        var waited = 0L
        while (engine.speech != null && waited < limit) {
            delay(SPEECH_POLL_MS)
            waited += SPEECH_POLL_MS
        }
    }

    /**
     * Puts a reminder in front of you even if you are not looking at her.
     *
     * She can be behind a fullscreen window, on another workspace, or muted. A reminder that
     * only exists as a speech bubble on a character you cannot see is not a reminder, so the
     * desktop gets told as well.
     */
    private fun alsoOutside(line: String) {
        val notify = Platform.which("notify-send") ?: return
        scope.launch(Dispatchers.IO) {
            runCatching {
                ProcessBuilder(notify, "-a", "Miku", "-i", "appointment-soon", "Miku", line)
                    .start().waitFor(5, java.util.concurrent.TimeUnit.SECONDS)
            }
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
                    // Her voice comes out of the speakers the microphone is pointed at, and a
                    // wake word she can say herself is a wake word that wakes her up
                    ears.pause()
                    // Off this thread, always. Java Sound blocks the caller while it asks
                    // the system what audio devices exist, and this is the clock that draws
                    // her: a stall down in ALSA froze the whole avatar, window and all, with
                    // a stack ending in nGetNumDevices. Nothing that touches audio belongs
                    // on the thread that has to run twenty-five times a second.
                    scope.launch(Dispatchers.IO) {
                        voice.say(line)
                        voice.lastError?.let { status = it }
                    }
                }
            } else if (line == null) {
                scope.launch(Dispatchers.IO) { voice.stop() }
                ears.resume()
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
        rhythms.save()
        desktopEvents.stop()
        saveMemory()
        stage.stop()
        voice.stop()
        ears.shutdown()
    }

    private companion object {


        /** Her own window class, as the compositor reports it. */
        const val OWN_CLASS = "yelbi-miku"

        /** Wider than this and there is nowhere left to step aside to. */
        const val MOST_OF_THE_SCREEN = 0.85f

        /** Long enough for the jump to be seen before she walks off. */
        const val STARTLE_MS = 700L

        /** Long enough to give up waiting for her to land, if something has gone odd. */
        const val LANDING_WAIT_MS = 8_000

        /** Long enough for a wave to read as a wave. */
        const val WAVE_MS = 1600L

        /** How often to note what has focus. Long, because this is about afternoons. */
        const val WATCH_EVERY_MS = 4 * 60 * 1000L

        /** A while after she appears, so the first thing she does is not an interrogation. */
        const val FIRST_QUESTION_MS = 12 * 60 * 1000L

        /** The floor between questions, and how much random space to add on top. */
        const val BETWEEN_QUESTIONS_MS = 25 * 60 * 1000L
        const val CURIOSITY_SPREAD_MS = 20 * 60 * 1000

        /** How long after a reminder to ask whether it actually happened. */
        const val NAG_AFTER_MINUTES = 20L

        /** A beat before reacting to a focus change, so a burst counts as one. */
        const val SETTLE_BEFORE_MOVING_MS = 450L

        /** How often to check that the fullscreen window is still there. */
        const val FULLSCREEN_CHECK_MS = 4_000L

        /** Longer than anything she says, so a wait cannot become a spin. */
        const val LONGEST_SENTENCE_MS = 25_000L

        /** How often to look at the agenda. Often enough to be on time, rarely enough to be free. */
        const val DIARY_CHECK_MS = 30_000L

        /** A beat before the face catches up with the words. */
        const val WORRY_DELAY_MS = 1100L

        /** A beat before she lets it show that she was told to be quiet. */
        const val FLUSTER_DELAY_MS = 900L

        /** What she says when she hears her name and nothing else yet. */
        val ANSWERING = listOf(
            "¿Sí?",
            "¿Mmm?",
            "Dime.",
            "¡Aquí!",
            "¿Qué pasa?",
            "Te escucho.",
        )

        /** What she says when told to keep quiet indefinitely. */
        val HUSHED = listOf(
            "Vale, me callo. Dime cuando quieras.",
            "Mmm… vale. Aquí estoy si me necesitas.",
            "Silencio total. Pero luego me cuentas.",
            "Hecho, boca cerrada.",
            "Vale, no digo nada más. Suerte con eso.",
        )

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
