package com.yelbi.miku.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import com.yelbi.miku.core.AvatarEngine
import com.yelbi.miku.core.Physics
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.awt.MenuItem
import java.awt.PopupMenu
import kotlin.coroutines.coroutineContext
import kotlin.system.exitProcess

fun main() = application {
    val sprites = remember { SpriteCache.load() }
    val environment = remember { DesktopEnvironment() }
    val engine = remember {
        val area = environment.screen
        AvatarEngine(environment, Point(area.left + area.width / 2f, area.top.toFloat()))
    }

    // The window is exactly one sprite tile; it is moved around the screen rather than covering it.
    val scale = environment.spriteScale
    val tileWidth = (Sprite.CELL_WIDTH * scale).toInt()
    val tileHeight = (Sprite.CELL_HEIGHT * scale).toInt()
    val windowState = rememberWindowState(size = DpSize(tileWidth.dp, tileHeight.dp))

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
                add(MenuItem("Seguir el cursor").apply { addActionListener { engine.followPointer() } })
                addSeparator()
                add(MenuItem("Salir").apply { addActionListener { exitProcess(0) } })
            }
        }
        LaunchedEffect(menu) { window.add(menu) }

        // The clock. Everything the avatar does is driven from here.
        LaunchedEffect(Unit) {
            var previousPointer = environment.pointer
            while (coroutineContext.isActive) {
                engine.tick()

                val avatar = engine.avatar
                frame = avatar.frame

                // Place the window so the sprite's anchor lands on the avatar's position
                window.setLocation(
                    (avatar.position.x - Sprite.ANCHOR_X * scale).toInt(),
                    (avatar.position.y - Sprite.ANCHOR_Y * scale).toInt(),
                )

                // Remember how fast the pointer is moving, so letting go can fling her
                val now = environment.pointer
                if (avatar.held && now != null && previousPointer != null) {
                    throwVelocity = Point(now.x - previousPointer!!.x, now.y - previousPointer!!.y)
                }
                previousPointer = now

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
                                    throwVelocity = Point(0f, 0f)
                                    engine.startDrag()
                                }

                            PointerEventType.Release ->
                                if (engine.avatar.held) engine.endDrag(throwVelocity)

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
}

/** Pointer speed at the moment of release, in pixels per tick. */
private var throwVelocity: Point = Point(0f, 0f)
