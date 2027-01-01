package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.domain.model.WatchProgress

/**
 * The seeds to use instead, by content id, for fully watched shows that are being rewatched.
 *
 * With "Up Next From Furthest Episode" on, the seed of such a show is its finale, which has no next
 * episode. [items] holds the episode played last of each show, so a finished one that is newer than
 * the seed is where the rewatch stands.
 *
 * "Fully watched" means every aired episode, so a show that is still running can get a new episode
 * during a rewatch. [hasAiredNext] tells whether one follows the seed; that show keeps its seed.
 */
internal fun rewatchSeedsForFinishedSeries(
    seeds: List<WatchProgress>,
    items: List<WatchProgress>,
    fullyWatchedIds: Set<String>,
    enabled: Boolean,
    hasAiredNext: (WatchProgress) -> Boolean
): Map<String, WatchProgress> {
    if (!enabled || fullyWatchedIds.isEmpty()) return emptyMap()
    val itemsByContentId = items.associateBy { it.contentId }
    return buildMap {
        seeds.forEach { seed ->
            if (seed.contentId !in fullyWatchedIds) return@forEach
            val item = itemsByContentId[seed.contentId] ?: return@forEach
            if ((item.season ?: 0) <= 0 || item.episode == null || !item.isCompleted()) return@forEach
            if (item.season == seed.season && item.episode == seed.episode) return@forEach
            if (item.lastWatched <= seed.lastWatched || hasAiredNext(seed)) return@forEach
            // The resolver falls back to the video id, so the finale's id must not stay.
            put(
                seed.contentId,
                seed.copy(
                    season = item.season,
                    episode = item.episode,
                    lastWatched = item.lastWatched,
                    videoId = item.videoId
                )
            )
        }
    }
}

internal fun withRewatchSeeds(
    seeds: List<WatchProgress>,
    rewatchSeeds: Map<String, WatchProgress>
): List<WatchProgress> =
    if (rewatchSeeds.isEmpty()) seeds else seeds.map { rewatchSeeds[it.contentId] ?: it }

/**
 * Forgets that the finale of a rewatched show had no next episode. With that answer still in memory
 * the pipeline skips the show without rejecting it once the rewatch reaches the finale, and the saved
 * card of the finale itself stays in the row.
 */
internal fun HomeViewModel.forgetFinaleLookups(
    seeds: List<WatchProgress>,
    rewatchIds: Set<String>,
    showUnairedNextUp: Boolean
) {
    seeds.forEach { seed ->
        if (seed.contentId in rewatchIds) {
            cwNextUpResolutionCache.remove(buildNextUpSeedCacheKey(seed, showUnairedNextUp))
        }
    }
}

/** Whether the show data already in memory has an aired episode after [seed]. Requests nothing. */
internal fun HomeViewModel.hasCachedAiredNext(seed: WatchProgress): Boolean {
    val meta = synchronized(cwMetaCache) {
        cwMetaCache["${seed.contentType}:${seed.contentId}"]
            ?: cwMetaCache["series:${seed.contentId}"]
            ?: cwMetaCache["tv:${seed.contentId}"]
    } ?: return false
    return resolveNextUpVideoFromMeta(seed, meta, showUnairedNextUp = false) != null
}
