package com.nuvio.tv.ui.wallpaper

import com.nuvio.tv.domain.model.WallpaperPreferences
import com.nuvio.tv.domain.model.WallpaperSource
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CommonsWallpapersTest {
    private val thumb = "https://thumb.wikimedia.org/wikipedia/commons/thumb/3/37/Canals.jpg/1920px-Canals.jpg"
    private fun page(url: String = thumb, width: Int = 3840, height: Int = 2160, mime: String = "image/jpeg") =
        """{"pageid":42,"title":"File:Canals.jpg","imageinfo":[{"mime":"$mime","width":$width,"height":$height,
            "thumburl":"$url","extmetadata":{"Artist":{"value":"Alice"},"LicenseShortName":{"value":"CC BY 4.0"},
            "LicenseUrl":{"value":"https://creativecommons.org/licenses/by/4.0/"}}}]}"""

    private fun photos(vararg pages: String) =
        parseCommonsPhotos("""{"query":{"pages":[${pages.joinToString()}]}}""")

    @Test fun categoryInputIsEncodedAsOneParameter() {
        val url = commonsRequest(" Category:Cities_&_Towns ").url
        assertEquals("commons.wikimedia.org", url.host)
        assertEquals("Category:Cities & Towns", url.queryParameter("gcmtitle"))
        assertEquals("1920", url.queryParameter("iiurlwidth"))
        assertEquals("50", url.queryParameter("gcmlimit"))
        assertNull(commonsCategoryName("Category:  "))
        assertNull(commonsCategoryName("https://example.org/wiki/Category:Cities"))
        assertNull(commonsCategoryName("a|b"))
    }

    @Test fun onlyTvSizedLandscapePhotosAreIncluded() {
        val entries = photos("{}", page(), page(), page(width = 1280, height = 720),
            page(width = 2160, height = 3840), page(height = 950), page(mime = "image/gif"))
        assertEquals(CommonsPhoto(thumb, "Canals.jpg", "Alice", "CC BY 4.0",
            "https://creativecommons.org/licenses/by/4.0/", 42L), entries.single())
    }

    @Test fun invalidAndOffSiteImagesAreIgnored() {
        assertTrue(photos(page(""), page(thumb.replace("https:", "http:")),
            page(thumb.replace(".org/", ".org.example.com/")), page(thumb.replace("/thumb/", "/")),
            page(thumb.replace("https://", "https://name@")), page(thumb.replace(".org/", ".org:8080/"))).isEmpty())
        assertTrue(parseCommonsPhotos("""{"batchcomplete":true}""").isEmpty())
        assertEquals(1, photos(page(thumb.replace("thumb.wikimedia", "upload.wikimedia"))).size)
    }

    @Test fun existingRedditSettingsKeepTheirSourceAndRotation() {
        val old = Json.decodeFromString<WallpaperPreferences>(
            """{"source":"REDDIT","subreddit":"MostBeautiful","rotationMinutes":15}""")
        assertEquals(WallpaperSource.REDDIT, old.source)
        assertEquals("MostBeautiful", old.subreddit)
        assertEquals(15, old.rotationMinutes)
        assertEquals("Featured pictures of cityscapes", old.commonsCategory)
    }
}
