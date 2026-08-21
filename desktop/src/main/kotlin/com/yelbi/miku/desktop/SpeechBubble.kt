package com.yelbi.miku.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.Text
import androidx.compose.ui.window.ApplicationScope
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.yelbi.miku.core.Point

/**
 * A small always-on-top window holding one spoken line, floating above her head.
 *
 * Its own window rather than part of hers, so the avatar's window can stay tight around the
 * sprite: one big enough for text would swallow clicks meant for whatever is behind her.
 */
@Composable
fun ApplicationScope.SpeechBubble(text: String, anchor: Point, spriteHeight: Int) {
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
                .padding(
                    horizontal = BubbleStyle.PADDING.dp,
                    vertical = (BubbleStyle.PADDING / 2).dp,
                ),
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
