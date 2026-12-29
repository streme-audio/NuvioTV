# Encore

A personal, unofficial fork of [NuvioTV](https://github.com/NuvioMedia/NuvioTV). It is not made, endorsed or supported by the Nuvio team; please do not report its problems to them. Licensed under GPL-3.0, like Nuvio. Encore uses Trakt but is not endorsed or certified by Trakt.

Encore is a small series of commits on top of a **stable** Nuvio tag. For a new Nuvio release, the commits are applied again, in order. Each one is described here so that it can be repaired, or dropped once Nuvio does the same itself.

## 1. MDBList ratings in the Continue Watching hero

- **For the user:** focusing a Continue Watching card shows the chosen MDBList ratings at the top of Home, as for other titles. An episode keeps its own IMDb score; the other scores are the show's.
- **Why:** Nuvio displays `mdbListRatings` for these items but never fetches them.
- **Files:** `ui/screens/home/ContinueWatchingRatings.kt` and `data/repository/MDBListRatingsForItem.kt` (ours), one line in `HomeViewModelContinueWatching.kt`, two in `ModernHomeModels.kt`.
- **Must stay true:** nothing is requested when "Use Ratings on Hero" is off; a failed or slow lookup never holds the row back for more than a few seconds or changes it; all lookups start together so the loader batches them.
- **Tests:** `ModernHomeHeroRatingsTest`, `MDBListRepositoryTest`.
- **Known limit:** turning the option on, or choosing other providers, reaches Continue Watching at the next progress change or restart.
- **When porting:** `MDBListRatingsForItem.kt` copies the media type mapping and `ContinueWatchingRatings.kt` the on/off check, so compare them with upstream. In 1.2, check that adding ratings does not mark incomplete next-up items as done (`cwDiskSeededNextUpOverlayIds`).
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
- **When porting:** look for new icon, banner or logo resources upstream that need an Encore version.
- **Lettering:** Fredoka (SIL Open Font License).

## 5. Automatic builds

- **For the user:** a new stable Nuvio release becomes an Encore update on GitHub without the PC. If that fails, Claude tries to repair it once. One message arrives: a pull request with the repair, or an issue that says why it failed. The installed app keeps working.
- **Daily check** (`encore-build.yml`, also started by hand): takes Nuvio's latest release and stops if Encore has released it, has an `encore-update` issue for it, or has a branch `encore-repair/<nuvio>`. Otherwise it merges the tag into `personal` without pushing, keeping our `.github/` and `.claude/`, tests, builds, signs, checks certificate, app id and version, and publishes `<nuvio>+personal.1`. If `personal` already contains that version (a merged repair), it builds that.
- **Repair:** after a clash, a failed test or a failed release build. `repair` runs Claude (Opus) once with the instructions in `.claude/agents/fork-repair.md`; `verify` refuses forbidden changes (`.github/encore/repair_guard.py`), then tests and builds the result; `propose` opens the pull request. **Merging it with "Create a merge commit" publishes it**; squash or rebase loses Nuvio's history and publishes nothing. Earlier repairs are in `FORK-REPAIRS.md`.
- **To try again:** delete the issue or remove its label (closing it is not enough), and delete the branch `encore-repair/<nuvio>`.
- **By hand:** with no Nuvio tag it builds `personal` as it is, and needs a build number; with a tag it merges first. Both empty and publish on is exactly the daily check. A beta is never published; it does go through a repair, whose draft pull request is marked "TEST, do not merge".
- "Encore message test" (`encore-message-test.yml`) has the GitHub Actions bot open an issue that mentions the owner.
- **Known limit:** GitHub switches off schedules in a public repository after 60 days without activity; it sends an email.
- **Repository variables** (public values): `NUVIO_SUPABASE_URL`, `NUVIO_SUPABASE_ANON_KEY`, `AVATAR_PUBLIC_BASE_URL`, `INTRODB_API_URL`, `TRAKT_CLIENT_ID`.
- **Secrets of the `signing` environment**, not of the repository: `ENCORE_KEYSTORE_BASE64`, `ENCORE_KEYSTORE_PASSWORD`.
- **Secret of the `repair` environment**, also limited to `personal`: `CLAUDE_CODE_OAUTH_TOKEN`, made with `claude setup-token`. It uses the owner's Claude plan and is valid for one year (added 2026-12-29); after that repairs fail with a sign-in error until it is replaced.
- **Must stay true:** the `signing` environment allows only the `personal` branch, otherwise a workflow on another branch could read the key. Set that up before adding the secrets or running a build (GitHub creates a missing environment without any limit). The build job never sees secrets; the signing job runs no repository code; the repair job holds only the Claude token and read access, and nothing uses its result before `verify`. A ruleset on `personal` blocks changes, force pushes and deletion by everyone except the repository admin (so by GitHub Actions too), because whoever can change `personal` can get code signed.
- **Also needed:** `personal` as the default branch, Actions on, Issues on (the messages are issues), and "Allow GitHub Actions to create and approve pull requests" on.
- **When porting:** delete whatever workflows Nuvio brings along (a build ignores them). If our block in `app/build.gradle.kts` moves or changes shape, adapt the guard. Compare the NDK and CMake versions, `DOVI_*` flags and test list with `encore-build.yml`.

## Build settings

Not in the repository: `local.properties` needs `NUVIO_SUPABASE_URL` and `NUVIO_SUPABASE_ANON_KEY` (Nuvio's public client values, see nuvio.tv/docs/server-api), `AVATAR_PUBLIC_BASE_URL`, `INTRODB_API_URL`, `TRAKT_CLIENT_ID` and the `DOVI_*` flags from `local.example.properties`.
