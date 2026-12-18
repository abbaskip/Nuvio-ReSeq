package com.nuvio.tv.ui.screens.addon

import android.content.Context
import androidx.compose.runtime.*
import com.nuvio.tv.launcher.launcherRowPlacements
import com.nuvio.tv.launcher.tvPrefs

private const val LOCAL = "reseq-device-row:"
private const val LIVE = "reseq-anchor:live"
private const val CONTINUE = "reseq-anchor:continue"
internal val CatalogOrderItem.isDeviceRow get() = key.startsWith(LOCAL)
internal val CatalogOrderItem.isAnchor get() = key == LIVE || key == CONTINUE

internal data class DeviceRow(val key: String, val title: String, val position: Int)

private fun localItem(key: String, title: String, movable: Boolean) = CatalogOrderItem(
    key, key, title, "", typeLabel = "", isDisabled = false,
    canMove = movable, canMoveUp = movable, canMoveDown = movable
)

// The anchors mark the same boundaries used by all three Home layouts. Only the
// original catalogue items ever enter CatalogOrderViewModel or the sync payload.
internal fun mergeDeviceRows(catalogs: List<CatalogOrderItem>, rows: List<DeviceRow>): List<CatalogOrderItem> {
    if (rows.isEmpty()) return catalogs
    val visible = catalogs.count { !it.isDisabled }
    val grouped = rows.groupBy { it.position.coerceIn(-2, visible) }
    return buildList {
        fun appendRows(position: Int) {
            grouped[position]?.forEach { add(localItem(LOCAL + it.key, it.title, true)) }
        }
        appendRows(-2)
        add(localItem(LIVE, "Live TV", false))
        appendRows(-1)
        add(localItem(CONTINUE, "Continue Watching", false))
        var count = 0
        for (item in catalogs) {
            if (!item.isDisabled) appendRows(count++)
            add(item)
        }
        appendRows(count)
    }.withLocalMoveFlags()
}

private fun List<CatalogOrderItem>.withLocalMoveFlags() = mapIndexed { i, item ->
    if (item.isDeviceRow) item.copy(canMoveUp = i > 0, canMoveDown = i < lastIndex) else item
}

internal fun devicePlacements(items: List<CatalogOrderItem>): Map<String, Int> {
    var slot = -2
    val result = linkedMapOf<String,Int>()
    val lastCatalog = items.indexOfLast { !it.isAnchor && !it.isDeviceRow && !it.isDisabled }
    for ((i, item) in items.withIndex()) {
        when {
            item.key == LIVE -> slot = -1
            item.key == CONTINUE -> slot = 0
            item.isDeviceRow -> result[item.key.removePrefix(LOCAL)] =
                if (slot > 0 && i > lastCatalog) Int.MAX_VALUE else slot
            !item.isDisabled -> slot++
        }
    }
    return result
}

internal class DeviceOrderEditor(private val viewModel: CatalogOrderViewModel, private val profile: Int) {
    private var draft by mutableStateOf<CatalogOrderUiState?>(null)
    private var initial: List<String> = emptyList()

    fun display(base: CatalogOrderUiState, rows: List<DeviceRow>): CatalogOrderUiState =
        draft ?: base.copy(items = mergeDeviceRows(base.items, rows))

    fun start(state: CatalogOrderUiState, key: String) {
        val item = state.items.firstOrNull { it.key == key && it.canMove } ?: return
        if (!item.isDeviceRow) viewModel.enterMoveMode(key)
        initial = state.items.map { it.key }
        draft = state.copy(movingKey = key)
    }

    fun move(key: String, direction: Int): Int? {
        val current = draft?.takeIf { it.movingKey == key } ?: return null
        val items = current.items.toMutableList()
        val from = items.indexOfFirst { it.key == key }
        val item = items.getOrNull(from) ?: return null
        var to = from + direction
        val adjacent = items.getOrNull(to) ?: return null
        if (!item.isDeviceRow && !adjacent.isDeviceRow) {
            if (adjacent.isAnchor) return null
            // Preserve the add-on grouping, pinned items and collection rules of the normal editor.
            val newIndex = viewModel.moveDuringDrag(key, direction) ?: return null
            val target = items.filterNot { it.isAnchor || it.isDeviceRow }[newIndex]
            to = items.indexOf(target)
        }
        items.add(to, items.removeAt(from))
        draft = current.copy(items = items.withLocalMoveFlags())
        return to
    }

    fun confirm(c: Context) {
        val items = draft?.items ?: return
        if (initial != items.map { it.key } && items.any { it.isDeviceRow }) {
            val slots = devicePlacements(items)
            val prefs = c.tvPrefs
            synchronized(prefs) {
                val saved = prefs.launcherRowPlacements(profile).map { it.key }.filterNot { it in slots }
                val edit = prefs.edit()
                slots.forEach { (key, slot) -> edit.putInt("slot.$profile.$key", slot) }
                edit.putString("rowOrder.$profile", (slots.keys + saved).joinToString("|")).apply()
            }
        }
        if (viewModel.uiState.value.movingKey != null) viewModel.confirmMove()
        draft = null
    }

    fun cancel() {
        if (viewModel.uiState.value.movingKey != null) viewModel.cancelMove()
        draft = null
    }
}
