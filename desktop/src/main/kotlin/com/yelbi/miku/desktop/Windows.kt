package com.yelbi.miku.desktop

import com.yelbi.miku.core.Ledge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit

/** A rectangle on screen. */
data class Area(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    fun holds(x: Float, y: Float): Boolean =
        x >= left && x <= right && y >= top && y <= bottom

    /** How far to step, and which way, to be clear of this. Zero when already clear. */
    fun escapeFrom(x: Float): Float = when {
        x < left || x > right -> 0f
        x - left < right - x -> left - x - MARGIN
        else -> right - x + MARGIN
    }

    private companion object {
        /** Clear of the edge rather than exactly on it. */
        const val MARGIN = 24f
    }
}

@Serializable
private data class HyprWindow(
    val at: List<Int> = emptyList(),
    val size: List<Int> = emptyList(),
    val mapped: Boolean = false,
    val hidden: Boolean = false,
    val workspace: HyprWorkspace = HyprWorkspace(),
    val monitor: Int = 0,
    @kotlinx.serialization.SerialName("class") val windowClass: String = "",
    /** 0 when it is a normal window; anything above that is some kind of fullscreen. */
    val fullscreen: Int = 0,
)

@Serializable
private data class HyprWorkspace(val id: Int = 0)

@Serializable
private data class HyprMonitor(val activeWorkspace: HyprWorkspace = HyprWorkspace())

/**
 * The top edges of the user's windows, so she has somewhere to be put down.
 *
 * Asked of Hyprland rather than of X11: on Wayland an application cannot see other windows'
 * geometry, and the compositor is the only thing that can answer. A machine running something
 * else simply reports no ledges, and she keeps to the floor.
 *
 * The answer is cached briefly — this is consulted every tick, and a subprocess twenty-five
 * times a second would be indefensible.
 */
class WindowLedges(cacheMillis: Long = 700) {

    /**
     * The window edges, worked out on a thread of its own.
     *
     * Read from the clock that draws her, so it must never be the thing that runs `hyprctl`:
     * a compositor that takes a moment to answer would be a moment of frozen avatar.
     */
    private val looked = Refreshed(emptyList<Ledge>(), cacheMillis, "ledges") { look() }

    /**
     * Asks for a fresh look now.
     *
     * Called when the compositor says something moved, which is the whole reason the interval
     * can be long: it used to expire on a timer because nothing else would ever tell it.
     */
    fun invalidate() = looked.refresh()

    /** Where the focused window is, or null when nothing is focused or it cannot be asked. */
    fun focusedArea(): Area? {
        val binary = hyprctl ?: return null
        return runCatching {
            val process = ProcessBuilder(binary, "activewindow", "-j")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(3, TimeUnit.SECONDS)

            val window = json.decodeFromString(HyprWindow.serializer(), output)
            if (window.at.size != 2 || window.size.size != 2) return null
            // Her own window is not somewhere to get out of
            if (window.windowClass.contains("miku", ignoreCase = true)) return null
            Area(window.at[0], window.at[1], window.at[0] + window.size[0],
                 window.at[1] + window.size[1])
        }.getOrNull()
    }

    private val hyprctl: String? = which("hyprctl")
    private val json = Json { ignoreUnknownKeys = true }

    val ledges: List<Ledge> get() = looked.current

    /**
     * Whether anything on the visible workspaces is fullscreen.
     *
     * Asked directly because the compositor announces going fullscreen but not always coming
     * out of it: close the window instead of leaving fullscreen and no event is sent at all.
     */
    fun somethingFullscreen(): Boolean {
        val binary = hyprctl ?: return false
        return runCatching {
            val visible = activeWorkspaces(binary)
            val process = ProcessBuilder(binary, "clients", "-j")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(3, TimeUnit.SECONDS)

            json.decodeFromString<List<HyprWindow>>(output)
                .any { it.mapped && !it.hidden && it.workspace.id in visible && it.fullscreen > 0 }
        }.getOrDefault(false)
    }

    private fun look(): List<Ledge> {
        val binary = hyprctl ?: return emptyList()
        return runCatching {
            val visible = activeWorkspaces(binary)

            val process = ProcessBuilder(binary, "clients", "-j")
                .redirectError(ProcessBuilder.Redirect.DISCARD)
                .start()
            val output = process.inputStream.bufferedReader().readText()
            process.waitFor(3, TimeUnit.SECONDS)

            json.decodeFromString<List<HyprWindow>>(output)
                .asSequence()
                .filter { it.mapped && !it.hidden }
                .filter { it.workspace.id in visible }
                // Her own windows are not somewhere to stand
                .filterNot { it.windowClass.contains("miku", ignoreCase = true) }
                .filter { it.size.size == 2 && it.at.size == 2 }
                .filter { it.size[0] >= MIN_WIDTH }
                .map { Ledge(left = it.at[0], right = it.at[0] + it.size[0], y = it.at[1]) }
                .toList()
        }.getOrDefault(emptyList())
    }

    /** Only windows on a workspace actually being displayed are somewhere she can sit. */
    private fun activeWorkspaces(binary: String): Set<Int> = runCatching {
        val process = ProcessBuilder(binary, "monitors", "-j")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        val output = process.inputStream.bufferedReader().readText()
        process.waitFor(3, TimeUnit.SECONDS)
        json.decodeFromString<List<HyprMonitor>>(output).map { it.activeWorkspace.id }.toSet()
    }.getOrDefault(emptySet())

    private companion object {
        /** A sliver of a window is not a ledge worth aiming at. */
        const val MIN_WIDTH = 120

        fun which(binary: String): String? =
            System.getenv("PATH")?.split(':')
                ?.map { File(it, binary) }
                ?.firstOrNull { it.canExecute() }
                ?.absolutePath
    }
}
