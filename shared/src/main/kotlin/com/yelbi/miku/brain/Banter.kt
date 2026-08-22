package com.yelbi.miku.brain

import kotlin.random.Random

/**
 * The things she says when she does as she is told.
 *
 * These lines exist because the alternative is worse in both directions. Asking her brain for
 * an acknowledgement costs a couple of seconds, which is absurd for "vale, aquí me quedo" and
 * leaves an awkward gap between the order and her obeying it. But a single fixed string per
 * action turns her into a lift announcement — the fourth time you hear the exact same seven
 * words, whatever illusion there was is gone.
 *
 * So: several lines per action, and a memory of the last few so the same one does not come up
 * twice in a row. Small thing, and it does more for how alive she seems than most of the rest.
 */
class Banter(private val random: Random = Random.Default) {

    /** The last handful of lines, so she does not repeat herself straight away. */
    private val recent = ArrayDeque<String>()

    /** One line from [lines], avoiding whatever she has said lately. */
    fun pick(lines: List<String>): String {
        if (lines.isEmpty()) return ""

        val fresh = lines.filterNot { it in recent }
        val chosen = (if (fresh.isEmpty()) lines else fresh).random(random)

        recent.addLast(chosen)
        while (recent.size > MEMORY) recent.removeFirst()
        return chosen
    }

    /** What she says for [intent], or null when the caller says something better itself. */
    fun forIntent(intent: Intent): String? = when (intent) {
        is Intent.Settle -> pick(SETTLING)
        is Intent.Roam -> pick(ROAMING)
        is Intent.Speak -> pick(SPEAKING_AGAIN)
        is Intent.ComeHere -> pick(COMING)
        is Intent.Dance -> pick(DANCING)
        is Intent.NextSong -> pick(SKIPPING)
        is Intent.StopSinging -> pick(STOPPING)
        else -> null
    }

    companion object {
        /**
         * Everything she might say without being asked to think about it.
         *
         * Handed to the voice at startup so the first one of each is not the slow one: these
         * are the lines she repeats all day, and a greeting that takes half a second to
         * appear is the difference between answering and loading.
         */
        val everything: List<String>
            get() = SETTLING + ROAMING + SPEAKING_AGAIN + COMING + DANCING + SKIPPING + STOPPING

        /** How many recent lines to keep out of the running. */
        private const val MEMORY = 4

        private val SETTLING = listOf(
            "Vale, aquí me quedo.",
            "Hecho. No me muevo ni un píxel.",
            "Me siento aquí y te dejo trabajar.",
            "Quietecita. Avísame cuando pueda estirarme.",
            "Vale, modo estatua activado.",
            "Aquí me tienes, sin moverme. Estás muy concentrado hoy, ¿eh?",
        )

        private val ROAMING = listOf(
            "¡Libre otra vez!",
            "¡Bien! Se me estaban durmiendo las piernas.",
            "Uf, ya era hora de estirarse.",
            "Voy a dar una vuelta por ahí.",
            "¡Suelta! Cuidado con el ratón, que me lo llevo por delante.",
        )

        private val SPEAKING_AGAIN = listOf(
            "¡Ya era hora! ¿Qué me he perdido?",
            "¡He vuelto! Tenía un montón de cosas guardadas.",
            "Buah, qué largo se me ha hecho. ¿Terminaste?",
            "Vale, ya puedo hablar. Aviso: llevo mucho callada.",
            "¿Ya? ¡Cuéntame algo!",
        )

        private val COMING = listOf(
            "¡Voy!",
            "Ya voy, ya voy.",
            "Allá voy. Apártate un poco.",
            "Voy corriendo.",
        )

        private val DANCING = listOf(
            "¡Mírame!",
            "Va por ti.",
            "¡Un poquito de ritmo nunca viene mal!",
            "Espera que me sé una coreografía para esto.",
        )

        private val SKIPPING = listOf(
            "Vale, siguiente.",
            "Esa no, ya. La cambio.",
            "Siguiente en la lista.",
            "Como quieras, va otra.",
        )

        private val STOPPING = listOf(
            "Vale, lo dejo.",
            "Corto aquí.",
            "Hecho. Cuando quieras seguimos.",
            "Vale, se acabó el concierto.",
            "Paro. Mejor otro día, que estaba calentando.",
        )
    }
}
