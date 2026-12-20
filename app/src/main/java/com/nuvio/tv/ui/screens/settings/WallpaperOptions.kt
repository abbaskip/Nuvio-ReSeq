package com.nuvio.tv.ui.screens.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.text.HtmlCompat
import coil3.compose.AsyncImage
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.WallpaperSource
import com.nuvio.tv.ui.components.NuvioDialog
import com.nuvio.tv.ui.components.tvTextFieldNavigation
import com.nuvio.tv.ui.navigation.LocalTvLayoutPreferences
import com.nuvio.tv.ui.theme.NuvioTheme
import com.nuvio.tv.ui.wallpaper.CommonsPhoto
import com.nuvio.tv.ui.wallpaper.commonsCategoryName
import com.nuvio.tv.ui.wallpaper.commonsImageRequest
import com.nuvio.tv.ui.wallpaper.commonsWallpapers
import com.nuvio.tv.ui.wallpaper.persistImageGrants
import com.nuvio.tv.ui.wallpaper.subredditName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val rotationOptions = listOf(1, 5, 15, 30, 60, 180, 360, 720, 1440)
private val animatedTypes = arrayOf("image/gif", "image/webp")
private val commonsPresets = linkedMapOf(
    "Featured pictures of cityscapes" to R.string.tv_wallpaper_commons_cityscapes,
    "Featured pictures of skylines" to R.string.tv_wallpaper_commons_skylines,
    "Featured pictures of castles" to R.string.tv_wallpaper_commons_castles,
    "Featured pictures of bridges" to R.string.tv_wallpaper_commons_bridges,
    "Featured pictures of mountains" to R.string.tv_wallpaper_commons_mountains,
    "Featured pictures of lakes" to R.string.tv_wallpaper_commons_lakes,
    "Featured pictures of waterfalls" to R.string.tv_wallpaper_commons_waterfalls
)

