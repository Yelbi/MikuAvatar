package com.yelbi.miku.desktop

import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel

/** Something that happened on the desktop around her. */
sealed interface Desktop {

    /** A window appeared. */
    data class WindowOpened(val address: String, val windowClass: String) : Desktop

    /** A window went away. */
    data class WindowClosed(val address: String) : Desktop

    /** The focus moved to a window of this class. */
    data class FocusChanged(val windowClass: String) : Desktop

    /** The user went to another workspace. */
    data class WorkspaceChanged(val name: String) : Desktop

    /** Something went fullscreen, or came back out of it. */
    data class Fullscreen(val on: Boolean) : Desktop

    /** Windows moved or resized: whatever was known about their edges is now stale. */
    data object LayoutChanged : Desktop
}

/**
 * Listens to what the compositor is doing.
 *
 * She used to learn about the desktop by asking: `hyprctl clients` every seven hundred
 * milliseconds, for ever, to find the top edges of windows. That is a subprocess roughly one
 * and a half times a second to answer a question whose answer usually has not changed, and it
 * could only ever tell her where things *are* — never that something just happened.
 *
 * Hyprland publishes an event stream. Reading it costs nothing while the desktop is still,
 * says exactly when a window opened or the workspace changed, and turns her from a character
 * walking on an invisible floor into one that reacts to yours.
 *
 * Anything but Hyprland simply gets no events, and everything else still works.
 */
class HyprEvents(private val onEvent: (Desktop) -> Unit) {

    @Volatile
    private var running = false

    private var reader: Thread? = null

    /** Whether the compositor is one we can listen to at all. */
    val available: Boolean get() = socketPath() != null

    fun start() {
        if (running || !available) return
        running = true
        reader = Thread(::listen).apply { isDaemon = true; name = "miku-hypr" }.also { it.start() }
    }

    fun stop() {
        running = false
        reader?.interrupt()
        reader = null
    }

    private fun listen() {
        var backoff = FIRST_RETRY_MS
        while (running) {
            val path = socketPath()
            if (path == null) {
                sleep(backoff)
                continue
            }

            val ok = runCatching { readFrom(path) }.isSuccess
            if (!running) return

            // A compositor restart takes the socket with it, so this reconnects rather than
            // giving up: she would otherwise be deaf for the rest of the session
            backoff = if (ok) FIRST_RETRY_MS else (backoff * 2).coerceAtMost(MAX_RETRY_MS)
            sleep(backoff)
        }
    }

    private fun readFrom(path: File) {
        SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
            channel.connect(UnixDomainSocketAddress.of(path.toPath()))

            val buffer = ByteBuffer.allocate(8192)
            val pending = StringBuilder()

            while (running) {
                buffer.clear()
                if (channel.read(buffer) <= 0) return
                buffer.flip()
                pending.append(Charsets.UTF_8.decode(buffer))

                // Events arrive as whole lines, but a read can land mid-line
                while (true) {
                    val end = pending.indexOf("\n")
                    if (end < 0) break
                    val line = pending.substring(0, end)
                    pending.delete(0, end + 1)
                    parse(line)?.let { runCatching { onEvent(it) } }
                }
            }
        }
    }

    /** One line of the stream, which is always `name>>argument,argument`. */
    private fun parse(line: String): Desktop? {
        val split = line.indexOf(">>")
        if (split < 0) return null
        val name = line.substring(0, split)
        val body = line.substring(split + 2)
        val parts = body.split(",")

        return when (name) {
            "openwindow" ->
                // address,workspace,class,title — the title is hers to keep, so it is dropped
                Desktop.WindowOpened(parts.getOrElse(0) { "" }, parts.getOrElse(2) { "" })

            "closewindow" -> Desktop.WindowClosed(body)

            "activewindow" -> Desktop.FocusChanged(parts.getOrElse(0) { "" })

            "workspace" -> Desktop.WorkspaceChanged(body)

            "fullscreen" -> Desktop.Fullscreen(body.trim() == "1")

            "movewindow", "resizewindow", "changefloatingmode", "monitoradded",
            "monitorremoved", "openlayer", "closelayer",
            -> Desktop.LayoutChanged

            else -> null
        }
    }

    private fun sleep(millis: Long) = runCatching { Thread.sleep(millis) }

    private companion object {
        const val FIRST_RETRY_MS = 500L
        const val MAX_RETRY_MS = 30_000L

        /**
         * The event socket of the running compositor.
         *
         * The instance signature is normally in the environment, but an app launched from a
         * desktop file or a service may not have inherited it, so the directory is searched
         * as a fallback rather than the feature simply not working.
         */
        fun socketPath(): File? {
            val runtime = System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotBlank() }
                ?: return null
            val root = File(runtime, "hypr").takeIf { it.isDirectory } ?: return null

            System.getenv("HYPRLAND_INSTANCE_SIGNATURE")?.takeIf { it.isNotBlank() }?.let {
                val named = File(root, "$it/.socket2.sock")
                if (named.exists()) return named
            }

            return root.listFiles()
                ?.mapNotNull { File(it, ".socket2.sock").takeIf(File::exists) }
                ?.maxByOrNull { it.lastModified() }
        }
    }
}
