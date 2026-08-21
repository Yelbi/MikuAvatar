package com.yelbi.miku.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.Text
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.rememberCoroutineScope
import com.yelbi.miku.brain.BrainConfigLoader
import com.yelbi.miku.brain.MIKU_GREETING
import com.yelbi.miku.brain.Document
import com.yelbi.miku.brain.MikuBrain
import com.yelbi.miku.brain.Keepsake
import com.yelbi.miku.brain.NoteRequest
import com.yelbi.miku.brain.Reply
import com.yelbi.miku.brain.SingRequest
import com.yelbi.miku.brain.Song
import com.yelbi.miku.brain.Songbook
import com.yelbi.miku.core.AvatarEngine
import com.yelbi.miku.core.Physics
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import java.awt.Menu
import java.awt.MenuItem
import javax.swing.SwingUtilities
import java.awt.PopupMenu
import java.io.File
import kotlin.coroutines.coroutineContext
import kotlin.system.exitProcess

fun main() = application {
    val sprites = remember { SpriteCache.load() }
    val keepsake = remember { Keepsake.default() }
    val memory = remember { keepsake.load() }

    // The environment needs to know where she is to pick the right monitor, and she needs the
    // environment to exist first — so it asks through a holder that is filled in a moment later
    val whereSheIs = remember { arrayOfNulls<Point>(1) }
    val environment = remember { DesktopEnvironment { whereSheIs[0] } }

    val engine = remember {
        val area = environment.screen
        val savedX = memory.x
        val savedY = memory.y
        val start = if (savedX != null && savedY != null) {
            // Back where she was when the app last closed
            Point(savedX, savedY)
        } else {
            Point(area.left + area.width / 2f, area.top.toFloat())
        }
        whereSheIs[0] = start
        AvatarEngine(environment, start)
    }

    // The window is exactly one sprite tile; it is moved around the screen rather than covering it.
    val scale = environment.spriteScale
    val tileWidth = (Sprite.CELL_WIDTH * scale).toInt()
    val tileHeight = (Sprite.CELL_HEIGHT * scale).toInt()
    val windowState = rememberWindowState(size = DpSize(tileWidth.dp, tileHeight.dp))
    val voice = remember { Voice() }
    val ears = remember { Ears() }
    val stage = remember { Stage() }
    val songbook = remember { Songbook(stage.songs) }
    val fling = remember { Throw() }
    val brain = remember { BrainConfigLoader.load()?.let { MikuBrain(it, memory) } }
    val scope = rememberCoroutineScope()

    var chatOpen by remember { mutableStateOf(false) }
    var lastSaid by remember { mutableStateOf<String?>(null) }

    /** Shown in the bubble while she performs, instead of whatever the engine is saying. */
    var banner by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember {
        mutableStateOf(
            when {
                brain == null ->
                    "Sin API key: pon ollama.apiKey en ~/.config/miku-avatar/config.properties"

                !ears.available ->
                    "Lista. Sin micrófono: falta el entorno en ~/.local/opt/miku-stt"

                else -> "Lista para hablar"
            },
        )
    }

    /**
     * The rest of tonight's setlist, and what is on stage right now.
     *
     * A concert is a queue rather than one track at a time: she announces each song, sings it
     * through, says something between numbers and moves on, which is most of what separates a
     * performance from a file being played.
     */
    val setlist = remember { mutableStateListOf<Song>() }
    var onStage by remember { mutableStateOf<Song?>(null) }

    fun endConcert(closing: String?) {
        onStage = null
        setlist.clear()
        stage.stop()
        engine.stopSinging()
        banner = null
        closing?.let { engine.say(it) }
    }

    fun playNext() {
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
            endConcert(null)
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
     * Puts on a show: the whole folder, shuffled. With no tracks she improvises a verse
     * instead, so asking her to sing works before anything has been added.
     */
    fun perform(chosen: Song? = null) {
        stage.stop()
        val tracks = songbook.songs()

        if (chosen != null) {
            // One song asked for by name: play it, then carry on with the rest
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

    /** Sends a turn to her brain and lets her answer out loud. */
    fun talk(text: String, files: List<File>) {
        // Asking for a song, or for silence, has to change what the app does rather than
        // only what she replies
        if (files.isEmpty() && onStage != null && SingRequest.isStopping(text)) {
            endConcert("Vale, lo dejo.")
            return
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
            keepsake.save(thinking.keepsake(whereSheIs[0]?.x, whereSheIs[0]?.y))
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
                }
                is Reply.Failed -> status = "No pudo responder: ${reply.reason}"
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

    /** Records one spoken turn and hands it straight to her. */
    fun listen() {
        busy = true
        status = "Escuchando..."
        scope.launch {
            when (val heard = ears.listen()) {
                is Heard.Words -> {
                    busy = false
                    status = "Oí: \"${heard.text}\""
                    talk(heard.text, emptyList())
                }

                is Heard.Nothing -> {
                    busy = false
                    status = heard.reason
                }
            }
        }
    }

    // What she is saying, mirrored into Compose state so the bubble can react to it
    var speech by remember { mutableStateOf<String?>(null) }
    var speechAnchor by remember { mutableStateOf(Point(0f, 0f)) }

    Window(
        onCloseRequest = ::exitApplication,
        state = windowState,
        title = "Miku",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        var frame by remember { mutableStateOf(engine.avatar.frame) }

        // The AWT popup has to hang off a real component, so it is built once the window exists.
        val menu = remember {
            PopupMenu().apply {
                add(MenuItem("Hablar con Miku").apply {
                    addActionListener { chatOpen = true }
                })
                add(MenuItem("Escuchar por el micro").apply {
                    addActionListener { listen() }
                })
                addSeparator()
                add(MenuItem("Que cante").apply { addActionListener { perform() } })
                songbook.songs().takeIf { it.isNotEmpty() }?.let { available ->
                    add(
                        Menu("Cantar…").apply {
                            available.forEach { song ->
                                add(
                                    MenuItem(song.title).apply {
                                        addActionListener { perform(song) }
                                    },
                                )
                            }
                        },
                    )
                }
                add(MenuItem("Parar la música").apply {
                    addActionListener { endConcert(null) }
                })
                add(MenuItem("Que diga algo").apply {
                    addActionListener { engine.say(SMALL_TALK.random()) }
                })
                add(MenuItem("Seguir el cursor").apply { addActionListener { engine.followPointer() } })
                addSeparator()
                add(MenuItem("Salir").apply { addActionListener { exitProcess(0) } })
            }
        }
        LaunchedEffect(menu) { window.add(menu) }

        // Bound to a key by the compositor: a focusless window never sees a key press itself
        LaunchedEffect(Unit) {
            Remote { command ->
                when (command) {
                    "menu" -> SwingUtilities.invokeLater {
                        val at = environment.pointer
                        val here = engine.avatar.position
                        menu.show(
                            window,
                            ((at?.x ?: here.x) - window.x).toInt(),
                            ((at?.y ?: here.y) - window.y).toInt(),
                        )
                    }

                    "sing" -> SwingUtilities.invokeLater { perform() }
                    "stop" -> SwingUtilities.invokeLater { endConcert(null) }
                    "listen" -> SwingUtilities.invokeLater { listen() }
                    "chat" -> SwingUtilities.invokeLater { chatOpen = true }
                    "quit" -> exitProcess(0)
                }
            }.start()
        }

        // Her memory is written on the way out, and every so often in case the way out is
        // not a polite one
        LaunchedEffect(Unit) {
            val keep = { keepsake.save(brain?.keepsake(whereSheIs[0]?.x, whereSheIs[0]?.y)
                ?: memory.copy(x = whereSheIs[0]?.x, y = whereSheIs[0]?.y)) }
            Runtime.getRuntime().addShutdownHook(Thread { keep() })
            while (coroutineContext.isActive) {
                delay(MEMORY_SAVE_INTERVAL_MS)
                keep()
            }
        }

        // The clock. Everything the avatar does is driven from here.
        LaunchedEffect(Unit) {
            var previousPointer: Point? = null
            var ticks = 0

            // Written to Compose state only when they actually change: assigning the same
            // value every 40 ms still recomposes, and that was most of her idle cost.
            var lastWindowX = Int.MIN_VALUE
            var lastWindowY = Int.MIN_VALUE

            while (coroutineContext.isActive) {
                engine.tick()

                // Say hello once she has dropped in and found her feet
                ticks++
                if (ticks == TICKS_BEFORE_GREETING) engine.say(MIKU_GREETING)

                val avatar = engine.avatar
                whereSheIs[0] = avatar.position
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
                        // Something else is already playing: let her answer in the bubble
                        // rather than talk over the music
                        if (environment.otherAudioPlaying) {
                            status = "Hay audio sonando, contesta en silencio"
                        } else {
                            voice.say(line)
                            voice.lastError?.let { status = it }
                        }
                    } else {
                        voice.stop()
                    }
                }
                // Place the window so the sprite's anchor lands on the avatar's position.
                // Moving it goes through the compositor, so only do it when it would land
                // somewhere else than it already is.
                val windowX = (avatar.position.x - Sprite.ANCHOR_X * scale).toInt()
                val windowY = (avatar.position.y - Sprite.ANCHOR_Y * scale).toInt()
                if (windowX != lastWindowX || windowY != lastWindowY) {
                    lastWindowX = windowX
                    lastWindowY = windowY
                    window.setLocation(windowX, windowY)
                    // The bubble only needs to follow her when she has actually moved
                    speechAnchor = avatar.position
                }

                // Remember how fast the pointer is moving, so letting go can fling her.
                // Reading the pointer is a round trip to the display server, so it is only
                // worth doing while she is actually in someone's hand.
                if (avatar.held) {
                    val now = environment.pointer
                    if (now != null && previousPointer != null) {
                        fling.velocity =
                            Point(now.x - previousPointer!!.x, now.y - previousPointer!!.y)
                    }
                    previousPointer = now
                } else {
                    previousPointer = null
                }

                delay(Physics.TICK_MS)
            }
        }

        Box(
            Modifier.fillMaxSize().pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        when (event.type) {
                            PointerEventType.Press ->
                                if (event.buttons.isSecondaryPressed) {
                                    menu.show(window, 0, 0)
                                } else {
                                    fling.velocity = Point(0f, 0f)
                                    engine.startDrag()
                                }

                            PointerEventType.Release ->
                                if (engine.avatar.held) engine.endDrag(fling.velocity)

                            else -> Unit
                        }
                    }
                }
            },
        ) {
            Image(
                bitmap = sprites[frame.sprite],
                contentDescription = null,
                // Whole-number upscaling with no smoothing, or the pixel art turns to mush.
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    // The bubble is its own window so the avatar's window can stay tight around the sprite;
    // a window big enough for text would swallow clicks meant for whatever is behind her.
    speech?.let { line ->
        SpeechBubble(line, speechAnchor, spriteHeight = tileHeight)
    }

    if (chatOpen) {
        ChatWindow(
            portrait = sprites[Sprite.SIT_0],
            lastSaid = lastSaid,
            voiceDescription = voice.description,
            onClose = { chatOpen = false },
            onSend = ::talk,
            onListen = ::listen,
            onTestMicrophone = ::testMicrophone,
            listeningAvailable = ears.available,
            status = status,
            busy = busy,
        )
    }
}

/** A small always-on-top window holding one spoken line, floating above her head. */
@Composable
private fun ApplicationScope.SpeechBubble(text: String, anchor: Point, spriteHeight: Int) {
    val lines = remember(text) { BubbleStyle.wrap(text) }
    val (width, height) = remember(lines) { BubbleStyle.sizeFor(lines) }

    val x = (anchor.x - width / 2f).toInt()
    val y = (anchor.y - spriteHeight - height - 8).toInt()

    Window(
        onCloseRequest = {},
        state = rememberWindowState(
            size = DpSize(width.dp, height.dp),
            position = WindowPosition(x.dp, y.dp),
        ),
        title = "Miku dice",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        // Follow her while she talks, so the bubble does not drift away from her head
        LaunchedEffect(anchor) { window.setLocation(x, y) }

        Box(
            Modifier
                .fillMaxSize()
                .background(Color(0xF2101018), RoundedCornerShape(10.dp))
                .border(2.dp, Color(0xFF39C5BB), RoundedCornerShape(10.dp))
                .padding(horizontal = BubbleStyle.PADDING.dp, vertical = (BubbleStyle.PADDING / 2).dp),
        ) {
            Column {
                lines.forEach {
                    Text(
                        text = it,
                        color = Color(0xFFEFEFEF),
                        fontSize = BubbleStyle.FONT_SIZE.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

/**
 * Pointer speed at the moment of release, in pixels per tick.
 *
 * A holder rather than a bare variable because the tick loop writes it and the pointer handler
 * reads it, and top-level mutable state in a Compose app is a trap waiting for the second
 * window.
 */
private class Throw {
    @Volatile
    var velocity: Point = Point(0f, 0f)
}

/** Long enough for her to fall in and land before she greets you. */
private const val TICKS_BEFORE_GREETING = 75

/** Roughly how long an improvised verse takes to sing, per character. */
private const val SECONDS_PER_CHARACTER = 0.12

/** How often her memory is written out, in case she is closed abruptly. */
private const val MEMORY_SAVE_INTERVAL_MS = 60_000L

/** Assumed song length until the real one has been measured. */
private const val UNKNOWN_LENGTH_SECONDS = 300.0

/** A breath between numbers, as at any concert. */
private const val BETWEEN_SONGS_MS = 2_500L

/** What she says when the setlist runs out. */
private val CONCERT_CLOSERS = listOf(
    "¡Gracias por escucharme! 🎤",
    "Se acabó el concierto… ¿otra ronda?",
    "Uf, me he quedado sin voz. ¡Ha estado genial!",
)
