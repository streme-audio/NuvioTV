package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.testWatchProgress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ContinueWatchingRewatchSeedsTest {

    private val finale = episode(season = 2, episode = 10, lastWatched = 1_000L)
    private val rewatched = episode(season = 1, episode = 5, lastWatched = 2_000L)

    @Test
    fun `a rewatched episode becomes the seed, with its own video id`() {
        val seed = finale.copy(name = "Seed name")

        val moved = rewatchSeeds(seeds = listOf(seed)).getValue(SHOW)

        assertEquals(seed.copy(season = 1, episode = 5, lastWatched = 2_000L, videoId = rewatched.videoId), moved)
    }

    @Test
    fun `a rewatch that reaches the finale leaves the seed alone`() {
        assertTrue(rewatchSeeds(items = listOf(finale.copy(lastWatched = 2_000L))).isEmpty())
    }

    @Test
    fun `an aired episode after the furthest one wins over the rewatch`() {
        assertTrue(rewatchSeeds(hasAiredNext = { it == finale }).isEmpty())
    }

    @Test
    fun `a rewatch counts within the day limit, and always without one`() {
        val limitMs = 60L * 24 * 60 * 60 * 1000

        assertEquals(setOf(SHOW), rewatchSeeds(daysCap = 60, nowMs = rewatched.lastWatched + limitMs).keys)
        assertTrue(rewatchSeeds(daysCap = 60, nowMs = rewatched.lastWatched + limitMs + 1).isEmpty())
        assertEquals(setOf(SHOW), rewatchSeeds(daysCap = 0, nowMs = Long.MAX_VALUE).keys)
    }

    @Test
    fun `only a candidate that kept its rewatched episode is a rewatch`() {
        val furthestSeeds = mapOf(SHOW to finale)

        assertTrue(isRewatchSeed(rewatched, furthestSeeds))
        assertFalse(isRewatchSeed(finale, furthestSeeds))
        assertFalse(isRewatchSeed(rewatched, emptyMap()))
    }

    @Test
    fun `nothing changes with the setting off or a tracker as source`() {
        assertTrue(rewatchSeeds(enabled = false).isEmpty())
    }

    @Test
    fun `only a newer finished regular episode of the same show counts`() {
        val ignored = mapOf(
            "unfinished" to rewatched.copy(progressPercent = 50f),
            "special" to rewatched.copy(season = 0),
            "without season" to rewatched.copy(season = null),
            "without episode" to rewatched.copy(episode = null),
            "older" to rewatched.copy(lastWatched = 999L),
            "as old" to rewatched.copy(lastWatched = 1_000L),
            "another show" to rewatched.copy(contentId = "tt_other"),
        )

        ignored.forEach { (why, item) ->
            assertEquals(why, emptyMap<String, WatchProgress>(), rewatchSeeds(items = listOf(item)))
        }
    }

    @Test
    fun `replacing seeds keeps the others and the order`() {
        val first = finale.copy(contentId = "tt_first")
        val last = finale.copy(contentId = "tt_last")
        val seeds = listOf(first, finale, last)

        assertEquals(listOf(first, rewatched, last), withRewatchSeeds(seeds, mapOf(SHOW to rewatched)))
        assertSame(seeds, withRewatchSeeds(seeds, emptyMap()))
    }

    private fun rewatchSeeds(
        seeds: List<WatchProgress> = listOf(finale),
        items: List<WatchProgress> = listOf(rewatched),
        enabled: Boolean = true,
        daysCap: Int = 0,
        nowMs: Long = 3_000L,
        hasAiredNext: (WatchProgress) -> Boolean = { false },
    ) = rewatchSeedCandidates(seeds, items, enabled, daysCap, nowMs, hasAiredNext)

    private fun episode(season: Int, episode: Int, lastWatched: Long) = testWatchProgress(
        SHOW, "series", videoId = "$SHOW:$season:$episode", season = season, episode = episode,
        lastWatched = lastWatched, progressPercent = 100f
    )

    private companion object {
        const val SHOW = "tt1234567"
    }
}
