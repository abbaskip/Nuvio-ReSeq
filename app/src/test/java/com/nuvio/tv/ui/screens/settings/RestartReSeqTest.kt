package com.nuvio.tv.ui.screens.settings

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class RestartReSeqTest {
    private fun checkLaunch(entry: ComponentName, mobile: Boolean, category: String) {
        val intent = restartTaskIntent(entry, mobile)
        assertEquals(entry, intent.component)
        assertEquals(Intent.ACTION_MAIN, intent.action)
        assertEquals(setOf(category), intent.categories)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK, intent.flags)
        assertNull(intent.data)
        assertNull(intent.extras)
    }

    @Test fun tvReopensTheSelectedLauncherIcon() {
        checkLaunch(ComponentName("io.github.abbaskip.nuvioreseq", "com.nuvio.tv.launcher.AppIconCopper"),
            false, Intent.CATEGORY_LEANBACK_LAUNCHER)
    }

    @Test fun mobileUsesItsOwnEntryPoint() {
        checkLaunch(ComponentName("io.github.abbaskip.nuvioreseq.mobile", "com.nuvio.tv.mobile.MobileActivity"),
            true, Intent.CATEGORY_LAUNCHER)
    }
}
