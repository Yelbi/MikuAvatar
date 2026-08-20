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
import android.os.PowerManager
import android.graphics.PixelFormat
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.view.View
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager
import androidx.core.content.ContextCompat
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
import kotlinx.coroutines.launch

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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // The chat screen hands her replies over this way rather than binding to the service
        if (intent?.action == ACTION_SAY) {
            intent.getStringExtra(EXTRA_TEXT)?.let { line ->
                if (::engine.isInitialized) engine.say(line)
            }
        }
        return START_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        startInForeground()

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sprites = SpriteCache.load(this)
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
    }

    /** Brings up Android's own text-to-speech. If it fails, she still speaks in the bubble. */
    private fun startVoice() {
        voice = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                voice?.language = Locale("es", "ES")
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

            val line = engine.speech
            if (line != lastSpeech) {
                lastSpeech = line
                // Stay quiet over music or a video; the bubble still shows what she said
                if (line != null && voiceReady && !environment.otherAudioPlaying) {
                    voice?.speak(line, TextToSpeech.QUEUE_FLUSH, null, "miku")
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
            }
        }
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
            return Bounds(
                left = frame.left + insets.left,
                top = frame.top + insets.top,
                right = frame.right - insets.right,
                bottom = frame.bottom - insets.bottom,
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

        startForeground(NOTIFICATION_ID, notification)
    }

    override fun onDestroy() {
        running = false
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

        /** Tells a running overlay to speak a line. */
        const val ACTION_SAY = "com.yelbi.miku.SAY"
        const val EXTRA_TEXT = "text"

        private const val CHANNEL_ID = "miku-avatar"
        private const val NOTIFICATION_ID = 1

        /** How much bigger than the display density the pixel art is drawn. */
        private const val SPRITE_ZOOM = 1.8f

        /** How often to check back while the screen is off. */
        private const val SLEEPING_POLL_MS = 1_000L

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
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
