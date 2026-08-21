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
import com.yelbi.miku.brain.QuietRequest
import com.yelbi.miku.brain.SingRequest
import com.yelbi.miku.brain.Reply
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

    private fun applyMode(report: String, apply: () -> Unit) {
        apply()
        input.setText("")
        status.text = report
    }

    private fun refreshAttachments() {
        attachmentLine.text = if (pending.isEmpty()) {
            ""
        } else {
            "Le enseñas: " + pending.joinToString { it.name }
        }
    }

    private fun send(text: String) {
        val line = text.trim()
        if (busy) return
        if (line.isEmpty() && pending.isEmpty()) return

        // Asking for a song, for quiet or to be left alone changes what she does, not just
        // what she replies — so it is matched here rather than left to the model
        if (pending.isEmpty()) {
            when {
                SingRequest.isStopping(line) -> {
                    OverlayService.stopSong(this)
                    input.setText("")
                    status.text = "Música parada"
                    return
                }

                SingRequest.isAsking(line) -> {
                    OverlayService.sing(this, line)
                    input.setText("")
                    status.text = if (OverlayService.running) "Cantando" else "Muéstrala para oírla"
                    return
                }

                QuietRequest.isSettling(line) -> return applyMode("Sentada, sin moverse") {
                    OverlayService.settle(this, true)
                }

                QuietRequest.isRoaming(line) -> return applyMode("Otra vez suelta") {
                    OverlayService.settle(this, false)
                }

                QuietRequest.isHushing(line) -> return applyMode("Callada") {
                    OverlayService.hush(this, true)
                }

                QuietRequest.isSpeakingAgain(line) -> return applyMode("Otra vez habladora") {
                    OverlayService.hush(this, false)
                }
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
                    lastLine.text = reply.text
                    lastLine.setTextColor(Palette.TEXT)
                    status.text = if (OverlayService.running) {
                        "Lo dice en pantalla"
                    } else {
                        "Muéstrala para oírla"
                    }
                    OverlayService.say(this@MainActivity, reply.text)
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
