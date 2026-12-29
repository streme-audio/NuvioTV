package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.repository.getRatingsForItem
import com.nuvio.tv.domain.model.MDBListRatings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** All requests start together so the ratings loader can batch them. */
internal suspend fun HomeViewModel.withMdbListRatings(
    items: List<ContinueWatchingItem>
): List<ContinueWatchingItem> {
    val settings = currentMdbListSettings
    if (!mdbListRepository.isAvailable(settings) || !settings.showOnHero) return items
    return enrichWithin(items, RATINGS_TIMEOUT_MS) { withContext(Dispatchers.IO) { withMdbListRatings(it) } }
}

// A slow MDBList must not hold the row back; late answers still reach the loader cache for the next cycle.
private const val RATINGS_TIMEOUT_MS = 4_000L

private suspend fun HomeViewModel.withMdbListRatings(item: ContinueWatchingItem): ContinueWatchingItem {
    return try {
        when (item) {
            is ContinueWatchingItem.InProgress -> {
                if (item.mdbListRatings != null) return item
                val ratings = mdbListRepository.getRatingsForItem(item.progress.contentId, item.progress.contentType)
                if (ratings == null) item else item.copy(mdbListRatings = ratings)
            }
            is ContinueWatchingItem.NextUp -> {
                if (item.info.mdbListRatings != null) return item
                val ratings = mdbListRepository.getRatingsForItem(item.info.contentId, item.info.contentType)
                if (ratings == null) item else item.copy(info = item.info.copy(mdbListRatings = ratings))
            }
        }
    } catch (e: CancellationException) {
        // The loader also throws this when the MDBList account changes; only rethrow our own cancellation.
        currentCoroutineContext().ensureActive()
        item
    } catch (_: Exception) {
        item
    }
}

/** Starts every fetch together. After [timeoutMs] the unfinished ones are cancelled and keep their item. */
internal suspend fun <T> enrichWithin(items: List<T>, timeoutMs: Long, fetch: suspend (T) -> T): List<T> {
    val results = items.toMutableList()
    // Swallows only its own timeout, and returns after every child has finished.
    withTimeoutOrNull(timeoutMs) {
        items.forEachIndexed { index, item -> launch { results[index] = fetch(item) } }
    }
    currentCoroutineContext().ensureActive()
    return results
}

/** Keeps the ratings [known] has for the same card, so they do not disappear while a new cycle looks them up. */
internal fun List<ContinueWatchingItem>.withRatingsFrom(known: List<ContinueWatchingItem>): List<ContinueWatchingItem> {
    val ratings = known.associate { it.ratingsKey() to it.ratings() }
    return map { if (it.ratings() != null) it else it.withRatings(ratings[it.ratingsKey()] ?: return@map it) }
}

internal fun List<ContinueWatchingItem>.equalExceptRatings(other: List<ContinueWatchingItem>): Boolean =
    map { it.withRatings(null) } == other.map { it.withRatings(null) }

private fun ContinueWatchingItem.ratingsKey() = Triple(contentId(), season(), episode())

private fun ContinueWatchingItem.ratings(): MDBListRatings? = when (this) {
    is ContinueWatchingItem.InProgress -> mdbListRatings
    is ContinueWatchingItem.NextUp -> info.mdbListRatings
}

private fun ContinueWatchingItem.withRatings(ratings: MDBListRatings?): ContinueWatchingItem = when (this) {
    is ContinueWatchingItem.InProgress -> copy(mdbListRatings = ratings)
    is ContinueWatchingItem.NextUp -> copy(info = info.copy(mdbListRatings = ratings))
}

/** The hero shows a series episode's own IMDb score, not the show's, when one is visible. */
internal fun heroRatingsForSeries(ratings: MDBListRatings?, episodeImdbRating: Float?): MDBListRatings? {
    if (ratings == null || ratings.isEmpty() || episodeImdbRating == null) return ratings
    return ratings.copy(imdb = episodeImdbRating.toDouble())
}
