package com.yelbi.miku.brain

/**
 * Something she has been asked to *do* rather than to answer.
 *
 * These are matched in the app instead of being left to the model because they have to change
 * what the app does — start audio, stop walking, hold her tongue — and a model that merely
 * replied "vale, me callo" and then carried on chattering would be worse than not offering it.
 *
 * There are two ways one of these arrives, and both matter. A short list of regexes catches the
 * obvious phrasings without a round trip, so "cállate" is instant. Everything else reaches her
 * brain, and her brain can ask for the same actions by tagging its reply — which is what makes
 * an indirect request like "me estás distrayendo un montón" work at all. No list of patterns
 * was ever going to cover the way people actually ask for things.
 */
sealed interface Intent {

    /** Sing: a particular song when one was named, otherwise whatever she fancies. */
    data class Sing(val title: String? = null) : Intent

    /** Stop the song. */
    data object StopSinging : Intent

    /** Skip whatever is playing and move on to the next track. */
    data object NextSong : Intent

    /** Say what she has in her repertoire. */
    data object ListSongs : Intent

    /** Sit down and stay put. */
    data object Settle : Intent

    /** Wander the screen again. */
    data object Roam : Intent

    /** Stop starting conversations, for [seconds] or until told otherwise. */
    data class Hush(val seconds: Int? = null) : Intent

    /** Chatter again. */
    data object Speak : Intent

    /** Come over to the pointer. */
    data object ComeHere : Intent

    /** A little celebration on the spot. */
    data object Dance : Intent

    /** Say the last thing again — for when it was missed rather than not heard. */
    data object Repeat : Intent

    /**
     * Keep something about this person for good.
     *
     * Asked for by her rather than by you. "Recuerda que..." was always handled, but almost
     * nothing anyone actually says about themselves is phrased as an instruction — people
     * mention that they hate mornings, they do not file it.
     */
    data class Keep(val note: String, val lasting: Boolean = true) : Intent

