package com.nuvio.tv.launcher

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

// Share only PackageManager results. Visibility, order and artwork belong to the active profile.
internal class InstalledApps {
    private val lock = Mutex()
    private val current = MutableStateFlow<List<TvTile>>(emptyList())
    val tiles = current.asStateFlow()

    suspend fun refresh(scan: () -> List<TvTile>) = lock.withLock {
        // PackageManager can briefly return nothing during unlock. Don't blank an existing row.
        val delays = longArrayOf(0, 500, 1_500)
        for (attempt in delays.indices) {
            delay(delays[attempt])
            val result = try {
                scan()
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) {
                Log.w("InstalledApps", "Could not query launcher activities", e)
                continue
            }
            if (result.isNotEmpty() || attempt == delays.lastIndex) {
                current.value = result
                break
            }
        }
    }
}

internal val installedApps = InstalledApps()

internal fun Context.preloadLauncherApps() {
    val app = applicationContext
    CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
        if (app.flag("home")) installedApps.refresh { app.installed() }
    }
}
