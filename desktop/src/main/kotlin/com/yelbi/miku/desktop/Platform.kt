package com.yelbi.miku.desktop

import java.io.File

/**
 * The handful of things that differ between the machines she lives on.
 *
 * Most of her does not care what operating system it is running on: the engine, the brain, her
 * memory and the drawing are all the same. What differs is where files belong and which of the
 * things she talks to actually exist — and where one does not, she is expected to carry on
 * without it rather than fail.
 */
object Platform {

    val isWindows: Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", true)

    private val home: File get() = File(System.getProperty("user.home"))

    /** Where her settings live: `%APPDATA%\Miku` on Windows, `~/.config/miku-avatar` elsewhere. */
    val config: File
        get() = if (isWindows) {
            File(System.getenv("APPDATA") ?: File(home, "AppData/Roaming").path, "Miku")
        } else {
            File(home, ".config/miku-avatar")
        }

    /** Where her memory, voices and songs live. */
    val data: File
        get() = if (isWindows) {
            File(System.getenv("LOCALAPPDATA") ?: File(home, "AppData/Local").path, "Miku")
        } else {
            File(home, ".local/share")
        }

    /**
     * Where things live that are worth keeping but not worth backing up.
     *
     * Her recorded lines go here: losing them costs a few hundred milliseconds the next time
     * she says each one, and nothing else.
     */
    val cache: File
        get() = if (isWindows) {
            File(System.getenv("LOCALAPPDATA") ?: File(home, "AppData/Local").path, "Miku/cache")
        } else {
            System.getenv("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: File(home, ".cache")
        }

    val settingsFile: File get() = File(config, "config.properties")

    val memoryFile: File get() = File(dataDir("miku-avatar"), "memory.json")

    val songsFolder: File get() = dataDir("miku-songs")

    val voicesFolder: File get() = dataDir("miku-voices")

    /** Where piper is expected to be, if it has been installed. */
    val piper: File
        get() = if (isWindows) {
            File(data, "piper/piper.exe")
        } else {
            File(home, ".local/opt/piper/piper")
        }

    /** The Python that carries faster-whisper, if the microphone has been set up. */
    val listener: File
        get() = if (isWindows) {
            File(data, "stt/Scripts/python.exe")
        } else {
            File(home, ".local/opt/miku-stt/bin/python")
        }

    /**
     * Names are kept the same on both so a folder copied across still works; on Windows they
     * simply live under one Miku directory instead of scattered through the home directory.
     */
    private fun dataDir(name: String): File =
        if (isWindows) File(data, name.removePrefix("miku-")) else File(data, name)

    /**
     * A path as someone would write it in a config file, as a real [File].
     *
     * `~` is the shell's, not the filesystem's: nothing below `java.io.File` has ever expanded
     * it. A `voice.model=~/.local/share/…` therefore pointed at a directory literally called
     * "~", failed the `isFile` check, and dropped her back to espeak without a word about it —
     * which is exactly what the example config and the README told everyone to write.
     */
    fun path(written: String): File {
        val trimmed = written.trim()
        return when {
            trimmed == "~" -> home
            trimmed.startsWith("~/") || trimmed.startsWith("~\\") ->
                File(home, trimmed.substring(2))

            else -> File(trimmed)
        }
    }

    /** The first of [names] found on the PATH, or null. Windows executables get their suffix. */
    fun which(vararg names: String): String? {
        val suffixes = if (isWindows) listOf(".exe", ".bat", ".cmd", "") else listOf("")
        val path = System.getenv("PATH")?.split(File.pathSeparator).orEmpty()

        for (name in names) {
            for (directory in path) {
                for (suffix in suffixes) {
                    val candidate = File(directory, name + suffix)
                    if (candidate.canExecute() && candidate.isFile) return candidate.absolutePath
                }
            }
        }
        return null
    }
}
