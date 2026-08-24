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
    /**
     * What piper was asked for and could not be found, when that is why she is not using it.
     *
     * Falling back to espeak is right; doing it in silence is not. A voice that is simply
     * missing sounds exactly like a voice that was never configured, and the only difference
     * that matters — one of them is a typo you could fix — is the one that was thrown away.
     */
    val missing: File? = null,
) {
    val usesPiper: Boolean get() = piper != null && model != null

    companion object {
        private const val DEFAULT_MODEL = "es_ES-sharvard-medium.onnx"

        /** Reads the same config file the API key lives in, so everything is in one place. */
        fun load(): VoiceSettings {
            val properties = java.util.Properties().apply {
                val file = Platform.settingsFile
                if (file.isFile) file.inputStream().use { load(it) }
            }

            // Written by a person in a text file, so `~` has to mean what they meant by it
            val piper = properties.getProperty("voice.piper")?.let(Platform::path) ?: Platform.piper
            val model = properties.getProperty("voice.model")?.let(Platform::path)
                ?: File(Platform.voicesFolder, DEFAULT_MODEL)
            val speed = properties.getProperty("voice.speed")?.toDoubleOrNull() ?: 1.0
            val pitch = properties.getProperty("voice.pitch")?.toDoubleOrNull() ?: 1.0

            val found = model.takeIf { it.isFile }
            return VoiceSettings(
                piper = piper.takeIf { it.canExecute() && it.isFile },
                model = found,
                speed = speed,
                pitch = pitch.coerceIn(0.5, 2.0),
                missing = if (found == null) model else null,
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

    private val espeak: String? = Platform.which("espeak-ng", "espeak")
    private val audio = Audio()

    private var speaking: Process? = null

    /** Non-null when the last attempt to speak failed, with a reason worth showing. */
    @Volatile
    var lastError: String? = null
        private set

    /** A short description of how she is speaking, for the settings display. */
    val description: String = when {
        settings.usesPiper -> buildString {
            append("piper (")
            append(settings.model?.nameWithoutExtension)
            if (settings.pitch != 1.0) append(", tono ×%.2f".format(settings.pitch))
            append(")")
        }
        // Say which file is missing rather than just "robótica": that is the difference
        // between a voice nobody set up and a voice.model with a typo in it
        settings.missing != null && espeak != null ->
            "espeak-ng — no encuentro ${settings.missing.path}"

        espeak != null -> "espeak-ng (robótica)"
        settings.missing != null -> "sin voz — no encuentro ${settings.missing.path}"
        else -> "sin voz"
    }

    val available: Boolean get() = settings.usesPiper || espeak != null

    fun say(text: String) {
        stop()
        lastError = null
        // The bubble keeps the emoji; the speakers do not need them read out
        val spoken = spokenForm(text)
        try {
            when {
                settings.usesPiper -> speakWithPiper(spoken)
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
        audio.stop()
    }

    /**
     * Runs piper over [text] into [wav]. False when it did not produce anything.
     *
     * Piper is asked for audio as much longer as it is about to be made shorter: playing it
     * back faster is what raises the pitch, and stretching it first is what stops that also
     * making her talk faster.
     */
    private fun synthesise(text: String, wav: File): Boolean {
        val stretched = settings.speed * settings.pitch
        val synth = ProcessBuilder(
            settings.piper!!.absolutePath,
            "--model", settings.model!!.absolutePath,
            "--length_scale", "%.4f".format(stretched),
            "--output_file", wav.absolutePath,
        ).redirectErrorStream(true).start()

        synth.outputStream.use { it.write((text + "\n").toByteArray()) }
        val log = synth.inputStream.bufferedReader().readText()

        if (!synth.waitFor(30, TimeUnit.SECONDS) || synth.exitValue() != 0) {
            synth.destroyForcibly()
            lastError = "piper falló: " + log.trim().takeLast(120).ifBlank { "sin detalle" }
            return false
        }
        return true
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
        // Said before? Then it is already on disk, and the whole synthesis is skipped. Most of
        // what she says is one of a few dozen lines — every acknowledgement, every greeting,
        // every "¿sí?" when you call her — so this turns the common case from six hundred
        // milliseconds of piper into opening a file.
        cached(text)?.let { ready ->
            audio.play(ready)
            audio.lastError?.let { lastError = it }
            return
        }

        // The file name becomes the stream name, which is how AudioActivity tells her own voice
        // apart from "something else is playing"
        val wav = File.createTempFile("miku-voice", ".wav")

        if (!synthesise(text, wav)) {
            wav.delete()
            return
        }

        val audible = shiftPitch(wav)
        val kept = keep(text, audible)

        // Piper writes a WAV, and a WAV is the one thing every machine can play unaided
        audio.play(kept) { if (kept != wav) wav.delete() }
        audio.lastError?.let { lastError = it }
    }

    /**
     * Synthesises [lines] in the background without playing them.
     *
     * Her fixed lines are known before anyone says anything, so the first "¿sí?" of the session
     * need not be the slow one.
     */
    fun prewarm(lines: List<String>) {
        if (!settings.usesPiper) return
        Thread {
            tidy()
            lines.map(::spokenForm).filter { it.isNotBlank() }.forEach { line ->
                if (cached(line) != null) return@forEach
                runCatching {
                    val wav = File.createTempFile("miku-warm", ".wav")
                    try {
                        if (synthesise(line, wav)) keep(line, shiftPitch(wav))
                    } finally {
                        // keep() copies rather than moves, so without this every cold start
                        // left one temporary file per line behind — some fifty of them
                        wav.delete()
                    }
                }
            }
        }.apply { isDaemon = true; name = "miku-voice-warm"; priority = Thread.MIN_PRIORITY }
            .start()
    }

    /**
     * Keeps the recordings from growing for ever.
     *
     * Her fixed lines are a few dozen, but anything she is asked often enough ends up here too,
     * and nothing was ever removing it. The oldest go first: the point of the cache is the
     * lines she says constantly, and those are the ones that keep being touched.
     */
    private fun tidy() {
        runCatching {
            val kept = File(Platform.cache, "miku-avatar/voice")
                .listFiles { file -> file.extension == "wav" }
                ?.sortedByDescending { it.lastModified() }
                ?: return
            if (kept.size <= MAX_RECORDINGS) return
            kept.drop(MAX_RECORDINGS).forEach { it.delete() }
        }
    }

    /** The file this line was last spoken from, if it is still there. */
    private fun cached(text: String): File? =
        cacheFile(text).takeIf { it.isFile && it.length() > EMPTY_WAV }

    /** Files the finished audio under this line, and returns what to play. */
    private fun keep(text: String, wav: File): File = runCatching {
        val target = cacheFile(text)
        target.parentFile?.mkdirs()
        wav.copyTo(target, overwrite = true)
        target
    }.getOrDefault(wav)

    /**
     * Where a line lives on disk.
     *
     * The voice and pitch go into the name: change either and the old recordings are simply
     * never looked up again, rather than her speaking half a conversation in the previous
     * voice.
     */
    private fun cacheFile(text: String): File {
        val stamp = "$text|${settings.model?.name}|${settings.speed}|${settings.pitch}"
        val digest = java.security.MessageDigest.getInstance("SHA-1")
            .digest(stamp.toByteArray())
            .joinToString("") { "%02x".format(it) }
        return File(Platform.cache, "miku-avatar/voice/$digest.wav")
    }

    /**
     * Raises the pitch by rewriting four bytes of the WAV header.
     *
     * A WAV says in its own header how fast to play its samples. Telling it a higher number
     * plays them faster, which raises the pitch — and since piper was asked for a
     * correspondingly longer take, the line still lasts as long as it should.
     *
     * This used to be a whole ffmpeg process and a second temporary file per sentence, to do
     * arithmetic on a header. It is the same result for none of the cost, which matters when
     * every sentence pays it.
     */
    private fun shiftPitch(wav: File): File {
        if (settings.pitch == 1.0) return wav

        return runCatching {
            val bytes = wav.readBytes()
            // "RIFF....WAVEfmt " — the sample rate is four bytes into the format chunk's body
            require(bytes.size > 44 && String(bytes, 0, 4) == "RIFF") { "no es un WAV" }

            val rate = readLittleEndian(bytes, SAMPLE_RATE_AT)
            val channels = readLittleEndian(bytes, SAMPLE_RATE_AT - 2) and 0xFFFF
            val bits = readLittleEndian(bytes, SAMPLE_RATE_AT + 10) and 0xFFFF
            val raised = (rate * settings.pitch).toInt()

            writeLittleEndian(bytes, SAMPLE_RATE_AT, raised)
            // The byte rate has to agree with it or players compute the wrong duration
            writeLittleEndian(bytes, SAMPLE_RATE_AT + 4, raised * channels * (bits / 8))

            wav.writeBytes(bytes)
            wav
        }.getOrElse {
            // A header we do not recognise is not worth failing over: she speaks unshifted
            wav
        }
    }

    private fun speakWithEspeak(text: String): Process =
        ProcessBuilder(espeak!!, "-v", "es", "-s", "165", "-p", "70", text)
            .redirectErrorStream(true)
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .start()

    private companion object {
        /**
         * How many of her lines to keep. About fifty are fixed and the rest is whatever she
         * has been saying lately; at roughly forty kilobytes each this is some twenty
         * megabytes, which is a fair price for never waiting for piper twice.
         */
        const val MAX_RECORDINGS = 500

        /** Smaller than this and the file is a header with nothing behind it. */
        const val EMPTY_WAV = 128L

        /** Where the sample rate sits in a plain PCM WAV header. */
        const val SAMPLE_RATE_AT = 24

        fun readLittleEndian(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF) or
                ((bytes[at + 1].toInt() and 0xFF) shl 8) or
                ((bytes[at + 2].toInt() and 0xFF) shl 16) or
                ((bytes[at + 3].toInt() and 0xFF) shl 24)

        fun writeLittleEndian(bytes: ByteArray, at: Int, value: Int) {
            bytes[at] = (value and 0xFF).toByte()
            bytes[at + 1] = ((value shr 8) and 0xFF).toByte()
            bytes[at + 2] = ((value shr 16) and 0xFF).toByte()
            bytes[at + 3] = ((value shr 24) and 0xFF).toByte()
        }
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
