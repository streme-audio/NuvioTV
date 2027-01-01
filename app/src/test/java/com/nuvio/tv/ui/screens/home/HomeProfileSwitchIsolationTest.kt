package com.nuvio.tv.ui.screens.home

import android.content.Context
import androidx.lifecycle.viewModelScope
import com.nuvio.tv.MainDispatcherRule
import com.nuvio.tv.cachedInProgress
import com.nuvio.tv.cachedNextUp
import com.nuvio.tv.core.calendar.CalendarRepository
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.StartupSyncService
import com.nuvio.tv.data.local.AuthSessionNoticeDataStore
import com.nuvio.tv.data.local.CachedInProgressItem
import com.nuvio.tv.data.local.CachedNextUpItem
import com.nuvio.tv.data.local.ContinueWatchingEnrichmentCache
import com.nuvio.tv.data.local.EpisodeShuffleProfile
import com.nuvio.tv.data.local.EpisodeShuffleStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchProgressSource
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.data.mediaserver.ServerMediaKind
import com.nuvio.tv.data.mediaserver.meta
import com.nuvio.tv.data.simkl.SimklSyncRepository
import com.nuvio.tv.data.simkl.SimklSyncState
import com.nuvio.tv.domain.model.ContinueWatchingSortMode
import com.nuvio.tv.domain.model.DetailImdbRatingsVisibility
import com.nuvio.tv.domain.model.EpisodeShuffle
import com.nuvio.tv.domain.model.EpisodeShuffleSettings
import com.nuvio.tv.domain.model.LibrarySourceMode
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.TmdbSettings
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.LibraryRepository
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import com.nuvio.tv.inMemoryStoreFactory
import com.nuvio.tv.profileManagerMock
import com.nuvio.tv.testWatchProgress
import com.nuvio.tv.ui.navigation.NavSessionViewModelStoreHolder
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
class HomeProfileSwitchIsolationTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule(UnconfinedTestDispatcher())

    private val created = mutableListOf<HomeViewModel>()
    private val tempDirs = mutableListOf<File>()

    @After
    fun tearDown() = runBlocking {
        created.forEach { it.cancelScope() }
        created.clear()
        tempDirs.forEach { it.deleteRecursively() }
        tempDirs.clear()
        HeroBackdropState.reset()
    }

    @Test
    fun `catalog reconciliation keeps a Details change after the observer took its snapshot`() =
        runTest(mainDispatcherRule.dispatcher) {
            withViewModel(newViewModel(profileManagerMock())) { vm ->
                val holder = vm.watchedSeriesStateHolder
                holder.loadFromDisk(1)
                holder.update(setOf("tt_catalog", "tt_old"))
                val snapshot = holder.fullyWatchedSeriesIds.value
                vm.cwBadgeEpisodeCache["series:tt_catalog"] = setOf(1 to 1)
                holder.updateIdsWithValidation(setOf("tt_old", "tt_details"), 1) { it - "tt_old" + "tt_details" }

                val result = vm.reconcileFullyWatchedFromLocalItems(snapshot, emptyList(), listOf("tt_catalog"), 1)

                assertEquals(setOf("tt_details"), result)
                assertEquals(result, holder.fullyWatchedSeriesIds.value)
                assertTrue(holder.isSeriesValidationFresh("tt_catalog"))
            }
        }

    @Test
    fun `CW disk-snapshot restore publishes nothing once another profile is active, before Home's switch handler runs`() =
        runTest(mainDispatcherRule.dispatcher) {
            val activeProfileId = QueuedSwitchProfileFlow(1)
            // Switch during dismissed-keys read, after init has captured profile 1 and before Home's collector sees it.
            val initDone = CompletableDeferred<Unit>()
            val switchPending = AtomicBoolean(true)
            val dismissedKeys = flow {
                if (switchPending.getAndSet(false)) { initDone.await(); activeProfileId.switchTo(2) }
                emit(emptySet<String>())
            }
            val cwCache = emptyCwCache().also {
                coEvery { it.getInProgressSnapshot(1) } returns listOf(cachedInProgress("tt_p1_stale", "Stale Profile 1"))
            }
            withViewModel(
                newViewModel(
                    profileManagerMock(activeProfileId),
                    cwEnrichmentCache = cwCache,
                    watchProgressRepository = defaultWatchProgressRepository(progressProviderResolved = false),
                    dismissedNextUpKeys = dismissedKeys
                )
            ) { viewModel ->
                val publishedCw = CopyOnWriteArrayList<List<ContinueWatchingItem>>()
                val resolvedFlags = CopyOnWriteArrayList<Boolean>()
                backgroundScope.launch { viewModel._uiState.collect { if (it.continueWatchingItems.isNotEmpty()) publishedCw += it.continueWatchingItems } }
                backgroundScope.launch { viewModel._initialCwResolved.collect { resolvedFlags += it } }
                fun assertNothingPublished() {
                    assertTrue(publishedCw.isEmpty() && viewModel._uiState.value.continueWatchingItems.isEmpty())
                    assertFalse(resolvedFlags.any { it })
                }
                initDone.complete(Unit)
                runCurrent()
                val p1RestoreJob = viewModel.cwSnapshotRestoreJob!!
                awaitRealTime { p1RestoreJob.join() }
                runCurrent()

                assertFalse("the restore must have read the dismissed keys", switchPending.get())
                assertFalse("Home has not been told of the switch yet", p1RestoreJob.isCancelled)
                assertNothingPublished()

                activeProfileId.deliver()
                runCurrent()
                awaitRealTime { viewModel.cwSnapshotRestoreJob?.join() }
                runCurrent()
                assertNotSame(p1RestoreJob, viewModel.cwSnapshotRestoreJob)
                assertNothingPublished()
            }
        }

    @Test
    fun `a hidden release schedules a refresh without a card and switching profiles cancels it`() =
        runTest(mainDispatcherRule.dispatcher) {
            val active = MutableStateFlow(1)
            val repo = defaultWatchProgressRepository(progressProviderResolved = false)
            withViewModel(newViewModel(profileManagerMock(active), emptyCwCache(), watchProgressRepository = repo)) { vm ->
                runCurrent()
                val initial = vm.cwPipelineRefreshTrigger.value
                vm.cwNoNextUpSeeds.value = mapOf("show1" to System.currentTimeMillis() + 60_000L)
                advanceTimeBy(62_000L)
                assertEquals(initial + 1, vm.cwPipelineRefreshTrigger.value)

                active.value = 2
                runCurrent()
                assertTrue(vm.cwNoNextUpSeeds.value.isEmpty())
                val afterSwitch = vm.cwPipelineRefreshTrigger.value
                advanceTimeBy(62_000L)
                assertEquals(afterSwitch, vm.cwPipelineRefreshTrigger.value)
            }
        }

    @Test
    fun `a profile hiding unaired episodes skips a stale card and retries a remapped seed at airtime`() =
        runTest(mainDispatcherRule.dispatcher) {
            val seed = testWatchProgress("tt1234567", "series", season = 1, episode = 3, progressPercent = 100f)
            val remapped = seed.copy(episode = 1)
            val seedKey = buildNextUpSeedCacheKey(seed, false)
            val remappedKey = buildNextUpSeedCacheKey(remapped, false)
            val cache = emptyCwCache().also {
                val stale = cachedNextUp(seed.contentId, hasAired = false).copy(released = "2099-01-01T01:00:00Z")
                coEvery { it.getNextUpSnapshot(1) } returns listOf(stale)
                coEvery { it.getNoNextUpSeeds(1) } returns mapOf(seedKey to 1L)
            }
            val ready = MutableStateFlow(false)
            val repo = defaultWatchProgressRepository().also {
                every { it.progressProviderResolved } returns ready
                every { it.observeNextUpSeeds() } returns MutableStateFlow(listOf(seed))
                every { it.activeProviderContinueWatchingCutoffEpochMs(any(), any()) } returns null
                every { it.shouldUseAsNextUpSeed(any(), any()) } returns true
                coEvery { it.prepareNextUpSeed(seed) } returns remapped
            }
            withViewModel(newViewModel(profileManagerMock(), cache, watchProgressRepository = repo, showUnaired = false)) { vm ->
                runCurrent()
                awaitRealTime { vm.cwSnapshotRestoreJob?.join() }
                assertTrue(vm._uiState.value.continueWatchingItems.isEmpty())

                val videos = listOf(video(seed.contentId, 1), video(seed.contentId, 2))
                vm.cwMetaCache["series:${seed.contentId}"] = sampleMeta(seed.contentId, "Show", videos)
                vm.cwNextUpResolutionCache[remappedKey] = null
                vm.cwNextUpNegativeCacheTimestamps[remappedKey] = android.os.SystemClock.elapsedRealtime()
                ready.value = true
                pumpUntil { vm.cwNextUpResolutionCache[remappedKey] != null }
                assertEquals(2, vm.cwNextUpResolutionCache[remappedKey]?.episode)
            }
        }

    @Test
    fun `CW disk-snapshot restore in flight for profile 1 is cancelled on switch and never publishes`() =
        runTest(mainDispatcherRule.dispatcher) {
            val activeProfileId = MutableStateFlow(1)
            val p1ReadStarted = CompletableDeferred<Unit>()
            val p1ReadGate = CompletableDeferred<List<CachedInProgressItem>>()
            val cwCache = emptyCwCache().also {
                coEvery { it.getInProgressSnapshot(1) } coAnswers { p1ReadStarted.complete(Unit); p1ReadGate.await() }
            }
            withViewModel(
                newViewModel(
                    profileManagerMock(activeProfileId),
                    cwEnrichmentCache = cwCache,
                    watchProgressRepository = defaultWatchProgressRepository(progressProviderResolved = false)
                )
            ) { viewModel ->
                val publishedCw = CopyOnWriteArrayList<List<ContinueWatchingItem>>()
                backgroundScope.launch { viewModel._uiState.collect { if (it.continueWatchingItems.isNotEmpty()) publishedCw += it.continueWatchingItems } }
                val resolvedFlags = CopyOnWriteArrayList<Boolean>()
                backgroundScope.launch { viewModel._initialCwResolved.collect { resolvedFlags += it } }
                runCurrent()
                val initialLoad = checkNotNull(viewModel.initialWatchedSeriesLoadJob)
                awaitRealTime { initialLoad.join() }
                assertFalse(initialLoad.isCancelled)
                awaitRealTime { p1ReadStarted.await() }
                val p1RestoreJob = viewModel.cwSnapshotRestoreJob!!
                assertTrue(p1RestoreJob.isActive)

                activeProfileId.value = 2
                runCurrent()
                assertNotSame(p1RestoreJob, viewModel.cwSnapshotRestoreJob)
                p1ReadGate.complete(listOf(cachedInProgress("tt_p1_stale", "Stale Profile 1")))
                awaitRealTime { p1RestoreJob.join() }
                awaitRealTime { viewModel.cwSnapshotRestoreJob?.join() }
                runCurrent()

                assertTrue("Profile switch must cancel profile 1's restore job", p1RestoreJob.isCancelled)
                assertTrue(publishedCw.isEmpty() && viewModel._uiState.value.continueWatchingItems.isEmpty())
                assertFalse(resolvedFlags.any { it })
                assertFalse(viewModel._initialCwResolved.value)
            }
        }

    @Test
    fun `a profile switch while Home lives drops profile 1's rows, hero backdrop and cancelled pipeline output`() =
        runTest(mainDispatcherRule.dispatcher) {
            val activeProfileId = MutableStateFlow(1)
            val seedsReadStarted = CompletableDeferred<Unit>()
            val seedsReadGate = CompletableDeferred<Map<String, Long>>()
            val cwCache = emptyCwCache().also {
                coEvery { it.getNoNextUpSeeds(1) } coAnswers { seedsReadStarted.complete(Unit); seedsReadGate.await() }
            }
            val progress = MutableStateFlow(listOf(testWatchProgress("tt_p1_movie", name = "Profile 1 Movie", lastWatched = 2_000L)))
            val repo = defaultWatchProgressRepository().also {
                every { it.allProgress } returns progress
                every { it.activeProviderContinueWatchingCutoffEpochMs(any(), any()) } returns null
            }
            withViewModel(newViewModel(profileManagerMock(activeProfileId), cwEnrichmentCache = cwCache, watchProgressRepository = repo)) { viewModel ->
                runCurrent()
                awaitRealTime { seedsReadStarted.await() }
                assertTrue(viewModel._uiState.value.continueWatchingItems.isEmpty())
                val upcoming = sampleNextUpInfo("tt_p1_upcoming", "Profile 1 Upcoming").copy(hasAired = false, airDateLabel = "Fri")
                viewModel._uiState.update {
                    it.copy(
                        continueWatchingItems = listOf(ContinueWatchingItem.NextUp(sampleNextUpInfo("tt_p1_next", "Profile 1 Next"))),
                        upcomingItems = listOf(ContinueWatchingItem.NextUp(upcoming))
                    )
                }
                val profile1Backdrop = "https://image.example/profile1_hero_backdrop.jpg"
                HeroBackdropState.update(profile1Backdrop)
                runCurrent()
                assertEquals(profile1Backdrop, HeroBackdropState.lastDisplayedUrl)

                activeProfileId.value = 2
                progress.value = emptyList()
                runCurrent()
                seedsReadGate.complete(emptyMap())
                runCurrent()

                assertTrue(viewModel._uiState.value.continueWatchingItems.none { it.contentId() in setOf("tt_p1_next", "tt_p1_movie") })
                assertFalse(viewModel._initialCwResolved.value)
                assertNotEquals(1, viewModel.cwNoNextUpSeedsProfileId)
                assertEquals(emptyList<ContinueWatchingItem>(), viewModel._uiState.value.upcomingItems)
                assertHeroSeedDropped()

                val profile2Backdrop = "https://image.example/profile2_hero_backdrop.jpg"
                HeroBackdropState.update(profile2Backdrop)
                runCurrent()
                assertEquals(profile2Backdrop, HeroBackdropState.lastDisplayedUrl)
                activeProfileId.value = 1
                runCurrent()
                assertHeroSeedDropped()
            }
        }

    @Test
    fun `the end of a nav session and a new Home session each drop the hero backdrop seed`() =
        runTest(mainDispatcherRule.dispatcher) {
            HeroBackdropState.update("https://image.example/session_hero_backdrop.jpg")
            NavSessionViewModelStoreHolder().apply { viewModelStore; endSession() }
            assertHeroSeedDropped()

            val profile1Backdrop = "https://image.example/profile1_hero_backdrop.jpg"
            val activeProfileId = MutableStateFlow(1)
            val profile1Home = newViewModel(profileManagerMock(activeProfileId))
            runCurrent()
            HeroBackdropState.update(profile1Backdrop)
            runCurrent()
            assertEquals(profile1Backdrop, HeroBackdropState.lastDisplayedUrl)

            profile1Home.cancelScope()
            activeProfileId.value = 2
            withViewModel(newViewModel(profileManagerMock(activeProfileId))) {
                runCurrent()
                assertHeroSeedDropped()
            }
        }

    @Test
    fun `every Continue Watching cache and badge write Home makes names the profile it was computed for`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Home runs profile 1 while the cache and holder already see profile 2 as active.
            val dir = Files.createTempDirectory("cw_write_pinning").toFile().also { tempDirs += it }
            val profile2 = profileManagerMock(MutableStateFlow(2), MutableStateFlow(false))
            val cache = ContinueWatchingEnrichmentCache(mockk<Context>(relaxed = true) { every { filesDir } returns dir }, profile2)
            var cacheClockMs = 1_000_000L
            cache.nowMs = { cacheClockMs }
            val cwDir = File(dir, "cw_enrichment")
            val progressProviderResolved = MutableStateFlow(false)
            val progressBatchSaved = CompletableDeferred<Unit>()
            val repo = defaultWatchProgressRepository().also {
                every { it.progressProviderResolved } returns progressProviderResolved
                every { it.allProgress } returns MutableStateFlow(listOf(testWatchProgress("tt_movie", name = "Movie", lastWatched = 2_000L)))
                every { it.observeNextUpSeeds() } returns MutableStateFlow(listOf(
                    testWatchProgress("tt_show", "series", "Show", "tt_show:1:1", 1, 1, "Ep 1", 120_000L, 120_000L, 1_000L, 100f)
                ))
                every { it.activeProviderContinueWatchingCutoffEpochMs(any(), any()) } returns null
                every { it.shouldUseAsNextUpSeed(any(), any()) } returns true
                coEvery { it.prepareNextUpSeed(any()) } answers { firstArg() }
                coEvery { it.getWatchedShowEpisodes() } returns mapOf("tt_show" to setOf(1 to 1))
                coEvery { it.getShowIdSiblings() } returns emptyMap()
                coEvery { it.saveProgressBatch(any(), any(), any()) } coAnswers { progressBatchSaved.complete(Unit); Unit }
            }
            val watchProgressSource = MutableStateFlow(WatchProgressSource.NUVIO_SYNC)
            withViewModel(
                newViewModel(
                    profileManagerMock(MutableStateFlow(1)),
                    cwEnrichmentCache = cache,
                    watchProgressRepository = repo,
                    watchProgressSource = watchProgressSource,
                    watchedSeriesProfileManager = profile2
                )
            ) { viewModel ->
                runCurrent()
                // 1. Progress source change clears profile 1's snapshots.
                watchProgressSource.value = WatchProgressSource.TRAKT
                pumpUntil { cache.snapshotVersion.value >= 2 }
                assertEquals(2, cache.snapshotVersion.value)
                cacheClockMs += 1_100L // past the cache's 1 s throttle

                // 2. Profile 1's CW pipeline: early/enriched snapshots, no-next-up seeds, badge & progress metadata.
                viewModel.cwMetaCache["movie:tt_movie"] = sampleMeta("tt_movie", "Movie (enriched)")
                viewModel.cwMetaCache["series:tt_show"] = sampleMeta("tt_show", "Show", listOf(video("tt_show", 1)))
                progressProviderResolved.value = true
                pumpUntil { progressBatchSaved.isCompleted }
                pumpUntil(steps = 5) { false }
                assertTrue("the enriched movie's metadata must be persisted", progressBatchSaved.isCompleted)

                // 3. Older Next Up reconciliation snapshot.
                viewModel.applyConclusiveOlderNextUpResults(
                    listOf(ContinueWatchingItem.NextUp(sampleNextUpInfo("tt_older", "Older Show"))),
                    setOf("tt_older"), emptyMap(), false, emptySet(), ContinueWatchingSortMode.DEFAULT,
                    pipelineProfileId = 1, persistSnapshot = true
                )

                assertEquals(emptyList<String>(), cwDir.list().orEmpty().filter { it.endsWith("_2.json") }.sorted())
                assertTrue(File(cwDir, "nonextup_1.json").readText().contains("tt_show"))
                assertTrue(File(cwDir, "inprogress_1.json").readText().contains("tt_movie"))
                assertTrue(File(cwDir, "nextup_1.json").readText().contains("tt_older"))
                coVerify(atLeast = 1) { repo.saveProgressBatch(any(), false, 1) }
                coVerify(exactly = 0) { repo.saveProgressBatch(any(), any(), neq(1)) }
                assertFalse(viewModel.watchedSeriesStateHolder.hasBeenValidated("tt_show"))
                assertEquals(emptySet<String>(), viewModel.watchedSeriesStateHolder.fullyWatchedSeriesIds.value)
            }
        }

    @Test
    fun `episode shuffle resets on profile switch and pairs profile 2 settings with profile 2 watched map`() =
        runTest(mainDispatcherRule.dispatcher) {
            val activeProfileId = MutableStateFlow(1)
            val profilesFlow = MutableStateFlow(EpisodeShuffleProfile(profileId = 1, available = false))
            val watchedItems = MutableStateFlow(listOf(WatchedItem("show1", "series", "Show 1", 1, 1, 100L)))
            val viewModel = newViewModel(
                profileManagerMock(activeProfileId, MutableStateFlow(false)),
                episodeShuffleStore = mockk(relaxed = true) { every { profiles } returns profilesFlow },
                watchProgressRepository = defaultWatchProgressRepository().also { every { it.watchedItems } returns watchedItems }
            ).also { it.shuffleComputeDispatcher = mainDispatcherRule.dispatcher }
            withViewModel(viewModel) {
                viewModel.cwMetaCache["series:show1"] = sampleMeta("show1", "Show 1", listOf(video("show1", 1), video("show1", 2)))
                val nextUp = sampleNextUpInfo("show1", "Show 1").copy(lastWatched = 100L, sortTimestamp = 100L, seedSeason = null, seedEpisode = null)
                viewModel._uiState.value = HomeUiState(
                    isLoading = false, layoutPreferencesReady = true,
                    continueWatchingItems = listOf(ContinueWatchingItem.NextUp(nextUp))
                )
                fun shownNextUp() = viewModel.uiState.value.continueWatchingItems.single() as ContinueWatchingItem.NextUp
                val collectorJob = launch { viewModel.uiState.collect {} }
                runCurrent()
                assertFalse(shownNextUp().shufflePlayback)

                profilesFlow.value = shuffleProfile(1)
                runCurrent()
                assertTrue(shownNextUp().shufflePlayback)
                assertEquals(2, shownNextUp().info.episode)

                activeProfileId.value = 2
                watchedItems.value = listOf(WatchedItem("show1", "series", "Show 1", 1, 2, 200L))
                runCurrent()
                assertFalse(shownNextUp().shufflePlayback)

                profilesFlow.value = shuffleProfile(2)
                runCurrent()
                assertTrue(shownNextUp().shufflePlayback)
                assertEquals(1, shownNextUp().info.episode)
                collectorJob.cancel()
            }
        }

    // Encore: rewatching a finished show with "Up Next From Furthest Episode" on.
    @Test
    fun `a rewatched show without the watched mark offers the next episode`() =
        runTest(mainDispatcherRule.dispatcher) {
            // Starting an episode again can take its checkmark away, so the show is not fully watched here.
            val home = RewatchHome(
                finale = 5, playedEpisode = 2, markedWatched = false,
                watchedEpisodes = mapOf(REWATCH_ID to setOf(1 to 2, 1 to 3, 1 to 5))
            )
            home.start(this, prepare = { it.neverRevalidateRewatch() }) { vm ->
                pumpUntil { home.card() != null }
                assertEquals(1 to 3, home.nextUp())

                home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
                assertEquals(1 to 3, home.nextUp())
                assertFalse(home.isMarkedWatched())
            }
        }

    @Test
    fun `a rewatch is offered once the show data is loaded`() =
        runTest(mainDispatcherRule.dispatcher) {
            val home = RewatchHome(markedWatched = false, loadedMeta = { NetworkResult.Success(rewatchAddonMeta(episodes = 3)) })
            home.start(this) {
                pumpUntil { home.card() != null }
                assertEquals(1 to 2, home.nextUp())
            }
        }

    @Test
    fun `loaded show data with a new aired episode never shows the rewatch`() =
        assertNewEpisodeWinsOnceLoaded((1..3).map { rewatchEpisode(1, lastWatched = 1_000L + it, id = "tt_other$it") })

    @Test
    fun `beyond the lookup limit loaded show data with a new aired episode never shows the rewatch`() =
        assertNewEpisodeWinsOnceLoaded((1..32).map { rewatchEpisode(1, lastWatched = 9_000L + it, id = "tt_newer$it") })

    private fun assertNewEpisodeWinsOnceLoaded(otherSeeds: List<WatchProgress>) = runTest(mainDispatcherRule.dispatcher) {
        val home = RewatchHome(otherSeeds = otherSeeds, loadedMeta = { NetworkResult.Success(rewatchAddonMeta(episodes = 4)) })
        home.start(this) { vm ->
            val shown = CopyOnWriteArrayList<Pair<Int?, Int?>>()
            backgroundScope.launch { vm._uiState.collect { home.nextUp()?.let(shown::add) } }
            pumpUntil { home.card() != null }
            assertFalse(home.isMarkedWatched())

            home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
            assertEquals(listOf(1 to 4), shown.distinct())
        }
    }

    @Test
    fun `a rewatch appears after show data that first failed to load`() =
        runTest(mainDispatcherRule.dispatcher) {
            var response: NetworkResult<Meta> = NetworkResult.Error("offline")
            val home = RewatchHome(markedWatched = false, loadedMeta = { response })
            home.start(this, prepare = { vm ->
                // An earlier lookup of this episode failed as well, for example with the setting off.
                vm.cwNextUpResolutionCache[buildNextUpSeedCacheKey(rewatchEpisode(1, 2_000L), true)] = null
                vm.neverRevalidateRewatch()
            }) { vm ->
                home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
                assertEquals(null, home.card())
                assertTrue("the load must have failed", "series:$REWATCH_ID" in vm.cwMetaNegativeCacheTimestamps)

                response = NetworkResult.Success(rewatchAddonMeta(episodes = 3))
                vm.cwMetaNegativeCacheTimestamps["series:$REWATCH_ID"] = -10 * 60_000L // past the five-minute limit
                home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
                assertEquals(1 to 2, home.nextUp())
            }
        }

    @Test
    fun `a rewatch older than the day limit is ignored`() = assertRewatchIgnored { RewatchHome(daysCap = 60) }

    @Test
    fun `finishing an episode of a fully watched show offers the next one and keeps the watched mark`() =
        runTest(mainDispatcherRule.dispatcher) {
            val home = RewatchHome()
            home.start(this) { vm ->
                pumpUntil { home.card() != null }
                assertEquals(1 to 2, home.nextUp())
                assertTrue(home.isMarkedWatched())

                home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
                assertEquals(1 to 2, home.nextUp())
                assertTrue(home.isMarkedWatched())
            }
        }

    @Test
    fun `a rewatched show beyond the lookup limit keeps the watched mark`() =
        runTest(mainDispatcherRule.dispatcher) {
            val newerShows = (1..32).map { rewatchEpisode(1, lastWatched = 9_000L + it, id = "tt_newer$it") }
            val home = RewatchHome(otherSeeds = newerShows)
            home.start(this) {
                pumpUntil { home.card() != null }
                assertEquals(1 to 2, home.nextUp())
                assertTrue(home.isMarkedWatched())
            }
        }

    @Test
    fun `a new aired episode takes over from the rewatch and clears the watched mark`() =
        runTest(mainDispatcherRule.dispatcher) {
            val home = RewatchHome()
            home.start(this) { vm ->
                pumpUntil { home.card() != null }
                assertEquals(1 to 2, home.nextUp())

                vm.cwMetaCache["series:$REWATCH_ID"] = rewatchMeta(REWATCH_ID, episodes = 4)
                home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
                assertEquals(1 to 4, home.nextUp())
                assertFalse(home.isMarkedWatched())
            }
        }

    @Test
    fun `starting the offered episode of a rewatch shows it once, in progress`() =
        runTest(mainDispatcherRule.dispatcher) {
            val home = RewatchHome()
            home.start(this) {
                pumpUntil { home.card() != null }
                assertEquals(1 to 2, home.nextUp())

                home.runCycle(this) { home.played.value = listOf(rewatchEpisode(2, lastWatched = 3_000L, percent = 40f)) }
                val progress = (home.card() as ContinueWatchingItem.InProgress).progress
                assertEquals(1 to 2, progress.season to progress.episode)
            }
        }

    @Test
    fun `a rewatch that reaches the finale leaves the row`() =
        runTest(mainDispatcherRule.dispatcher) {
            val other = rewatchEpisode(1, lastWatched = 500L, id = "tt_other")
            val home = RewatchHome(otherSeeds = listOf(other), playedEpisode = 2)
            home.start(this, prepare = { vm ->
                // The finale was looked up earlier in this session, and the show is not due for another check.
                vm.cwNextUpResolutionCache[buildNextUpSeedCacheKey(rewatchEpisode(3, 1_000L), true)] = null
                vm.watchedSeriesStateHolder.updateIdsWithValidation(setOf(REWATCH_ID), 1, forceValidation = true) { it }
            }) {
                pumpUntil { home.card() != null }
                assertEquals(1 to 3, home.nextUp())
                home.awaitSaved(this) { saved -> saved.any { it.contentId == REWATCH_ID } }

                home.runCycle(this) {
                    val finale = rewatchEpisode(3, lastWatched = 3_000L)
                    home.seeds.value = listOf(finale, other)
                    home.played.value = listOf(finale)
                }
                assertEquals(null, home.card())
                assertTrue(home.isMarkedWatched())
            }
        }

    @Test
    fun `the setting off ignores the rewatch`() = assertRewatchIgnored { RewatchHome(fromFurthestEpisode = false) }

    @Test
    fun `a tracker as source ignores the rewatch`() = assertRewatchIgnored { RewatchHome(tracker = true) }

    private fun assertRewatchIgnored(newHome: () -> RewatchHome) = runTest(mainDispatcherRule.dispatcher) {
        val home = newHome()
        home.start(this) { vm ->
            home.runCycle(this) { vm.cwPipelineRefreshTrigger.value++ }
            assertEquals(null, home.card())
            assertTrue(home.isMarkedWatched())
        }
    }

    /** Home with a fully watched show of three episodes, of which an early one was finished again. */
    private inner class RewatchHome(
        otherSeeds: List<WatchProgress> = emptyList(),
        playedEpisode: Int = 1,
        fromFurthestEpisode: Boolean = true,
        tracker: Boolean = false,
        private val finale: Int = 3,
        private val markedWatched: Boolean = true,
        // Empty by default, so the badge check cannot put back a mark the pipeline wrongly removed.
        watchedEpisodes: Map<String, Set<Pair<Int, Int>>> = emptyMap(),
        /** The answer to a request for the show data; without it that data is in memory from the start. */
        private val loadedMeta: (() -> NetworkResult<Meta>)? = null,
        daysCap: Int = TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL
    ) {
        val seeds = MutableStateFlow(listOf(rewatchEpisode(finale, lastWatched = 1_000L)) + otherSeeds)
        val played = MutableStateFlow(listOf(rewatchEpisode(playedEpisode, lastWatched = 2_000L)))
        private val saved = MutableStateFlow<List<CachedNextUpItem>>(emptyList())
        private val saves = AtomicInteger(0)
        private val resolved = MutableStateFlow(false)
        private val cache = emptyCwCache().also {
            coEvery { it.getNextUpSnapshot(any()) } answers { saved.value }
            coEvery { it.saveNextUpSnapshot(any(), any(), any()) } answers { saved.value = firstArg(); saves.incrementAndGet(); Unit }
        }
        private val repo = defaultWatchProgressRepository().also {
            every { it.progressProviderResolved } returns resolved
            every { it.allProgress } returns played
            every { it.observeNextUpSeeds() } returns seeds
            every { it.hasActiveTrackingProgressProvider() } returns tracker
            every { it.activeProviderContinueWatchingCutoffEpochMs(any(), any()) } returns null
            every { it.shouldUseAsNextUpSeed(any(), any()) } answers { firstArg<WatchProgress>().isCompleted() }
            coEvery { it.prepareNextUpSeed(any()) } answers { firstArg() }
            coEvery { it.getWatchedShowEpisodes() } returns watchedEpisodes
        }
        private val metaRepo = mockk<MetaRepository>(relaxed = true) {
            loadedMeta?.let { answer ->
                every { getMetaFromPrimaryAddon(any(), REWATCH_ID) } answers { flowOf(answer()) }
                every { getMetaFromAllAddons(any(), REWATCH_ID, any()) } answers { flowOf(answer()) }
            }
        }
        private val vm = newViewModel(
            profileManagerMock(), cache, watchProgressRepository = repo,
            fromFurthestEpisode = fromFurthestEpisode, metaRepository = metaRepo, daysCap = daysCap
        )

        suspend fun start(scope: TestScope, prepare: (HomeViewModel) -> Unit = {}, block: suspend (HomeViewModel) -> Unit) =
            withViewModel(vm) {
                scope.runCurrent()
                vm.watchedSeriesStateHolder.loadFromDisk(1)
                if (markedWatched) vm.watchedSeriesStateHolder.update(setOf(REWATCH_ID))
                seeds.value.filter { loadedMeta == null || it.contentId != REWATCH_ID }
                    .forEach { vm.cwMetaCache["series:${it.contentId}"] = rewatchMeta(it.contentId, episodes = finale) }
                prepare(vm)
                resolved.value = true
                block(vm)
            }

        /** Applies [change] and waits for the cycle it starts to save its row. */
        fun runCycle(scope: TestScope, change: () -> Unit) {
            awaitIdle(scope)
            val before = saves.get()
            change()
            scope.pumpUntil { saves.get() > before }
            assertTrue("the cycle must have saved its row", saves.get() > before)
            awaitIdle(scope)
        }

        fun awaitSaved(scope: TestScope, done: (List<CachedNextUpItem>) -> Boolean) {
            scope.pumpUntil { done(saved.value) }
            assertTrue("the row must have been saved", done(saved.value))
        }

        private fun awaitIdle(scope: TestScope) = scope.pumpUntil(steps = 15) { false }

        fun card() = vm._uiState.value.continueWatchingItems.filter { it.contentId() == REWATCH_ID }
            .also { assertTrue("one card per show", it.size <= 1) }.firstOrNull()

        fun nextUp() = (card() as? ContinueWatchingItem.NextUp)?.info?.let { it.season to it.episode }

        fun isMarkedWatched() = REWATCH_ID in vm.watchedSeriesStateHolder.fullyWatchedSeriesIds.value
    }

    private fun rewatchEpisode(episode: Int, lastWatched: Long, percent: Float = 100f, id: String = REWATCH_ID) = testWatchProgress(
        id, "series", videoId = "$id:1:$episode", season = 1, episode = episode, lastWatched = lastWatched, progressPercent = percent
    )

    private fun rewatchAddonMeta(episodes: Int) = meta(
        REWATCH_ID, ServerMediaKind.SERIES, "Show",
        (1..episodes).map { Video("$REWATCH_ID:1:$it", "Ep $it", "2020-01-0$it", thumbnail = null, season = 1, episode = it, overview = null) }
    )

    /** What Nuvio stores for a show that is not fully watched: its deadline never passes. */
    private fun HomeViewModel.neverRevalidateRewatch() {
        watchedSeriesStateHolder.updateIdsWithValidation(setOf(REWATCH_ID), 1, mapOf(REWATCH_ID to Long.MAX_VALUE), forceValidation = true) { it }
    }

    private fun rewatchMeta(id: String, episodes: Int) = sampleMeta(id, id, (1..episodes).map { video(id, it) })

    private class QueuedSwitchProfileFlow(initial: Int) : StateFlow<Int> {
        private val delivered = MutableStateFlow(initial)
        @Volatile private var current = initial
        override val value: Int get() = current
        override val replayCache: List<Int> get() = listOf(current)
        override suspend fun collect(collector: FlowCollector<Int>): Nothing = delivered.collect(collector)
        fun switchTo(profileId: Int) { current = profileId }
        fun deliver() { delivered.value = current }
    }

    private suspend fun withViewModel(vm: HomeViewModel, block: suspend (HomeViewModel) -> Unit) {
        try { block(vm) } finally { vm.cancelScope() }
    }

    private fun assertHeroSeedDropped() {
        assertEquals(null, HeroBackdropState.lastDisplayedUrl)
        assertEquals(null, HeroBackdropState.currentHeroBackdropUrl)
    }

    private suspend fun HomeViewModel.cancelScope() { viewModelScope.coroutineContext[Job]?.cancelAndJoin() }

    private fun shuffleProfile(profileId: Int) = EpisodeShuffleProfile(
        profileId, available = true, shows = mapOf("show1" to EpisodeShuffleSettings(enabled = true, includeWatched = false))
    )

    private fun awaitRealTime(block: suspend () -> Unit) = runBlocking { withTimeout(5_000) { block() } }

    // The pipeline hops to real IO threads; step virtual time with real pauses until done.
    private fun TestScope.pumpUntil(steps: Int = 400, done: () -> Boolean) {
        repeat(steps) {
            if (done()) return
            advanceTimeBy(100)
            runCurrent()
            Thread.sleep(20)
        }
    }

    private fun emptyCwCache(): ContinueWatchingEnrichmentCache = mockk(relaxed = true) {
        every { cacheCleared } returns MutableStateFlow(0)
        every { snapshotVersion } returns MutableStateFlow(0)
        coEvery { getInProgressSnapshot(any()) } returns emptyList()
        coEvery { getNextUpSnapshot(any()) } returns emptyList()
        coEvery { getNoNextUpSeeds(any()) } returns emptyMap()
        coEvery { getPremiereEnrichments(any()) } returns emptyList()
    }

    private fun defaultWatchProgressRepository(progressProviderResolved: Boolean = true): WatchProgressRepository = mockk(relaxed = true) {
        every { this@mockk.progressProviderResolved } returns MutableStateFlow(progressProviderResolved)
        every { observeRemoteProgressLoaded() } returns MutableStateFlow(true)
        every { watchedItems } returns MutableStateFlow(emptyList())
        every { allProgress } returns MutableStateFlow(emptyList())
        every { observeNextUpSeeds() } returns MutableStateFlow(emptyList())
        every { observeWatchedMovieIds() } returns MutableStateFlow(emptySet())
    }

    private fun sampleMeta(id: String, name: String, videos: List<CwVideoSummary> = emptyList()) = CwMetaSummary(
        id, name, null, null, null, null, emptyList(), null, null, null, null, videos
    )

    private fun video(contentId: String, episode: Int) =
        CwVideoSummary("$contentId:1:$episode", "Ep $episode", "2020-01-0$episode", null, 1, episode, "Desc $episode", true)

    private fun sampleNextUpInfo(contentId: String, name: String) = NextUpInfo(
        contentId, "series", name, null, null, null, "$contentId:1:2", 1, 2, "Ep 2", thumbnail = null,
        lastWatched = 1_000L, sortTimestamp = 1_000L, seedSeason = 1, seedEpisode = 1
    )

    private fun newViewModel(
        profileManager: ProfileManager,
        cwEnrichmentCache: ContinueWatchingEnrichmentCache = mockk(relaxed = true) { every { cacheCleared } returns MutableStateFlow(0) },
        episodeShuffleStore: EpisodeShuffleStore = mockk(relaxed = true) { every { profiles } returns MutableStateFlow(EpisodeShuffleProfile(1, false)) },
        watchProgressRepository: WatchProgressRepository = defaultWatchProgressRepository(),
        dismissedNextUpKeys: Flow<Set<String>> = MutableStateFlow(emptySet()),
        watchProgressSource: MutableStateFlow<WatchProgressSource> = MutableStateFlow(WatchProgressSource.NUVIO_SYNC),
        watchedSeriesProfileManager: ProfileManager = profileManager,
        showUnaired: Boolean = true,
        fromFurthestEpisode: Boolean = false,
        metaRepository: MetaRepository = mockk(relaxed = true),
        daysCap: Int = TraktSettingsDataStore.CONTINUE_WATCHING_DAYS_CAP_ALL
    ): HomeViewModel {
        val layoutPrefs = mockk<LayoutPreferenceDataStore>(relaxed = true) {
            every { heroCatalogSelections } returns MutableStateFlow(emptyList())
            every { showUnairedNextUp } returns MutableStateFlow(showUnaired)
            every { showPremieresInCw } returns MutableStateFlow(false)
            every { continueWatchingSortMode } returns MutableStateFlow(ContinueWatchingSortMode.DEFAULT)
            every { nextUpFromFurthestEpisode } returns MutableStateFlow(fromFurthestEpisode)
            every { detailImdbRatingsVisibility } returns MutableStateFlow(DetailImdbRatingsVisibility.SHOW_ALL)
        }
        val traktPrefs = mockk<TraktSettingsDataStore>(relaxed = true) {
            every { this@mockk.watchProgressSource } returns watchProgressSource
            every { continueWatchingDaysCap } returns MutableStateFlow(daysCap)
            every { this@mockk.dismissedNextUpKeys } returns dismissedNextUpKeys
        }
        return HomeViewModel(
            mockk(relaxed = true),
            mockk<AddonRepository>(relaxed = true) {
                every { getInstalledAddons() } returns MutableStateFlow(emptyList())
                every { installedAddonsLoaded } returns MutableStateFlow(true)
            },
            mockk<StartupSyncService>(relaxed = true) { every { manualAddonRefreshes } returns MutableSharedFlow() },
            mockk(relaxed = true), watchProgressRepository,
            mockk<LibraryRepository>(relaxed = true) {
                every { sourceMode } returns MutableStateFlow(LibrarySourceMode.LOCAL)
                every { listTabs } returns MutableStateFlow(emptyList())
            },
            metaRepository, episodeShuffleStore, EpisodeShuffle(), mockk(relaxed = true), layoutPrefs,
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), traktPrefs,
            mockk<AuthSessionNoticeDataStore>(relaxed = true) { every { pendingNotice } returns MutableStateFlow(null) },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true),
            WatchedSeriesStateHolder(inMemoryStoreFactory(), watchedSeriesProfileManager), cwEnrichmentCache, profileManager,
            mockk(relaxed = true),
            mockk<SimklSyncRepository>(relaxed = true) { every { state } returns MutableStateFlow(SimklSyncState()) },
            mockk(relaxed = true),
            mockk<ServerCatalog>(relaxed = true) { every { addons } returns MutableStateFlow(emptyList()) },
            mockk<CalendarRepository>(relaxed = true) {
                every { premieres } returns flowOf(emptyList())
                every { premiereRefreshIds } returns flowOf(emptySet())
            },
            mockk(relaxed = true), mockk(relaxed = true), mockk(relaxed = true)
        ).also {
            it.startupGracePeriodActive = false
            it.currentTmdbSettings = TmdbSettings(enabled = false)
            created += it
        }
    }

    private companion object {
        const val REWATCH_ID = "tt1234567"
    }
}
