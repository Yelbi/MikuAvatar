package com.yelbi.miku.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.yelbi.miku.brain.Document
import com.yelbi.miku.brain.Keepsake
import com.yelbi.miku.brain.MikuBrain
import com.yelbi.miku.brain.NoteRequest
import com.yelbi.miku.brain.Banter
import com.yelbi.miku.brain.Reply
import com.yelbi.miku.brain.Songbook
import com.yelbi.miku.brain.Intent as Order
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * The phone's side of the conversation: type to her or speak to her, and her answer comes back
 * through the overlay's speech bubble and out loud, exactly as on the desktop.
 *
 * The overlay itself is a separate service, so this screen can be closed while she stays on
 * screen; replies are handed over with [OverlayService.say].
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var lastLine: TextView
    private lateinit var input: EditText
    private lateinit var overlayButton: Button
    private lateinit var continuousButton: Button
    private lateinit var micButton: Button
    private lateinit var sendButton: Button

    private lateinit var attachButton: Button
    private lateinit var attachmentLine: TextView

    private val pending = mutableListOf<Attachment>()

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { uri ->
            runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            pending += Attachments.read(this, uri)
        }
        refreshAttachments()
    }

    private var brain: MikuBrain? = null

    /** Her long memory, in the app's own storage. */
    private val keepsake by lazy { Keepsake(java.io.File(filesDir, "memory.json")) }
    private var recognizer: SpeechRecognizer? = null
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()

        // Never let a brain that will not start take the whole app with it: without one she
        // still shows up on screen and walks around, which is most of the point of her.
        brain = runCatching { AndroidBrainConfig.load(this)?.let { MikuBrain(it, keepsake.load()) } }
            .onFailure { status.text = "No pude preparar su cerebro: ${it.message}" }
            .getOrNull()
        requestNotificationPermission()
        refresh()

        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /**
     * Acts on how the app was opened.
     *
     * The overlay service is not exported, so nothing outside the app can start it — which is
     * right, but it means a shortcut has to come through here. `show` turns her on, and text
     * shared in goes straight to her.
     */
    private fun handle(intent: Intent?) {
        if (intent == null) return

        if (intent.getBooleanExtra(EXTRA_SHOW, false) && !OverlayService.running) {
            if (Settings.canDrawOverlays(this)) {
                OverlayService.start(this)
                refresh()
            }
        }
        intent.getStringExtra(Intent.EXTRA_TEXT)?.let(::send)
    }

    // ---------------------------------------------------------------- layout

    private fun buildUi() {
        val density = resources.displayMetrics.density

        fun heading(text: String, size: Float, colour: Int) = TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(colour)
        }

        fun pill(label: String, fill: Int, textColour: Int) = Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTextColor(textColour)
            background = rounded(fill, 12f, density)
            stateListAnimator = null
        }

        status = heading("", 12f, Palette.TEXT_DIM)
        lastLine = heading("Todavía no ha dicho nada.", 15f, Palette.TEXT_DIM).apply {
            background = rounded(Palette.SURFACE, 12f, density, Palette.SURFACE_HIGH)
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        input = EditText(this).apply {
            hint = "Escríbele algo…"
            setHintTextColor(Palette.TEXT_DIM)
            setTextColor(Palette.TEXT)
            textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 3
            background = rounded(Palette.SURFACE, 12f, density, Palette.SURFACE_HIGH)
            setPadding(dp(14), dp(12), dp(14), dp(12))
        }

        attachmentLine = heading("", 12f, Palette.TEAL)
        attachButton = pill("Adjuntar", Palette.SURFACE_HIGH, Palette.TEXT).apply {
            setOnClickListener {
                picker.launch(arrayOf("image/*", "application/pdf", "text/*"))
            }
        }

        micButton = pill("Hablar", Palette.PINK, android.graphics.Color.WHITE).apply {
            setOnClickListener { listen() }
        }
        sendButton = pill("Enviar", Palette.TEAL, Palette.ON_TEAL).apply {
            setOnClickListener { send(input.text.toString()) }
        }
        overlayButton = pill("Mostrar a Miku", Palette.SURFACE_HIGH, Palette.TEXT).apply {
            setOnClickListener { toggleOverlay() }
        }
        continuousButton = pill("Conversación continua", Palette.SURFACE_HIGH, Palette.TEXT).apply {
            setOnClickListener { toggleContinuous() }
        }

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(attachButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(10), 1))
            addView(micButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(View(this@MainActivity), LinearLayout.LayoutParams(dp(10), 1))
            addView(sendButton, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
            addView(heading("Hatsune Miku", 22f, Palette.TEXT))
            addView(spacer(dp(4)))
            addView(status)
            addView(spacer(dp(20)))
            addView(lastLine, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(spacer(dp(16)))
            addView(input, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(spacer(dp(8)))
            addView(attachmentLine, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(spacer(dp(8)))
            addView(buttons, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(spacer(dp(10)))
            addView(
                heading("Toca a Miku en la pantalla para hablarle por voz.", 12f, Palette.TEXT_DIM),
            )
            addView(spacer(dp(24)))
            addView(overlayButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(spacer(dp(10)))
            addView(continuousButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }

        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Palette.BACKDROP)
                addView(column, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            },
        )
    }

    private fun spacer(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, height)
    }

    // ---------------------------------------------------------------- talking

    private fun refreshAttachments() {
        attachmentLine.text = if (pending.isEmpty()) {
            ""
        } else {
            "Le enseñas: " + pending.joinToString { it.name }
        }
    }

    /** The lines she uses when she does as she is told. */
    private val banter = Banter()

    /**
     * Carries out something she was asked to do.
     *
     * The same [Order] list the desktop uses, so an order phrased the same way behaves the
     * same on both. What differs is what the phone can actually do about it: there is no
     * pointer to walk to, so she says as much rather than pretending.
     */
    private fun obey(order: Order, heard: String? = null, announce: Boolean = true) {
        input.setText("")

        // When her brain has already said something about it, the app keeps its own
        // acknowledgement to itself rather than talking over her
        fun ack(line: String?): String? = if (announce) line else null

        val said: String? = when (order) {
            is Order.Sing -> {
                OverlayService.sing(this, order.title ?: heard)
                status.text = if (OverlayService.running) "Cantando" else "Muéstrala para oírla"
                null
            }

            is Order.StopSinging -> {
                OverlayService.stopSong(this)
                status.text = "Música parada"
                ack(banter.forIntent(order))
            }

            is Order.NextSong -> {
                // The phone shuffles rather than keeping a setlist, so another song is
                // simply another draw
                OverlayService.sing(this, null)
                status.text = "Otra canción"
                ack(banter.forIntent(order))
            }

            is Order.ListSongs -> repertoire()

            is Order.Settle -> {
                OverlayService.settle(this, true)
                status.text = "Sentada, sin moverse"
                ack(banter.forIntent(order))
            }

            is Order.Roam -> {
                OverlayService.settle(this, false)
                status.text = "Otra vez suelta"
                ack(banter.forIntent(order))
            }

            is Order.Hush -> {
                OverlayService.hush(this, true)
                status.text = "Callada"
                ack("Vale, me callo.")
            }

            is Order.Speak -> {
                OverlayService.hush(this, false)
                status.text = "Otra vez habladora"
                ack(banter.forIntent(order))
            }

            // There is no cursor on a phone, and pretending otherwise would just leave her
            // standing there having agreed to something that never happened
            is Order.ComeHere -> "En el móvil no hay ratón al que ir. Arrástrame tú."

            is Order.Dance -> {
                OverlayService.dance(this)
                ack(banter.forIntent(order))
            }

            is Order.Repeat -> lastLine.text?.toString()?.takeIf { it.isNotBlank() }
                ?: "Creo que no había dicho nada todavía."

            // Something she noticed about you rather than an order. Filed without comment:
            // announcing every fact she keeps would be unbearable.
            is Order.Keep -> {
                brain?.let {
                    it.remember(order.note, order.lasting)
                    keepsake.save(it.keepsake())
                }
                null
            }
        }

        said?.let {
            lastLine.text = it
            lastLine.setTextColor(Palette.TEXT)
            OverlayService.say(this, it)
        }

        // Orders never reach the model, so they are filed by hand or her memory of the
        // conversation would have holes in it
        val thinking = brain
        if (thinking != null && !heard.isNullOrBlank() && said != null) {
            lifecycleScope.launch {
                thinking.noteAside(heard, said)
                keepsake.save(thinking.keepsake())
            }
        }
    }

    /** What she can sing, said out loud rather than listed. */
    private fun repertoire(): String {
        val titles = Songbook(AndroidStage.songsFolder(this)).songs().map { it.title }
        return when {
            titles.isEmpty() -> "No tengo ninguna todavía. Pásalas desde la laptop."
            titles.size == 1 -> "Solo me sé ${titles.first()}. Pero me la sé muy bien."
            titles.size <= 4 -> "Tengo " + titles.dropLast(1).joinToString(", ") +
                " y " + titles.last() + ". ¿Cuál?"

            else -> "Tengo ${titles.size}: " + titles.take(3).joinToString(", ") +
                "… y más. Dime una y la canto."
        }
    }

    private fun send(text: String) {
        val line = text.trim()
        if (busy) return
        if (line.isEmpty() && pending.isEmpty()) return

        // The obvious orders are matched here so they land without a round trip; anything
        // subtler reaches her brain, which can ask for the same actions itself
        if (pending.isEmpty()) {
            Order.parse(line, singing = OverlayService.performing)?.let {
                obey(it, heard = line)
                return
            }
        }

        val thinking = brain ?: run {
            status.text = "Sin API key. Ponla en ${AndroidBrainConfig.configFile(this).name}"
            return
        }

        busy = true
        status.text = "Pensando…"
        input.setText("")

        val images = pending.flatMap { it.images }
        val documents = pending.mapNotNull { it.document }
        pending.clear()
        refreshAttachments()

        // A note she is asked to keep is stored here, not left to the model
        NoteRequest.extract(line)?.let {
            thinking.remember(it)
            keepsake.save(thinking.keepsake())
        }

        lifecycleScope.launch {
            when (val reply = thinking.ask(line, images, documents)) {
                is Reply.Said -> {
                    keepsake.save(thinking.keepsake())
                    val (words, asked) = Order.readTags(reply.text)
                    if (words.isNotEmpty()) {
                        lastLine.text = words
                        lastLine.setTextColor(Palette.TEXT)
                        status.text = if (OverlayService.running) {
                            "Lo dice en pantalla"
                        } else {
                            "Muéstrala para oírla"
                        }
                        OverlayService.say(this@MainActivity, words)
                    }
                    // One action per turn: three would have her sitting, singing and
                    // dancing at once
                    asked.firstOrNull()?.let { obey(it, announce = words.isEmpty()) }
                }

                is Reply.Failed -> {
                    // Also to logcat: the status line truncates, and this is the one thing
                    // worth reading when she will not answer
                    Log.w(TAG, "Ollama falló: ${reply.reason}")
                    status.text = reply.reason
                }
            }
            busy = false
        }
    }

    /** Uses Android's own recogniser, so there is no model to ship or download. */
    private fun listen() {
        if (busy) return
        if (!hasMicrophonePermission()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MICROPHONE)
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            status.text = "No hay servicio de reconocimiento de voz instalado"
            Log.w(TAG, "SpeechRecognizer.isRecognitionAvailable = false")
            return
        }

        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { status.text = "Escuchando…" }
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { status.text = "Transcribiendo…" }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit

                override fun onError(error: Int) {
                    status.text = when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH -> "No te entendí"
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No oí nada"
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta permiso de micrófono"
                        else -> "Error del micrófono ($error)"
                    }
                }

                override fun onResults(results: Bundle?) {
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()

                    if (heard.isBlank()) {
                        status.text = "No te entendí"
                    } else {
                        input.setText(heard)
                        send(heard)
                    }
                }
            })

            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(
                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM,
                    )
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale("es", "ES").toLanguageTag())
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                },
            )
        }
    }

    // ---------------------------------------------------------------- overlay

    private fun toggleOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            return
        }
        if (OverlayService.running) OverlayService.stop(this) else OverlayService.start(this)
        refresh()
    }

    /** Hands-free: after each answer she opens the microphone again by herself. */
    private fun toggleContinuous() {
        val now = !continuousEnabled()
        OverlayService.setContinuous(this, now)
        status.text = if (now) {
            "Conversación continua activada. Habla cuando quieras."
        } else {
            "Conversación continua desactivada."
        }
        refresh()
    }

    private fun continuousEnabled(): Boolean =
        getSharedPreferences(OverlayService.SETTINGS, MODE_PRIVATE)
            .getBoolean(OverlayService.CONTINUOUS, false)

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        overlayButton.text = if (OverlayService.running) "Ocultar a Miku" else "Mostrar a Miku"
        continuousButton.text = if (continuousEnabled()) {
            "Conversación continua: activada"
        } else {
            "Conversación continua: desactivada"
        }
        if (status.text.isNullOrBlank()) {
            status.text = when {
                brain == null -> "Sin API key configurada"
                !Settings.canDrawOverlays(this) -> "Falta el permiso para mostrarse sobre otras apps"
                else -> "Lista para hablar"
            }
        }
    }

    // ---------------------------------------------------------------- permissions

    private fun hasMicrophonePermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
    }

    override fun onDestroy() {
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }

    private companion object {
        const val TAG = "Miku"

        /** Set by a shortcut that means "put her on screen". */
        const val EXTRA_SHOW = "show"
        const val REQUEST_MICROPHONE = 2
        const val REQUEST_NOTIFICATIONS = 1
    }
}
