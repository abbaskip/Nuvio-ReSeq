package com.nuvio.tv.launcher

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import com.nuvio.tv.ui.components.NuvioDialog
import java.net.URI

internal fun TvTile.youTubeProfileCheck(): YouTubeProfileCheck? {
    if (target.action != Intent.ACTION_VIEW || target.component != null) return null
    return YouTubeProfileCheck.forVideo(pkg, label, target.dataString ?: return null)
}

// YouTube owns account selection. Only an explicit second press can send the video.
internal class YouTubeProfileCheck private constructor(
    val title: String,
    private val video: String,
    val profileOpened: Boolean = false
) {
    fun advance(open: (String) -> Boolean): YouTubeProfileCheck? {
        if (!open(if (profileOpened) video else "https://www.youtube.com/feed/you")) return this
        return if (profileOpened) null else YouTubeProfileCheck(title, video, true)
    }

    companion object {
        fun forVideo(pkg: String, title: String, link: String): YouTubeProfileCheck? {
            if (pkg != VideoApp.YOUTUBE.pkg) return null
            val uri = runCatching { URI(link) }.getOrNull() ?: return null
            if (uri.scheme != "https" || uri.userInfo != null ||
                uri.host !in setOf("www.youtube.com", "youtube.com", "m.youtube.com") ||
                uri.path != "/watch" || uri.rawQuery.orEmpty().split('&').none { it.startsWith("v=") && it.length > 2 }
            ) return null
            return YouTubeProfileCheck(title, link)
        }
    }
}

@Composable
internal fun rememberYouTubeProfileCheck(): (YouTubeProfileCheck) -> Unit {
    val context = LocalContext.current
    var pending by remember { mutableStateOf<YouTubeProfileCheck?>(null) }
    pending?.let { check ->
        NuvioDialog(
            onDismiss = { pending = null },
            title = if (check.profileOpened) "Play in YouTube?" else "Check your YouTube profile",
            subtitle = if (check.profileOpened) check.title else
                "Select your profile at the top left in YouTube, then return to ReSeq to play this video."
        ) {
            val first = remember { FocusRequester() }
            MenuAction(if (check.profileOpened) "Play in YouTube" else "Open YouTube", Modifier.focusRequester(first)) {
                pending = check.advance { url ->
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).setPackage(VideoApp.YOUTUBE.pkg)
                    val opened = context.openTv(intent)
                    if (!opened) Toast.makeText(context, "Could not open YouTube", Toast.LENGTH_SHORT).show()
                    opened
                }
            }
            MenuAction("Cancel") { pending = null }
            LaunchedEffect(Unit) { first.requestFocus() }
        }
    }
    return remember { { video: YouTubeProfileCheck -> pending = video } }
}
