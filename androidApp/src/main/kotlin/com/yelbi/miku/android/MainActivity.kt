package com.yelbi.miku.android

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat

/**
 * The only screen the app has: it exists to get the two permissions the overlay needs and to
 * turn the avatar on and off. Everything else happens in [OverlayService].
 */
class MainActivity : ComponentActivity() {

    private lateinit var status: TextView
    private lateinit var permissionButton: Button
    private lateinit var toggleButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply { textSize = 16f }
        permissionButton = Button(this).apply {
            text = getString(R.string.grant_permission)
            setOnClickListener { requestOverlayPermission() }
        }
        toggleButton = Button(this).apply {
            text = getString(R.string.start)
            setOnClickListener { toggleAvatar() }
        }

        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(48, 48, 48, 48)
                layoutParams = ViewGroup.LayoutParams(MATCH, MATCH)
                addView(status)
                addView(permissionButton)
                addView(toggleButton)
            },
        )

        requestNotificationPermission()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val granted = canDrawOverlays()
        permissionButton.isEnabled = !granted
        toggleButton.isEnabled = granted
        status.text = if (granted) {
            getString(R.string.notification_text)
        } else {
            getString(R.string.grant_permission)
        }
    }

    private fun canDrawOverlays(): Boolean = Settings.canDrawOverlays(this)

    private fun requestOverlayPermission() {
        startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName"),
            ),
        )
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    private fun toggleAvatar() {
        if (showing) {
            OverlayService.stop(this)
            toggleButton.text = getString(R.string.start)
        } else {
            OverlayService.start(this)
            toggleButton.text = getString(R.string.stop)
        }
        showing = !showing
    }

    private var showing = false

    private companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    }
}
