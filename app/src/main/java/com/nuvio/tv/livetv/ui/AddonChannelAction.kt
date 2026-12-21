package com.nuvio.tv.livetv.ui

import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import com.nuvio.tv.domain.model.CatalogRow
import com.nuvio.tv.domain.model.MetaPreview
import com.nuvio.tv.livetv.data.AddonLiveChannels
import com.nuvio.tv.livetv.data.LiveTvRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Preserve the exact installation and list when an add-on has multiple configurations. */
data class ChannelOrigin(val baseUrl: String, val catalogId: String, val type: String) {
    constructor(row: CatalogRow) : this(row.addonBaseUrl, row.catalogId, row.apiType)
}

@HiltViewModel
internal class AddonChannelActionViewModel @Inject constructor(val live: LiveTvRepository) : ViewModel()

@Composable
internal fun AddonChannelAction(
    origin: ChannelOrigin,
    item: MetaPreview,
    dismiss: () -> Unit,
    button: @Composable (String, () -> Unit) -> Unit
) {
    if (!AddonLiveChannels.isChannelType(origin.type) || item.id.isBlank() || item.id.startsWith("__placeholder_")) return
    val vm = hiltViewModel<AddonChannelActionViewModel>()
    val catalog by produceState<AddonLiveChannels.Catalog?>(null, origin) {
        value = vm.live.addonCatalogs().singleOrNull {
            it.addon.baseUrl.trimEnd('/') == origin.baseUrl.trimEnd('/') &&
                it.descriptor.id == origin.catalogId && it.descriptor.apiType == origin.type
        }
    }
    val current = catalog ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var saving by remember(origin, item.id) { mutableStateOf(false) }
    button(if (saving) "Adding…" else "Add to Live TV") {
        if (!saving) {
            saving = true
            scope.launch {
                try {
                    val type = item.rawType.trim().takeIf { AddonLiveChannels.isChannelType(it) } ?: origin.type
                    val ref = AddonLiveChannels.reference(type, item.id.trim())
                    val group = vm.live.saveAddonChannels(current, selection = null, pin = ref)
                    Toast.makeText(context, "Saved to Live TV · $group", Toast.LENGTH_SHORT).show()
                    dismiss()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    Toast.makeText(context, e.message ?: "Could not add the channel.", Toast.LENGTH_LONG).show()
                } finally { saving = false }
            }
        }
    }
}
