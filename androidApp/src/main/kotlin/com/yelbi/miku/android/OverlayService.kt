package com.yelbi.miku.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import com.yelbi.miku.core.AvatarEngine
import com.yelbi.miku.core.Bounds
import com.yelbi.miku.core.Physics
import com.yelbi.miku.core.Point
import com.yelbi.miku.core.Sprite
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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** How much bigger than the 128px sprite grid the avatar is drawn. */
    private var scale: Float = 1f

    /** Finger position on the previous tick, so releasing can fling her. */
    private var previousTouch: Point? = null
    private var throwVelocity: Point = Point(0f, 0f)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        startInForeground()

        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        sprites = SpriteCache.load(this)
        // Pixel art must be scaled by a whole number, so the density is rounded rather than used raw
        scale = max(2f, (resources.displayMetrics.density * 1.5f).roundToInt().toFloat())

        val area = screenBounds()
        environment = AndroidEnvironment(area, scale)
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
        startTicking()
    }

    private fun startTicking() = scope.launch {
        while (isActive) {
            environment.screen = screenBounds()
            engine.tick()

            val avatar = engine.avatar
            view.bitmap = sprites[avatar.frame.sprite]

            layout.x = (avatar.position.x - Sprite.ANCHOR_X * scale).toInt()
            layout.y = (avatar.position.y - Sprite.ANCHOR_Y * scale).toInt()
            windowManager.updateViewLayout(view, layout)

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

    /** The full display, minus nothing: she is allowed to walk over the system bars. */
    private fun screenBounds(): Bounds {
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
        scope.cancel()
        if (::view.isInitialized) {
            runCatching { windowManager.removeView(view) }
        }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "miku-avatar"
        private const val NOTIFICATION_ID = 1

        fun start(context: Context) {
            context.startForegroundService(Intent(context, OverlayService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }
}
