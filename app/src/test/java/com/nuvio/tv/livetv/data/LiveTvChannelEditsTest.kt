package com.nuvio.tv.livetv.data

import com.nuvio.tv.livetv.model.LiveChannel
import com.nuvio.tv.livetv.model.LiveUserState
import org.junit.Assert.*
import org.junit.Test

class LiveTvChannelEditsTest {
    private val hd = LiveChannel("p|sport|HD", "p", "Provider", "HD", "sport", null,
        null, "g", "Sports", 1, "url")
    private val sd = hd.copy(key = "p|sport|SD", name = "SD", number = 2)

    @Test fun `one exact edit shares all unaffected variants even with the same tvg id`() {
        val channels = listOf(hd, sd)
        assertSame(channels, applyChannelEdits(channels, LiveUserState(), emptyMap()))
        val user = LiveUserState(channelNames = mapOf(hd.key to "Mine"), channelNumbers = mapOf(hd.key to 9))
        val result = applyChannelEdits(channels, user, mapOf(hd.key to "Cleaned"))
        assertEquals(hd.copy(name = "Mine", number = 9), result.first())
        assertSame(sd, result.last())
    }

    @Test fun `missing provider key carries edits forward and group renames still apply`() {
        val user = LiveUserState(channelNames = mapOf("p|sport|Old" to "Mine"),
            channelNumbers = mapOf("p|sport|Old" to 4), groupNames = mapOf("g" to "Games"))
        assertEquals(hd.copy(name = "Mine", number = 4, group = "Games"),
            applyChannelEdits(listOf(hd), user, emptyMap()).single())
    }
}
