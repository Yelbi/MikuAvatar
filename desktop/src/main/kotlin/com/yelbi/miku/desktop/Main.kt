package com.yelbi.miku.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import com.yelbi.miku.core.Physics
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.awt.CheckboxMenuItem
import java.awt.Menu
import java.awt.MenuItem
import java.awt.PopupMenu
import javax.swing.SwingUtilities
import kotlin.coroutines.coroutineContext
import kotlin.system.exitProcess

/**
 * Puts her on screen.
 *
 * Everything about *what* she does lives in [Session]; this file is only concerned with
 * drawing her, moving her window and handing along what the mouse and the compositor say.
 */
fun main() {
    // One avatar, which was the point of the whole thing. A second launch brings up the
    // menu of the one already on screen instead of putting a twin next to her.
    if (Remote.answers()) {
        Remote.send("menu")
        println("Miku ya está en pantalla.")
        return
    }
    avatar()
}

private fun avatar() = application {
    val scope = rememberCoroutineScope()
    val session = remember { Session(scope) }

    // The window is exactly one sprite tile; it is moved around the screen rather than
    // covering it.
    val scale = session.environment.spriteScale
    val tileWidth = (Sprite.CELL_WIDTH * scale).toInt()
    val tileHeight = (Sprite.CELL_HEIGHT * scale).toInt()
    val windowState = rememberWindowState(size = DpSize(tileWidth.dp, tileHeight.dp))
    val fling = remember { Throw() }

    Window(
        onCloseRequest = { session.shutdown(); exitApplication() },
        state = windowState,
        title = "Miku",
        undecorated = true,
        transparent = true,
        resizable = false,
        alwaysOnTop = true,
        focusable = false,
    ) {
        // The AWT popup has to hang off a real component, so it is built once the window exists
        val menu = remember { Controls(session) }
        LaunchedEffect(menu) { window.add(menu.popup) }

        // Shaped once, so clicks land on her and pass through the corners. Reshaping it as she
        // moves leaves the previous frame showing in the newly exposed area.
        LaunchedEffect(Unit) { window.shape = session.sprites.outline }

        // Bound to a key by the compositor: a focusless window never sees a key press itself
        LaunchedEffect(Unit) {
            Remote { command ->
                SwingUtilities.invokeLater {
                    // Anything you could type at her, from a script or a key binding
                    if (command.startsWith(TELL_PREFIX)) {
                        session.talk(command.removePrefix(TELL_PREFIX).trim())
                        return@invokeLater
                    }
                    when (command) {
                        "menu" -> {
                            val at = session.environment.pointer ?: session.engine.avatar.position
                            menu.showAt(window, (at.x - window.x).toInt(), (at.y - window.y).toInt())
                        }

                        "sing" -> session.perform()
                        "stop" -> session.endConcert()
                        "listen" -> session.listen()
                        "chat" -> session.chatOpen = true
                        "sit" -> session.settle(true)
                        "roam" -> session.settle(false)
                        "hush" -> session.hush(null)
                        "speak" -> session.unhush()
                        // She waves before she goes. The waiting and the shutting down
                        // happen on a thread of their own: this handler runs on the event
                        // thread, and anything slow here stops her animating — which is how
                        // a polite goodbye turned into a frozen avatar that would not close.
                        "quit" -> {
                            session.wave()
                            Thread {
                                runCatching { Thread.sleep(GOODBYE_WAVE_MS) }
                                runCatching { session.shutdown() }
                                exitProcess(0)
                            }.start()
                        }
                    }
                }
            }.start()
        }

        // Her memory is written on the way out, and every so often in case the way out is
        // not a polite one
        LaunchedEffect(Unit) {
            Runtime.getRuntime().addShutdownHook(Thread { session.saveMemory() })
            while (coroutineContext.isActive) {
                delay(MEMORY_SAVE_INTERVAL_MS)
                session.saveMemory()
            }
        }

        // The clock. Everything she does is driven from here.
        LaunchedEffect(Unit) {
            var previousPointer: Point? = null
            var ticks = 0

            while (coroutineContext.isActive) {
                val moved = session.tick()

                // Say hello once she has dropped in and found her feet, and wave while she
                // does it: arriving and leaving without either is the most obviously
                // unmannered thing an avatar can do
                ticks++
                if (ticks == TICKS_BEFORE_GREETING) session.arrive()

                // Shape the window to whatever she is doing, so clicks land on her and pass
                // through everywhere else. Only when the drawing changes: reshaping a window
                // is a compositor round trip, and most ticks draw the same frame as the last.
                // Moving the window goes through the compositor, so only do it when she has
                // actually gone somewhere
                if (moved) {
                    val (x, y) = session.windowPosition
                    window.setLocation(x, y)
                }

                // Reading the pointer is a round trip to the display server, so it is only
                // worth doing while she is actually in someone's hand
                if (session.engine.avatar.held) {
                    val now = session.environment.pointer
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
                                    menu.showAt(window, 0, 0)
                                } else {
                                    fling.velocity = Point(0f, 0f)
                                    session.engine.startDrag()
                                }

                            PointerEventType.Release ->
                                if (session.engine.avatar.held) {
                                    session.engine.endDrag(fling.velocity)
                                }

                            else -> Unit
                        }
                    }
                }
            },
        ) {
            Image(
                bitmap = session.sprites[session.frame.sprite],
                contentDescription = null,
                // Whole-number upscaling with no smoothing, or the pixel art turns to mush.
                contentScale = ContentScale.FillBounds,
                filterQuality = FilterQuality.None,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    session.speech?.let { line ->
        SpeechBubble(line, session.anchor, spriteHeight = tileHeight)
    }

    if (session.chatOpen) {
        ChatWindow(
            portrait = session.sprites[Sprite.SIT_0],
            lastSaid = session.lastSaid,
            voiceDescription = session.voiceDescription,
            onClose = { session.chatOpen = false },
            onSend = session::talk,
            onListen = session::listen,
            onTestMicrophone = session::testMicrophone,
            listeningAvailable = session.listeningAvailable,
            status = session.status,
            busy = session.busy,
        )
    }
}

/**
 * Her right-click menu.
 *
 * A class rather than a function because two of the entries are switches, and a switch has to
 * show the state it is actually in — the menu is built once but read many times.
 */
private class Controls(private val session: Session) {

    private val still = CheckboxMenuItem("Quieta, sin moverse").apply {
        addItemListener { session.settle(state) }
    }

    private val silent = CheckboxMenuItem("Callada").apply {
        addItemListener { if (state) session.hush(null) else session.unhush() }
    }

    private val chatting = CheckboxMenuItem("Conversación continua").apply {
        addItemListener { session.continuous = state }
    }

    private val attentive = CheckboxMenuItem("Atenta a \"hey Miku\"").apply {
        addItemListener { session.listenForName(state) }
    }

    /**
     * Her repertoire, filled in when the menu is opened rather than when it is built.
     *
     * The menu is built once, at startup, and this used to be built with it: a song dropped
     * into the folder afterwards did not appear until she was restarted, and someone whose
     * folder was empty the first time never saw the list at all.
     */
    private val setlist = Menu("Cantar…")

    val popup: PopupMenu = PopupMenu().apply {
        add(MenuItem("Hablar con Miku").apply { addActionListener { session.chatOpen = true } })
        add(MenuItem("Escuchar por el micro").apply { addActionListener { session.listen() } })
        add(attentive)
        add(chatting)
        add(MenuItem("¿Qué acaba de pasar?").apply {
            addActionListener {
                session.report(session.whatJustHappened.lineSequence().take(6).joinToString(" · "))
                session.chatOpen = true
            }
        })
        add(MenuItem("Qué sabe de mí…").apply {
            addActionListener {
                val known = session.whatSheKnows()
                val pending = session.reminders()
                session.report(when {
                    known.isEmpty() && pending.isEmpty() -> "Todavía no sabe nada de ti"
                    else -> buildString {
                        if (known.isNotEmpty()) append("Sabe: ${known.joinToString("; ")}")
                        if (pending.isNotEmpty()) {
                            if (known.isNotEmpty()) append(" · ")
                            append("Te debe: ${pending.joinToString("; ") { it.what }}")
                        }
                    }
                })
                session.chatOpen = true
            }
        })
        addSeparator()

        add(still)
        add(silent)
        add(
            Menu("Callada un rato…").apply {
                listOf(15 to "15 minutos", 30 to "30 minutos", 60 to "1 hora").forEach { (m, label) ->
                    add(MenuItem(label).apply { addActionListener { session.hush(m * 60) } })
                }
            },
        )
        addSeparator()

        add(MenuItem("Que cante").apply { addActionListener { session.perform() } })
        add(setlist)
        add(MenuItem("Parar la música").apply { addActionListener { session.endConcert() } })
        add(
            MenuItem("Que diga algo").apply {
                addActionListener { session.say(SMALL_TALK.random()) }
            },
        )
        add(
            MenuItem("Seguir el cursor").apply {
                addActionListener { session.engine.followPointer() }
            },
        )
        addSeparator()
        add(MenuItem("Salir").apply { addActionListener { session.shutdown(); exitProcess(0) } })
    }

    /** Shows the menu with its switches and its repertoire as they actually are right now. */
    fun showAt(window: java.awt.Component, x: Int, y: Int) {
        still.state = session.settled
        silent.state = session.quiet
        chatting.state = session.continuous
        attentive.state = session.wakeWord

        setlist.removeAll()
        val available = session.songs()
        available.forEach { song ->
            setlist.add(MenuItem(song.title).apply { addActionListener { session.perform(song) } })
        }
        if (available.isEmpty()) {
            setlist.add(MenuItem("(todavía no tiene ninguna)").apply { isEnabled = false })
        }

        popup.show(window, x, y)
    }
}

/**
 * Pointer speed at the moment of release, in pixels per tick.
 *
 * A holder rather than a bare variable because the clock writes it and the pointer handler
 * reads it, from different threads.
 */
private class Throw {
    @Volatile
    var velocity: Point = Point(0f, 0f)
}

/** Long enough for the goodbye wave to be seen before the window goes. */
private const val GOODBYE_WAVE_MS = 1600L

/** Prefix of the control-socket command that says something to her. */
private const val TELL_PREFIX = "di "

/** Long enough for her to fall in and land before she greets you. */
private const val TICKS_BEFORE_GREETING = 75

/** How often her memory is written out, in case she is closed abruptly. */
private const val MEMORY_SAVE_INTERVAL_MS = 60_000L
