package com.yelbi.miku.brain

import java.io.File
import java.util.Properties

/**
 * Finds the Ollama credentials without ever putting them in the repository.
 *
 * The environment wins so a shell can override for a one-off, then a properties file under the
 * user's config directory. Both are outside version control by construction.
 */
object BrainConfigLoader {

    /**
     * `~/.config/miku-avatar/config.properties`, or the Android equivalent the caller passes in.
     * Deliberately not `~/.config/miku`, which on this machine belongs to a different project.
     */
    fun defaultFile(home: String = System.getProperty("user.home")): File =
        File(home, ".config/miku-avatar/config.properties")

    /**
     * Returns a usable config, or null when no key has been provided anywhere. A null result is
     * not an error: it just means she has no brain wired up yet and should say so.
     */
    fun load(file: File = defaultFile()): BrainConfig? {
        val fromFile = Properties().apply {
            if (file.isFile) file.inputStream().use { load(it) }
        }

        val key = System.getenv("OLLAMA_API_KEY")?.trim()
            ?: fromFile.getProperty("ollama.apiKey")?.trim()

        if (key.isNullOrEmpty()) return null

        val model = System.getenv("OLLAMA_MODEL")?.trim()
            ?: fromFile.getProperty("ollama.model")?.trim()
            ?: BrainConfig.DEFAULT_MODEL

        return BrainConfig(apiKey = key, model = model)
    }
}
