package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.repository.MDBListRepository
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.MDBListRatings
import com.nuvio.tv.domain.model.MDBListRatingsResult
import com.nuvio.tv.domain.model.MDBListSettings
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.model.WatchProgress
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn

/**
 * Ratings must not change which items Nuvio counts as enriched. Runs Nuvio's own (private) functions on a mocked view
 * model, not on a constructed one: its constructor changes with almost every Nuvio version.
 */
class ContinueWatchingRatingsEnrichmentTest {
    private val ratings = MDBListRatings(imdb = 8.0)
    private val nextUpOverlay = ConcurrentHashMap<String, NextUpInfo>()
    private val inProgressOverlay = ConcurrentHashMap<String, ContinueWatchingItem.InProgress>()
    private val metaCache = mutableMapOf<String, CwMetaSummary?>()
    private val missingMeta = mutableMapOf<String, Long>()
    private val state = MutableStateFlow(HomeUiState())
    private var found: MDBListRatings? = ratings

    private val viewModel = mockk<HomeViewModel>(relaxed = true) {
        every { cwEnrichedNextUpOverlay } returns nextUpOverlay
        every { cwEnrichedInProgressOverlay } returns inProgressOverlay
        every { cwMetaCache } returns metaCache
        every { cwMetaNegativeCacheTimestamps } returns missingMeta
        every { _uiState } returns state
        every { currentTmdbSettings } returns TmdbSettings(enabled = false)
        every { currentMdbListSettings } returns MDBListSettings(enabled = true, showOnHero = true)
        every { continueWatchingSortMode } returns ContinueWatchingSortMode.entries.first()
        every { getCloseable<AutoCloseable>(any()) } returns null // lets viewModelScope create a real scope
        // Another profile than the one below, so that saving to disk stops at once.
        every { profileManager } returns mockk(relaxed = true) { every { activeProfileId } returns MutableStateFlow(2) }
        // Not relaxed: a lookup throws, which counts as no episode rating.
        every { imdbEpisodeRatingsRepository } returns mockk()
        every { mdbListRepository } returns mockk<MDBListRepository> {
            every { isAvailable(any()) } returns true
            coEvery { getRatingsForMeta(any(), any(), any()) } answers { found?.let { MDBListRatingsResult(it, true) } }
        }
    }

    @Test
    fun `an item that only gained ratings shows them but is not saved as enriched`() {
        val row = listOf(nextUp("tt1").withoutMeta(), inProgress("tt2").withoutMeta())

        val changed = enrich(row)

        assertEquals(listOf(ratings, ratings), shownRatings())
        assertTrue("both must be tried again", nextUpOverlay.isEmpty() && inProgressOverlay.isEmpty())
        assertEquals("nothing to save on disk", false, changed)
    }

    @Test
    fun `an item with meta that brought nothing new is not saved either`() {
        val row = listOf(nextUp("tt1").withoutMeta(), inProgress("tt2").withMeta(name = "Show"))

        enrich(row)

        assertEquals(listOf(ratings, ratings), shownRatings())
        assertTrue("Nuvio saves nothing when nothing changed", nextUpOverlay.isEmpty() && inProgressOverlay.isEmpty())
    }

    @Test
    fun `when Nuvio changes one item the whole row is saved, as without ratings`() {
        val row = listOf(nextUp("tt1").withoutMeta(), nextUp("tt3").withMeta(name = "Better name"))

        assertEquals(true, enrich(row))

        assertEquals(setOf("tt1", "tt3"), nextUpOverlay.keys)
        assertEquals("Better name", nextUpOverlay["tt3"]?.name)
        assertEquals(listOf(ratings, ratings), shownRatings())
    }

    @Test
    fun `the next cycle starts with the ratings on screen and keeps them when a lookup fails`() {
        val row = listOf(nextUp("tt1").withoutMeta(), inProgress("tt2").withoutMeta())
        enrich(row)

        val nextRow = applyOverlay(row)
        assertEquals("no flicker before the lookup", state.value.continueWatchingItems, nextRow)

        found = null
        nextUpOverlay["tt1"] = (row[0] as ContinueWatchingItem.NextUp).info // saved by an earlier cycle without ratings
        state.value = state.value.copy(continueWatchingItems = nextRow)
        enrich(nextRow, show = false)
        assertEquals(listOf(ratings, ratings), shownRatings())
    }

    @Test
    fun `another episode does not take over the ratings`() {
        val other = nextUp("tt1").let { it.copy(info = it.info.copy(seedEpisode = 6)) }

        assertEquals(listOf(other), listOf<ContinueWatchingItem>(other).withRatingsFrom(listOf(nextUp("tt1", ratings))))
    }

    private fun shownRatings() = state.value.continueWatchingItems.map {
        when (it) {
            is ContinueWatchingItem.InProgress -> it.mdbListRatings
            is ContinueWatchingItem.NextUp -> it.info.mdbListRatings
        }
    }

    private fun enrich(row: List<ContinueWatchingItem>, show: Boolean = true): Any? {
        if (show) state.value = HomeUiState(continueWatchingItems = row)
        return callPrivate("enrichVisibleContinueWatchingItems", row, null, 1)
    }

    @Suppress("UNCHECKED_CAST")
    private fun applyOverlay(row: List<ContinueWatchingItem>) =
        callPrivate("applyContinueWatchingEnrichmentOverlay", row) as List<ContinueWatchingItem>

    private fun callPrivate(name: String, vararg args: Any?): Any? = runBlocking {
        val function = Class.forName("com.nuvio.tv.ui.screens.home.HomeViewModelContinueWatchingKt")
            .declaredMethods.single { it.name == name }.apply { isAccessible = true }
        suspendCoroutineUninterceptedOrReturn { function.invoke(null, viewModel, *args, it) }
    }

    private fun <T : ContinueWatchingItem> T.withoutMeta(): T = apply {
        metaCache["${contentType()}:${contentId()}"] = null
        missingMeta["${contentType()}:${contentId()}"] = 0L
    }

    private fun <T : ContinueWatchingItem> T.withMeta(name: String): T = apply {
        metaCache["${contentType()}:${contentId()}"] = CwMetaSummary(
            id = contentId(), name = name, poster = null, backdropUrl = null, logo = null, description = null,
            genres = emptyList(), releaseInfo = null, imdbRating = null, language = null, country = null, videos = emptyList()
        )
    }

    private fun nextUp(contentId: String, ratings: MDBListRatings? = null) = ContinueWatchingItem.NextUp(
        NextUpInfo(
            contentId = contentId, contentType = "series", name = "Show", poster = null, backdrop = null, logo = null,
            videoId = "$contentId:1:6", season = 1, episode = 6, episodeTitle = "Episode 6", thumbnail = null,
            lastWatched = 1L, sortTimestamp = 1L, seedSeason = 1, seedEpisode = 5, mdbListRatings = ratings
        )
    )

    private fun inProgress(contentId: String) = ContinueWatchingItem.InProgress(
        WatchProgress(
            contentId = contentId, contentType = "series", name = "Show", poster = null, backdrop = null, logo = null,
            videoId = "$contentId:1:2", season = 1, episode = 2, episodeTitle = null, position = 10L, duration = 100L, lastWatched = 1L
        )
    )
}
