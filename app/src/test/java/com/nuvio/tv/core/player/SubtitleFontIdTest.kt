package com.nuvio.tv.core.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleFontIdTest {

    @get:org.junit.Rule val folder = org.junit.rules.TemporaryFolder()

    @Test fun `a failed index commit preserves both old files and retry maps both aliases`() {
        val dir = folder.newFolder()
        val ids = listOf(
            "custom-0b7c2f1e-5a3d-4c6b-9e8f-1a2b3c4d5e6f",
            "custom-1b7c2f1e-5a3d-4c6b-9e8f-1a2b3c4d5e6f"
        )
        val bytes = "same font bytes".encodeToByteArray()
        ids.forEach { dir.resolve(it).writeBytes(bytes) }
        dir.resolve("fonts.json").writeText(ids.joinToString(",", "[", "]") { """{"id":"$it","name":"Font"}""" })
        val blockedWrite = dir.resolve("fonts.json.tmp")
        assertTrue(blockedWrite.mkdir())
        assertEquals(ids, SubtitleFontStore(dir).fonts.value.map { it.id })
        assertTrue(ids.all { dir.resolve(it).isFile })
        assertTrue(blockedWrite.delete())
        val recovered = SubtitleFontStore(dir)
        val id = SubtitleFonts.contentId(bytes)
        assertEquals(listOf(id), recovered.fonts.value.map { it.id })
        ids.forEach { assertEquals(id, recovered.currentId(it)) }
        assertTrue(dir.resolve(id).readBytes().contentEquals(bytes))
        ids.forEach { assertEquals(id, SubtitleFontStore(dir).currentId(it)) }
    }

    @Test
    fun `id comes from the file content and matches the mobile app`() {
        val id = SubtitleFonts.contentId("abc".encodeToByteArray())
        assertEquals("custom-ba7816bf-8f01-8fea-8141-40de5dae2223", id)
        assertTrue(SubtitleFonts.isCustom(id))
        assertTrue(SubtitleFonts.isContentId(id))
        assertFalse(SubtitleFonts.isContentId("custom-0b7c2f1e-5a3d-4c6b-9e8f-1a2b3c4d5e6f"))
    }
}
