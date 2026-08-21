package com.yelbi.miku.desktop

import java.io.File
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel

/**
 * Lets a running avatar be driven from outside, so the compositor can bind keys to her.
 *
 * A Wayland compositor will not hand a global hotkey to an application, and hers is a
 * focusless window that never sees a key press anyway. The way round both is to let the
 * compositor do what it is good at — binding a key to a command — and have that command reach
 * the running instance through a socket.
 */
class Remote(private val onCommand: (String) -> Unit) {

    private var server: ServerSocketChannel? = null

    /**
     * Starts listening, clearing out a socket left behind by a crashed run.
     *
     * The check before deleting matters more than it looks. Deleting unconditionally is how a
     * second avatar used to unhook the first: the older one kept walking around the screen
     * with nothing able to reach it any more, so every key binding and every `--stop` went to
     * the newcomer and the original could only be killed by its process id. Two Mikus, one of
     * them unreachable, and no obvious reason why.
     */
    fun start() {
        val path = socketPath()
        if (path.exists() && !answers()) path.delete()
        path.parentFile?.mkdirs()

        val channel = ServerSocketChannel.open(StandardProtocolFamily.UNIX)
        channel.bind(UnixDomainSocketAddress.of(path.toPath()))
        server = channel

        Thread {
            val buffer = ByteBuffer.allocate(256)
            while (channel.isOpen) {
                val client = runCatching { channel.accept() }.getOrNull() ?: break
                client.use {
                    buffer.clear()
                    val read = runCatching { it.read(buffer) }.getOrDefault(-1)
                    if (read > 0) {
                        buffer.flip()
                        val command = Charsets.UTF_8.decode(buffer).toString().trim()
                        if (command.isNotEmpty()) onCommand(command)
                    }
                }
            }
        }.apply { isDaemon = true; name = "miku-remote" }.start()

        Runtime.getRuntime().addShutdownHook(Thread { stop() })
    }

    fun stop() {
        runCatching { server?.close() }
        runCatching { socketPath().delete() }
        server = null
    }

    companion object {
        /**
         * Whether an avatar is already listening — that is, whether this launch is a second
         * one. An empty command is enough: it is read, found blank, and ignored.
         */
        fun answers(): Boolean = send("")

        /** Sends [command] to a running avatar. Returns false when none is listening. */
        fun send(command: String): Boolean = runCatching {
            SocketChannel.open(StandardProtocolFamily.UNIX).use { channel ->
                channel.connect(UnixDomainSocketAddress.of(socketPath().toPath()))
                channel.write(ByteBuffer.wrap(command.toByteArray()))
            }
            true
        }.getOrDefault(false)

        /**
         * In the session's runtime directory where there is one, since that is cleaned up on
         * logout and is where per-session sockets belong. Windows has no such place, so the
         * socket goes with the rest of her data.
         *
         * Unix domain sockets themselves work on both: Windows has supported them since 10,
         * and the JDK since 16.
         */
        fun socketPath(): File {
            val runtime = System.getenv("XDG_RUNTIME_DIR")
            return when {
                !Platform.isWindows && !runtime.isNullOrBlank() && File(runtime).isDirectory ->
                    File(runtime, "miku-avatar.sock")

                else -> File(Platform.data, "miku-avatar/control.sock")
            }
        }
    }
}
