package com.yelbi.miku.desktop

import java.awt.Canvas
import java.awt.Font
import java.io.File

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

/** Where the voice comes from and how it is tuned. */
data class VoiceSettings(
    /** The piper binary, when it is installed. */
    val piper: File?,
    /** The .onnx voice model piper should speak with. */
    val model: File?,
    /** Piper's length scale: below 1 speaks faster, above 1 slower. */
    val speed: Double = 1.0,
) {
    val usesPiper: Boolean get() = piper != null && model != null

    companion object {
        private const val DEFAULT_MODEL = "es_ES-sharvard-medium.onnx"

        /** Reads the same config file the API key lives in, so everything is in one place. */
        fun load(home: String = System.getProperty("user.home")): VoiceSettings {
            val properties = java.util.Properties().apply {
                val file = File(home, ".config/miku-avatar/config.properties")
                if (file.isFile) file.inputStream().use { load(it) }
            }

            val piper = properties.getProperty("voice.piper")?.let(::File)
                ?: File(home, ".local/opt/piper/piper")
            val model = properties.getProperty("voice.model")?.let(::File)
                ?: File(home, ".local/share/miku-voices/$DEFAULT_MODEL")
            val speed = properties.getProperty("voice.speed")?.toDoubleOrNull() ?: 1.0

            return VoiceSettings(
                piper = piper.takeIf { it.canExecute() },
                model = model.takeIf { it.isFile },
                speed = speed,
            )
        }
    }
}

/**
 * Speaks her lines aloud.
 *
 * Piper is used when it is installed: it is a neural voice and sounds like a person rather than
 * a 1980s synthesiser. espeak-ng is the fallback so she is never completely mute, and if
 * neither is there she simply shows the bubble.
 *
 * Audio failures are recorded in [lastError] rather than thrown, because a silent avatar should
 * not take the app down — but the user does need to be told why she went quiet.
 */
class Voice(private val settings: VoiceSettings = VoiceSettings.load()) {

    private val espeak: String? = which("espeak-ng") ?: which("espeak")
    private val player: List<String>? = findPlayer()

    private var speaking: List<Process> = emptyList()

    /** Non-null when the last attempt to speak failed, with a reason worth showing. */
    @Volatile
    var lastError: String? = null
        private set

    /** A short description of how she is speaking, for the settings display. */
    val description: String = when {
        settings.usesPiper && player != null -> "piper (${settings.model?.nameWithoutExtension})"
        espeak != null -> "espeak-ng (robótica)"
        else -> "sin voz"
    }

    val available: Boolean get() = (settings.usesPiper && player != null) || espeak != null

    fun say(text: String) {
        stop()
        lastError = null
        try {
            speaking = when {
                settings.usesPiper && player != null -> speakWithPiper(text)
                espeak != null -> listOf(speakWithEspeak(text))
                else -> return
            }
        } catch (e: Exception) {
            lastError = e.message ?: "No se pudo reproducir la voz"
        }
    }

    fun stop() {
        speaking.forEach { runCatching { it.destroy() } }
        speaking = emptyList()
    }

    /** piper writes raw audio on stdout, which goes straight into the system's player. */
    private fun speakWithPiper(text: String): List<Process> {
        val synth = ProcessBuilder(
            settings.piper!!.absolutePath,
            "--model", settings.model!!.absolutePath,
            "--length_scale", settings.speed.toString(),
            "--output_raw",
        )
            // piper logs a line per utterance; nobody reads that pipe, and a full one would
            // wedge the process mid-sentence
            .redirectError(ProcessBuilder.Redirect.DISCARD)

        val play = ProcessBuilder(player!!).redirectError(ProcessBuilder.Redirect.DISCARD)

        val processes = ProcessBuilder.startPipeline(listOf(synth, play))
        processes.first().outputStream.use { it.write((text + "\n").toByteArray()) }

        // A player that dies immediately means there is no audio sink to speak into
        Thread {
            val exit = processes.last().waitFor()
            if (exit != 0) lastError = "El reproductor de audio falló (código $exit)"
        }.apply { isDaemon = true }.start()

        return processes
    }

    private fun speakWithEspeak(text: String): Process =
        ProcessBuilder(espeak!!, "-v", "es", "-s", "165", "-p", "70", text)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()

    private companion object {
        /** Piper's raw output is 22050 Hz signed 16-bit mono; every player needs telling. */
        fun findPlayer(): List<String>? = when {
            // The stream is named so the audio-activity check can tell her own voice apart
            which("pw-play") != null ->
                listOf(
                    "pw-play", "--format=s16", "--rate=22050", "--channels=1",
                    "--media-role=Notification", "--media-title=miku-voice", "-",
                )

            which("paplay") != null ->
                listOf(
                    "paplay", "--raw", "--format=s16le", "--rate=22050", "--channels=1",
                    "--stream-name=miku-voice",
                )

            which("aplay") != null ->
                listOf("aplay", "-q", "-r", "22050", "-f", "S16_LE", "-c", "1", "-t", "raw")

            else -> null
        }

        fun which(binary: String): String? =
            System.getenv("PATH")
                ?.split(':')
                ?.map { File(it, binary) }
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
