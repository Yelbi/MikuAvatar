package com.yelbi.miku.desktop

import java.awt.Canvas
import java.awt.Font
import java.io.IOException

/** The look of the speech bubble, shared by the layout maths and the drawing code. */
object BubbleStyle {
    const val FONT_SIZE = 14
    const val PADDING = 12
    const val LINE_HEIGHT = 20
    const val MAX_WIDTH = 260

    /** Skia and AWT measure text slightly differently, so the window gets a little slack. */
    private const val SLACK = 16

    private val font = Font("SansSerif", Font.PLAIN, FONT_SIZE)
    private val metrics = Canvas().getFontMetrics(font)

    /** Breaks [text] into lines that fit within [MAX_WIDTH], on word boundaries where it can. */
    fun wrap(text: String): List<String> {
        val lines = mutableListOf<String>()
        var current = StringBuilder()

        for (word in text.split(' ')) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (metrics.stringWidth(candidate) <= MAX_WIDTH || current.isEmpty()) {
                current = StringBuilder(candidate)
            } else {
                lines += current.toString()
                current = StringBuilder(word)
            }
        }
        if (current.isNotEmpty()) lines += current.toString()
        return lines
    }

    /** The window size needed to hold [lines] without clipping. */
    fun sizeFor(lines: List<String>): Pair<Int, Int> {
        val widest = lines.maxOfOrNull { metrics.stringWidth(it) } ?: 0
        return (widest + PADDING * 2 + SLACK) to (lines.size * LINE_HEIGHT + PADDING * 2)
    }
}

/**
 * Speaks lines aloud through espeak-ng, if it is installed.
 *
 * Speech is best-effort: a machine without espeak-ng still shows the bubble, just silently.
 */
class Voice {
    private val command: String? = which("espeak-ng") ?: which("espeak")

    private var speaking: Process? = null

    fun say(text: String) {
        val binary = command ?: return
        // Only one line at a time; a new one cuts the previous one short
        speaking?.destroy()
        speaking = try {
            ProcessBuilder(binary, "-v", "es", "-s", "165", "-p", "70", text)
                .redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                .start()
        } catch (e: IOException) {
            null
        }
    }

    fun stop() {
        speaking?.destroy()
        speaking = null
    }

    private companion object {
        fun which(binary: String): String? =
            System.getenv("PATH")
                ?.split(':')
                ?.map { java.io.File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}

/** The lines she comes out with on her own. */
val SMALL_TALK = listOf(
    "¡Hola!",
    "¿Qué estás haciendo?",
    "Hoy me apetece cantar.",
    "No trabajes tanto, ¿vale?",
    "¿Me estabas mirando?",
    "Miku, Miku, ¡oo-ee-oo!",
    "Este escritorio es muy cómodo.",
    "¿Nos tomamos un descanso?",
)
