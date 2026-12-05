package com.nuvio.tv.mobile

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.util.Base64
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.tv.domain.model.CollectionFolder
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

class MobileCollectionFolderCardTest {
    @get:Rule val compose = createComposeRule()

    @Test fun animatedCoverPlaysOnlyWhenEnabledAndFallsBackToSavedCover() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val gif = File.createTempFile("animated-cover", ".gif", context.cacheDir)
        val poster = File.createTempFile("static-cover", ".png", context.cacheDir)
        try {
            // Two solid frames (red and blue), looping every 700 ms.
            gif.writeBytes(Base64.decode(
                "R0lGODlhAgACAIEAAP8AAAAAAAAAAAAAACH/C05FVFNDQVBFMi4wAwEAAAAh+QQAIwAAACwAAAAA" +
                    "AgACAAAIBgABCAQQEAAh+QQAIwAAACwAAAAAAgACAIEAAP8AAAAAAAAAAAAIBgABCAQQEAA7",
                Base64.DEFAULT))
            val bitmap = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.GREEN)
            poster.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val enabled = mutableStateOf(false)
            val folder = mutableStateOf(CollectionFolder("folder", "Folder", hideTitle = true,
                coverImageUrl = Uri.fromFile(poster).toString(), focusGifUrl = Uri.fromFile(gif).toString()))
            compose.setContent {
                CompositionLocalProvider(LocalAnimatedCollectionCovers provides enabled.value) {
                    MobileCollectionFolderCard(folder.value) {}
                }
            }
            val card = compose.onNodeWithContentDescription("Folder")
            fun awaitColor(color: Int) = compose.waitUntil(10_000) {
                val pixels = card.captureToImage().toPixelMap()
                pixels[pixels.width / 2, pixels.height / 2].toArgb() == color
            }
            awaitColor(Color.GREEN)
            compose.runOnIdle { enabled.value = true }
            awaitColor(Color.RED)
            awaitColor(Color.BLUE)
            compose.runOnIdle { enabled.value = false }
            awaitColor(Color.GREEN)
            compose.runOnIdle {
                folder.value = folder.value.copy(focusGifEnabled = false)
                enabled.value = true
            }
            awaitColor(Color.GREEN)
        } finally {
            gif.delete()
            poster.delete()
        }
    }

    @Test fun savedCoverIsDisplayedAndOpensTheFolderWithItsCaptionHidden() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = File.createTempFile("folder-cover", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.MAGENTA)
            file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val folder = CollectionFolder("netflix", "Netflix", coverImageUrl = Uri.fromFile(file).toString(), hideTitle = true)
            var opened = false
            compose.setContent { MobileCollectionFolderCard(folder) { opened = true } }

            val card = compose.onNodeWithContentDescription(folder.title)
            compose.waitUntil(10_000) {
                val pixels = card.captureToImage().toPixelMap()
                pixels[pixels.width / 2, pixels.height / 2].toArgb() == Color.MAGENTA
            }
            compose.onNodeWithText(folder.title).assertDoesNotExist()
            card.performClick()
            compose.runOnIdle { assertTrue(opened) }
        } finally {
            file.delete()
        }
    }
}
