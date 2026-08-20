package com.yelbi.miku.desktop

import com.yelbi.miku.brain.spokenForm
import java.awt.Canvas
import java.awt.Font
import java.io.File
import java.util.concurrent.TimeUnit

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
    /**
     * How far to shift the finished audio in pitch. 1.0 leaves it alone; above 1 raises it.
     *
     * Piper's Spanish voices are all adults, and no amount of speed makes an adult sound like
     * Miku. Shifting the pitch up afterwards is what actually changes who it sounds like.
     */
    val pitch: Double = 1.0,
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
            val pitch = properties.getProperty("voice.pitch")?.toDoubleOrNull() ?: 1.0

            return VoiceSettings(
                piper = piper.takeIf { it.canExecute() },
                model = model.takeIf { it.isFile },
                speed = speed,
                pitch = pitch.coerceIn(0.5, 2.0),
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
    private val player: String? = which("pw-play") ?: which("paplay") ?: which("aplay")
    private val ffmpeg: String? = which("ffmpeg")

    private var speaking: Process? = null

    /** Non-null when the last attempt to speak failed, with a reason worth showing. */
    @Volatile
    var lastError: String? = null
        private set

    /** A short description of how she is speaking, for the settings display. */
    val description: String = when {
        settings.usesPiper && player != null -> buildString {
            append("piper (")
            append(settings.model?.nameWithoutExtension)
            if (settings.pitch != 1.0) append(", tono ×%.2f".format(settings.pitch))
            append(")")
        }
        espeak != null -> "espeak-ng (robótica)"
        else -> "sin voz"
    }

    val available: Boolean get() = (settings.usesPiper && player != null) || espeak != null

    fun say(text: String) {
        stop()
        lastError = null
        // The bubble keeps the emoji; the speakers do not need them read out
        val spoken = spokenForm(text)
        try {
            when {
                settings.usesPiper && player != null -> speakWithPiper(spoken)
                espeak != null -> speaking = speakWithEspeak(spoken)
                else -> return
            }
        } catch (e: Exception) {
            lastError = e.message ?: "No se pudo reproducir la voz"
        }
    }

    fun stop() {
        speaking?.let { runCatching { it.destroy() } }
        speaking = null
    }

    /**
     * Synthesises to a WAV and plays the file.
     *
     * Piping piper's raw output into a player looks tidier but means passing the sample format
     * on the command line, and every player spells those flags differently — one wrong flag and
     * the player exits before making a sound. A WAV carries its own header, so there is nothing
     * left to get wrong.
     */
    private fun speakWithPiper(text: String) {
        // The file name becomes the stream name, which is how AudioActivity tells her own voice
        // apart from "something else is playing"
        val wav = File.createTempFile("miku-voice", ".wav")

        val synth = ProcessBuilder(
            settings.piper!!.absolutePath,
            "--model", settings.model!!.absolutePath,
            "--length_scale", settings.speed.toString(),
            "--output_file", wav.absolutePath,
        ).redirectErrorStream(true).start()

        synth.outputStream.use { it.write((text + "\n").toByteArray()) }
        val synthLog = synth.inputStream.bufferedReader().readText()

        if (!synth.waitFor(30, TimeUnit.SECONDS) || synth.exitValue() != 0) {
            synth.destroyForcibly()
            wav.delete()
            lastError = "piper falló: " + synthLog.trim().takeLast(120).ifBlank { "sin detalle" }
            return
        }

        val audible = shiftPitch(wav)

        val play = ProcessBuilder(player!!, audible.absolutePath).redirectErrorStream(true).start()
        speaking = play

        // Read the output rather than discarding it: the last time this broke, the reason was a
        // single line on stderr that nobody was listening to
        Thread {
            val log = play.inputStream.bufferedReader().readText()
            val exit = runCatching { play.waitFor() }.getOrDefault(-1)
            if (exit > 0) {
                lastError = "El reproductor falló: " +
                    log.trim().takeLast(120).ifBlank { "código $exit" }
            }
            wav.delete()
            if (audible != wav) audible.delete()
        }.apply { isDaemon = true }.start()
    }

    /**
     * Raises the finished audio in pitch without changing how long it takes to say.
     *
     * `asetrate` speeds the samples up, which raises pitch and shortens the clip; `atempo`
     * stretches it back out. Returns the original file when there is nothing to do.
     */
    private fun shiftPitch(wav: File): File {
        val binary = ffmpeg ?: return wav
        if (settings.pitch == 1.0) return wav

        val shifted = File.createTempFile("miku-voice", ".wav")
        val rate = (22_050 * settings.pitch).toInt()

        val process = ProcessBuilder(
            binary, "-y", "-loglevel", "error",
            "-i", wav.absolutePath,
            "-af", "asetrate=$rate,aresample=22050,atempo=${"%.4f".format(1.0 / settings.pitch)}",
            shifted.absolutePath,
        ).redirectErrorStream(true).start()

        process.inputStream.bufferedReader().readText()
        return if (process.waitFor(20, TimeUnit.SECONDS) && process.exitValue() == 0 &&
            shifted.length() > 0
        ) {
            shifted
        } else {
            shifted.delete()
            wav
        }
    }

    private fun speakWithEspeak(text: String): Process =
        ProcessBuilder(espeak!!, "-v", "es", "-s", "165", "-p", "70", text)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()

    private companion object {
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
