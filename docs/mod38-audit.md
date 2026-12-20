# LiTube mod.38 — screen audit

**Scope and honesty first.** This is a code review, not a runtime check. There is
no Android device and no emulator in this environment, so nothing below is a
claim that a screen behaves correctly on a phone. Every verdict names the lines
it rests on, and "PASS" means "read, and no defect found", not "seen working".

Reviewed at the state-model and failure-path level: does the screen have a
loading state, an empty state, a failure state, and does a failed action tell
the user instead of disappearing.

## Verdicts

| Screen | Verdict | What it rests on |
| --- | --- | --- |
| Downloads list + sheet | PASS | `DownloadUiState.kt:74-85` (row state), `DownloadPresentation.kt` (actions per state), `DownloadScreens.kt:250-305` (thumbnail save). Every row carries phase/status/fileAvailability and the actions are derived from them; failures surface as a snackbar with the reason. Changed in mod.38: the reason is now the actual cause. |
| Subscriptions feed | PASS | `subscriptions/domain/SubscriptionsModels.kt:24-40` (Loading / SignedOut / Feed / Failed), `:41-50` (the channel directory is its own read with its own Failed), `SubscriptionsViewModel.kt:113-117` (notice channel). Every action that can fail sends a notice; a `/sorry` challenge becomes a VerificationCard instead of a blank feed. |
| Search results | **BUG (minor)** | `SearchResultsViewModel.kt:309` and `:432` send `AppNotice.Message("Removed from recommendations")` and `AppNotice.Message("Couldn't refresh results. Try again.")` — hard-coded English. In the Arabic UI these two lines appear in English. The subscriptions screen localised the same notice (`SubscriptionsViewModel.kt:1667`), search was not. |
| Home | PASS | `HomeScreen.kt:118-170`: Loading, Empty (with tools), Failed with retry. |
| Library / You | PASS | `YouScreen.kt:58-74`: Loading skeleton, Failed with retry, verification card when the read hit a challenge; `:159` per-page history failure row. |
| Shorts | PASS | `ShortsActivity.kt:447-463`: the player's error state is surfaced with retry and an error-details action. |
| Playlist | PASS | `PlaylistScreen.kt:63-92`: Loading skeleton, Failed with retry, verification card, empty-list branch. |
| Settings | PASS (reviewed in part) | `SettingsScreen.kt:505-515` (numeric dialog guarded by a `valid` flag before `parsed!!`), `:656-666` (saved-logo counter). The screen is 1159 lines and I did not read all of it. |
| About | PASS | `AboutActivity.kt:100-160`: each failure has its own message (401/403, 404, missing asset, network), and mod.38 made clear-cache report the bytes it freed. |
| Gallery | PASS | `GalleryActivity.kt:78-90` (save result), `:128-156` (picker and share failures), `:164-200` (per-page load with retry). |
| Player | NOT AUDITED | `player/` is ~4000 lines across the view model, engine, controls and sheets. I read only the two `!!` sites (`PlayerViewModel.kt:1080`, `PlaybackEngine.kt:1812`) and both are guarded by the null check on the line above, so neither is a defect. The rest needs its own pass. |

## Findings for the next round (not fixed in this release)

1. **Search: two English-only notices** — `search/presentation/SearchResultsViewModel.kt:309`
   and `:432`. Fix: two string resources and `AppNotice.LocalizedMessage`, exactly
   as the subscriptions screen already does.
2. **Player screens not audited.** The largest surface in the app and the one
   behind "the player stops when I leave", which mod.37 touched. Needs its own
   read: `player/PlayerViewModel.kt`, `player/engine/PlaybackEngine.kt`,
   `player/surface/*`.
3. **Background downloads are reasoned, not verified.** mod.38 stops discarding a
   refused `setForeground` (`DownloadWorkers.kt:19-38`), which is the mechanism
   that would explain downloads dying when the app is left. The only proof is a
   phone: start a download, leave the app, come back.
4. **The six fixes in mod.38 have no device confirmation.** Unit tests cover the
   pure logic (resume identity, save-image reason, cache arithmetic). The
   download engine, the thumbnail store and the foreground service have no test
   that runs them on Android.

5. **Four upstream instrumented test files never compiled against the mod.**
   `androidTest/.../diagnostics`, `.../home` and `.../ui` came from upstream and
   still referenced names the mod renamed; `compileDebugAndroidTestKotlin` had
   never been run, so the breakage was invisible. Fixed in 60bb94e - the tests
   were adapted to the mod's signatures, not deleted, and the device job now
   compiles and runs them.

## What was changed in mod.38 (for reference)

- `downloader/net/DownloadResourceIdentity.kt` — `proven()` no longer requires a
  known content length, so a 403 refresh resumes instead of restarting.
- `core/ThumbnailFailure.kt` — fetch reason to user-facing cause.
- `core/CacheClearReport.kt` + `ui/about/AboutActivity.kt` — clear cache reports
  what it freed and what it keeps.
- `downloader/engine/DownloadWorkers.kt` (overlay of the upstream file) — a
  refused foreground promotion is logged and retried, not ignored.
- Locale catalogs completed (312 strings and 3 plurals per locale).
- `DownloadFaultInjectionTest` and `SubscriptionsViewModelTest` assertions
  updated to the behaviour the app actually has.

## Verified on a device (2026-12-17)

Run on CircleCI's emulator (Android 11, API 30, x86_64), not inferred:
job 108 of pipeline 37,
https://app.circleci.com/pipelines/circleci/4WTAG3vafiYZQBhPYEbC1M/5o8eKUgy5HNCJ44fuPmx5m/37

- Five instrumented tests (`Mod38DeviceTest`) passed: the atomic logo write
  with a real JPEG, the disk read-back after clearing the memory cache, a
  200 answer to a `range=` request falling back to a full download, a real
  206 still matching its chunk, and the 403-then-206 resume keeping the bytes
  already on disk (file byte-identical, recovery hook called).
- The offline phase (`Mod38OfflineTest`) passed with the network actually off
  ("Active default network: none", ping failed): the stored channel logo and
  the pinned thumbnail both rendered from disk.
- The signed release APK installed and launched on the emulator: certificate
  SHA-256 6bebfc3e8c9527d11344593c3318813f29142cca63fb9dd995b8bdc2ff753b9e,
  HomeActivity focused, pid alive, no AndroidRuntime errors.

Still not provable on an emulator: the logo pass against a signed-in YouTube
directory, and the platform refusing a foreground-service start to a
background app. The TTL for logo failures is only exercised indirectly.

Two things the device run taught us about the earlier reports: the emulator
does reach i.ytimg.com, and one URL used in an early version of the logo test
answers 404 - so the "ensureLogo returned false" that looked like a broken
store was a correct miss for a dead URL, not a defect. The test now seeds its
bytes instead of fetching them, so the verdict no longer depends on a remote
image.


## When to run the emulator (Ahmad, 2026-12-18)

The device job is not part of a routine build. Run `device-tests` only for the
recurring trouble areas: the download engine, the thumbnail and channel-logo
stores, database migrations, background/worker behaviour, and anything that
has broken more than once. For everything else - strings, layout, small UI
changes, settings text - run `unit-tests` only, and say in the report that the
device job was skipped and why.

Cost behind the rule: at CircleCI's rates every job here is resource class
large (20 credits/min, docker and machine alike), and the emulator is about 12%
of a pass (~68 credits for 3.5 minutes) against ~300 credits for the build and
unit tests. mod.40's five runs came to 1,515 credits, 372 of them avoidable:
one run from a compile error and one I cancelled after 11 minutes of docker
time.
