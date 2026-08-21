package com.yelbi.miku.brain

import kotlin.test.Test
import kotlin.test.assertNotNull

/**
 * Every order whose last word carries an accent.
 *
 * Java's `\b` is not Unicode-aware: it sits between a word character and a non-word one, and
 * "í" counts as neither. So a pattern ending in an accented letter never matches anything,
 * silently — the regex compiles, the tests that use unaccented phrasings pass, and the feature
 * is simply dead for half the ways people write. Worth a test of its own.
 */
class AccentAuditTest {

    @Test
    fun `orders ending in an accented letter are still recognised`() {
        listOf(
            "quédate ahí",
            "quédate aquí",
            "ven aquí",
            "vente aquí",
            "ya terminé",
            "ya está",
            "no te he oído",
            "cántame algo",
            "siéntate",
            "acércate",
            "levántate",
            "muévete",
            "repítelo",
            "cállate",
            "déjame en paz",
            "¿qué canciones tienes?",
            "para de cantar ya",
        ).forEach { assertNotNull(Intent.parse(it), "patrón muerto para: $it") }
    }
}
