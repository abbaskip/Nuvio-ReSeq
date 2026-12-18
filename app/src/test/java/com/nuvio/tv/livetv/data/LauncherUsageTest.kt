package com.nuvio.tv.livetv.data

import android.content.Context
import android.content.SharedPreferences
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

class LauncherUsageTest {
    private val hour = 3_600_000L

    @Test fun `only a resumed launcher samples activity and a return suppresses early work`() = runTest {
        val context = mockk<Context>()
        val controls = mockk<SharedPreferences>()
        val history = mockk<SharedPreferences>(relaxed = true)
        val editor = mockk<SharedPreferences.Editor>(relaxed = true)
        every { context.getSharedPreferences("local_tv_controls_v2", 0) } returns controls
        every { context.getSharedPreferences("launcher_usage_hours", 0) } returns history
        every { controls.getBoolean("home", false) } returns false
        every { history.edit() } returns editor
        every { editor.putLong(any(), any()) } returns editor
        every { editor.putInt(any(), any()) } returns editor
        fun resume() = launch(start = CoroutineStart.UNDISPATCHED) { LauncherUsage.observe(context) }

        val disabled = resume()
        assertFalse(LauncherUsage.busyPeriod(context, 0))
        disabled.cancelAndJoin()
        verify(exactly = 0) { history.edit() }

        every { controls.getBoolean("home", false) } returns true
        val enabled = resume()
        try {
            assertTrue(LauncherUsage.busyPeriod(context, 0))
            assertFalse(LauncherUsage.earlyGuide(context, 0, hour, 12 * hour))
            verify(exactly = 1) { editor.apply() }
        } finally { enabled.cancelAndJoin() }
        assertFalse(LauncherUsage.busyPeriod(context, 0))
    }

    @Test fun `each local day and hour has its own bucket across the week boundary`() {
        val calendar = Calendar.getInstance(TimeZone.getTimeZone("Australia/Sydney"))
        calendar.set(2026, Calendar.DECEMBER, 19, 23, 30)
        assertEquals(167, usageHourKey(calendar))
        calendar.add(Calendar.HOUR_OF_DAY, 1)
        assertEquals(0, usageHourKey(calendar))
        val keys = (0 until 168).map {
            val slot = usageHourKey(calendar)
            calendar.add(Calendar.HOUR_OF_DAY, 1)
            slot
        }
        assertEquals((0 until 168).toSet(), keys.toSet())
    }

    @Test fun `unobserved hours stay unknown and recent habits can replace old ones`() {
        var hour = UsageHour()
        assertFalse(hour.usuallyQuiet)
        assertFalse(hour.usuallyBusy)
        repeat(48) { hour = hour.record(true) }
        assertTrue(hour.usuallyBusy)
        repeat(48) { hour = hour.record(false) }
        assertTrue(hour.usuallyQuiet)
        assertTrue(hour.samples <= 48)
    }

    @Test fun `early guide needs evidence of quiet now and a busy deadline`() {
        val quiet = UsageHour(8, 1)
        val busy = UsageHour(8, 6)
        val unknown = UsageHour(2, 0)
        fun early(current: UsageHour, future: UsageHour) =
            preferEarlierGuide(0, hour, 12 * hour) { if (it == 0L) current else future }
        assertTrue(early(quiet, busy))
        assertFalse(early(quiet, quiet))
        assertFalse(early(busy, busy))
        assertFalse(early(unknown, busy))
        assertFalse(early(quiet, unknown))
    }

    @Test fun `only the last sixth of the interval up to two hours can move forward`() {
        fun early(remaining: Long, interval: Long) =
            preferEarlierGuide(0, remaining, interval) { if (it == 0L) UsageHour(5, 0) else UsageHour(5, 5) }
        assertFalse(early(-1, 12 * hour))
        assertFalse(early(0, 12 * hour))
        assertTrue(early(hour / 6, hour))
        assertFalse(early(hour / 6 + 1, hour))
        assertTrue(early(2 * hour, 24 * hour))
        assertFalse(early(2 * hour + 1, 24 * hour))
    }
}
