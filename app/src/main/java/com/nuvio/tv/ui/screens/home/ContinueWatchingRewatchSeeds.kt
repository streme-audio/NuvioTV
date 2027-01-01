package com.nuvio.tv.ui.screens.home

import com.nuvio.tv.data.repository.traktContinueWatchingCutoffEpochMs
import com.nuvio.tv.domain.model.WatchProgress

/**
 * The seeds of shows that look like they are being rewatched, by content id.
 *
 * With "Up Next From Furthest Episode" on, the seed of a finished show is its last episode, which has
 * no next one. [items] holds the episode played last of each show, so a finished one that is newer than
 * the seed is where a rewatch stands. Whether the show is finished needs its episode list, which may not
 * be in memory yet: [settleRewatchSeed] decides that. The "fully watched" mark cannot, because starting
 * an episode again can take its checkmark away.
 *
 * [daysCap] is there because Nuvio Sync has no day limit of its own, and every show that was ever
 * watched out of order would come back.
 */
internal fun rewatchSeedCandidates(
    seeds: List<WatchProgress>,
    items: List<WatchProgress>,
    enabled: Boolean,
    daysCap: Int,
    nowMs: Long,
    hasAiredNext: (WatchProgress) -> Boolean
): Map<String, WatchProgress> {
    if (!enabled) return emptyMap()
    val cutoffMs = traktContinueWatchingCutoffEpochMs(daysCap, nowMs)
    val itemsByContentId = items.associateBy { it.contentId }
    return buildMap {
        seeds.forEach { seed ->
            val item = itemsByContentId[seed.contentId] ?: return@forEach
            if ((item.season ?: 0) <= 0 || item.episode == null || !item.isCompleted()) return@forEach
            if (item.season == seed.season && item.episode == seed.episode) return@forEach
            if (cutoffMs != null && item.lastWatched < cutoffMs) return@forEach
            if (item.lastWatched <= seed.lastWatched || hasAiredNext(seed)) return@forEach
            // The resolver falls back to the video id, so the furthest episode's id must not stay.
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
 * The seed to look up for [seed]. [furthestSeeds] holds the original seed of every rewatch candidate;
 * any other show keeps [seed]. A candidate gets its furthest seed back when an aired episode follows
 * that one. Null when its show data cannot be loaded, so that no rewatch is shown unchecked.
 */
internal suspend fun HomeViewModel.settleRewatchSeed(
    seed: WatchProgress,
    furthestSeeds: Map<String, WatchProgress>
): WatchProgress? {
    val furthest = furthestSeeds[seed.contentId] ?: return seed
    val meta = resolveCwMeta(furthest) ?: return null
    return if (hasAiredNext(furthest, meta)) furthest else seed
}

/** Whether a settled [seed] is a rewatch, whose next episode says nothing about the watched mark. */
internal fun isRewatchSeed(seed: WatchProgress, furthestSeeds: Map<String, WatchProgress>): Boolean =
    furthestSeeds[seed.contentId].let { furthest -> furthest != null && furthest != seed }

/**
 * Forgets remembered answers that no episode follows [seeds]. The pipeline skips a show with such an
 * answer until its next check, which never comes for a show that is not fully watched. One failed lookup
 * would keep a rewatch away, and a rewatch that reaches the last episode would leave its card behind.
 */
internal fun HomeViewModel.forgetMissingNextUps(seeds: List<WatchProgress>, showUnairedNextUp: Boolean) {
    seeds.forEach { seed ->
        val key = buildNextUpSeedCacheKey(seed, showUnairedNextUp)
        synchronized(cwNextUpResolutionCache) {
            if (cwNextUpResolutionCache[key] == null) cwNextUpResolutionCache.remove(key)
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
    return hasAiredNext(seed, meta)
}

private fun hasAiredNext(seed: WatchProgress, meta: CwMetaSummary): Boolean =
    resolveNextUpVideoFromMeta(seed, meta, showUnairedNextUp = false) != null
