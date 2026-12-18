package com.nuvio.tv.ui.screens.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.WallpaperSource
import com.nuvio.tv.ui.components.tvTextFieldNavigation
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.wallpaper.subredditName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val rotationOptions = listOf(1, 5, 15, 30, 60, 180, 360, 720, 1440)
private val animatedTypes = arrayOf("image/gif", "image/webp")

@Composable
internal fun WallpaperOptions(viewModel: TvLayoutViewModel) {
    val context = LocalContext.current
    val preferences = LocalTvLayoutPreferences.current.wallpaper
    var redditDialog by rememberSaveable { mutableStateOf(false) }
    var subreddit by rememberSaveable { mutableStateOf(preferences.subreddit) }
    val unavailable = stringResource(R.string.tv_wallpaper_access_unavailable)
    val noFilePicker = stringResource(R.string.tv_wallpaper_picker_unavailable)

    fun saveFiles(source: WallpaperSource, files: List<Uri>) {
        if (files.isEmpty()) return
        val allowed = files.distinct().take(300).filter { uri ->
            uri.scheme == "content" && runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }.isSuccess
        }
        if (allowed.isEmpty()) {
            Toast.makeText(context, unavailable, Toast.LENGTH_SHORT).show()
        } else viewModel.update {
            it.copy(wallpaper = it.wallpaper.copy(source = source, locations = allowed.map(Uri::toString)))
        }
    }

    val image = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        saveFiles(WallpaperSource.IMAGE, listOfNotNull(uri))
    }
    val animated = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        saveFiles(WallpaperSource.ANIMATED, listOfNotNull(uri))
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        saveFiles(WallpaperSource.GALLERY, files)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        saveFiles(WallpaperSource.FOLDER, listOfNotNull(uri))
    }
    fun launchPicker(pick: () -> Unit) {
        try {
            pick()
        } catch (_: android.content.ActivityNotFoundException) {
            Toast.makeText(context, noFilePicker, Toast.LENGTH_SHORT).show()
        }
    }
    val filesMissing by produceState(false, preferences) {
        value = false
        if (preferences.source in setOf(WallpaperSource.IMAGE, WallpaperSource.ANIMATED, WallpaperSource.FOLDER, WallpaperSource.GALLERY)) {
            value = withContext(Dispatchers.IO) {
                val grants = context.contentResolver.persistedUriPermissions.mapTo(mutableSetOf()) { it.uri.toString() }
                preferences.locations.none(grants::contains)
            }
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SettingsActionRow(
                title = stringResource(R.string.tv_wallpaper_source),
                subtitle = if (filesMissing) unavailable else null,
                value = if (preferences.source == WallpaperSource.REDDIT) "r/${preferences.subreddit}" else sourceLabel(preferences.source),
                enabled = false,
                onClick = {}
            )
        }
        item {
            SettingsActionRow(title = sourceLabel(WallpaperSource.NONE), onClick = {
                viewModel.update {
                    it.copy(wallpaper = it.wallpaper.copy(source = WallpaperSource.NONE, locations = emptyList()))
                }
            })
        }
        item {
            SettingsActionRow(title = sourceLabel(WallpaperSource.IMAGE), onClick = {
                launchPicker { image.launch(arrayOf("image/*")) }
            })
        }
        item {
            SettingsActionRow(
                title = sourceLabel(WallpaperSource.ANIMATED),
                subtitle = stringResource(R.string.tv_wallpaper_animated_hint),
                onClick = { launchPicker { animated.launch(animatedTypes) } }
            )
        }
        item {
            SettingsActionRow(title = sourceLabel(WallpaperSource.GALLERY), onClick = {
                launchPicker { gallery.launch(arrayOf("image/*")) }
            })
        }
        item {
            SettingsActionRow(title = sourceLabel(WallpaperSource.FOLDER), onClick = {
                launchPicker { folder.launch(null) }
            })
        }
        item {
            SettingsActionRow(
                title = sourceLabel(WallpaperSource.REDDIT),
                subtitle = stringResource(R.string.tv_wallpaper_reddit_hint),
                onClick = { subreddit = preferences.subreddit; redditDialog = true }
            )
        }
        item {
            SettingsActionRow(
                title = stringResource(R.string.tv_wallpaper_rotation),
                value = stringResource(R.string.tv_wallpaper_minutes, preferences.rotationMinutes),
                onClick = {
                    viewModel.update {
                        val next = rotationOptions.firstOrNull { minutes -> minutes > it.wallpaper.rotationMinutes }
                            ?: rotationOptions.first()
                        it.copy(wallpaper = it.wallpaper.copy(rotationMinutes = next))
                    }
                }
            )
        }
    }
    if (redditDialog) {
        val name = subreddit.trim().removePrefix("/").removePrefix("r/")
        AlertDialog(
            onDismissRequest = { redditDialog = false },
            title = { Text(stringResource(R.string.tv_wallpaper_reddit)) },
            text = {
                OutlinedTextField(
                    value = subreddit,
                    onValueChange = { subreddit = it },
                    modifier = Modifier.fillMaxWidth().tvTextFieldNavigation(),
                    label = { Text(stringResource(R.string.tv_wallpaper_subreddit_label)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = subredditName.matches(name), onClick = {
                    viewModel.update {
                        it.copy(wallpaper = it.wallpaper.copy(source = WallpaperSource.REDDIT, subreddit = name, locations = emptyList()))
                    }
                    redditDialog = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { redditDialog = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun sourceLabel(source: WallpaperSource): String = stringResource(when (source) {
    WallpaperSource.NONE -> R.string.tv_wallpaper_none
    WallpaperSource.IMAGE -> R.string.tv_wallpaper_image
    WallpaperSource.ANIMATED -> R.string.tv_wallpaper_animated
    WallpaperSource.GALLERY -> R.string.tv_wallpaper_gallery
    WallpaperSource.FOLDER -> R.string.tv_wallpaper_folder
    WallpaperSource.REDDIT -> R.string.tv_wallpaper_reddit
})
