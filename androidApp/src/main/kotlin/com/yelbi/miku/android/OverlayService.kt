package com.yelbi.miku.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.PowerManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
import com.yelbi.miku.brain.MikuBrain
import com.yelbi.miku.brain.Song
import com.yelbi.miku.brain.spokenForm
import com.yelbi.miku.brain.Reply
import com.yelbi.miku.core.AvatarEngine
import com.yelbi.miku.core.Bounds
import com.yelbi.miku.core.Physics
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.yelbi.miku.brain.Diary
import com.yelbi.miku.brain.Reminders
import com.yelbi.miku.brain.Intent as Order
import kotlinx.coroutines.launch
import android.widget.Toast

/**
 * Keeps the avatar on screen while the user is in other apps.
 *
 * The overlay is a single sprite-sized window that gets moved around, rather than a full-screen
 * layer: that way every touch outside her lands on whatever app is underneath, with no need to
 * juggle touch-passthrough flags.
 */
class OverlayService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var view: AvatarView
    private lateinit var engine: AvatarEngine
    private lateinit var environment: AndroidEnvironment
    private lateinit var layout: WindowManager.LayoutParams
    private lateinit var sprites: SpriteCache

    private lateinit var stage: AndroidStage

    /** Kept so the service's declared type can be changed without rebuilding it. */
    private var foregroundNotification: Notification? = null

    /** The rest of the setlist, and what is playing. */
    private val setlist = mutableListOf<Song>()
    private var onStage: Song? = null

    /** The last line she said, so "repítelo" has something to repeat. */
    private var lastSaid: String? = null

    private var bubble: SpeechBubbleView? = null
    private var bubbleLayout: WindowManager.LayoutParams? = null
    private var lastSpeech: String? = null

    /** Reads her lines aloud. Null until the engine reports itself ready, and after shutdown. */
    private var voice: TextToSpeech? = null
    private var voiceReady = false

    /**
     * Whether the display is on. With it off there is nothing to look at, so she stops moving
     * and stops talking: otherwise she chatters away in a pocket and burns battery doing it.
     */
    private var awake: Boolean = true

    private val screenWatcher = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    awake = false
                    voice?.stop()
                }

                Intent.ACTION_SCREEN_ON -> awake = true
            }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** How much bigger than the 128px sprite grid the avatar is drawn. */
    private var scale: Float = 1f

    /** Finger position on the previous tick, so releasing can fling her. */
    private var previousTouch: Point? = null
    private var throwVelocity: Point = Point(0f, 0f)

    /** Where and when the finger went down, so a tap can be told from a drag. */
    private var touchDownAt: Long = 0
    private var touchDownPoint: Point? = null

    private var brain: MikuBrain? = null
    private var recognizer: SpeechRecognizer? = null

    /** True while a spoken turn is in flight, so taps do not stack up. */
    private var conversing: Boolean = false

    /** Keep listening after each answer, instead of waiting for another tap. */
    private var continuous: Boolean = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The chat screen hands her replies over this way rather than binding to the service
        when (intent?.action) {
            ACTION_SAY -> intent.getStringExtra(EXTRA_TEXT)?.let { line ->
                if (::engine.isInitialized) engine.say(line)
            }

            ACTION_SET_CONTINUOUS -> {
                continuous = intent.getBooleanExtra(EXTRA_ENABLED, false)
                if (continuous && !conversing) listenAndReply()
            }

            ACTION_SING -> if (::stage.isInitialized) {
                startConcert(intent.getStringExtra(EXTRA_TEXT))
            }

            ACTION_STOP_SONG -> if (::stage.isInitialized) endConcert(null)

            ACTION_SETTLE -> if (::engine.isInitialized) {
                engine.settle(intent.getBooleanExtra(EXTRA_ENABLED, true))
            }

            ACTION_HUSH -> if (::engine.isInitialized) {
                if (intent.getBooleanExtra(EXTRA_ENABLED, true)) engine.hush() else engine.unhush()
            }

            ACTION_CHEER -> if (::engine.isInitialized) engine.cheer()
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        startInForeground()

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sprites = SpriteCache.load(this)
        stage = AndroidStage(this)
        // Pixel art must be scaled by a whole number, so the density is rounded rather than used raw
        scale = max(2f, (resources.displayMetrics.density * SPRITE_ZOOM).roundToInt().toFloat())

        val area = screenBounds()
        environment = AndroidEnvironment(area, scale, getSystemService(AudioManager::class.java))
        engine = AvatarEngine(environment, Point(area.left + area.width / 2f, area.top.toFloat()))

        view = AvatarView(this, ::onTouch)

        layout = WindowManager.LayoutParams(
            (Sprite.CELL_WIDTH * scale).toInt(),
            (Sprite.CELL_HEIGHT * scale).toInt(),
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        windowManager.addView(view, layout)

        // The same brain the chat screen uses, memory and all: she is one person on this
        // phone whether you type to her or tap her
        brain = Mind.of(this)
        continuous = getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
            .getBoolean(CONTINUOUS, false)

        awake = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        ContextCompat.registerReceiver(
            this,
            screenWatcher,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            // These are protected system broadcasts, but recent targets want it said out loud
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )

        running = true

        startVoice()
        startTicking()
        watchTheDiary()
    }

    /** Brings up Android's own text-to-speech. If it fails, she still speaks in the bubble. */
    private fun startVoice() {
        voice = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                voice?.language = Locale("es", "ES")

                // Tuned from the same config as the desktop. A different engine will never
                // sound identical, but pitch and speed carry most of who is speaking, and
                // piper's Spanish voices are adults where she is not.
                val (pitch, speed) = AndroidBrainConfig.voice(this)
                voice?.setPitch(pitch)
                voice?.setSpeechRate(speed)
                voiceReady = true
            }
        }
    }

    /** Shows, moves or hides the speech bubble to match what the engine says she is saying. */
    private fun updateBubble(line: String?, anchorX: Float, anchorY: Float) {
        if (line == null) {
            bubble?.let { windowManager.removeView(it) }
            bubble = null
            bubbleLayout = null
            return
        }

        val existing = bubble
        val view = existing ?: SpeechBubbleView(this).also { fresh ->
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.START }
            bubbleLayout = params
            bubble = fresh
            windowManager.addView(fresh, params)
        }
        if (view.text != line) view.text = line

        val params = bubbleLayout ?: return
        // Measure so the bubble can be centred on her before it is laid out
        view.measure(
            View.MeasureSpec.makeMeasureSpec(environment.screen.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val bubbleWidth = view.measuredWidth
        val bubbleHeight = view.measuredHeight

        val spriteHeight = Sprite.CELL_HEIGHT * scale
        params.x = (anchorX - bubbleWidth / 2f).toInt()
            .coerceIn(environment.screen.left, (environment.screen.right - bubbleWidth).coerceAtLeast(environment.screen.left))
        params.y = (anchorY - spriteHeight - bubbleHeight - 8f).toInt()
            .coerceAtLeast(environment.screen.top)
        windowManager.updateViewLayout(view, params)
    }

    /** What she owes you, shared with the laptop by `./miku.sh --sync`. */
    private val diary by lazy { Diary(java.io.File(filesDir, "agenda.json")) }

    /**
     * Says a reminder when it is due, and the day before.
     *
     * The same two moments as on the laptop, and deliberately the same file: a reminder asked
     * for on the laptop should reach you on the phone, because the phone is the one in your
     * pocket. The merge marks what has already been said, so neither device announces the same
     * thing twice.
     */
    private fun watchTheDiary() = scope.launch {
        while (true) {
            delay(DIARY_CHECK_MS)
            runCatching {
                val now = java.time.LocalDateTime.now()
                diary.tidy(now)

                // The same rules as the laptop, from the same place: this used to be a
                // second copy that had drifted, and it never followed anything up
                Reminders.due(diary.all(), now).forEach { due ->
                    engine.unhush()
                    lastSaid = due.line
                    engine.say(due.line)
                    diary.replace(due.reminder)
                }
            }
        }
    }

    private fun startTicking() = scope.launch {
        while (isActive) {
            if (!awake) {
                // Idle cheaply while the screen is off rather than ticking 25 times a second
                delay(SLEEPING_POLL_MS)
                continue
            }

            environment.screen = screenBounds()
            engine.tick()

            val avatar = engine.avatar
            view.bitmap = sprites[avatar.frame.sprite]

            layout.x = (avatar.position.x - Sprite.ANCHOR_X * scale).toInt()
            layout.y = (avatar.position.y - Sprite.ANCHOR_Y * scale).toInt()
            windowManager.updateViewLayout(view, layout)

            // While a track plays, the bubble follows its lyrics instead of her speech
            val banner = onStage?.let { song ->
                song.lyrics?.at(stage.elapsed) ?: "♪ ${song.title}"
            }

            val line = banner ?: engine.speech
            if (line != lastSpeech) {
                lastSpeech = line
                // Stay quiet over music or a video; the bubble still shows what she said
                if (line != null && banner == null && voiceReady && !environment.otherAudioPlaying) {
                    // The bubble keeps the emoji; reading them aloud ruins the sentence
                    voice?.speak(spokenForm(line), TextToSpeech.QUEUE_FLUSH, null, "miku")
                }
            }
            updateBubble(line, avatar.position.x, avatar.position.y)

            delay(Physics.TICK_MS)
        }
    }

    private fun onTouch(action: Int, rawX: Float, rawY: Float) {
        val here = Point(rawX, rawY)
        when (action) {
            MotionEvent.ACTION_DOWN -> {
                environment.pointer = here
                previousTouch = here
                touchDownAt = System.currentTimeMillis()
                touchDownPoint = here
                throwVelocity = Point(0f, 0f)
                engine.startDrag()
            }

            MotionEvent.ACTION_MOVE -> {
                environment.pointer = here
                previousTouch?.let { throwVelocity = Point(here.x - it.x, here.y - it.y) }
                previousTouch = here
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                engine.endDrag(throwVelocity)
                environment.pointer = null
                previousTouch = null

                // A quick touch that went nowhere is a tap, and a tap means "talk to me"
                if (action == MotionEvent.ACTION_UP && wasTap(here)) {
                    listenAndReply()
                }
                touchDownPoint = null
            }
        }
    }

    private fun wasTap(releasedAt: Point): Boolean {
        val start = touchDownPoint ?: return false
        val held = System.currentTimeMillis() - touchDownAt
        val moved = kotlin.math.hypot(releasedAt.x - start.x, releasedAt.y - start.y)
        return held <= TAP_MILLIS && moved <= TAP_SLOP * scale
    }

    /**
     * One spoken turn: listen, ask her brain, answer out loud. In continuous mode it starts
     * the next turn by itself, so a conversation does not need a tap per sentence.
     */
    private fun listenAndReply() {
        // Checked before the microphone is claimed, not after: raising the service's type and
        // then bailing out left it declared as recording with nothing recording
        if (conversing) return

        val thinking = brain ?: run {
            toast("No tengo cerebro configurado todavía")
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Este móvil no tiene reconocimiento de voz")
            return
        }

        // Android only allows recording while the service says it is recording
        microphoneInUse(true)
        conversing = true
        recognizer?.destroy()
        recognizer = SpeechRecognizer.createSpeechRecognizer(this).apply {
            setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
                override fun onPartialResults(partialResults: Bundle?) = Unit

                override fun onError(error: Int) {
                    conversing = false
                    microphoneInUse(false)
                    // Silence just ends the conversation; anything else is worth saying
                    if (error != SpeechRecognizer.ERROR_NO_MATCH &&
                        error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                    ) {
                        toast("Micrófono: error $error")
                    }
                }

                override fun onResults(results: Bundle?) {
                    val heard = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        .orEmpty()

                    if (heard.isBlank()) {
                        conversing = false
                        microphoneInUse(false)
                        return
                    }

                    scope.launch {
                        when (val reply = thinking.ask(heard)) {
                            is Reply.Said -> {
                                // Her replies carry tags the app reads and nobody is meant to
                                // hear. Said raw, "[[cantar]]" went into the bubble and out of
                                // the speaker, and the one thing it asked for never happened.
                                val (words, asked) = Order.readTags(reply.text)
                                if (words.isNotEmpty()) {
                                    thinking.reword(reply.text, words)
                                    lastSaid = words
                                    engine.say(words)
                                }
                                // One action per turn, as on the desktop
                                asked.firstOrNull()?.let { obey(it, saidHerPiece = words.isNotEmpty()) }
                            }

                            is Reply.Failed -> toast(reply.reason)
                        }
                        Mind.save()
                        conversing = false
                        microphoneInUse(false)

                        // Wait for her to finish before opening the microphone again, or she
                        // hears herself and answers her own sentence
                        if (continuous) {
                            delay(NEXT_TURN_DELAY_MS)
                            listenAndReply()
                        }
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
                },
            )
        }
    }

    /**
     * Carries out an action her brain asked for by tagging its reply.
     *
     * Only what a phone can actually do. [saidHerPiece] is true when she has already said
     * something about it herself, in which case the app keeps its own acknowledgement quiet
     * rather than talking over her.
     */
    private fun obey(order: Order, saidHerPiece: Boolean) {
        fun say(line: String) {
            if (saidHerPiece) return
            lastSaid = line
            engine.say(line)
        }

        when (order) {
            is Order.Sing -> startConcert(order.title)
            is Order.StopSinging -> endConcert(null)
            is Order.NextSong -> if (onStage != null) playNext() else say("No hay nada sonando.")
            is Order.ListSongs ->
                say(stage.songbook.spoken("No tengo ninguna todavía. Pásalas desde la laptop."))

            is Order.Settle -> engine.settle(true)
            is Order.Roam -> engine.settle(false)
            is Order.Hush -> engine.hush(order.seconds)
            is Order.Speak -> engine.unhush()

            // There is no cursor on a phone, and pretending otherwise leaves her having
            // agreed to something that never happened
            is Order.ComeHere -> say("En el móvil no hay ratón al que ir. Arrástrame tú.")

            is Order.Dance -> engine.cheer()
            is Order.Repeat -> engine.say(lastSaid ?: "Creo que no había dicho nada todavía.")

            // Something she noticed about you rather than an order, and filed without comment
            is Order.Keep -> {
                brain?.remember(order.note, order.lasting)
                Mind.save()
            }
        }
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * The part of the display she may walk in.
     *
     * The status bar and the navigation bar sit at a higher window layer than an application
     * overlay, so anything drawn under them is simply hidden. Subtracting their insets keeps
     * her standing on top of the navigation bar instead of disappearing behind it.
     */
    private fun screenBounds(): Bounds {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val metrics = windowManager.currentWindowMetrics
            val frame = metrics.bounds
            val insets = metrics.windowInsets.getInsetsIgnoringVisibility(
                WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
            )
            // A little above the navigation bar rather than resting on it: sitting exactly on
            // the inset still puts her feet among the buttons on a gesture-navigation phone.
            val lift = (LIFT_ABOVE_NAVIGATION_DP * resources.displayMetrics.density).toInt()
            return Bounds(
                left = frame.left + insets.left,
                top = frame.top + insets.top,
                right = frame.right - insets.right,
                bottom = frame.bottom - insets.bottom - lift,
            )
        }

        @Suppress("DEPRECATION")
        val metrics = resources.displayMetrics
        return Bounds(0, 0, metrics.widthPixels, metrics.heightPixels)
    }

    private fun overlayWindowType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun startInForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel),
                    NotificationManager.IMPORTANCE_LOW,
                ),
            )
        }

        val open = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE,
        )

        val notification: Notification = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentIntent(open)
            .setOngoing(true)
            .build()

        // Start as the plain kind. Declaring the microphone type up front makes Android
        // refuse to start the service at all unless RECORD_AUDIO is already granted and the
        // app is in an eligible state — which takes the whole avatar down over a permission
        // she only needs when someone actually talks to her.
        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        foregroundNotification = notification
    }

    /**
     * Adds or drops the microphone from the service's declared type.
     *
     * Android only lets a foreground service record while it says it is recording, so the
     * type is raised for the duration of a turn and lowered again afterwards. Failing to
     * raise it is not fatal: she simply cannot hear from the background.
     */
    private fun microphoneInUse(using: Boolean) {
        val notification = foregroundNotification ?: return
        if (using && !hasMicrophonePermission()) return

        val types = if (using) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        }
        runCatching { startForeground(NOTIFICATION_ID, notification, types) }
    }

    private fun hasMicrophonePermission(): Boolean =
        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    /** Plays the folder, shuffled, or one song asked for by name. */
    private fun startConcert(request: String?) {
        val tracks = stage.songbook.songs()
        if (tracks.isEmpty()) {
            engine.say("No tengo canciones. Ponlas en la carpeta songs de la app.")
            return
        }

        val chosen = request?.let { stage.songbook.matching(it) }
        setlist.clear()
        setlist.addAll(tracks.filter { it.file != chosen?.file }.shuffled())
        chosen?.let { setlist.add(0, it) }
        playNext()
    }

    private fun playNext() {
        val next = setlist.removeFirstOrNull()
        if (next == null) {
            endConcert("¡Gracias por escucharme! 🎤")
            return
        }

        onStage = next
        performing = true
        val started = stage.play(next.file) {
            // MediaPlayer's callback thread: hand the next song back to the avatar's
            scope.launch {
                if (onStage != null) {
                    delay(BETWEEN_SONGS_MS)
                    playNext()
                }
            }
        }

        if (!started) {
            endConcert("No pude reproducir ${next.title}.")
            return
        }
        engine.sing()
    }

    private fun endConcert(closing: String?) {
        onStage = null
        performing = false
        setlist.clear()
        stage.stop()
        engine.stopSinging()
        lastSpeech = null
        closing?.let { engine.say(it) }
    }

    override fun onDestroy() {
        running = false
        if (::stage.isInitialized) stage.stop()
        recognizer?.destroy()
        recognizer = null
        scope.cancel()
        runCatching { unregisterReceiver(screenWatcher) }
        voice?.stop()
        voice?.shutdown()
        voice = null
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        if (::view.isInitialized) {
            runCatching { windowManager.removeView(view) }
        }
        super.onDestroy()
    }

    companion object {
        /**
         * Whether the overlay is on screen right now. The activity used to keep its own flag,
         * which quietly lied whenever the screen was recreated or the service died on its own.
         */
        @Volatile
        var running: Boolean = false
            private set

        /**
         * Whether a song is playing, so the app knows what an ambiguous order means.
         *
         * "Para" over music means stop the music; over silence it means be quiet.
         */
        var performing: Boolean = false
            private set

        /** Tells a running overlay to speak a line. */
        const val ACTION_SAY = "com.yelbi.miku.SAY"
        const val ACTION_SING = "com.yelbi.miku.SING"
        const val ACTION_STOP_SONG = "com.yelbi.miku.STOP_SONG"
        const val ACTION_SETTLE = "com.yelbi.miku.SETTLE"
        const val ACTION_HUSH = "com.yelbi.miku.HUSH"
        const val ACTION_CHEER = "com.yelbi.miku.CHEER"

        /** A breath between numbers, as at any concert. */
        private const val BETWEEN_SONGS_MS = 2_500L
        const val ACTION_SET_CONTINUOUS = "com.yelbi.miku.SET_CONTINUOUS"
        const val EXTRA_TEXT = "text"
        const val EXTRA_ENABLED = "enabled"

        const val SETTINGS = "miku"
        const val CONTINUOUS = "continuous"

        /** Longer than this, or further than TAP_SLOP, and it was a drag. */
        private const val TAP_MILLIS = 250L
        private const val TAP_SLOP = 12f

        /** Long enough for her answer to finish playing before listening again. */
        private const val NEXT_TURN_DELAY_MS = 1_200L

        private const val CHANNEL_ID = "miku-avatar"
        private const val NOTIFICATION_ID = 1

        /** How much bigger than the display density the pixel art is drawn. */
        private const val SPRITE_ZOOM = 1.8f

        /** How often to check back while the screen is off. */
        private const val SLEEPING_POLL_MS = 1_000L

        /** How often to look at the agenda. The same cadence as on the laptop. */
        private const val DIARY_CHECK_MS = 30_000L

        /** Clearance between her feet and the navigation bar, in dp. */
        private const val LIFT_ABOVE_NAVIGATION_DP = 28

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }

        /** Turns hands-free conversation on or off in a running overlay. */
        fun setContinuous(context: Context, enabled: Boolean) {
            context.getSharedPreferences(SETTINGS, Context.MODE_PRIVATE)
                .edit().putBoolean(CONTINUOUS, enabled).apply()
            if (running) {
                context.startService(
                    Intent(context, OverlayService::class.java).apply {
                        action = ACTION_SET_CONTINUOUS
                        putExtra(EXTRA_ENABLED, enabled)
                    },
                )
            }
        }

        /** Asks the overlay to sing, optionally a song named in [request]. */
        fun sing(context: Context, request: String? = null) = command(context, ACTION_SING) {
            putExtra(EXTRA_TEXT, request)
        }

        fun stopSong(context: Context) = command(context, ACTION_STOP_SONG) {}

        fun settle(context: Context, stay: Boolean) = command(context, ACTION_SETTLE) {
            putExtra(EXTRA_ENABLED, stay)
        }

        fun hush(context: Context, quiet: Boolean) = command(context, ACTION_HUSH) {
            putExtra(EXTRA_ENABLED, quiet)
        }

        /** A little celebration on the spot. */
        fun dance(context: Context) = command(context, ACTION_CHEER) {}

        private fun command(context: Context, action: String, extras: Intent.() -> Unit) {
            context.startService(
                Intent(context, OverlayService::class.java).apply {
                    this.action = action
                    extras()
                },
            )
        }

        /** Asks the overlay, if it is running, to say [text] out loud. */
        fun say(context: Context, text: String) {
            context.startService(
                Intent(context, OverlayService::class.java).apply {
                    action = ACTION_SAY
                    putExtra(EXTRA_TEXT, text)
                },
            )
        }
    }
}
