package com.nuvio.tv.ui.screens.settings

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.tv.R
import com.nuvio.tv.domain.model.AmbientModeSettings
import com.nuvio.tv.domain.model.ScreensaverSource
import com.nuvio.tv.ui.screens.ambient.LocalAmbientIdleController
import com.nuvio.tv.ui.wallpaper.localImageCandidates
import com.nuvio.tv.ui.wallpaper.persistImageGrants
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AmbientModeSettingsCard(
    viewModel: AmbientModeSettingsViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val settings = uiState.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = LocalAmbientIdleController.current
    var showSources by remember { mutableStateOf(false) }
    val sources = listOf(
        SettingsPickerOption(ScreensaverSource.CATALOGS, stringResource(R.string.screensaver_catalogs)),
        SettingsPickerOption(ScreensaverSource.PHOTOS, stringResource(R.string.screensaver_photos),
            stringResource(R.string.screensaver_photos_hint)),
        SettingsPickerOption(ScreensaverSource.FOLDER, stringResource(R.string.screensaver_folder),
            stringResource(R.string.screensaver_folder_hint)),
        SettingsPickerOption(ScreensaverSource.SYSTEM, stringResource(R.string.screensaver_system),
            stringResource(R.string.screensaver_system_hint))
    )
    fun selectImages(source: ScreensaverSource, files: List<Uri>) {
        if (files.isEmpty()) return
        scope.launch {
            val locations = withContext(Dispatchers.IO) {
                val granted = persistImageGrants(context, files).mapTo(mutableSetOf(), Uri::toString)
                granted.takeIf { localImageCandidates(context, it, source == ScreensaverSource.FOLDER).isNotEmpty() }
            }
            if (locations == null) Toast.makeText(context, R.string.screensaver_no_photos, Toast.LENGTH_LONG).show()
            else viewModel.setSource(source, locations)
        }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) {
        selectImages(ScreensaverSource.PHOTOS, it)
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) {
        selectImages(ScreensaverSource.FOLDER, listOfNotNull(it))
    }
    var showTimeoutDialog by remember { mutableStateOf(false) }
    var showCatalogsDialog by remember { mutableStateOf(false) }
    val selectedCatalogs = settings.catalogKeys.filter { key -> uiState.catalogs.any { it.key == key } }

    SettingsGroupCard(
        modifier = Modifier.fillMaxWidth(),
        title = stringResource(R.string.ambient_mode_title),
        subtitle = stringResource(R.string.ambient_mode_subtitle)
    ) {
        SettingsActionRow(
            title = stringResource(R.string.screensaver_source),
            value = sources.first { it.value == settings.source }.title,
            onClick = { showSources = true }
        )
        if (settings.enabled) {
            SettingsActionRow(
                title = stringResource(R.string.ambient_mode_timeout),
                subtitle = stringResource(R.string.ambient_mode_timeout_subtitle),
                value = timeoutLabel(settings.timeoutMinutes),
                onClick = { showTimeoutDialog = true }
            )
        }
        if (settings.source == ScreensaverSource.CATALOGS) {
            SettingsActionRow(
                title = stringResource(R.string.ambient_mode_catalogs),
                subtitle = stringResource(R.string.ambient_mode_catalogs_subtitle),
                value = if (selectedCatalogs.isEmpty()) {
                    stringResource(R.string.ambient_mode_catalogs_default)
                } else {
                    stringResource(
                        R.string.ambient_mode_catalogs_count,
                        selectedCatalogs.size,
                        AmbientModeSettings.MAX_CATALOGS
                    )
                },
                enabled = uiState.catalogs.isNotEmpty(),
                onClick = { showCatalogsDialog = true }
            )
        }
        if (!settings.enabled) {
            SettingsActionRow(
                title = stringResource(R.string.screensaver_system_settings),
                subtitle = stringResource(R.string.screensaver_system_hint),
                onClick = {
                    val opened = listOf(
                        Settings.ACTION_DREAM_SETTINGS,
                        "com.google.android.tv.settings.ambient",
                        Settings.ACTION_SETTINGS
                    ).any { action ->
                        try {
                            context.startActivity(Intent(action))
                            true
                        } catch (_: ActivityNotFoundException) {
                            false
                        } catch (_: SecurityException) {
                            false
                        }
                    }
                    if (!opened) Toast.makeText(context, R.string.screensaver_system_unavailable, Toast.LENGTH_LONG).show()
                }
            )
        } else if (controller != null) {
            SettingsActionRow(title = stringResource(R.string.screensaver_preview), onClick = controller::show)
        }
    }

    if (showSources) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.screensaver_source),
            options = sources,
            selectedValue = settings.source,
            onOptionSelected = { source ->
                showSources = false
                fun <T> pick(launcher: ActivityResultLauncher<T>, input: T) {
                    try {
                        // Some Android TVs advertise a documents activity that only displays an error.
                        val intent = launcher.contract.createIntent(context, input)
                        if (intent.resolveActivity(context.packageManager)?.packageName == "com.android.tv.frameworkpackagestubs") {
                            throw ActivityNotFoundException()
                        }
                        launcher.launch(input)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, R.string.tv_wallpaper_picker_unavailable, Toast.LENGTH_LONG).show()
                    } catch (_: SecurityException) {
                        Toast.makeText(context, R.string.tv_wallpaper_access_unavailable, Toast.LENGTH_LONG).show()
                    }
                }
                when (source) {
                    ScreensaverSource.PHOTOS -> pick(photos, PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    ScreensaverSource.FOLDER -> pick(folder, null)
                    else -> viewModel.setSource(source)
                }
            },
            onDismiss = { showSources = false },
            maxHeight = 400.dp
        )
    }

    if (showTimeoutDialog) {
        SettingsSingleChoiceDialog(
            title = stringResource(R.string.ambient_mode_timeout),
            subtitle = stringResource(R.string.ambient_mode_timeout_subtitle),
            options = AmbientModeSettings.TIMEOUT_OPTIONS_MINUTES.map { minutes ->
                SettingsPickerOption(minutes, timeoutLabel(minutes))
            },
            selectedValue = settings.timeoutMinutes,
            onOptionSelected = { minutes ->
                viewModel.setTimeoutMinutes(minutes)
                showTimeoutDialog = false
            },
            onDismiss = { showTimeoutDialog = false },
            maxHeight = 360.dp
        )
    }

    if (showCatalogsDialog) {
        SettingsMultiChoiceDialog(
            title = stringResource(R.string.ambient_mode_catalogs),
            subtitle = stringResource(R.string.ambient_mode_catalogs_dialog_subtitle),
            options = uiState.catalogs.map { catalog ->
                SettingsPickerOption(catalog.key, catalog.title, description = catalog.source)
            },
            selectedValues = selectedCatalogs,
            onValuesSelected = { keys ->
                viewModel.setCatalogKeys(keys)
                showCatalogsDialog = false
            },
            onDismiss = { showCatalogsDialog = false },
            width = 620.dp,
            maxHeight = 460.dp,
            maxSelections = AmbientModeSettings.MAX_CATALOGS
        )
    }
}

@Composable
private fun timeoutLabel(minutes: Int): String =
    pluralStringResource(R.plurals.ambient_mode_timeout_minutes, minutes, minutes)
