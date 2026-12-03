package com.nuvio.tv.ui.screens.detail

internal fun seasonTabOrder(seasons: List<Int>): List<Int> =
    seasons.filter { it > 0 }.sorted() + seasons.filter { it == 0 }

internal fun seasonEdgeDirection(
    pressedRight: Boolean, rtl: Boolean, focusedKey: String?, firstKey: String?, lastKey: String?
): Int {
    if (focusedKey == null) return 0
    val forward = pressedRight != rtl
    return when {
        forward && focusedKey == lastKey -> 1
        !forward && focusedKey == firstKey -> -1
        else -> 0
    }
}
