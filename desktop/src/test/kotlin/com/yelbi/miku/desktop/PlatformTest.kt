package com.yelbi.miku.desktop

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Paths as a person writes them in a config file.
 *
 * `voice.model=~/.local/share/miku-voices/…` is what the example config and the README both
 * tell you to write, and nothing under `java.io.File` has ever expanded a tilde: it pointed at
 * a directory literally called "~", failed the exists check, and dropped her to espeak without
 * a word. A voice going quietly robotic is not the kind of failure anyone goes looking for.
 */
class PlatformTest {

    private val home = File(System.getProperty("user.home"))

    @Test
    fun `a leading tilde means home`() {
        assertEquals(
            File(home, ".local/share/miku-voices/es_MX-claude-high.onnx"),
            Platform.path("~/.local/share/miku-voices/es_MX-claude-high.onnx"),
        )
    }

    @Test
    fun `a tilde on its own is home itself`() {
        assertEquals(home, Platform.path("~"))
    }

    @Test
    fun `an absolute path is left alone`() {
        assertEquals(File("/opt/voces/miku.onnx"), Platform.path("/opt/voces/miku.onnx"))
    }

    @Test
    fun `stray whitespace from the config file does not become part of the path`() {
        assertEquals(File(home, "voces/miku.onnx"), Platform.path("  ~/voces/miku.onnx  "))
    }

    /** Only at the front. A tilde in the middle of a name is part of the name. */
    @Test
    fun `a tilde anywhere else is just a character`() {
        assertEquals(File("/opt/copia~1/miku.onnx"), Platform.path("/opt/copia~1/miku.onnx"))
    }
}
