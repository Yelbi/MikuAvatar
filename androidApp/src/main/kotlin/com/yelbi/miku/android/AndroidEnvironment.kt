package com.yelbi.miku.android

import android.media.AudioManager
import com.yelbi.miku.core.Bounds
import com.yelbi.miku.core.Environment
import com.yelbi.miku.core.Point

/**
 * The world as the overlay sees it.
 *
 * A phone has no pointer hovering around, so [pointer] is only set while a finger is actually
 * down; the rest of the time it stays null and the avatar just gets on with her own thing.
 */
class AndroidEnvironment(
    override var screen: Bounds,
    override val spriteScale: Float,
    private val audio: AudioManager?,
) : Environment {
    override var pointer: Point? = null

    override val smallTalk: List<String> = SMALL_TALK

    /** Android already tracks this for us, so there is nothing to poll or cache. */
    override val otherAudioPlaying: Boolean
        get() = audio?.isMusicActive == true
}

/** The lines she comes out with on her own. */
val SMALL_TALK = listOf(
    "¡Hola!",
    "¿Qué estás haciendo?",
    "Hoy me apetece cantar.",
    "No mires tanto el móvil, ¿vale?",
    "¿Me estabas mirando?",
    "Miku, Miku, ¡oo-ee-oo!",
    "Esta pantalla es muy cómoda.",
    "¿Nos tomamos un descanso?",
)
