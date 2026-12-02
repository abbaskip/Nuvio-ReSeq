package com.nuvio.tv.core.playbackqueue

import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.MainActivity
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ConnectTvNavigationTest {
    @get:Rule val activity = ActivityScenarioRule(MainActivity::class.java)

    @Test fun keysReachFocusedAppWithOneLongPressAndDisconnectReleasesThem() {
        val events = mutableListOf<KeyEvent>()
        lateinit var remote: TvNavigation
        var home = 0
        var allowed = true
        activity.scenario.onActivity { host ->
            val button = Button(host).apply {
                isFocusableInTouchMode = true
                setOnKeyListener { _, _, event -> events.add(KeyEvent(event)); true }
            }
            host.setContentView(LinearLayout(host).apply { addView(button) })
            button.requestFocus()
            remote = TvNavigation(host, { allowed }, { home++ })
        }
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.waitForIdleSync()
        val select = TvInput(TvKey.SELECT, KeyPhase.DOWN, UUID.randomUUID().toString())
        assertTrue(remote.submit("phone", select))
        assertTrue(remote.submit("phone", select.copy(phase = KeyPhase.REPEAT)))
        remote.release("phone")
        instrumentation.waitForIdleSync()
        assertEquals(listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP), events.map { it.action })
        assertTrue(events[1].isLongPress)
        assertTrue(events.last().isCanceled)
        val back = TvInput(TvKey.BACK, KeyPhase.DOWN, UUID.randomUUID().toString())
        remote.submit("phone", back)
        remote.submit("phone", back.copy(phase = KeyPhase.UP))
        instrumentation.waitForIdleSync()
        assertEquals(KeyEvent.KEYCODE_BACK, events.last().keyCode)
        assertEquals(KeyEvent.ACTION_UP, events.last().action)
        val key = TvInput(TvKey.HOME, KeyPhase.DOWN, UUID.randomUUID().toString())
        remote.submit("phone", key)
        remote.submit("phone", key.copy(phase = KeyPhase.UP))
        instrumentation.waitForIdleSync()
        assertEquals(1, home)
        activity.scenario.onActivity { allowed = false }
        assertFalse(remote.submit("phone", select))
        activity.scenario.onActivity { remote.close() }
    }
}