@Composable
internal fun WallpaperOptions(viewModel: TvLayoutViewModel) {
    val context = LocalContext.current
    val preferences = LocalTvLayoutPreferences.current.wallpaper
    val category = preferences.commonsCategory
    val useCommons = preferences.source == WallpaperSource.WIKIMEDIA
    var choosingCommons by rememberSaveable { mutableStateOf(false) }
    var editingCategory by rememberSaveable { mutableStateOf(false) }
    var customCategory by rememberSaveable { mutableStateOf("") }
    var preview by rememberSaveable(category) { mutableStateOf(false) }
    val photos by produceState<List<CommonsPhoto>?>(null, useCommons, category) {
        value = null
        if (useCommons) value = withContext(Dispatchers.IO) { commonsWallpapers.images(category) }
    }
    fun selectCategory(name: String) {
        viewModel.update {
            it.copy(wallpaper = it.wallpaper.copy(
                source = WallpaperSource.WIKIMEDIA, commonsCategory = name, locations = emptyList()
            ))
        }
    }
    var redditDialog by rememberSaveable { mutableStateOf(false) }
    var subreddit by rememberSaveable { mutableStateOf(preferences.subreddit) }
    val unavailable = stringResource(R.string.tv_wallpaper_access_unavailable)
    val noFilePicker = stringResource(R.string.tv_wallpaper_picker_unavailable)

    fun saveFiles(source: WallpaperSource, files: List<Uri>) {
        if (files.isEmpty()) return
        val allowed = persistImageGrants(context, files)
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
                value = when (preferences.source) {
                    WallpaperSource.REDDIT -> "r/${preferences.subreddit}"
                    WallpaperSource.WIKIMEDIA -> commonsPresets[category]?.let { stringResource(it) } ?: category
                    else -> sourceLabel(preferences.source)
                },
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
            SettingsActionRow(
                title = sourceLabel(WallpaperSource.WIKIMEDIA),
                subtitle = stringResource(when {
                    useCommons && photos == null -> R.string.tv_wallpaper_commons_loading
                    useCommons && photos.isNullOrEmpty() -> R.string.tv_wallpaper_commons_empty
                    else -> R.string.tv_wallpaper_commons_hint
                }),
                onClick = { choosingCommons = true }
            )
        }
        if (useCommons && !photos.isNullOrEmpty()) {
            item {
                SettingsActionRow(
                    title = stringResource(R.string.tv_wallpaper_commons_preview),
                    value = photos.orEmpty().size.toString(),
                    onClick = { preview = true }
                )
            }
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
    if (choosingCommons) {
        SettingsSingleChoiceDialog(
            title = sourceLabel(WallpaperSource.WIKIMEDIA),
            options = commonsPresets.map { (name, label) -> SettingsPickerOption<String?>(name, stringResource(label)) } +
                SettingsPickerOption<String?>("", stringResource(R.string.tv_wallpaper_commons_custom),
                    category.takeUnless(commonsPresets::containsKey)),
            selectedValue = if (!useCommons) null else category.takeIf(commonsPresets::containsKey).orEmpty(),
            onOptionSelected = { name ->
                choosingCommons = false
                if (name.isNullOrEmpty()) {
                    customCategory = category.takeUnless(commonsPresets::containsKey).orEmpty()
                    editingCategory = true
                } else selectCategory(name)
            },
            onDismiss = { choosingCommons = false }
        )
    }
    if (editingCategory) {
        val name = commonsCategoryName(customCategory)
        AlertDialog(
            onDismissRequest = { editingCategory = false },
            title = { Text(stringResource(R.string.tv_wallpaper_commons_custom)) },
            text = {
                OutlinedTextField(
                    value = customCategory,
                    onValueChange = { customCategory = it },
                    modifier = Modifier.fillMaxWidth().tvTextFieldNavigation(),
                    label = { Text(stringResource(R.string.tv_wallpaper_commons_category)) },
                    placeholder = { Text(stringResource(R.string.tv_wallpaper_commons_example)) },
                    supportingText = { Text(stringResource(R.string.tv_wallpaper_commons_custom_hint)) },
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(enabled = name != null, onClick = {
                    name?.let(::selectCategory)
                    editingCategory = false
                }) { Text(stringResource(android.R.string.ok)) }
            },
            dismissButton = {
                TextButton(onClick = { editingCategory = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
    if (preview && useCommons && !photos.isNullOrEmpty()) {
        CommonsPreview(photos.orEmpty()) { preview = false }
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
    WallpaperSource.WIKIMEDIA -> R.string.tv_wallpaper_commons
})

@Composable
private fun CommonsPreview(photos: List<CommonsPhoto>, onDismiss: () -> Unit) {
    var index by rememberSaveable { mutableIntStateOf(0) }
    val current = index % photos.size
    val photo = photos[current]
    val context = LocalContext.current
    val artist = remember(photo) {
        HtmlCompat.fromHtml(photo.artistHtml, HtmlCompat.FROM_HTML_MODE_COMPACT).toString().trim()
    }
    NuvioDialog(
        onDismiss = onDismiss,
        title = stringResource(R.string.tv_wallpaper_commons_photo, current + 1, photos.size),
        contentSpacing = 8.dp
    ) {
        AsyncImage(
            model = remember(context, photo) { commonsImageRequest(context, photo.url) },
            contentDescription = photo.title,
            modifier = Modifier.fillMaxWidth().height(176.dp),
            contentScale = ContentScale.Fit
        )
        Text(photo.title, color = NuvioTheme.colors.TextPrimary, maxLines = 1)
        Text(
            listOf(artist, photo.license, photo.licenseUrl).filter(String::isNotBlank).joinToString(" · "),
            color = NuvioTheme.colors.TextSecondary, maxLines = 3
        )
        Text(stringResource(R.string.tv_wallpaper_commons_crop, photo.pageId), color = NuvioTheme.colors.TextSecondary)
        SettingsActionRow(
            title = stringResource(if (photos.size > 1) R.string.tv_wallpaper_commons_next else android.R.string.ok),
            onClick = { if (photos.size > 1) index = (current + 1) % photos.size else onDismiss() }
        )
    }
}
