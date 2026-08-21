package com.yelbi.miku.brain

/**
 * Recognises being asked to settle down or to keep quiet.
 *
 * Matched in the app rather than left to the model for the same reason as asking for a song:
 * it has to change what she *does*. A model that merely replied "vale, me callo" and then
 * carried on chattering would be worse than not offering it.
 */
object QuietRequest {

    private val SETTLE = Regex(
        """\b(si[ée]ntate|qu[ée]date\s+(quieta|ah[íi]|aqu[íi])|no\s+te\s+muevas|""" +
            """deja\s+de\s+(moverte|andar|caminar)|est[áa]te\s+quieta)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val ROAM = Regex(
        """\b(ya\s+)?puedes\s+(moverte|andar|caminar)\b|\bmu[ée]vete\b|""" +
            """\bcamina\s+(otra\s+vez|de\s+nuevo)\b|\blev[áa]ntate\b""",
        RegexOption.IGNORE_CASE,
    )

    private val HUSH = Regex(
        """\bno\s+(me\s+)?(hables|interrumpas|molestes)\b""" +
            """|\bd[ée]jame\s+(en\s+paz|tranquilo|trabajar|concentrarme)\b""" +
            """|\bc[áa]llate\b|\bsilencio\b|\bestate\s+callada\b""",
        RegexOption.IGNORE_CASE,
    )

    private val SPEAK = Regex(
        """\b(ya\s+)?puedes\s+hablar\b|\bvuelve\s+a\s+hablar(me)?\b|\bh[áa]blame\b""",
        RegexOption.IGNORE_CASE,
    )

    /** How long she was asked to keep quiet, in seconds, if a duration was given. */
    private val FOR_A_WHILE = Regex(
        """\b(\d{1,3})\s*(min(uto)?s?|h(ora)?s?)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun isSettling(text: String): Boolean = SETTLE.containsMatchIn(text)

    fun isRoaming(text: String): Boolean = ROAM.containsMatchIn(text)

    fun isHushing(text: String): Boolean = HUSH.containsMatchIn(text)

    fun isSpeakingAgain(text: String): Boolean = SPEAK.containsMatchIn(text)

    /**
     * The number of seconds asked for, or null when no time was mentioned — which means
     * until she is told otherwise.
     */
    fun durationSeconds(text: String): Int? {
        val match = FOR_A_WHILE.find(text) ?: return null
        val amount = match.groupValues[1].toIntOrNull() ?: return null
        val hours = match.groupValues[2].lowercase().startsWith("h")
        return if (hours) amount * 3600 else amount * 60
    }
}
