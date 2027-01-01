# Encore

A personal, unofficial fork of [NuvioTV](https://github.com/NuvioMedia/NuvioTV) (Kotlin, Compose for TV, Media3) for one Android TV device. Encore is the latest **stable** Nuvio plus a small series of commits on the branch `personal`. New Nuvio releases are merged, tested, reviewed, signed and published by GitHub Actions; the app then offers them in its update banner. An unattended Claude agent reviews every new version against `FORK.md`, and repairs it when a merge clashes, a build fails or the review finds a problem. A separate job checks the repair, and the owner approves it.

Every change we make has to survive that. Each extra line in a Nuvio file is a possible clash later, so the best change is small, separate and described.

| File | What it is for |
|---|---|
| `FORK.md` | **Read this first.** One section per change: what it does, its files, what must stay true, tests, when to drop it. The review and the repair agent work from it: what is not in it is not checked. |
| `FORK-REPAIRS.md` | Log of earlier repairs. Lines are only ever added. |
| `.claude/agents/fork-repair.md` | Instructions of the agent that reviews and repairs. Not for interactive use. |
| `.github/encore/repair_guard.py` | Refuses repairs that change something they may not. |
| `.github/workflows/encore-build.yml` | Daily check, build, review, signing, release and repair. |
| `BACKLOG.md`, `docs/plans/` | Ideas and plans. Local only, ignored by Git. |

Nuvio's own `README.md` and `CONTRIBUTING.md` are about Nuvio, not about this fork. Leave them unchanged.

## How to make a change

1. Work on `personal`. Read the section in `FORK.md` of anything you touch, and check whether Nuvio already does it, or does in a newer release.
2. Put new code in new files under `com/nuvio/tv/`, and leave only a short hook in Nuvio's file. Do not reformat, rename or tidy Nuvio's code.
3. Keep the surrounding behavior exactly as Nuvio has it when our feature is off, fails or is slow.
4. Go through the checklist below in the same piece of work.
5. Commit one topic at a time. Do not rewrite commits that are already on GitHub.
6. Push only when the owner says so. A push to `personal` starts a check, and publishes by itself when `personal` contains Nuvio's latest release and Encore has no release for it yet.

## Checklist for a new or changed feature

**Always**

- [ ] `FORK.md`: add or update the section. "Files", "Must stay true", "Tests", "When porting" and "Drop when" are what the review and the repair have to go on.
- [ ] Tests that fail without the change. The release build runs only the test list in `encore-build.yml` (step "Unit tests"). If the new test is in another package, add it there, or it never runs.
- [ ] Merge check against Nuvio's newest release and newest beta (command below). A clean merge is not proof: also read what Nuvio changed around our hook. Git once merged our ratings cleanly while they broke a retry. The automatic review looks at this again for every new version, but it only knows what `FORK.md` tells it.

**If the change touches...**

| This | Then also |
|---|---|
| A file outside `app/src/` | The guard requires everything there to equal Nuvio's, except `.github/`, `.claude/`, `FORK.md`, `FORK-REPAIRS.md` and our block in `app/build.gradle.kts`. Any other file makes it refuse **every** repair. Avoid it, or extend `repair_guard.py` with a test first. |
| `app/build.gradle.kts` | Stay inside the one block that starts with `// Encore fork:`. The guard finds it by that comment and the end of `androidComponents { }`. |
| The updater (`app/src/full/.../updater/`, `ReleaseSelector`, `NetworkModule`, `GitHubRelease*`) | The guard locks the files there that we do not patch. Patching one more unlocks it for repairs, so check `UPDATES` in the guard and the rules in `fork-repair.md`. |
| What the agent must be able to edit | Three places have to agree: `--allowedTools` and the `git add` in "Pack the result" in `encore-build.yml`, the rules in `fork-repair.md`, and the guard. |
| A new kind of thing a repair must not break | Say so in `fork-repair.md` if it applies to every repair, otherwise in "Must stay true" in `FORK.md`. Add a guard rule only if it can be checked mechanically. |
| A new key in `local.properties` | The step "Write local.properties" in `encore-build.yml`, a repository variable, and "Build settings" in `FORK.md`. Public values only: the build job never gets a secret. |
| NDK, CMake, Java or a build script | The matching steps in `encore-build.yml`. |
| Icons, banner, name | Only `app/src/fullRelease/res`; look for new Nuvio resources that need an Encore version. |
| Text on screen | `app_name` is overridden per language by the Encore block. Reuse Nuvio's existing strings where possible. |
| Sign-in, Trakt or synced data | Treat as risky: state what happens on failure and on a profile switch. Encore and official Nuvio share one account. |
| App id, media session or the Watch Next rows | The owner's launcher and light control on the same device depend on them. Say what changes for them. |
| Something users notice | `.github/README.md`. |

**When you change the workflow, the guard or the agent**

- [ ] `python .github/encore/test_repair_guard.py`, with a refused case for every new rule.
- [ ] `actionlint`, and try the changed script steps locally with a fake `gh`.
- [ ] An independent review before pushing: these files can sign and publish an app.
- [ ] Keep the rules under "Must stay true" in `FORK.md` section 5. Above all: no secrets in the build job, no repository code in the signing job, and no code of Nuvio or others in a job that holds the Claude token.

**When a change is dropped** because Nuvio does it now: remove its code, tests, `FORK.md` section and any rule about it in the guard, the agent file and the workflow.

## Commands

Java 17 or newer and the Android SDK are needed; `FORK.md` ("Build settings") lists what goes in `local.properties`.

```bash
# The tests the release build runs; keep in step with encore-build.yml
./gradlew :app:testFullDebugUnitTest \
  --tests 'com.nuvio.tv.ui.screens.home.*' --tests 'com.nuvio.tv.data.mdblist.*' \
  --tests 'com.nuvio.tv.data.repository.MDBListRepositoryTest' --tests 'com.nuvio.tv.data.repository.Trakt*' \
  --tests 'com.nuvio.tv.updater.*'

# Quick check that the release variant compiles
./gradlew :app:compileFullReleaseKotlin

# Does our series still fit a newer Nuvio? Clashes in .github/ and .claude/ do not count, the build keeps ours.
git fetch --no-tags https://github.com/NuvioMedia/NuvioTV.git refs/tags/<tag>:refs/tags/<tag>
git merge-tree --write-tree personal <tag>
```

A full local release build (`CI_USE_DEBUG_SIGNING=true ./gradlew :app:assembleFullRelease`) takes long, and its debug signature cannot update the installed app. Prefer a GitHub build.

## Releasing

- **Our own change on the same Nuvio version:** after pushing, start "Build Encore" by hand with the next `encore_build` number and `publish` on, no Nuvio tag. It takes about half an hour. Ask the owner first: publishing puts a banner on the TV, and Android cannot go back to an older version.
- **A new Nuvio version:** the daily check does it. To try one without publishing, start the workflow with `nuvio_tag` and `publish` off.
- Never change the app id or the signing key, and never publish a release whose tag differs from the version name in the APK.

## Public repository

Everything committed here can be read by anyone. No keys, tokens, e-mail or network addresses, personal paths or other details about the owner, also not in commit messages, tests or issues. Never print `local.properties`.

This file is in `.claude/` on purpose: the guard refuses a `CLAUDE.md` in the main folder. Nuvio's `.gitignore` ignores the name, so it was added with `git add -f`. The repair agent does not read it; what that agent needs belongs in `FORK.md` or `fork-repair.md`.
