package com.nuvio.tv.launcher

import android.app.ActivityOptions
import android.app.Notification
import android.app.PendingIntent
import android.os.Build
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

internal const val GOOGLE_CAST_PACKAGE = "com.google.android.apps.mediashell"

internal val StatusBarNotification.shownInDrawer: Boolean
    get() {
        if (notification.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false
        if (isIdleTvService()) return false
        if (packageName != GOOGLE_CAST_PACKAGE) return true
        // The receiver stays ready even without a sender. Keep playback and error posts.
        val (title, text) = notification.drawerLines()
        return !(title.equals("Cast Receiver", ignoreCase = true) &&
            text?.removeSuffix(".").equals("Ready to Cast", ignoreCase = true))
    }

// These receivers run even when idle. Keep actionable requests, errors and playback updates.
private fun StatusBarNotification.isIdleTvService(): Boolean {
    if (notification.flags and Notification.FLAG_FOREGROUND_SERVICE == 0 || isClearable ||
        !notification.actions.isNullOrEmpty() || notification.fullScreenIntent != null) return false
    val running = when (packageName) {
        GOOGLE_TV_LAUNCHER -> return Build.VERSION.SDK_INT >= 26 &&
            notification.channelId == "NotificationCenterControlChannel" && notification.contentIntent == null &&
            notification.drawerLines() == (null to null)
        "com.tcl.ttvs" -> "TCSCore is running"
        "com.tcl.airplay2" -> "AirPlayLaunchService is running"
        "com.tcl.miracast" -> return notification.contentIntent == null &&
            notification.drawerLines() == ("Miracast service is running in background" to null)
        else -> return false
    }
    val (title, text) = notification.drawerLines()
    if (title == null && text == null) return packageName == "com.tcl.ttvs" && notification.contentIntent == null
    return title == running && text == "Tap for more information or to stop the app."
}

// Look up the live post only when the user acts. Android apps can reuse keys for new posts.
private fun NotificationListenerService.currentPosts(items: List<TvNotice>): List<StatusBarNotification> {
    if (items.isEmpty()) return emptyList()
    val times = items.associate { it.key to it.time }
    return getActiveNotifications(times.keys.toTypedArray()).orEmpty().filter {
        it.shownInDrawer && times[it.key] == it.postTime
    }
}

internal fun NotificationListenerService.clearNotices(items: List<TvNotice>): Boolean = runCatching {
    val keys = currentPosts(items.filter { it.clearable }).filter { it.isClearable }.map { it.key }
    if (keys.isEmpty()) return false
    cancelNotifications(keys.toTypedArray())
    true
}.getOrDefault(false)

internal fun NotificationListenerService.openNotice(item: TvNotice): Boolean = runCatching {
    val post = currentPosts(listOf(item)).singleOrNull() ?: return false
    val target = post.notification.contentIntent
    if (target != null && sendFromDrawer(target)) {
        if (post.isClearable && post.notification.flags and Notification.FLAG_AUTO_CANCEL != 0) {
            clearNotices(listOf(item))
        }
        return true
    }
    val launch = packageManager.getLeanbackLaunchIntentForPackage(post.packageName)
        ?: packageManager.getLaunchIntentForPackage(post.packageName)
    launch != null && openTv(launch)
}.getOrDefault(false)

@Suppress("DEPRECATION")
private fun NotificationListenerService.sendFromDrawer(target: PendingIntent): Boolean = runCatching {
    if (Build.VERSION.SDK_INT >= 34 && target.isActivity) {
        val options = ActivityOptions.makeBasic().apply {
            pendingIntentBackgroundActivityStartMode = if (Build.VERSION.SDK_INT >= 36)
                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
            else ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }
        target.send(this, 0, null, null, null, null, options.toBundle())
    } else {
        target.send()
    }
}.isSuccess
