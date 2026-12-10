package com.android.purebilibili.feature.home

import com.android.purebilibili.core.store.TempFollowStore
import com.android.purebilibili.core.store.TempFollowUp
import kotlin.test.Test
import kotlin.test.assertEquals

class TempFollowStorePolicyTest {

    @Test
    fun boost_movesTempFollowedToFrontAndKeepsRelativeOrder() {
        val items = listOf(1L, 2L, 3L, 4L)

        val boosted = TempFollowStore.boostByTempFollow(items, setOf(3L, 4L), { it })

        assertEquals(listOf(3L, 4L, 1L, 2L), boosted)
    }

    @Test
    fun boost_withoutTempFollowKeepsOriginalList() {
        val items = listOf(5L, 6L, 7L)

        val boosted = TempFollowStore.boostByTempFollow(items, emptySet(), { it })

        assertEquals(items, boosted)
    }

    @Test
    fun boost_withNoMatchingUpKeepsOriginalList() {
        val items = listOf(8L, 9L)

        val boosted = TempFollowStore.boostByTempFollow(items, setOf(1000L), { it })

        assertEquals(items, boosted)
    }

    @Test
    fun encodeDecode_roundTripsEntries() {
        val ups = listOf(
            TempFollowUp(mid = 100L, name = "UP 甲", face = "https://example.com/a.jpg", addedAtMs = 1L),
            TempFollowUp(mid = 200L),
        )

        val decoded = TempFollowStore.decode(TempFollowStore.encode(ups))

        assertEquals(ups, decoded)
    }

    @Test
    fun decode_toleratesEmptyAndMalformedPayloads() {
        assertEquals(emptyList(), TempFollowStore.decode(null))
        assertEquals(emptyList(), TempFollowStore.decode(""))
        assertEquals(emptyList(), TempFollowStore.decode("not-json"))
    }
}
