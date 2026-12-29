# Repairs

What went wrong when Encore moved to a new Nuvio version, and how it was solved. The repair agent reads this first and adds one entry at the end per repair; entries are never changed. Format:

    ## <Nuvio version>, <date>
    - Clash: <files, and the section of FORK.md they belong to>
    - Nuvio changed: <what, in one or two sentences>
    - Solved by: <what was changed, and why the behavior stays the same>
    - Next time: <what to look at first, or "nothing">

## 1.2.0-beta.3, 2026-12-29
- Clash: only the version lines in `app/build.gradle.kts` (section 3). Without a clash, but broken by the merge: `HomeViewModelContinueWatching.kt` (section 1).
- Nuvio changed: `versionCode` and `versionName` on both sides of the split between 1.1.1 and 1.2. In Continue Watching, items from the disk snapshot are now enriched again in each session, and an item whose meta is missing is tried again in the next cycle, as long as enrichment changed nothing in the row.
- Solved by: taking Nuvio's version lines; the Encore block is unchanged. Adding ratings made the row look changed, so items without meta were saved as enriched and not tried again. `idsStillToEnrich` in `ContinueWatchingRatings.kt` now holds those back when only ratings were added. Ratings are fetched and shown as before. Test: `ContinueWatchingRatingsEnrichmentTest`.
- Next time: a clash in the version lines always takes Nuvio's side. Look at how `enrichVisibleContinueWatchingItems` decides that an item is enriched, and whether an item without meta still comes back as the same instance.
