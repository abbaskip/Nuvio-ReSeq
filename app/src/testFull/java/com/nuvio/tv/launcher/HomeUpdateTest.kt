package com.nuvio.tv.launcher

import android.app.Application
import android.content.ComponentName
import android.content.pm.PackageManager
import android.provider.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [28], application = Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
class HomeUpdateTest {
    @Test fun restoresOnlyAnOptedInHomeEntryResetToManifestDefault() {
        val app = RuntimeEnvironment.getApplication()
        val entry = ComponentName(app, TvHome::class.java)
        val pm = app.packageManager
        HomeMode.checkAfterUpdate(app)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getComponentEnabledSetting(entry))
        app.flagSet("home", true)
        app.flagSet("override", true)
        app.flagSet("restore", true)
        HomeMode.checkAfterUpdate(app)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, pm.getComponentEnabledSetting(entry))
        app.flagSet("restore", false)
        HomeMode.checkAfterUpdate(app)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, pm.getComponentEnabledSetting(entry))
        assertTrue(app.flag("override"))
        assertEquals(false, HomeMode.navigationEnabled(app))
        pm.setComponentEnabledSetting(entry, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        HomeMode.checkAfterUpdate(app)
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(entry))
    }

    @Test fun distinguishesAnEnabledServiceWaitingToBindFromRevokedAccess() {
        val app = RuntimeEnvironment.getApplication()
        app.flagSet("home", true)
        app.flagSet("override", true)
        val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        val service = ComponentName(app, TvKeys::class.java).flattenToString()
        val services = "other/.Reader:$service"
        Settings.Secure.putString(app.contentResolver, key, services)
        HomeMode.checkAfterUpdate(app)
        assertEquals("Waiting for TV navigation", HomeMode.state(app))
        assertEquals(HomeRepair.Reconnect, homeRepair(app))
        assertEquals(services, Settings.Secure.getString(app.contentResolver, key))
        Settings.Secure.putString(app.contentResolver, key, "other/.Reader")
        HomeMode.checkAfterUpdate(app)
        assertEquals("Setup needed", HomeMode.state(app))
        assertEquals(HomeRepair.Enable, homeRepair(app))
        assertEquals("other/.Reader", Settings.Secure.getString(app.contentResolver, key))
    }

    @Test fun noRepairWithoutConsentOrAfterDismissalOrRestore() {
        val app = RuntimeEnvironment.getApplication()
        app.flagSet("home", true)
        assertEquals(null, homeRepair(app))
        app.flagSet("override", true)
        assertEquals(HomeRepair.Enable, homeRepair(app))
        app.flagSet("restore", true)
        assertEquals(null, homeRepair(app))
        app.flagSet("restore", false)
        app.flagSet(HOME_REPAIR_DISMISSED, true)
        assertEquals(null, homeRepair(app))
        app.flagSet(HOME_REPAIR_DISMISSED, false)
        app.flagSet("home", false)
        assertEquals(null, homeRepair(app))
    }
}
