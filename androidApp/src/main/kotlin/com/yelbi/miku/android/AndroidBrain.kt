package com.yelbi.miku.android

import android.content.Context
import com.yelbi.miku.brain.BrainConfig
import java.io.File
import java.util.Properties

/**
 * Finds the Ollama credentials on a phone, where there is no `~/.config`.
 *
 * Two sources, in order: whatever was typed into the app, then a `config.properties` dropped
 * into the app's external files directory — which is what `adb push` can reach, so a key can be
 * set up from a laptop without typing it on a touchscreen.
 */
object AndroidBrainConfig {

    private const val PREFERENCES = "miku"
    private const val KEY = "ollama.apiKey"
    private const val MODEL = "ollama.model"

    fun configFile(context: Context): File =
        File(context.getExternalFilesDir(null), "config.properties")

    fun load(context: Context): BrainConfig? {
        val preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)

        val fromFile = Properties().apply {
            val file = configFile(context)
            if (file.isFile) file.inputStream().use { load(it) }
        }

        val stored = preferences.getString(KEY, null)?.trim()?.ifEmpty { null }
        val dropped = fromFile.getProperty(KEY)?.trim()?.ifEmpty { null }

        // A key set up over adb is copied into the app's own settings the first time it is
        // read: the external files directory is cleared by some reinstalls, and losing the
        // key silently would look like her brain breaking for no reason.
        if (stored == null && dropped != null) saveKey(context, dropped)

        val key = stored ?: dropped ?: return null

        val model = preferences.getString(MODEL, null)?.trim()?.ifEmpty { null }
            ?: fromFile.getProperty(MODEL)?.trim()?.ifEmpty { null }
            ?: BrainConfig.DEFAULT_MODEL

        return BrainConfig(apiKey = key, model = model)
    }

    /**
     * How her voice is tuned on this phone, from the same config file as the API key.
     *
     * Android's own text-to-speech is a different engine from piper, so it will never sound
     * identical to the desktop — but pitch and speed are the two knobs that carry most of
     * "who is speaking", and matching them gets it close.
     */
    fun voice(context: Context): Pair<Float, Float> {
        val fromFile = Properties().apply {
            val file = configFile(context)
            if (file.isFile) file.inputStream().use { load(it) }
        }
        val pitch = fromFile.getProperty("voice.pitch")?.toFloatOrNull() ?: 1.15f
        val speed = fromFile.getProperty("voice.speed")?.toFloatOrNull() ?: 1.0f
        return pitch.coerceIn(0.5f, 2.0f) to speed.coerceIn(0.5f, 2.0f)
    }

    fun saveKey(context: Context, key: String) {
        context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY, key.trim())
            .apply()
    }
}
