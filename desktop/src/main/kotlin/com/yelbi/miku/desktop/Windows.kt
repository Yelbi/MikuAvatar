package com.yelbi.miku.desktop

import com.yelbi.miku.core.Ledge
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.TimeUnit

@Serializable
private data class HyprWindow(
    val at: List<Int> = emptyList(),
    val size: List<Int> = emptyList(),
    val mapped: Boolean = false,
    val hidden: Boolean = false,
    val workspace: HyprWorkspace = HyprWorkspace(),
    val monitor: Int = 0,
    @kotlinx.serialization.SerialName("class") val windowClass: String = "",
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
class WindowLedges(private val cacheMillis: Long = 700) {

    private val hyprctl: String? = which("hyprctl")
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var cached: List<Ledge> = emptyList()

    @Volatile
    private var lastLook = 0L

    val ledges: List<Ledge>
        get() {
            val now = System.currentTimeMillis()
            if (now - lastLook < cacheMillis) return cached
            lastLook = now
            cached = look()
            return cached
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
