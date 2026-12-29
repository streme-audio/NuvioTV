package com.nuvio.tv.ui.screens.home

import org.junit.Assert.assertEquals
import org.junit.Test

class ContinueWatchingRatingsEnrichmentTest {
    private fun nextUp(contentId: String, description: String? = null) = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = contentId,
            contentType = "series",
            name = "Show",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = "$contentId:1:6",
            season = 1,
            episode = 6,
            episodeTitle = "Episode 6",
            episodeDescription = description,
            thumbnail = null,
            lastWatched = 1L,
            sortTimestamp = 1L
        )
    )

    @Test
    fun `an item without meta stays to be enriched when only ratings can change the list`() {
        val withoutMeta = nextUp("tt1")
        val enrichedToTheSame = nextUp("tt2")

        val ids = idsStillToEnrich(
            original = listOf(withoutMeta, enrichedToTheSame),
            enrichedWithoutRatings = listOf(withoutMeta, enrichedToTheSame.copy())
        )

        assertEquals(setOf("tt1"), ids)
    }

    @Test
    fun `nothing is held back when enrichment itself changed the list`() {
        val withoutMeta = nextUp("tt1")

        val ids = idsStillToEnrich(
            original = listOf(withoutMeta, nextUp("tt2")),
            enrichedWithoutRatings = listOf(withoutMeta, nextUp("tt2", description = "Enriched"))
        )

        assertEquals(emptySet<String>(), ids)
    }
}
