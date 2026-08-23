package com.yelbi.miku.desktop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalTime
import java.util.concurrent.TimeUnit

@Serializable
private data class ActiveWindow(
    @kotlinx.serialization.SerialName("class") val windowClass: String = "",
    val title: String = "",
)

/**
 * Gives her something to talk about that is actually happening.
 *
 * Generic small talk gives itself away quickly — the same eight lines in rotation read as a
 * list being shuffled. Noticing the hour and what is on screen costs almost nothing and is
 * the difference between an app that talks and someone who is in the room.
 *
 * Only the window class is looked at, never the title: the class says "a browser", the title
 * says which page, and she has no business reading that over anyone's shoulder.
 */
class Awareness(
    /** What she has noticed about the shape of your week. Null when nothing is being kept. */
    private val rhythms: Rhythms? = null,
    private val startedAt: Long = System.currentTimeMillis(),
    /** Injected so the hour can be tested without waiting for it. */
    private val clock: () -> LocalTime = { LocalTime.now() },
    private val now: () -> Long = { System.currentTimeMillis() },
) {

    private val hyprctl: String? = which("hyprctl")
    private val json = Json { ignoreUnknownKeys = true }

    /** The focused window's class, looked up on a thread of its own. */
    private val focused = Refreshed<String?>(null, CACHE_MILLIS, "active-window") { look() }

    /** Lines that fit the moment, to be mixed in with her usual ones. */
    fun remarks(): List<String> = buildList {
        addAll(forTheHour())
        forTheApp()?.let { addAll(it) }
        forHowLongYouHaveBeenAtIt()?.let { add(it) }
        // What she has worked out herself goes in twice: it is the only line in here that is
        // about this person rather than about people in general, and it should come up more
        rhythms?.remark(activeApp())?.let { add(it); add(it) }
    }

    /** Notes what has focus now, for the tally. Called on a timer. */
    fun watch() {
        activeApp()?.let { rhythms?.saw(it) }
    }

    internal fun forTheHour(): List<String> = when (clock().hour) {
        in 5..11 -> listOf(
            "Buenos días. ¿Has desayunado o vas directo al ordenador?",
            "Qué temprano. Yo aún estoy despertando.",
        )

        in 12..14 -> listOf("¿Ya has comido algo?", "Mediodía. Toca pausa, ¿no?")

        in 15..19 -> listOf("Buenas tardes. ¿Qué tal va el día?")

        in 20..23 -> listOf(
            "Se hace de noche. ¿Queda mucho?",
            "Buenas noches… bueno, todavía no.",
        )

        else -> listOf(
            "Es de madrugada. Deberías dormir, ¿sabes?",
            "¿Otra vez a estas horas? Que mañana te vas a arrepentir.",
        )
    }

    private fun forTheApp(): List<String>? = when (activeApp()?.lowercase()) {
        null -> null

        in setOf("code-oss", "code", "vscodium", "jetbrains-idea", "nvim", "kitty", "ghostty") ->
            listOf(
                "¿Otra vez picando código?",
                "Se te ve concentrado. No te molesto.",
                "¿Eso compila o solo lo estás mirando?",
            )

        in setOf("firefox", "librewolf", "brave-browser", "chromium", "zen") -> listOf(
            "¿Qué estás mirando?",
            "Cuidado, que un enlace lleva a otro y se te va la tarde.",
        )

        in setOf("com.github.th-ch.youtube-music", "spotify", "mpv", "vlc") -> listOf(
            "Buena elección de música.",
            "Oye, que cantar también sé yo, ¿eh?",
        )

        in setOf("thunar", "nautilus", "org.kde.dolphin") ->
            listOf("¿Buscando algo que perdiste?")

        else -> null
    }

    internal fun forHowLongYouHaveBeenAtIt(): String? {
        val hours = (now() - startedAt) / 3_600_000
        return when {
            hours >= 4 -> "Llevamos $hours horas aquí. Levántate un momento, anda."
            hours >= 2 -> "Ya van $hours horas. ¿Un descanso?"
            else -> null
        }
    }

    private fun activeApp(): String? = focused.current

    private fun look(): String? {
        val binary = hyprctl ?: return null
        return runCatching {
            val process = ProcessBuilder(binary, "activewindow", "-j")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(3, TimeUnit.SECONDS)
            json.decodeFromString(ActiveWindow.serializer(), output).windowClass.ifBlank { null }
        }.getOrNull()
    }

    private companion object {
        /** She only consults this between idle moments, so it can be a slow cache. */
        const val CACHE_MILLIS = 10_000L

        fun which(binary: String): String? =
            System.getenv("PATH")?.split(':')
                ?.map { File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}