    companion object {

        // ------------------------------------------------------------ the fast path

        /**
         * Stopping, aimed unmistakably at the music.
         *
         * Worth its own pattern because it means the same thing whether or not she happens to
         * be singing: over silence it earns a puzzled "si es que no estaba cantando".
         */
        private val STOP_MUSIC = Regex(
            """\b(para|deja|d[ée]jalo|quita|apaga|corta)\b[^.!?]{0,25}""" +
                """\b(cantar|cantes|canci[óo]n|m[úu]sica|tema)\b""" +
                """|\bya\s+no\s+cantes\b|\bno\s+cantes\s+m[áa]s\b""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * A bare order to stop, with nothing saying what.
         *
         * What it means depends entirely on what she is doing. Shouted over a song it means
         * stop the song; said into the quiet it means stop talking. Same words, and getting
         * the two the wrong way round is infuriating in both directions.
         */
        private val STOP_ANYTHING = Regex(
            """\b(basta|stop|det[ée]n(te|lo|la)?)\b|\bya\s+est[áa](?!\w)""" +
                """|\bc[áa]llate\b|\bsilencio\b""",
            RegexOption.IGNORE_CASE,
        )

        private val NEXT_SONG = Regex(
            """\b(siguiente|otra|pr[óo]xima|cambia\s+de)\b[^.!?]{0,20}\b(canci[óo]n|tema)\b""" +
                """|\b(salta|s[áa]ltate|pasa)\b[^.!?]{0,20}\b(canci[óo]n|tema|esta|esa)\b""" +
                """|\bponme\s+otra\b|\bsiguiente\b\s*$|\bnext\b""",
            RegexOption.IGNORE_CASE,
        )

        private val LIST_SONGS = Regex(
            """\bqu[ée]\s+(canciones|temas|m[úu]sica)\b""" +
                """|\b(canciones|temas)\s+(tienes|hay|conoces|te\s+sabes)\b""" +
                """|\bqu[ée]\s+(te\s+)?sabes\s+cantar\b|\btu\s+repertorio\b""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Asking for a song.
         *
         * "Pon" earns its place here: putting music on is how most people ask, and it is not a
         * word that turns up much otherwise. It still has to be aimed at something musical.
         */
        private val SING = Regex(
            """\bc[áa]nt(a|as|es|ame|anos|ala|alo|ar|arme|arnos)\b""" +
                """|\bcanci[óo]n(es)?\b|\bcantas\s+algo\b""" +
                """|\bpon(me|nos)?\b[^.!?]{0,20}\b(canci[óo]n|m[úu]sica|tema)\b""" +
                """|\bun\s+concierto\b""",
            RegexOption.IGNORE_CASE,
        )

        private val SETTLE = Regex(
            """\b(si[ée]ntate|no\s+te\s+muevas|est[áa]te\s+quieta|quieta|descansa)\b""" +
                """|\bdeja\s+de\s+(moverte|andar|caminar|dar\s+vueltas)\b""" +
                // Split out because these end in an accent, and a trailing \b after one
                // never matches — see AccentAuditTest
                """|\bqu[ée]date\s+(quieta\b|ah[íi](?!\w)|aqu[íi](?!\w))""",
            RegexOption.IGNORE_CASE,
        )

        private val ROAM = Regex(
            """\b(ya\s+)?puedes\s+(moverte|andar|caminar)\b|\bmu[ée]vete\b""" +
                """|\bcamina\s+(otra\s+vez|de\s+nuevo)\b|\blev[áa]ntate\b""" +
                """|\bya\s+puedes\s+pasear\b|\bsu[ée]ltate\b""",
            RegexOption.IGNORE_CASE,
        )

        private val HUSH = Regex(
            """\bno\s+(me\s+)?(hables|interrumpas|molestes)\b""" +
                """|\bd[ée]jame\s+(en\s+paz|tranquilo|tranquila|trabajar|concentrarme|dormir)\b""" +
                """|\bc[áa]llate\b|\bsilencio\b|\bestate\s+callada\b|\bshh+\b""" +
                """|\bno\s+digas\s+nada\b|\bestoy\s+ocupad[oa]\b""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * Letting her talk again.
         *
         * Deliberately narrow. A bare "háblame" belongs to conversation far more often than to
         * this — "háblame de tu día" is not an order — and answering it by announcing she is
         * back from a silence she was never in is a strange thing to do.
         */
        private val SPEAK = Regex(
            """\b(ya\s+)?puedes\s+(hablar|molestar|interrumpir)\b""" +
                """|\bvuelve\s+a\s+hablar(me)?\b|\bh[áa]blame\s+(otra\s+vez|de\s+nuevo|ya)\b""" +
                """|\bya\s+(he\s+)?termin[ée](?!\w)""",
            RegexOption.IGNORE_CASE,
        )

        private val COME_HERE = Regex(
            """\bven\s+(aqu[íi]|conmigo|para\s+ac[áa])(?!\w)|\bven(?!\w)\s*$""" +
                """|\bac[ée]rcate\b|\bs[íi]gueme\b|\bvente\s+aqu[íi](?!\w)""",
            RegexOption.IGNORE_CASE,
        )

        private val DANCE = Regex(
            """\b(baila|bailas|bailemos|bail[áa]rme)\b|\bhaz\s+algo\s+divertido\b""" +
                """|\bcelebra\b|\banima\b""",
            RegexOption.IGNORE_CASE,
        )

        private val REPEAT = Regex(
            """\b(rep[íi]telo|rep[íi]temelo|repite(me)?|dilo\s+otra\s+vez)\b""" +
                """|\bqu[ée]\s+has\s+dicho\b|\bno\s+te\s+(he\s+)?o[íi]do(?!\w)""" +
                """|\bc[óo]mo\s+dices\b|^\s*¿?\s*otra\s+vez\s*\??\s*$""",
            RegexOption.IGNORE_CASE,
        )

        /** How long she was asked to keep quiet, in seconds, when a time was given. */
        private val FOR_A_WHILE = Regex(
            """\b(\d{1,3})\s*(min(uto)?s?|h(ora)?s?)\b""",
            RegexOption.IGNORE_CASE,
        )

        /**
         * What [text] is asking her to do, or null when it is just conversation.
         *
         * [singing] says whether a song is playing right now, which decides what the ambiguous
         * words mean: "para" over music means stop the music, and over silence means be quiet.
         */
        fun parse(text: String, singing: Boolean = false): Intent? = when {
            // Aimed at the music, so it wins over the word "cantar" it contains
            STOP_MUSIC.containsMatchIn(text) -> StopSinging
            singing && STOP_ANYTHING.containsMatchIn(text) -> StopSinging
            singing && NEXT_SONG.containsMatchIn(text) -> NextSong
            LIST_SONGS.containsMatchIn(text) -> ListSongs
            REPEAT.containsMatchIn(text) -> Repeat
            SPEAK.containsMatchIn(text) -> Speak
            HUSH.containsMatchIn(text) -> Hush(durationSeconds(text))
            // Nothing playing, so a bare "basta" is aimed at her chatter
            STOP_ANYTHING.containsMatchIn(text) -> Hush(durationSeconds(text))
            SETTLE.containsMatchIn(text) -> Settle
            ROAM.containsMatchIn(text) -> Roam
            COME_HERE.containsMatchIn(text) -> ComeHere
            DANCE.containsMatchIn(text) -> Dance
            SING.containsMatchIn(text) -> Sing(null)
            else -> null
        }

        /** The seconds asked for, or null when no time was named — meaning until told otherwise. */
        fun durationSeconds(text: String): Int? {
            val match = FOR_A_WHILE.find(text) ?: return null
            val amount = match.groupValues[1].toIntOrNull() ?: return null
            val hours = match.groupValues[2].lowercase().startsWith("h")
            return if (hours) amount * 3600 else amount * 60
        }

        // ------------------------------------------------------------ what her brain can ask for

        /**
         * The tag her brain writes to ask for an action, as `[[callar:10]]`.
         *
         * Double brackets because they never turn up in ordinary Spanish, so a tag can be
         * lifted out of a reply without risk of eating something she meant to say.
         */
        private val TAG = Regex("""\[\[\s*([a-zA-Zñáéíóú_]+)\s*(?::\s*([^\]]*))?]]""")

        private fun fromTag(name: String, argument: String?): Intent? {
            val value = argument?.trim()?.takeIf { it.isNotEmpty() }
            return when (name.lowercase()) {
                "cantar" -> Sing(value)
                "parar" -> StopSinging
                "siguiente" -> NextSong
                "repertorio" -> ListSongs
                "sentarse" -> Settle
                "pasear" -> Roam
                "callar" -> Hush(value?.toIntOrNull()?.times(60))
                "hablar" -> Speak
                "ven" -> ComeHere
                "bailar" -> Dance
                "repetir" -> Repeat
                "recordar" -> value?.let { Keep(it, lasting = true) }
                "anotar" -> value?.let { Keep(it, lasting = false) }
                else -> null
            }
        }

        /**
         * A reply split into the words she says out loud and the actions she asked for.
         *
         * Unknown tags are dropped rather than left in the text: a model that invents
         * `[[saltar]]` should look like it simply did not do anything, not like it is leaking
         * machinery into the conversation.
         */
        fun readTags(reply: String): Pair<String, List<Intent>> {
            if (!reply.contains("[[")) return reply to emptyList()

            val asked = mutableListOf<Intent>()
            TAG.findAll(reply).forEach { match ->
                fromTag(match.groupValues[1], match.groupValues.getOrNull(2))?.let { asked += it }
            }

            val spoken = TAG.replace(reply, "")
                .replace(Regex("""\s{2,}"""), " ")
                .trim()
            return spoken to asked
        }
    }
}
