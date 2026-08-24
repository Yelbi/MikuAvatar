package com.yelbi.miku.android

import android.content.Context
import com.yelbi.miku.brain.Keepsake
import com.yelbi.miku.brain.MikuBrain
import java.io.File

/**
 * Her brain and her memory, once per process.
 *
 * There used to be two. The chat screen built one with her memory loaded and wrote it back
 * after every turn; the overlay built a second one with no memory at all and never saved it.
 * Both are the same person from the outside, so tapping her and talking was a conversation
 * she forgot the moment the service died — and one that knew nothing of what you had typed
 * five minutes earlier on the same phone.
 *
 * They are in the same process, so one instance is all it takes. It also settles who owns
 * `memory.json`: two brains writing the same file would have taken turns overwriting each
 * other the moment the overlay started saving too.
 */
object Mind {

    private var brain: MikuBrain? = null
    private var keepsake: Keepsake? = null

    /** Whether the config has been looked at yet. A missing key is an answer, not a retry. */
    private var looked = false

    /**
     * Why there is no brain, when the reason is worth showing.
     *
     * Null both when there is one and when there is simply no API key — that second case has
     * its own wording, and is not a fault.
     */
    var problem: String? = null
        private set

    /** Her brain, or null when no API key has been set up anywhere. */
    @Synchronized
    fun of(context: Context): MikuBrain? {
        if (looked) return brain
        looked = true

        val app = context.applicationContext
        val store = Keepsake(File(app.filesDir, "memory.json"))
        keepsake = store

        // Never let a brain that will not start take the whole app with it: without one she
        // still shows up on screen and walks around, which is most of the point of her.
        brain = runCatching {
            AndroidBrainConfig.load(app)?.let { MikuBrain(it, store.load()) }
        }.onFailure { problem = "No pude preparar su cerebro: ${it.message}" }.getOrNull()

        return brain
    }

    /** Writes down what she knows. Safe to call when there is no brain to write. */
    @Synchronized
    fun save() {
        val thinking = brain ?: return
        keepsake?.save(thinking.keepsake())
    }
}
