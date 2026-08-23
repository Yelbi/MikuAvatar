package com.yelbi.miku.brain

/**
 * Turns a written line into something worth reading aloud.
 *
 * Emoji belong in the speech bubble, not in the audio: a synthesiser either names them out loud
 * ("cara sonriente") or stumbles over them, and both ruin the sentence. The same goes for the
 * markdown she is asked not to use but occasionally produces anyway.
 */
fun spokenForm(text: String): String {
    // A fenced block read out loud is a minute of punctuation. She is told not to write
    // markdown, but "told not to" and "will not" are different things.
    val prose = text.replace(CODE_FENCE, " un trozo de código ")

    val stripped = buildString(prose.length) {
        var index = 0
        while (index < prose.length) {
            val codePoint = prose.codePointAt(index)
            val width = Character.charCount(codePoint)
            if (!isDecoration(codePoint)) {
                appendCodePoint(codePoint)
            }
            index += width
        }
    }

    return stripped
        .replace(MARKDOWN, " ")
        .replace(REPEATED_SPACE, " ")
        .trim()
        // Left with nothing but decoration, say the decoration rather than an empty string
        .ifBlank { text.trim() }
        // Nothing she says belongs in a bubble at this length anyway, and piper charges by
        // the character
        .take(MAX_SPOKEN)
}

/** A fenced code block, however badly closed. */
private val CODE_FENCE = Regex("""```[\s\S]*?(```|$)""")

/** As much as is worth saying out loud in one go. */
private const val MAX_SPOKEN = 600

/** Pictographs, symbols, flags and the joiners and modifiers that glue them together. */
private fun isDecoration(codePoint: Int): Boolean = when (codePoint) {
    0x200D, 0xFE0F, 0xFE0E -> true                      // zero-width joiner, variation selectors
    else -> when (codePoint) {
        in 0x1F000..0x1FAFF -> true                     // emoji blocks
        in 0x2600..0x27BF -> true                       // misc symbols and dingbats
        in 0x2190..0x21FF -> true                       // arrows
        in 0x2B00..0x2BFF -> true                       // more symbols
        in 0x1F1E6..0x1F1FF -> true                     // regional indicators (flags)
        in 0xE0020..0xE007F -> true                     // tag characters
        else -> false
    }
}

private val MARKDOWN = Regex("""[*_`#>]+""")
private val REPEATED_SPACE = Regex("""\s{2,}""")
