package io.github.nikor30.opencook

import android.app.ActivityManager
import android.content.Intent
import android.os.Bundle
import android.os.PowerManager
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import io.github.nikor30.opencook.ui.PanelScreen
import io.github.nikor30.opencook.ui.REST_FADE_MS
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private val app get() = application as App
    private val pressed = HashSet<Int>()
    private var waking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        adopt(intent)
        setContent {
            val asleep = app.panel.asleep
            val light = app.panel.brightness
            LaunchedEffect(asleep, light) {
                if (asleep) delay(REST_FADE_MS.toLong()) // the picture fades first, then the light goes
                window.attributes = window.attributes.apply { screenBrightness = if (asleep) 0f else light ?: WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            }
            PanelScreen(app.panel)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        adopt(intent)
    }

    // For setting up and testing over adb: am start … --es link tcp:127.0.0.1:5300 --es core http://…
    // and --ef hour 13.5 to see the screen as at half past one (--ef hour -1 follows the clock again);
    // --es day 2026-10-31 and --es weather snow dress the screen as on that day ("" for today's again);
    // --es open smart shows a sheet (only shows it: nothing starts);
    // --es hoto_mac … --es hoto_token … introduces the kitchen scale, --ei hoto_show 5234 pretends 523.4 g on it.
    private fun adopt(intent: Intent) {
        val link = intent.getStringExtra("link")
        val core = intent.getStringExtra("core")
        if (link != null || core != null) app.configure(link, core)
        if (intent.hasExtra("hour")) app.panel.hourOverride = intent.getFloatExtra("hour", 12f).takeIf { it in 0f..24f }
        intent.getStringExtra("day")?.let { app.panel.dayOverride = runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
        intent.getStringExtra("weather")?.let { app.panel.weatherOverride = it.ifEmpty { null } }
        app.hoto.configure(intent.getStringExtra("hoto_mac") ?: "", intent.getStringExtra("hoto_token") ?: "")
        if (intent.hasExtra("hoto_show")) app.hoto.pretend(intent.getIntExtra("hoto_show", 0))
        intent.getStringExtra("open")?.let { app.panel.open(it) }
    }

    override fun onStart() {
        super.onStart()
        // The stock app reads the same serial port and would eat our replies.
        getSystemService(ActivityManager::class.java).killBackgroundProcesses(App.STOCK_APP)
        app.cooker.enabled = true
        app.panel.visible(true)
    }

    override fun onStop() {
        super.onStop()
        app.panel.visible(false)
        // Another app in front (not just the screen off): hand the port over, unless we are cooking.
        if (getSystemService(PowerManager::class.java).isInteractive && app.cooker.job == null) app.cooker.enabled = false
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        @Suppress("DEPRECATION") // WindowInsetsController starts with Android 11
        if (hasFocus) {
            window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or
                View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    // The rotary knob is an input device of its own: F3 = one notch right, F4 = left, F5 = press.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val turn = when (event.keyCode) {
            KeyEvent.KEYCODE_F3 -> 1
            KeyEvent.KEYCODE_F4 -> -1
            KeyEvent.KEYCODE_F5 -> 0
            else -> return super.dispatchKeyEvent(event)
        }
        // A knob held down is one press, not many: repeated ones would walk on to Start and press it.
        // Act on the way down; a lone "up" (the WebView only ever saw those for F3) counts too.
        val act = if (event.action == KeyEvent.ACTION_DOWN) pressed.add(event.keyCode) || event.repeatCount > 0 && turn != 0 else !pressed.remove(event.keyCode)
        if (act && !app.panel.stir()) app.panel.knob(turn) // the notch that wakes the screen does nothing else
        return true
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            app.panel.touched() // a finger takes over from the knob
            waking = app.panel.stir()
        }
        if (waking) return true // the touch that wakes the screen presses nothing
        return super.dispatchTouchEvent(event)
    }
}
