package com.nuvio.tv.mobile

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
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
