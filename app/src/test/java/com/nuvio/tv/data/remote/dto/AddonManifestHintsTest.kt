package com.nuvio.tv.data.remote.dto

import com.squareup.moshi.Moshi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AddonManifestHintsTest {
    private val adapter = Moshi.Builder().add(AddonBehaviorHintsAdapterFactory).build()
        .adapter(AddonManifestDto::class.java)

    private fun decode(field: String) = requireNotNull(adapter.fromJson(
        """{"id":"a","name":"Example","version":"1",$field"types":["movie"]}"""
    ))

    @Test fun malformedOrAbsentHintsPreserveTheRestOfTheManifest() {
        for (field in listOf("", """"behaviorHints":false,""", """"behaviorHints":["bad"],""",
            """"behaviorHints":"bad",""", """"behaviorHints":null,""")) {
            val manifest = decode(field)
            assertNull(manifest.behaviorHints)
            assertEquals(listOf("movie"), manifest.types)
        }
    }

    @Test fun objectHintsKeepTheirValues() {
        assertEquals(true, decode(""""behaviorHints":{"configurable":true},""").behaviorHints?.configurable)
    }
}
