package com.nuvio.tv.core.playbackqueue

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.View
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity

/** Delivers paired button presses to ReSeq's focused window, including its Compose dialogs. */
internal class TvNavigation(private val activity: ComponentActivity, private val allowed: () -> Boolean,
    private val home: () -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var closed = false
    private data class Press(val session: String, val input: TvInput, val view: View, val started: Long, var repeats: Int = 0)
    private var held: Press? = null
    private val timeout = Runnable { finish(cancelled = true) }

    fun submit(session: String, input: TvInput): Boolean = !closed && allowed() && main.post {
        if (closed || !allowed()) { finish(cancelled = true); return@post }
        val focus = if (Build.VERSION.SDK_INT >= 29) WindowInspector.getGlobalWindowViews().lastOrNull { view ->
            view.hasWindowFocus() && (view.applicationWindowToken == activity.window.decorView.applicationWindowToken ||
                generateSequence(view.context) { (it as? android.content.ContextWrapper)?.baseContext }.any { it === activity })
        }
            else activity.window.decorView.takeIf { it.hasWindowFocus() }
        val previous = held
        if (focus == null || previous != null && previous.view !== focus) finish(cancelled = true)
        if (focus == null) return@post
        if (input.phase == KeyPhase.DOWN) {
            if (held?.input?.gesture == input.gesture && held?.session == session) return@post
            finish(cancelled = true)
            held = Press(session, input, focus, SystemClock.uptimeMillis()).also { event(it, KeyEvent.ACTION_DOWN) }
        } else {
            val press = held?.takeIf { it.session == session && it.input.key == input.key && it.input.gesture == input.gesture } ?: return@post
            when (input.phase) {
                KeyPhase.REPEAT -> {
                    press.repeats++
                    if (press.repeats == 1 || input.key in directions) event(press, KeyEvent.ACTION_DOWN)
                }
                KeyPhase.UP -> finish(cancelled = false)
                KeyPhase.CANCEL -> finish(cancelled = true)
                KeyPhase.DOWN -> Unit
            }
        }
        main.removeCallbacks(timeout)
        if (held != null) main.postDelayed(timeout, 2000)
    }

    fun release(session: String) { main.post { if (held?.session == session) finish(cancelled = true) } }
    fun close() { closed = true; finish(cancelled = true) }

    private fun finish(cancelled: Boolean) {
        main.removeCallbacks(timeout)
        val press = held ?: return
        held = null
        if (press.input.key == TvKey.HOME) {
            if (cancelled) return
            if (press.view !== activity.window.decorView) {
                val back = press.copy(input = press.input.copy(key = TvKey.BACK), repeats = 0)
                event(back, KeyEvent.ACTION_DOWN)
                event(back, KeyEvent.ACTION_UP)
            }
            home()
        } else event(press, KeyEvent.ACTION_UP, cancelled)
    }

    private fun event(press: Press, action: Int, cancelled: Boolean = false) {
        val code = when (press.input.key) {
            TvKey.UP -> KeyEvent.KEYCODE_DPAD_UP
            TvKey.DOWN -> KeyEvent.KEYCODE_DPAD_DOWN
            TvKey.LEFT -> KeyEvent.KEYCODE_DPAD_LEFT
            TvKey.RIGHT -> KeyEvent.KEYCODE_DPAD_RIGHT
            TvKey.SELECT -> KeyEvent.KEYCODE_DPAD_CENTER
            TvKey.BACK -> KeyEvent.KEYCODE_BACK
            TvKey.HOME -> return
        }
        val flags = when {
            cancelled -> KeyEvent.FLAG_CANCELED
            action == KeyEvent.ACTION_DOWN && press.repeats == 1 -> KeyEvent.FLAG_LONG_PRESS
            else -> 0
        }
        val handled = press.view.dispatchKeyEvent(KeyEvent(press.started, SystemClock.uptimeMillis(), action, code,
            if (action == KeyEvent.ACTION_DOWN) press.repeats else 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, flags, InputDevice.SOURCE_DPAD))
        if (!handled && code == KeyEvent.KEYCODE_BACK && action == KeyEvent.ACTION_UP && !cancelled &&
            press.view === activity.window.decorView) activity.onBackPressedDispatcher.onBackPressed()
    }

    private companion object { val directions = setOf(TvKey.UP, TvKey.DOWN, TvKey.LEFT, TvKey.RIGHT) }
}
