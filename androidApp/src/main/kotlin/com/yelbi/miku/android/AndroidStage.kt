package com.yelbi.miku.android

import android.content.Context
import android.media.MediaPlayer
import com.yelbi.miku.brain.Songbook
import java.io.File

/**
 * Plays her songs on the phone.
 *
 * Android has [MediaPlayer] built in, so unlike the desktop there is no external player to
 * find and no sample format to get wrong. It also reports its own position, which means the
 * lyrics follow the music rather than a stopwatch started alongside it.
 *
 * Tempo is not measured here. The desktop works it out by decoding the whole track, which is
 * not a reasonable thing to do to a phone battery, so her singing runs at its default pace.
 */
class AndroidStage(private val context: Context) {

    /** Where the user drops tracks. Reachable over adb, and by any file manager. */
    val songs: File = songsFolder(context)

    val songbook = Songbook(songs)

    private var player: MediaPlayer? = null

    val isPlaying: Boolean get() = player?.isPlaying == true

    /** Seconds into the current track, straight from the player. */
    val elapsed: Double
        get() = player?.let { runCatching { it.currentPosition / 1000.0 }.getOrDefault(0.0) } ?: 0.0

    /** Starts [track]. Returns false when it could not be opened. */
    fun play(track: File, onFinished: () -> Unit): Boolean {
        stop()
        return runCatching {
            MediaPlayer().apply {
                setDataSource(track.absolutePath)
                setOnCompletionListener {
                    if (player === this) {
                        player = null
                        onFinished()
                    }
                }
                setOnErrorListener { _, _, _ ->
                    player = null
                    onFinished()
                    true
                }
                prepare()
                start()
                player = this
            }
            true
        }.getOrDefault(false)
    }

    fun stop() {
        player?.let {
            runCatching { if (it.isPlaying) it.stop() }
            runCatching { it.release() }
        }
        player = null
    }

    companion object {
        /** Where her tracks live on the phone, whether or not the overlay is running. */
        fun songsFolder(context: Context): File =
            File(context.getExternalFilesDir(null), "songs").apply { mkdirs() }
    }
}
