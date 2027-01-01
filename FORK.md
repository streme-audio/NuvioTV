# Encore

A personal, unofficial fork of [NuvioTV](https://github.com/NuvioMedia/NuvioTV). It is not made, endorsed or supported by the Nuvio team; please do not report its problems to them. Licensed under GPL-3.0, like Nuvio. Encore uses Trakt but is not endorsed or certified by Trakt.

Encore is a small series of commits on top of a **stable** Nuvio tag. For a new Nuvio release, the commits are applied again, in order. Each one is described here so that it can be repaired, or dropped once Nuvio does the same itself.

## 1. MDBList ratings in the Continue Watching hero

- **For the user:** focusing a Continue Watching card shows the chosen MDBList ratings at the top of Home, as for other titles. An episode keeps its own IMDb score; the other scores are the show's.
- **Why:** Nuvio displays `mdbListRatings` for these items but never fetches them.
- **Files:** `ui/screens/home/ContinueWatchingRatings.kt` and `data/repository/MDBListRatingsForItem.kt` (ours), a few lines in `enrichVisibleContinueWatchingItems` and `applyContinueWatchingEnrichmentOverlay` in `HomeViewModelContinueWatching.kt`, two in `ModernHomeModels.kt`.
- **Must stay true:** nothing is requested when "Use Ratings on Hero" is off; a failed or slow lookup never holds the row back for more than a few seconds or changes it; all lookups start together so the loader batches them; ratings alone never count as enrichment, so Nuvio saves and retries items exactly as without them, and ratings already on screen stay there while a new cycle runs.
- **Tests:** `ContinueWatchingRatingsEnrichmentTest`, `ContinueWatchingRatingsTimeoutTest`, `ModernHomeHeroRatingsTest`, `MDBListRepositoryTest`.
- **Known limit:** turning the option on reaches Continue Watching at the next progress change or restart. Choosing other providers reaches a card that already has ratings at its next episode or a restart. The premiere cards that Nuvio 1.2 adds to the row (first episode of a new series in the library) show no ratings, because they are added outside these functions.
- **When porting:** `MDBListRatingsForItem.kt` copies the media type mapping and `ContinueWatchingRatings.kt` the on/off check, so compare them with upstream. The block that saves the overlays also clears `cwDiskSeededNextUpOverlayIds`; all of it must stay behind `onlyRatingsAdded`. Nuvio's own `enriched !== item` rule earlier in that function stays as it is.
- **Drop when:** upstream fills `mdbListRatings` for Continue Watching.

## 2. Trakt sign-in without a client secret, on auth.trakt.tv

- **For the user:** Trakt connects in Encore, and keeps working after 1 February 2027.
- **Why:** new Trakt apps have only a client ID; Trakt moved all OAuth routes to `auth.trakt.tv`.
- **Files:** `TraktAuthDtos.kt`, `TraktAuthService.kt`, `TraktAuthDataStore.kt`, `TraktApi.kt`, `TrackingProviderDialogs.kt`.
- **Must stay true:** no `client_secret` is sent when there is none; the PKCE verifier is saved and cleared with its device code, per profile; only OAuth routes use the new host.
- **Tests:** `TraktOAuthRequestTest`, `TraktAuthServiceTest`. They need a non-blank `TRAKT_CLIENT_ID`; any dummy value works.
- **Credit:** the secret-free sign-in is by antgash, from [NuvioTVbeacon](https://github.com/antgash/NuvioTVbeacon) `b831005c5`.
- **Known limit, also upstream:** switching profiles while a token is being refreshed can save it to the wrong profile, because the profile is looked up again when writing.
- **Drop when:** upstream signs in without a secret and uses the new host.

## 3. App identity, version and update source

- **For the user:** Encore installs beside Nuvio and offers its own updates.
- **Values:** app id `io.github.stremeaudio.encore`; version `<nuvio>+personal.<n>`; version code `<nuvio code> x 100 + n`, with n from 1 to 99; updates from this repository's releases. Only the `full` release build is affected.
- **Files:** the "Encore fork" block in `app/build.gradle.kts`, `updater/VersionUtils.kt`.
- **Must stay true:** the app id never changes; a higher n always counts as newer; `+personal.n` is not a pre-release; the signing key never changes; **the release tag equals the version name inside the APK**, otherwise the same update is offered again and again; a plain `1.1.1` is never published as the latest release, because Encore would rank it below its own builds and stop updating.
- **Tests:** `VersionUtilsTest`, `ReleaseSelectorTest`.
- **Credit:** based on antgash's NuvioTVbeacon `0f5b2903c`.

## 4. Name and artwork

- **Files:** only `app/src/fullRelease/res`, which overrides Nuvio's resources with the same names. No Nuvio file is changed.
- **Start screen:** since 1.2 Nuvio plays an animation that writes out "Nuvio" (`raw/splash*.json`, `ic_splash_logo*`). Our `values/themes.xml` repeats the launcher themes without `launchAnimation` and with a transparent icon, so the app shows its plain start screen with our wordmark, as in 1.1.1.
- **When porting:** look for new icon, banner or logo resources upstream that need an Encore version, also in `raw/` and in `themes.xml`. A new launcher colour needs an empty style in our `themes.xml`; compare the items of `Theme.MyApplication.Launcher` with Nuvio's.
- **Logo:** Nuvio's play mark, redrawn, with an echo of its outline to the right to show that Encore is a fork. The echo is coral; the colour themes use a matching tint. The wordmark images are 1328x344, wider than Nuvio's 1085x344, because the app sizes them by height.
- **Lettering:** drawn for Encore to match Nuvio's; no font is used.
- **Repository page:** GitHub shows `.github/README.md` instead of Nuvio's `README.md`, which stays unchanged.

## 5. Automatic builds

- **For the user:** a new stable Nuvio release becomes an Encore update on GitHub without the PC. Claude reviews every new version before it is published, and repairs it when something is wrong. If all is well no message arrives, only the update banner. Otherwise one message arrives: a pull request with the repair, or an issue that says why it was not published. The installed app keeps working.
- **Daily check** (`encore-build.yml`, also started by hand): takes Nuvio's latest release and stops if Encore has released it, has an `encore-update` issue for it, or has a branch `encore-repair/<nuvio>`. Otherwise it merges the tag into `personal` without pushing, keeping our `.github/` and `.claude/`, tests, builds, has it reviewed, signs, checks certificate, app id and version, and publishes `<nuvio>+personal.1`. If `personal` already contains that version (a merged repair), it builds that, without a review.
- **Every push to `personal`** starts the same check, but it only publishes: when `personal` contains Nuvio's latest release and Encore has no release for it. Otherwise it stops; it never merges or repairs. If Nuvio released a newer version before a repair was merged, the repaired version is skipped, and the next daily check builds the newer one on top of it.
- **Review:** a clean merge with passing tests can still break a change of ours (an early return of ours once hid new code of Nuvio's, and Nuvio's start screen once replaced ours). So the `repair` job also runs after a build that passed, and Claude goes through every section of this file. `RESULT: OK` leads to signing and publishing; doubts that do not stop it are in the release notes, which the app shows too. A fix follows the same route as a repair. If Claude stops or does not finish (sign-in, usage limit, time), nothing is published. To publish that version anyway, leave its issue and start the workflow by hand with the Nuvio tag and publish on. For a new review, delete the issue.
- **Not reviewed:** `personal` as it is, a merged repair, a version that was already tried, a build number above 1, and a stable tag with publish off.
- **Repair:** after a clash, a failed test or a failed release build. `repair` lets Claude (Opus) change the files, with the instructions in `.claude/agents/fork-repair.md`; it cannot run code. `verify` refuses forbidden changes (`.github/encore/repair_guard.py`), then tests and builds the result. If that fails, `repair2` and `verify2` are the second and last round. `propose` opens the pull request, and **merging it publishes it** (that is a push). Earlier repairs are in `FORK-REPAIRS.md`.
- **To try again:** delete the issue or remove its label (closing it is not enough), and delete the branch `encore-repair/<nuvio>`. A run that is cancelled during a repair leaves neither, so it does not count as an attempt and the next daily check starts over. For a version that `personal` already contains, any push to `personal` also tries again, issue or not.
- **Waiting runs:** only one run waits at a time; a newer one replaces it. A replaced push is made up for by the next push or daily check, except when an issue for that version exists (then only by a push).
- **By hand:** with no Nuvio tag it builds `personal` as it is, and needs a build number; with a tag it merges first. Both empty and publish on is exactly the daily check. A beta is never published; it does go through a repair, whose draft pull request is marked "TEST, do not merge".
- "Encore message test" (`encore-message-test.yml`) has the GitHub Actions bot open an issue that mentions the owner.
- **Known limit:** GitHub switches off schedules in a public repository after 60 days without activity; it sends an email. It can also pause all workflows of a fork "due to the scale of GitHub Actions usage" (happened 2026-12-29). Then nothing starts, without any error, and the API still says active; only the notice on the Actions page tells. The owner re-enables them there. Many builds in a short time probably cause it.
- **Repository variables** (public values): `NUVIO_SUPABASE_URL`, `NUVIO_SUPABASE_ANON_KEY`, `AVATAR_PUBLIC_BASE_URL`, `INTRODB_API_URL`, `TRAKT_CLIENT_ID`.
- **Secrets of the `signing` environment**, not of the repository: `ENCORE_KEYSTORE_BASE64`, `ENCORE_KEYSTORE_PASSWORD`.
- **Secret of the `repair` environment**, also limited to `personal`: `CLAUDE_CODE_OAUTH_TOKEN`, made with `claude setup-token`. It uses the owner's Claude plan and is valid for one year (added 2026-12-29); after that repairs fail with a sign-in error until it is replaced.
- **Must stay true:** the `signing` environment allows only the `personal` branch, otherwise a workflow on another branch could read the key. Set that up before adding the secrets or running a build (GitHub creates a missing environment without any limit). The build job never sees secrets; the signing job runs no repository code; the repair jobs hold the Claude token, so they run no code of Nuvio or others (no Gradle, no scripts from the merged files), and nothing uses their result before a verify job. What Claude may read and change is in the settings and rules on its command line; do not add a Bash rule such as `git diff *`, which also allows writing files. A ruleset on `personal` blocks changes, force pushes and deletion by everyone except the repository admin (so by GitHub Actions too), because whoever can change `personal` can get code signed.
- **Also needed:** `personal` as the default branch, Actions on, Issues on (the messages are issues), "Allow GitHub Actions to create and approve pull requests" on, and squash and rebase merging off (they lose Nuvio's history, and then a merged repair publishes nothing).
- **When porting:** delete whatever workflows Nuvio brings along (a build ignores them). The guard expects that outside `app/src/` Encore changes only `.github/`, `.claude/`, `FORK.md`, `FORK-REPAIRS.md` and its one block in `app/build.gradle.kts`, and keeps the updater files Encore does not patch (where updates come from among them) exactly as Nuvio has them. A repair may change the updater files Encore patches; adapt the guard first when Encore needs more. Compare the NDK and CMake versions, `DOVI_*` flags and test list with `encore-build.yml`.

## 6. Install button in the update banner

- **For the user:** after pressing Install the button shows a spinner and the banner says "Installing". More presses do nothing. Cancelling Android's confirmation just returns to the Install button.
- **Why:** copying the APK takes about 1.5 s with nothing on screen. A second press landed on Android's confirmation and cancelled it, and Encore then asked again without dex metadata.
- **When it shows:** only with Nuvio's setting "Optimize updates during install" on (off by default since 1.2). With it off, Install opens Android's installer screen at once.
- **Files:** `updater/UpdateInstallProgress.kt` (ours), a few lines in `ApkInstaller.kt`, `UpdateInstallResultReceiver.kt` and `ui/UpdateBanner.kt`.
- **Must stay true:** the button keeps its size and focus; a cancelled install frees the button, a cancelled background install does not touch it; it can never stay stuck (it frees itself after 30 s with the app in front); a background install shows nothing.
- **Tests:** `UpdateInstallResultReceiverTest`.
- **Known limit:** a stray press can still close Android's own confirmation.
- **When porting:** `UpdateInstallProgress.start()` stays first in `install` for user installs, and `finish()` stays after `startActivity` in `launchSystemInstaller`, and for user installs in the receiver's `STATUS_FAILURE_ABORTED` branch, next to Nuvio's `UpdateRelaunchReceiver.cancelReopen`.
- **Drop when:** upstream shows a loading state. Not asking again after a cancel is Nuvio's own since 1.2.

## 7. Rewatching a finished show in Continue Watching

- **For the user:** with "Up Next From Furthest Episode" on, finishing an episode of a show you are rewatching puts the next episode in Continue Watching. A show with an aired episode after the furthest watched one still continues from there.
- **Why:** with that setting Nuvio offers the episode after the furthest watched one. For a finished show nothing follows, so there is no card.
- **Files:** `ui/screens/home/ContinueWatchingRewatchSeeds.kt` (ours) and a few lines in `HomeViewModelContinueWatching.kt`, which section 1 also changes: in `loadContinueWatchingPipeline` directly after `applyRewatchRunPositions`; one parameter of `buildLightweightNextUpItems`; a call of `settleRewatchSeed` before both calls of `buildNextUpItem` with a seed (in that function and in the loop over older seeds); and a condition before both calls of `clearStaleFullyWatchedForAiredNextUp`.
- **How:** a show is a candidate when the episode played last is finished, newer than the furthest watched one and within the day limit. Once its show data is there, `settleRewatchSeed` gives it the furthest seed back if an aired episode follows that one.
- **Must stay true:** with the setting off, or a tracker as progress source, nothing changes; the "fully watched" mark is never a condition (starting an episode again can take its checkmark away, and then the mark goes too); a rewatch never removes the watched mark (Nuvio does that when a next episode exists, hence the two conditions); a half-watched episode still wins; an aired episode after the furthest one wins, no new rewatch card is then built or published (one saved earlier can show at startup until the show data is there), and Nuvio clears the mark as usual; a rewatch that reaches the last episode leaves the row, and after a failed request for show data the rewatch appears at the next refresh after the wait below (`forgetMissingNextUps` is there for both); without show data no new card is made and a saved one stays; the show data of a candidate is requested through Nuvio's own `resolveCwMeta`, with its cache and its five-minute wait after a failure. That can be a request that Nuvio would have skipped, because it remembers for a day that nothing follows an episode.
- **Tests:** `ContinueWatchingRewatchSeedsTest`, and the tests with `RewatchHome` in `HomeProfileSwitchIsolationTest` (Nuvio's file, because its helpers are private).
- **Known limits:**
  - Nuvio Sync only. With a tracker as progress source the row behaves as in Nuvio.
  - A rewatch counts only within the "Continue Watching Window" (60 days unless changed; that setting can only be changed with Trakt as progress source). Nuvio Sync itself has no limit, and without one every show that was ever watched out of order would come back.
  - Nothing wakes the row at airtime during a rewatch: a new episode appears at the next refresh (after watching something, or a restart), and only once the show data in memory has it. If Nuvio confirmed less than a day earlier that nothing follows the furthest episode, and the new one had no known date then, the show can be missing from the row until that day is over.
  - A preview of a coming season gives way to the rewatch.
  - Watching a skipped old episode last looks like a rewatch. Remove the card by hand.
  - The play button on the detail page keeps Nuvio's choice.
- **Other apps on the device:** the same row feeds Android's Watch Next, so the card appears there too. Ids and format do not change.
- **When porting:** the replacement has to happen before anything else reads `nextUpSeeds`. Nuvio's open pull request 2855 drops next episodes that are already watched; it may merge cleanly and still remove these cards, so exempt the rewatch ids there.
- **Drop when:** Nuvio follows a rewatch of a finished show with this setting on, for Nuvio Sync.

## Build settings

Not in the repository: `local.properties` needs `NUVIO_SUPABASE_URL` and `NUVIO_SUPABASE_ANON_KEY` (Nuvio's public client values, see nuvio.tv/docs/server-api), `AVATAR_PUBLIC_BASE_URL`, `INTRODB_API_URL`, `TRAKT_CLIENT_ID` and the `DOVI_*` flags from `local.example.properties`.
