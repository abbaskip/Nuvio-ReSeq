package com.nuvio.tv.ui.screens.settings

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.Format
import com.nuvio.tv.core.usenet.UsenetHttpSession
import com.nuvio.tv.livetv.thumbs.SeekThumbDecoders
import com.nuvio.tv.livetv.thumbs.SeekThumbHttpFile
import com.nuvio.tv.livetv.thumbs.SeekThumbSettings
import com.nuvio.tv.livetv.thumbs.SeekThumbs
import com.nuvio.tv.livetv.thumbs.newThumbnailClient
import com.nuvio.tv.ui.screens.player.isSegmented
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient

/** Reads only the current title through its isolated transport. The frame and range buffer stay in memory. */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun IsolatedSeekPreview(http: OkHttpClient, url: String, headers: Map<String, String>, format: Format?, position: Long) {
    if (Build.VERSION.SDK_INT < 27 || format?.sampleMimeType == null || format.drmInitData != null ||
        isSegmented(url, format.containerMimeType) || UsenetHttpSession.isSessionUrl(url)
    ) return
    val context = LocalContext.current
    val settings by SeekThumbSettings.values.collectAsState()
    LaunchedEffect(context) { withContext(Dispatchers.IO) { SeekThumbSettings.load(context) } }
    if (!settings.enabled || settings.seekrOnly || !settings.include4k && (format.width > 1920 || format.height > 1088)) return

    val target by rememberUpdatedState(position)
    var frame by remember(http, url, headers, format) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(http, url, headers, format) {
        withContext(Dispatchers.IO) {
            if (!SeekThumbDecoders.safe(requireNotNull(format.sampleMimeType), format.width, format.height)) return@withContext
            val reader = MediaMetadataRetriever()
            var source: SeekThumbHttpFile? = null
            try {
                snapshotFlow { target }.collectLatest { time ->
                    delay(180)
                    if (source == null) {
                        val file = SeekThumbHttpFile(url, headers, newThumbnailClient(http, timeoutSeconds = 4))
                        source = file
                        reader.setDataSource(file)
                    }
                    val bitmap = reader.getScaledFrameAtTime(time * 1000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        SeekThumbs.THUMB_W, SeekThumbs.THUMB_H)
                    currentCoroutineContext().ensureActive()
                    frame = bitmap
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                frame = null
            } finally {
                runCatching { reader.release() }
                source?.close()
            }
        }
    }
    frame?.let { bitmap ->
        Image(remember(bitmap) { bitmap.asImageBitmap() }, contentDescription = null,
            modifier = Modifier.size(192.dp, 108.dp), contentScale = ContentScale.Fit)
    }
}
