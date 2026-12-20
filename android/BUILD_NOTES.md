# LiTube mod for Ahmad — build notes (2026-11-29)

## Status
- All four additions are IMPLEMENTED in source (see below). No APK yet.
- BLOCKER (not code): Gradle cannot run in this VM. Every Gradle build —
  even a trivial empty project — fails with:
  `Could not receive a message from the daemon. Caused by: Unexpected type tag 109 found.`
- Root cause found by a minimal Java loopback test: a Java process connecting
  to 127.0.0.1 receives, instead of the real server, this text from the runtime:
  `muse: Other TCP connections is turned off for this assistant. To allow it,
  ask the user to open Muse settings -> Permissions -> Direct network protocols
  and switch other_tcp from Deny to Ask.`
  Python-to-Python loopback works; Java-to-anything on loopback is intercepted.
  Gradle's daemon talks to its client over loopback TCP, so no Gradle build
  can run until that permission is changed to Ask.
- Tried and ruled out: Gradle 8.11.1 and 8.14.3, JDK 17 and JDK 21,
  --no-daemon, single-use daemon, GRADLE_USER_HOME in /home/hatch/.gradle
  and in /root/.gradle (Java's user.home is /root, HOME is /home/hatch).
  sdkmanager also fails the same way (Java HTTP tunnelling); SDK packages
  were installed by direct curl download instead, which works.

## To resume the build (after the permission change)
1. SDK is installed: `~/workspace/litube-mod/tools/android-sdk/`
   (platform android-36, build-tools 36.0.0, platform-tools, licenses written)
2. JDK 21: `~/workspace/litube-mod/tools/jdk-21.0.13.1+2/`
   Gradle 8.11.1: `~/workspace/litube-mod/tools/gradle-8.11.1/`
   `local.properties` in source already has `sdk.dir=...`
3. Run (proxy settings live in /root/.gradle/gradle.properties and
   /home/hatch/.gradle/gradle.properties — the proxy password rotates, so
   refresh it from the current $https_proxy if downloads fail):
   ```
   cd ~/workspace/litube-mod/source
   JAVA_HOME=~/workspace/litube-mod/tools/jdk-21.0.13.1+2 \
   ANDROID_HOME=~/workspace/litube-mod/tools/android-sdk \
   GRADLE_USER_HOME=/home/hatch/.gradle \
   ~/workspace/litube-mod/tools/gradle-8.11.1/bin/gradle :app:assembleRelease
   ```
4. Sign the unsigned APK manually (no signing config was added to the build):
   ```
   zipalign -f 4 app/build/outputs/apk/release/app-release-unsigned.apk app-release-aligned.apk
   apksigner sign --ks ~/workspace/litube-mod/release.keystore --ks-key-alias litube \
     --ks-pass pass:litube-release-2026 --key-pass pass:litube-release-2026 \
     --out app-release-signed.apk app-release-aligned.apk
   apksigner verify app-release-signed.apk
   ```
   Keystore: `~/workspace/litube-mod/release.keystore`, alias `litube`,
   passwords in `~/workspace/litube-mod/keystore.properties` (local only).
5. Upload with `/opt/hatch/bin/remote-storage upload-file --path <apk>`
   and give Ahmad the link + expiry in chat. No GitHub.

## What was implemented (source: ~/workspace/litube-mod/source, LiTube v4.0.0, commit 62a9e01)
- `extension/PreferenceKeys.kt` — 4 new boolean keys (defaults ON):
  subs_sections_enabled, subs_window_enabled, subs_watched_enabled,
  subs_refresh_on_open_enabled; plus subs_window_days (Long, default 7).
- `extension/ExtensionManager.kt` — subsWindowDays/setSubsWindowDays,
  per-channel override subsWindowDaysFor/setSubsWindowDaysFor (0 = global),
  effectiveSubsWindowDays, isSubsSectionHidden/setSubsSectionHidden.
- NEW `subscriptions/additions/SubsAdditions.kt` — SubsSection enum,
  parseDurationSeconds, isShortVideo (server short OR duration 1..179s,
  live never short), sectionOf, publishedDaysAgo (ISO date in `age`,
  fallback "N days/weeks/months ago" in metadata, null = keep item),
  withinWindow, WatchedStore (SharedPreferences file "subs_watched",
  separate from download DB/files, so it survives file deletion).
- `subscriptions/domain/SubscriptionsModels.kt` — UiState: watchedIds,
  playlists/playlistsLoading/playlistsFailed, windowDays, sectionsEnabled,
  windowEnabled, watchedEnabled, refreshOnOpenEnabled, hiddenSections;
  actions ToggleWatched, ToggleSection, SetWindowDays, RetryPlaylists,
  OpenPlaylist; navigation Playlist.
- `subscriptions/presentation/SubscriptionsViewModel.kt` — onAppOpen()
  (refresh on every app open when its toggle is on; background behaviour
  untouched), refreshAdditions(), ContentSnapshots cache kind
  "subscriptions" (titles + artwork URLs; thumbnails via existing
  YoutubeThumbnail cache), computeDownloadedIds (phase COMPLETE +
  completion FULL only; download records never modified),
  loadPlaylists via ChannelRepository, cached page painted first.
  Note: ContentSnapshots has a hard 72h max age, so the local cache only
  covers ~3 days even for a 14/30-day window — live loads still fetch older
  items; report this honestly.
- `subscriptions/presentation/SubscriptionsScreen.kt` — sectioned grid
  (Videos / Shorts / Playlists per channel, Hide/Show per section;
  combined feed grouped per channel; playlists only when a channel is
  selected), window pill row 3/7/14/30 days, flat grid kept when the
  sections toggle is off, Watched badge + long-press (combinedClickable)
  to mark watched without downloading.
- `subscriptions/SubscriptionsActivity.kt` — passes ExtensionManager,
  WatchedStore, DownloadRepository, ChannelRepository, ContentSnapshots
  into the ViewModel; onResume calls onAppOpen(); Playlist navigation
  opens PlaylistActivity.
- `settings/presentation/SettingsScreen.kt` + `res/values/strings.xml` —
  a "Subscriptions" group in General settings with the 4 toggles and a
  window-length row (3/7/14/30 days).
- Downloads, background playback, PiP and all other stock behaviour were
  NOT changed. No tracking added; still free and ad-free.

## Not verified (could not compile without Gradle)
- The code has NOT been compiled. Brace/paren balance checks pass, but
  compile errors (e.g. LazyGrid span overload, ChannelPlaylistRow signature,
  ContentSnapshots generics) can only be found by a real build.
- Not tested on a device: subscriptions need a signed-in account; the
  window filter, sections, long-press and refresh-on-open are untested
  in the app.

## 2026-11-29 ~12:19 — "Ask" mode does NOT work for Gradle
User switched other_tcp Deny -> Ask and approved promptly, twice choosing
"Site always allowed" (11s and 29s after the prompt). Both builds still failed
with "A new daemon was started but could not be connected to", and the daemon
logs show NO incoming connection ever reached the daemon. The approval gate
does not rescue the in-flight connection: the client tries to connect, the
attempt is killed/intercepted, the user approves, but the client never retries
that connection and instead removes the daemon from its registry, so the
daemon stops. The next run starts a NEW daemon on a NEW random port, which
needs its own approval, and the cycle repeats. "Always allow" is per-port, so
it cannot cover future random daemon ports.
Fix options, in order of preference:
1. User sets other_tcp to **Allow** (not Ask) in Muse settings -> Permissions
   -> Direct network protocols, then retry the build. This removes the gate
   entirely and Gradle should work.
2. Otherwise, force the daemon onto a fixed port (e.g. LD_PRELOAD bind
   override in the GradleDaemon JVM, or a pinned ephemeral port range) so one
   Always-allow approval for that port covers every run. Untested.
Do NOT keep retrying under "Ask" — each attempt just burns one approval and
one daemon and fails the same way.

## 2026-11-29 ~12:38 — Java loopback is intercepted on ANY port (build impossible in this VM)
Decisive test: a Java client connecting to a Python echo server on a fresh,
never-granted port (50001) got "Connection reset" and the server never saw
the connection — while a Python client to the same server on the same port
worked fine. The same happened on the Always-allowed port 36109, and the
Gradle client DID connect to the daemon on 36109 (TCP connect succeeded) but
got EOF 10ms after dispatching the build request: the daemon never saw the
connection at all. Conclusion: the runtime intercepts loopback TCP from Java
processes specifically — connect() is faked, data never arrives, connection
is reset. Gradle's client and daemon are both Java, so no Gradle build can
ever run in this VM, regardless of other_tcp (Deny/Ask), approvals, Always
allow, or a fixed daemon port (an LD_PRELOAD shim in
~/workspace/litube-mod/fixedport.{c,so} DID force the daemon onto 36109 and
the client DID connect — the data path is what is blocked).
To get an APK, the code must be built on a machine without this interception
(e.g. the user's own PC): copy the changed files over a clean LiTube v4.0.0
checkout (see litube-mod-changed-files.zip), then run the build/sign steps
above. The code itself is still uncompiled and untested on device.

## 2026-11-29 ~13:40 — Crash fix: duplicate LazyVerticalGrid keys (v4.0.0-mod.3)
Crash on the Subscriptions screen ("Litube keeps stopping") right after the
second channel's sections rendered. Cause: in SubscriptionsScreen.kt,
SubscriptionsSectionedGrid, the Note key used entries.indexOf(entry), which
returns the FIRST index for equal data-class entries — two channels each
adding the same "Select this channel to see its playlists." note got the
same key, and Compose threw "Key was already used". Same risk for a video
id appearing twice. Fix (guard only, nothing shown changed): entryKeys is
computed once per entries list, suffixing repeats with #2, #3, ...; the grid
now uses items(count = entries.size, key = { entryKeys[it] }) with
span/contentType resolved by index. Fix is on branch
muse/fix-duplicate-grid-keys in ahmad6786/litube-mod; release v4.0.0-mod.5
built by GitHub Actions from that branch.

## 2026-11-29 ~14:46 — "All time" window (from Ahmad's screenshot)
Screenshot showed the window row as "Last 30 days: 3d 7d 14d 30d" with a
1-year-old video further down the feed — 30d hid anything older, and there
was no way to see all time. Added an "All" chip, first in the row:
- SubscriptionsScreen.kt: row now shows whenever the window toggle is on
  (it used to disappear when windowDays was 0); label is "All time" when
  All is selected, chips are All / 3d / 7d / 14d / 30d; All = windowDays 0,
  which the existing filter already treats as "no window"
  (visibleItems + cached-page filters both pass everything when days <= 0).
- ExtensionManager.kt: global window is now 0..90 (was 1..90), 0 = All time;
  per-channel override is now -1..90, where -1 = All for that channel and
  0 still means "use global" (old stored 0s keep their meaning).
  effectiveSubsWindowDays() returns 0 for a -1 override.
- SubscriptionsViewModel.kt: SetWindowDays(0) for a channel stores -1,
  globally it stores 0.
- SettingsScreen.kt: Window length dialog now offers All time / 3 / 7 /
  14 / 30 days, and shows "All time" when 0 is stored.
- SubsAdditions.kt: publishedDaysAgo() now parses "N year(s) ago"
  (x365) and "a/an year ago" (365). Before, a year-old item whose age came
  only from metadata had no provable age, so withinWindow() kept it even
  under 30d; now it is correctly counted as ~365 days old and hidden by
  3/7/14/30d, shown by All.
- No other behaviour changed; still additive, still free/ad-free/no
  tracking. NOT compiled (Gradle impossible in this VM) and NOT tested on
  device — needs a GitHub Actions build from the pushed source files
  (build-from-source workflow).

## 2026-11-29 ~14:52 — Top section filter (Videos / Shorts / Playlists)
Ahmad asked to put the per-channel sections in a division above the feed,
so he can show only videos, only shorts, or only playlists. Added a pill
row under the window row (only when sections are on): All / Videos /
Shorts / Playlists.
- SubscriptionsModels.kt: UiState.sectionFilter (SubsSection?, null = All,
  session-only, resets to All) and action SetSectionFilter.
- SubscriptionsViewModel.kt: SetSectionFilter just updates the state;
  refreshAdditions() and refresh() copy the state, so the filter survives
  refreshes and channel switches.
- SubscriptionsScreen.kt: the new row sends SetSectionFilter; the
  sectioned grid filters its entries by it (Videos/Shorts loops skip
  other sections, Playlists block hidden unless selected). In the
  combined feed, Playlists still shows "Select this channel to see its
  playlists." per channel; with a channel selected it shows that
  channel's real playlists. Hide/Show per section still works under the
  filter. Flat grid (sections off) is untouched — the row is hidden there.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow).

## 2026-11-29 ~15:40 — In-VM build retried with --no-daemon + in-process Kotlin (FAILED)
Parent asked to build the APK in this VM (no GitHub). Tried, in order:
1. gradle-8.11.1 :app:assembleRelease --no-daemon
   -Dkotlin.compiler.execution.strategy=in-process
   -Dkotlin.daemon.enabled=false (GRADLE_OPTS -Xmx3072m) — Gradle forked a
   single-use daemon "to honour the JVM settings"; client could not
   connect: "The first result from the daemon was empty."
2. Same with GRADLE_OPTS exactly matching org.gradle.jvmargs (-Xmx2048m)
   — same failure.
3. Direct `java` invocation of org.gradle.launcher.GradleMain with JVM
   args exactly matching org.gradle.jvmargs — same failure.
4. Direct java with the daemon's full --add-opens/--add-exports,
   -javaagent and locale props replicated from the daemon's own command
   line — same failure.
Daemon log proves the daemon starts and listens on 127.0.0.1:40075 but
never receives a connection. Conclusion stands: no Gradle build can run
in this VM — --no-daemon still forks a daemon in Gradle 8.11.1 and Java
loopback is intercepted. The APK must be built elsewhere (GitHub Actions
build-from-source workflow, or a machine without the interception).
Proxy note: $https_proxy password rotates across exec invocations
(stable within one shell); the gradle.properties proxyPassword goes
stale — pass the current password via -Dhttp.proxyPassword /
-Dhttps.proxyPassword at launch, or refresh the file from $https_proxy
in the same shell. Network itself works (dl.google.com, Maven Central
and plugins.gradle.org all return 200 through the proxy).

## 2026-11-29 ~15:05 — Scroll fix: pin the header always
Ahmad confirmed the scroll problem in Subscriptions: the top bar + channel
circles disappeared while scrolling and the videos jumped up/down. Cause:
the collapsing header (animateFloatAsState on headerFraction + a
NestedScrollConnection that hid it on upward scroll + a custom layout that
sized the header by the fraction) took real layout space above the feed, so
every collapse/expand resized the grid viewport by ~170dp while the scroll
offset stayed put. Fix: pin the header (top bar + channel strip) at full
height at all times — the hide logic, the animated fraction, the custom
layout and the nestedScroll connection are removed from
SubscriptionsScreen.kt (also removed their now-unused imports).
Everything else is untouched: window pill row, section-filter pill row,
pull-to-refresh, auto-load, channel selection, Hide/Show.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow).

## 2026-11-29 ~16:57 — Sign step fallback: generate a keystore when KS_B64/KS_PASS are missing
The build-from-source workflow's Sign step no longer hard-fails when the
signing secrets are missing. If KS_B64 and KS_PASS are both set, it signs
with the repo's keystore exactly as before. Otherwise it generates a fresh
release keystore in the runner (keytool, alias litube, RSA 2048, 10000 days,
password "litube-mod") and signs with that, so the APK is still signed and
released either way.
Warning: a key generated in the runner is different on every run — an APK
signed with it cannot update an APK signed with another key, so it needs a
fresh install (Ahmad confirmed he will fresh-install this version). Until
the real KS_B64/KS_PASS secrets are added to the repo, every release is
signed with a new throwaway key; add the secrets to get a stable signature
again.

## 2026-11-29 ~17:45 — New Settings section "Mod additions" + show hidden channels (+ mod.1 compile fix)
Build v4.0.0-mod.1 (run 46279773025) FAILED on a Kotlin compile error in
SubscriptionsScreen.kt: trailing positional `onAction` after named args at
two SubscriptionsVideoCard call sites (flat grid line 317, sectioned grid
line 444). Fixed both to `onAction = onAction`. The fix goes in with these
two features in the next push.

Feature 1 — new Settings section: the mod's options in General settings
now live under a new group "Mod additions" (settings_group_mod_additions;
"الإضافات" in Arabic) instead of the old "Subscriptions" group. Same 4
toggles + window-length row, same preference keys and behaviour — only the
grouping moved. The old settings_group_subscriptions string stays in
strings.xml, now unused. New strings added in values/strings.xml and
values-ar/strings.xml.

Feature 2 — show hidden channels: Hide/Show today is per-section
(Videos/Shorts/Playlists) per channel, persisted in ExtensionManager
(subs_hide_section_<channelId>_<section>); a hidden section can only be
shown again from its header in the feed, which only exists while the
channel has items on the current page. Added an explicit way back: the
Channels overlay ("All" in the avatar strip) now lists a "Hidden channels"
group at the bottom — every subscribed channel with any hidden section,
showing which sections are hidden — with a Show button per channel. New
action ShowChannel unhides all three sections of that channel and shows a
"Channel shown" notice. Existing Hide/Show per section is untouched.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.1 on ahmaddergham17-pixel/litube-mod (fresh repo; real
  KS_B64/KS_PASS secrets are set, so it signs with the original key).

## 2026-11-29 ~19:24 — Hidden channels list in Settings + header-behavior choice (v4.0.0-mod.2)
Ahmad asked for both, as settings inside the app so he switches himself
(not a chat-widget choice): (1) the Hidden channels list also in
Settings, (2) a header-behavior choice — Pinned vs Collapsing.

Feature 1 — Hidden channels in Settings: the same list as the Channels
overlay, now also under the "Mod additions" group in General settings:
each hidden channel with its name, which sections are hidden, and a Show
button that unhides all three sections. Names: Settings has no access to
the channel directory, so the name is now recorded when a section is
hidden (ViewModel ToggleSection stores it from the loaded directory /
selected channel) and backfilled in refreshAdditions() for channels
hidden in mod.1 before names were recorded. ExtensionManager keeps a
`subs_hidden_channel_ids` set in sync inside setSubsSectionHidden (an id
joins on its first hidden section, leaves when its last section is
shown) and a `subs_hidden_channel_name_<id>` string per channel.
Settings reads both directly (no network, no ViewModel); a Show tap
clears the flags, the id drops from the set, and the Activity's
preference listener recomposes Settings so the row disappears at once.
Only a channel whose name was never recorded (hidden in mod.1 and never
seen in Subscriptions since) falls back to its channel id as the label.
The overlay version is untouched.

Feature 2 — Header behavior choice: a "Header behavior" row in the
"Mod additions" group (RadioDialog: Pinned / Collapsing, stored as Long
`subs_header_mode`, 0 = Pinned default, 1 = Collapsing; read into
UiState.headerCollapsing by refreshAdditions()). Collapsing restores the
old collapsing header behind the preference, reworked so it cannot jump:
the fraction is driven 1:1 by the scroll delta in a NestedScrollConnection
(onPreScroll consumes upward scroll to collapse the header first, downward
scroll to expand it first; no animateFloatAsState, no thresholds, no
snap-back — the old jump sources). The header height is the measured full
height times the fraction (clipToBounds; full height is only re-measured
while fully expanded), so the feed slides up/down exactly with the finger.
The fraction resets to fully shown whenever the mode or the overlay
changes. Pinned is the default and behaves exactly as before. Caveat:
a partially collapsed header rests where the scroll left it (no snap);
and if the header content changes while collapsed, the full height is
re-measured only once it is fully expanded again.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.2 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-11-29 ~19:50 EET — mod.2 build failure (run 46290943211)
- Run 46290943211 (head ffe783a2) FAILED at :app:compileReleaseKotlin with
  5 unresolved references (full log in the run's uploaded build-log artifact):
  - SettingsScreen.kt:261 — `clip` and `RoundedCornerShape` unresolved:
    the new HiddenChannelsSettingsSection Show button uses
    Modifier.clip(RoundedCornerShape(12.dp)) but the file never imported
    either. Added `androidx.compose.ui.draw.clip` and
    `androidx.compose.foundation.shape.RoundedCornerShape` to the import
    block (alphabetical with the others).
  - SubscriptionsScreen.kt:49,161 — `onSizeChanged` unresolved (plus a
    cascading `it` error at 161): the collapsing-header code imported
    `androidx.compose.ui.onSizeChanged`, which does not exist. The correct
    package is `androidx.compose.ui.layout.onSizeChanged` — every other
    file in the codebase that uses it (ChannelScreen, MiniPlayerWindow,
    PlayerControls, PlayerGestureOverlays, PlayerSurface,
    SubtitleStyleEditor) imports it from `androidx.compose.ui.layout`.
    Fixed the import (placed after `ui.layout.ContentScale`).
  - Audit of the other mod.2 files (ExtensionManager, PreferenceKeys,
    SubscriptionsModels, SubscriptionsViewModel, both strings.xml) found
    no further missing imports or unresolved references: all new
    identifiers resolve (PrefStore API, same-package SettingsRows helpers,
    SubscribedChannel/Ready fields, all 8 new strings in both locales).
  - Re-pushed as the mod.2 fix; next tag is still v4.0.0-mod.2.

## v4.0.0-mod.3 — 2026-11-29 (final batch, Ahmad said "انا خلصت")

Implemented in one batch; 11 files changed (9 Kotlin + 2 strings).
Staged in repo-push/ (manifest now 14 entries); next push tags
v4.0.0-mod.3 on ahmaddergham17-pixel/litube-mod.

1. All-channels checklist (Settings → General → Mod additions →
   Channels): REPLACES the mod.2 "Hidden channels" list (only
   already-hidden channels). Lists ALL subscribed channels from the
   directory (persisted by ExtensionManager.subsChannelDirectory(),
   written by refreshAdditions()), each with a checkbox. Checked =
   shown; unchecked = all three sections hidden. A channel with only
   some sections hidden (via the feed's Hide button) still shows as
   checked, with a "Some sections hidden" note. Empty state: "No
   channels loaded yet — open Subscriptions first" (the directory is
   empty until the Subscriptions screen has loaded once). Names fall
   back to the channel id if never recorded. The Channels overlay's
   hidden group is unchanged.
2. "Visit channel" pill REMOVED: the row under the avatar strip (eye
   icon + "Visit channel" text, testTag subscriptions-visit-channel)
   is gone entirely. A channel is still opened by tapping its avatar
   on a video card, or from the Channels overlay. Top bar, avatar
   strip and section headers untouched.
3. Pill-row designs (Settings → Mod additions → Pill row design): 3
   looks for both pill rows (window chips + section filter) — Pills
   (current, default), Segmented (one connected bar), Compact (text
   only, selected bold + link colour + underline). One shared
   ModPillRow composable, driven by state.pillDesign
   (SUBS_PILL_DESIGN, 0/1/2).
4. Feed layouts (Settings → Mod additions → Feed layout): Grid
   (current, default), List (one video per row: small thumbnail left,
   title/channel/views right; watched badge on the thumbnail +
   "Watched" line), Large cards (single column reusing
   SubscriptionsVideoCard compact=false). List/cards apply the section
   filter + per-section hides; playlists are not shown in those modes
   (sectioned-grid feature). Pull-to-refresh and pagination work in
   all layouts (canPull + nearEnd read listState in list modes).
5. In-app mod updater (About → Check for mod updates): REPLACES the
   official update check (api.github.com/repos/HydeYYHH/litube/
   releases/latest) and removes the "Open latest stable release" row.
   Checks ahmaddergham17-pixel/litube-mod/releases/latest; if the
   latest mod number is newer than CURRENT_MOD it downloads
   litube-mod.apk with live progress (percent + MB downloaded /
   total MB, updating the status line as the percent changes), saves
   it to cacheDir/download/ (the FileProvider download_tmp path),
   then opens the install prompt via ACTION_VIEW + FileProvider URI.
   "Source code" row still points at the upstream repo (it is the
   app's source). CURRENT_MOD bumped to 3 by the push agent for the
   mod.3 release (AboutActivity.kt, one-line change), so the updater
   correctly reports up-to-date on mod.3.
6. Picked features:
   a. Hide watched (Settings toggle "Hide watched videos",
      SUBS_HIDE_WATCHED_ENABLED): hides already-watched videos from
      the feed; watched state is the same watchedIds set the
      long-press toggle maintains.
   b. Search in Subscriptions: a search box above the pill rows
      filters the loaded feed live by video title or channel name;
      session-only (cleared when the screen is left).
   c. New-video count badge: a number badge on each channel's avatar
      circle = unwatched videos in the loaded feed for that channel
      (window-filtered, hidden sections excluded); the old dot still
      shows when the server flags new activity but no unwatched item
      is loaded. Counts cover loaded items only.
   d. Download all unwatched: a "Download all" button on each
      channel's Videos section header downloads all of that channel's
      unwatched videos (videos + shorts, live excluded, capped at
      500) in one batch via DownloadUi.showBatchConfirm (one
      confirmation sheet for the whole batch, same sheet a single
      download uses). If there is nothing unwatched, a "No unwatched
      videos" notice shows instead (hardcoded English, matching the
      stock ViewModel notices like "Marked as watched"). Download
      behaviour itself is unchanged.
- New strings: 23, in values/strings.xml and values-ar/strings.xml.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.3 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.4 — 2026-11-30 (Ahmad said "لا تمام ابدأ"; 6 items)

Implemented in one batch; 9 files changed (7 Kotlin + 2 strings).
Staged in repo-push/ (manifest now 15 entries — SettingsModels.kt is
new to staging); next push tags v4.0.0-mod.4 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD bumped to 4 by the push
agent for the mod.4 release (AboutActivity.kt, one-line change), so
the updater correctly reports up-to-date on mod.4.

1. Dedicated mod settings page (Settings → "Mod additions" row,
   right under General): ALL mod settings moved out of General into
   their own page, divided into three groups — Subscriptions
   (sections, window, window length, downloaded means watched, hide
   watched, refresh on open), Channels (the all-channels checklist),
   Appearance (header behavior, pill row design, feed layout). The
   Mod additions group is gone from General. Every preference key is
   unchanged, so Ahmad's saved settings survive the move. New page:
   SettingsPage.ModAdditions ("mod-additions") in SettingsModels.kt;
   the Home list gets a Mod additions row, the top bar title and the
   page switch cover the new page. (The in-app updater lives in About,
   not in Settings, so there is no Updates group on this page.)
2. Channels checklist visual feedback (BUG FIX): the uncheck always
   worked and persisted — only the checkbox did not visually update on
   tap. Root cause found in code: SettingsActivity recomposes only when
   its preferences map changes, and a hide-flag change does not alter
   that map (the flags are not in PreferenceKeys.DEFAULTS, and the
   state comparison is structural), so the tap looked dead until the
   user left and re-entered Settings. Fix: SubsChannelsChecklistSection
   now keeps its own per-channel hidden counts (mutableStateMapOf,
   initialised from the persisted flags) and updates them in the tap
   handler, so the checkbox and the Hidden / Some sections hidden note
   update at once. What the toggle persists is unchanged.
3. Custom window length: a "Custom" chip, last in the window row
   (All / 3d / 7d / 14d / 30d / Custom), and a "Custom" option in
   Settings → Window length. Tapping it opens one shared dialog
   (CustomWindowDaysDialog, in SettingsScreen.kt, used by both call
   sites) to enter an exact number of days (1–90, digits only). The
   value is stored in the existing SUBS_WINDOW_DAYS key (0..90), so it
   persists and applies like the presets — global, and per-channel when
   a channel is selected (SetWindowDays already stores per-channel).
   When the stored window is a custom value the chip shows its number
   ("45d"); the "Last N days" label already reads state.windowDays,
   so it shows "Last 45 days". Works in all 3 pill designs and all 3
   feed layouts (ModPillRow just renders one more item).
4. Shortcut to the mod settings from Subscriptions: a "Mod settings"
   button right next to the in-feed search bar (same row, after the
   search box). New action OpenModSettings → navigation request
   OpenModSettings → SubscriptionsActivity starts SettingsActivity
   with page ModAdditions. (No gear icon exists in AppIcon, so the
   button is a labelled pill, not an icon.)
5. Auto pagination — CORRECTED (2026-11-30 ~06:08): NOT cancelled
   completely. The INITIAL load still happens automatically as normal
   (refresh() on open, and continuing past empty filtered pages is
   part of that initial load). Only the infinite-scroll auto-load-more
   while scrolling is disabled: the nearEnd derivedStateOf +
   LaunchedEffect that sent LoadNext in SubscriptionsFeed is removed,
   so the bottom spinner never triggers more loads while scrolling.
   More videos load only on manual pull-to-refresh from the top (which
   still works in all 3 layouts), or the manual Load more / retry
   buttons (empty-feed and failed-append cases only).
6. "Download all unwatched" scoped to the window (BUG FIX): it used to
   take every unwatched item in the loaded feed — evidence: a channel
   whose 30-day window showed ONE video queued 60. Now it takes
   exactly the items the feed actually shows for that channel: current
   window (withinWindow with state.windowDays), section filter
   (sectionOf), hidden sections, the search text, and the hide-shorts
   setting — the same filters the screen's visibleItems applies.
   Still capped at 500, still one confirmation sheet; download
   behaviour itself is unchanged.
- New strings: 6, in values/strings.xml and values-ar/strings.xml
  (settings_mod_additions_summary, subs_window_custom,
  subs_window_custom_title, subs_window_custom_hint,
  subs_open_mod_settings; settings_group_subscriptions was English-only
  and got its Arabic translation "الاشتراكات"). Note: values-ar is
  still missing Arabic for several older mod.1 strings
  (settings_subs_sections / window / window_days / watched /
  refresh_on_open) — pre-existing, they fall back to English.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.4 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.6 — 2026-11-30 (updater mismatch fix; Ahmad chose "fix now alone")
- One-line fix only: AboutActivity.kt CURRENT_MOD 4 → 6. The mod.4
  batch's release came out as v4.0.0-mod.5 (the workflow's tagging
  skips 4), while the pushed code had CURRENT_MOD = 4, so mod.5's
  in-app updater (up-to-date only if latestMod <= CURRENT_MOD) wrongly
  reported an update available on mod.5 itself. A bump to 5 would NOT
  have fixed it: the next tag is mod.6 (max existing 5 + 1), and
  6 <= 5 is still false. CURRENT_MOD must be 6 so the updater
  correctly reports up-to-date on mod.6.
- No other files changed. NOT compiled and NOT tested on device —
  needs a GitHub Actions build from the pushed source files
  (build-from-source workflow). Next push is v4.0.0-mod.6 on
  ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.7 — 2026-11-30 (Ahmad said "لا ابدا"; 2 items)

Implemented in one batch; 1 file changed (SubscriptionsScreen.kt only —
no ViewModel, preference-key or strings changes). Staged in repo-push/
(manifest still 15 entries — no new files); next push tags v4.0.0-mod.7
on ahmaddergham17-pixel/litube-mod. CURRENT_MOD was bumped 6 → 7 by
the push agent for the mod.7 release, so the updater correctly
reports up-to-date on mod.7.

1. Hidden channels vanish completely from the Subscriptions feed.
   A channel is fully hidden when all three of its sections (Videos /
   Shorts / Playlists) are hidden — via the Settings checklist or the
   feed's Hide buttons. Such a channel now appears nowhere in the feed:
   no avatar in the top channel strip (ChannelAvatarStrip filters the
   directory by the fully-hidden set), and no channel header or section
   rows below — the sectioned grid builds its combined feed from
   visibleItems, which now excludes fully hidden channels' videos, and
   the selected-channel branch adds no rows at all for a fully hidden
   channel (not even its section headers with Show buttons). Partially
   hidden channels (only some sections hidden) are untouched: their
   visible sections still show, with Hide/Show per section as before.
   The Settings checklist remains the place to unhide a fully hidden
   channel. Hide/unhide persistence is unchanged. The Channels overlay
   is untouched (it is the subscribed-channel directory, not the feed;
   its Hidden channels group still lists hidden channels with a Show
   button). Implementation: one new helper
   computeFullyHiddenChannelIds(hiddenSections) — a channel counts once
   all three "channelId/section" entries are recorded — computed once
   in SubscriptionsScreen and passed to the strip and the feed; the
   strip-scroll effects now index into the filtered channel list so a
   hidden channel cannot point the strip scroll past its end.
   Evidence: Ahmad's 08:41 screenshot — hidden channels still showed
   avatars on top and section rows with "Show" buttons below.
2. Manual "Load more" button at the bottom of the feed. mod.4 removed
   the auto load-on-scroll, and pull-to-refresh only re-fetches page 1,
   so older videos became unreachable (evidence: Ahmad's 08:44
   screenshot — AJ+ channel, "All" window, only 10–12-day-old videos
   visible, nothing below). Fix: AppendFooter now shows a "Load more"
   pill button whenever the server still has another page
   (nextKey != null) and the loaded feed is not empty. One tap fetches
   one page via the existing manual LoadNext action — no auto-loading
   on scroll (the mod.4 data saving is kept; the initial load is still
   automatic). It respects the active window, section filter, search
   text and hidden sections, because those all filter the loaded items.
   While fetching it shows the loading spinner (append == Loading);
   on failure it shows the retry row (as before); once the last page is
   loaded (nextKey == null) the button disappears. It is not shown for
   a truly empty feed — the empty state already offers Load more there
   after the automatic empty-page continuations. The two grid layouts
   (flat + sectioned) now use the shared AppendFooter instead of their
   duplicated inline footers, so all three layouts (grid, list, large
   cards) behave the same. Reuses the existing R.string.load_more
   ("Load more" / "تحميل المزيد") — no new strings.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.7 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.8 — 2026-11-30 (Ahmad said "تمام يلا ابدا شغل"; 3 items)

Implemented in one batch; 15 files changed (13 Kotlin + 2 strings) + 1 new
file (DownloadGrouping.kt). Staged in repo-push/ (manifest now 23 entries —
8 new downloader files); next push tags v4.0.0-mod.8 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD is still 7 — the push agent
bumps it to 8 for the mod.8 release, so the updater correctly reports
up-to-date on mod.8.

1. "Load all" button at the TOP of the Subscriptions screen. A pill
   button styled like the existing "Load more" (PillButton), sitting in
   the fixed header area right under the search row (above the window
   row), so it is always visible without scrolling. One tap loads every
   remaining page of the current view — the whole selected window at
   once — instead of tapping Load more page by page at the bottom. It
   only DISPLAYS videos in the feed; it never downloads anything.
   Manual tap only (no auto-loading). While a chain is running it shows
   the loading spinner; once the last page is loaded (nextKey == null)
   it disappears; while a single page is loading it hides (the footer
   spinner shows that load). It respects the active window, section
   filter, search text and hidden channels, because those all filter
   the loaded items. Own toggle in Mod additions → Subscriptions
   ("Load all button", SUBS_LOAD_ALL_ENABLED, default on). New string
   subs_load_all ("Load all" / "تحميل الكل"). Implementation: new
   action LoadAll + UiState loadAllEnabled/loadAllActive; the
   ViewModel's page fetch is now an awaitable suspend step
   loadNextPage() (the old loadNext body, unchanged) shared by a
   manual LoadNext tap, the automatic empty-page continuations (which
   now run inline in the caller's job instead of launching their own,
   so a refresh or view change cancels them with the load) and the
   Load-all chain, which loops it until nextKey == null. The chain
   stops on the first failed page (footer offers retry), on an empty
   feed past the empty-page bound (empty state offers Load more), and
   when the view changes (generation moves on; refresh() also resets
   loadAllActive and cancels the chain). A LoadNext tap is ignored
   while a chain runs, so the same page is never fetched twice.
2. Downloads screen grouping. Downloaded videos are organised into
   groups in the Downloads list (flat list still available via toggle):
   a. Downloaded playlists: each playlist downloaded as a whole gets
      its own group row (folder/queue icon, playlist name, count);
      tapping it opens the existing batch detail pane with all its
      videos.
   b. Videos from one channel: grouped under the channel as an outer
      header (initial-letter avatar circle, channel name, video count);
      tapping it expands/collapses to show that channel's videos.
      Channels start expanded.
   c. Inside a channel, sub-groups in this order: (i) playlist groups
      first (exact — from download batches whose source is PLAYLIST,
      matched by playlist NAME; two batches with the same name merge);
      (ii) then series groups from the video title prefix (split on |,
      - or :, first part; only for videos not in a playlist; a prefix
      counts as a series only if it appears in 2+ videos from the same
      channel; the prefix is ignored when it equals the channel name,
      when it is 1 letter, or over 40 chars); tapping a series row
      expands it inline to show its videos (starts collapsed);
      (iii) the rest under "فيديوهات أخرى" (Other videos), always shown.
   Grouping is by channel NAME and playlist NAME — the download record
   stores the channel name as text (no channel id) and the batch name
   for playlists (no playlist id, no series field) — noted in the code.
   No database schema change; it works on already-downloaded videos.
   New data path (additive only): DownloadSession.allBatches() +
   DownloadRepository.observeBatches() (Room: observeGraph over
   dl_batch, so it refreshes live; InMemory: the stored batch map) +
   DownloadCoordinator.observeBatches() + DownloadViewModel
   .observeBatchDirectory(). Selection (long-press, select-all, bulk
   actions, delete) works the same in grouped and flat lists — the
   selection toolbar was extracted into the shared
   DownloadSelectionToolbar used by both. The filter chips (All / In
   progress / Completed) still apply: grouping is computed from the
   filtered items. History pane and batch detail pane are untouched.
3. Settings toggles: the Load-all toggle (item 1) in Mod additions →
   Subscriptions; the grouping toggle in a new Mod additions →
   Downloads group ("Group downloads", SUBS_DOWNLOADS_GROUPED_ENABLED,
   default on — grouped vs flat list).
- New strings: 9, in values/strings.xml and values-ar/strings.xml
  (subs_load_all, settings_subs_load_all (+summary),
  settings_group_downloads, settings_subs_downloads_grouped (+summary),
  subs_downloads_other_videos, subs_downloads_unknown_channel,
  subs_downloads_count).
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.8 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.9 — 2026-11-30 (Ahmad said "لا ابدا"; 3 fixes to mod.8)

Implemented in one batch; 4 files changed (2 Kotlin + 2 strings), no new
files. Staged in repo-push/ (manifest still 23 entries — no new files);
next push tags v4.0.0-mod.9 on ahmaddergham17-pixel/litube-mod.
CURRENT_MOD is still 8 — the push agent bumps it to 9 for the mod.9
release, so the updater correctly reports up-to-date on mod.9.

Evidence: Ahmad's 13:39 screenshot — the Subscriptions header area
(search row + big loading spinner + window chips + section filter,
circled green) took ~40% of the screen; "Videos (40)" for the 30-day
window. He reported: (1) the header takes too much space, (2) Load all
should show the first page and load the rest while scrolling like
YouTube, (3) the app froze badly while scrolling after Load all showed
everything in the period.

1. Compact header. The in-feed header (search row + Load-all row +
   window chips row + section filter row) is tightened: search row
   vertical padding 4→2dp, search field inner padding 8→6dp, Mod
   settings button vertical padding 10→8dp; window and section-filter
   rows vertical padding 4→2dp; Load-all button row padding 8→4dp.
   The Load-all loading state is now a slim one-line row (18dp
   CircularProgressIndicator + "Loading all… (N videos)" text, new
   string subs_loading_all) instead of the old full-width 32dp spinner
   row (~48dp). The Load-all button itself stays at the top, visible
   without scrolling. The avatar strip / top bar / chips strip are
   untouched.
2. Progressive Load-all (YouTube-like). The chain still loads the whole
   selected window eventually (loops until nextKey == null), but now
   pauses 150ms after each page (LOAD_ALL_PAGE_PAUSE_MS in the
   ViewModel companion) so the UI can paint the appended videos and
   the user can scroll them while the next page loads. The big
   blocking spinner is gone (see fix 1); the already-loaded videos
   stay visible below while the rest loads in the background. Manual
   tap only, as before; the initial load behaviour and the
   no-auto-pagination rule are unchanged.
3. Scroll freeze — DIAGNOSED cause + fix. Cause: the sectioned grid
   groups videos per channel, so an appended page inserts items in
   the middle of the entries list; every item below the insertion
   shifts down, and Modifier.animateItem() animated all of them on
   every page — while the Load-all chain hammered pages back-to-back,
   the grid was in near-constant placement animation and scrolling
   froze. (The Home feed and the flat grid append at the end, so they
   do not shift items; the freeze was specific to the sectioned grid
   + Load all.) Fix: animateItem removed from the video items in both
   subscription grids (flat + sectioned); items now appear without
   sliding. The Home feed's animateItem is untouched. Lazy
   virtualization is unchanged in all layouts (stable keys), so only
   visible items compose.
- New strings: 1, in values/strings.xml and values-ar/strings.xml
  (subs_loading_all).
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.9 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.10 — 2026-11-30 (Ahmad said "لا ابدا"; 1 fix to Load all)

Implemented in one batch; 2 files changed (SubscriptionsViewModel.kt,
SubscriptionsScreen.kt), no new files. Staged in repo-push/ (manifest
still 23 entries — no new files); next push tags v4.0.0-mod.10 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD is still 9 — the push
agent bumps it to 10 for the mod.10 release, so the updater correctly
reports up-to-date on mod.10.

Evidence: Ahmad's 14:26 screenshot — 30-day window selected, "Videos
(40)" in the feed, but the Load-all progress read "Loading all…
(523 videos)". Load all must show ONLY the videos in the selected
window period.

DIAGNOSED cause (from code inspection): loadNextPage() appends raw
server pages to feed.page.items with no window filtering — the window
is applied only at display (visibleItems filters by withinWindow).
loadAll() looped until nextKey == null, i.e. it fetched the ENTIRE
server-side feed (all pages, all time), because server pagination has
no window concept. The progress text counted content.page.items.size —
the raw loaded count (523), not the in-window count (40).

Fix:
1. Window boundary stop (ViewModel). After each fetched page,
   loadNextPage computes crossedWindowEnd: the window is finite
   (windowEnabled && windowDays > 0) and the whole fetched page holds
   no video inside the window (page.items.none { withinWindow(it,
   windowDays) }). The server feed is newest-first, so once a whole
   page is past the window, every later page is older still. The
   success return is now `nextKey != null && !crossedWindowEnd`, so
   the Load-all chain stops at the boundary (a 30-day window loads
   its ~40 videos plus at most one straddling page, not 523).
   Unknown-age items count as in-window (withinWindow keeps them),
   so a page of only unknown-age items never stops the chain. "All"
   (days <= 0) or window off keeps loading everything, as before.
   continuePastEmptyPage now returns Boolean (whether the caller
   should keep loading) so a boundary crossed during an automatic
   empty-page continuation is reported too instead of being ignored.
   Manual Load more is untouched (it ignores the return value, as
   before); the initial load is untouched (it only continues past
   empty pages, which have no boundary signal).
2. Progress count (Screen). "Loading all… (N videos)" now counts
   windowFilteredCount — content.page.items filtered by the window
   only — instead of the raw loaded count. In Ahmad's case it reads
   40, not 523.
Kept from mod.9: progressive loading (150ms pause between pages),
compact header, manual tap only, no auto-pagination on open.
Note: after the chain stops at the boundary, nextKey is still
non-null, so the Load-all button stays visible (same as before when
the server has more pages); tapping it again just re-checks the
boundary and stops. Not changed — out of scope for this fix.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.10 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.11 — 2026-11-30 (Ahmad said "لا ابدا"; 1 item: reorganise the Subscriptions header)

Implemented in one batch; 1 file changed (SubscriptionsScreen.kt), no
new files, no new strings. Staged in repo-push/ (manifest still 23
entries — no new files); next push tags v4.0.0-mod.11 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD is still 10 — the push
agent bumps it to 11 for the mod.11 release, so the updater correctly
reports up-to-date on mod.11.

Evidence: Ahmad's 15:37 screenshot — the Load-all window fix works
("المشكله اتحلت"), but the header is still too big: search row, Load
all button on its own row, window chips row, section filter row (green
circle). mod.9's padding tightening was not enough. He asked to
redistribute it differently so it takes much less space.

Redesign (SubscriptionsFeed header, 4 rows → 2 rows, ~148dp → ~72dp):
1. Row 1 — toolbar: the search box (weight 1f) plus the Load-all
   button inline next to it. While a chain runs, the button's slot
   becomes the slim progress indicator (18dp spinner + "Loading all…
   (N videos)", maxLines 1 with ellipsis, mod.9/mod.10 behaviour kept:
   in-window count only, progressive loading, window-boundary stop).
   The button stays visible at the top without scrolling, exactly as
   Ahmad asked for it; it disappears once the last page is loaded
   (nextKey == null) and hides while a single page loads (footer
   spinner shows that load), as before. Toggle off → search takes the
   whole row.
2. Row 2 — one horizontally scrollable filter bar: the Mod settings
   pill up front (always visible, no scrolling needed to reach it),
   then the window chips (All / 3d / 7d / 14d / 30d / Custom), then
   the section filter (All / Videos / Shorts / Playlists), separated
   by thin vertical dividers. Both chip groups keep their ModPillRow
   items and all three pill designs unchanged; the Custom window
   dialog still opens from the Custom chip. The "Last N days" label
   is gone — the selected window chip already shows it.
3. Refactor: SubscriptionsSearchRow (search + Mod settings button)
   became SubscriptionsSearchField (search only, takes a modifier);
   the Mod settings pill is now its own ModSettingsPill composable;
   new FilterDivider composable. Test tags kept:
   subscriptions-search-input, subscriptions-mod-settings,
   subscriptions-load-all, subscriptions-load-all-loading,
   subscriptions-section-filter. Top bar, avatar strip, chips strip
   behaviour, all toggles, window, filters, hidden channels,
   progressive loading and the window-boundary stop are untouched.
   No new strings; no ViewModel, preference-key or strings changes.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.11 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.12 — 2026-11-30 (Ahmad said "لا ابدا"; 2 items: full Arabic + remove useless things)

Implemented in one batch; 15 files changed (10 new to the overlay),
1 new string (settings_group_language). Staged in repo-push/
(manifest now 33 entries — 10 new files); next push tags
v4.0.0-mod.12 on ahmaddergham17-pixel/litube-mod. CURRENT_MOD is
still 11 — the push agent bumps it to 12 for the mod.12 release, so
the updater correctly reports up-to-date on mod.12.

1. Full Arabic + language option (item 1):
- On first launch after this update, the whole app UI is Arabic,
  regardless of the phone's system language: App.onCreate() seeds
  "ar" through the stock AppLocale path (per-app locale on API 33+)
  ONLY when no language choice was ever stored — an explicit choice
  (Arabic, English, or System default in General settings) is never
  overridden. AppLocale.hasLanguage() (new) checks
  PreferenceStore.contains("preferences:app_language").
- New "Language" group at the top of the Mod additions page
  (Settings → Mod additions): one row, "العربية / English",
  opening a two-option dialog; writes through the same AppLocale
  path and recreates the activity, so the ENTIRE UI switches
  (menus, settings, buttons, dialogs, toasts). The full language
  list (System default + all languages) stays in General settings.
- The 7 ComponentActivity screens that don't extend NativeActivity
  (Downloads, Download sheet, About, Shorts, Gallery, traffic
  verification, chat web sign-in) now wrap their base context with
  AppLocale.wrap() in attachBaseContext, so they follow the chosen
  language below API 33 too (no-op on API 33+). NativeActivity
  already did this for Home/Watch/Settings; the two pure router
  activities (ContentLink, DownloadAction trampoline) show no UI
  and were left alone. No superclass changes.
- String coverage: the base app's Arabic was already complete —
  the only gaps were 10 mod strings (subs_sections, subs_window,
  subs_window_days, subs_watched, subs_refresh_on_open + summaries),
  now translated in values-ar/strings.xml. values/ and values-ar/
  are now both 782 strings with zero gaps in either direction.
  New string: settings_group_language ("Language" / "اللغة").

2. Removed useless things (item 2, program itself — conservative):
- About → "Save logs" removed: it did exactly what "Export logs"
  does (same AppLog.export() ZIP), only via a save-picker instead
  of the share sheet (which can already save to Files). Removed
  the AboutScreen row + onSave param, the AboutActivity save
  launcher / pendingArchive state / onSave handler, and the 4
  about_save_* strings from values/ and values-ar/. "Export logs",
  "Clear cache", "Source code", "Check for mod updates" all stay.
- Advanced → "Downloads" row removed: a redundant shortcut —
  Downloads is already one tap away on the You tab. Removed the
  AdvancedScreen row + onOpenDownloads param and the
  AdvancedActivity argument + DownloadUi import. The Downloads
  screen itself is untouched.
- Kept deliberately: everything Ahmad uses (Subscriptions,
  downloads, search, playback, settings, mod additions) and the
  rest of the audited surface (cast, SponsorBlock, DeArrow,
  gestures, voice search, Explore, Posts, Gallery, feedback flows,
  mini player, "Show likes", "Use original title").
- NOT compiled and NOT tested on device — needs a GitHub Actions
  build from the pushed source files (build-from-source workflow).
  Next push is v4.0.0-mod.12 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-11-30 ~17:08 EET — mod.12 build failed on 360 ExtraTranslation errors
- The mod.12 push (commit 69211ade, CURRENT_MOD already 12) failed
  at lintVitalRelease: 360 ExtraTranslation errors. The mod.12 batch
  removed the 4 "Save logs" strings (about_save_logs, about_save_done,
  about_save_failed, about_save_cancelled) from values/ and values-ar/,
  but their translations remained in 90 other locale files
  (values-es/, values-fr/, values-pt/, values-ru/, values-b+*/, …) —
  Android Lint treats a translated string with no default-locale
  counterpart as fatal in release builds.
- Fix: removed all 4 strings from all 90 locale
  res/values-*/strings.xml files in source (values/ and values-ar/
  were already clean). Verified: 0 occurrences of about_save_ in any
  res file or Kotlin file afterwards; all 90 edited XML files parse
  as well-formed. Each fixed locale file is staged IN FULL (the
  workflow overlays litube-mod/app/. on a clean upstream checkout,
  so a partial file would leave the orphaned translations in place).
- Staging: manifest now 123 entries (33 + 90 locale files); ZIP
  rebuilt (litube-mod-changed-files.zip = overlay.zip, 1,362,362
  bytes, 244 entries: 123 files + 121 dirs), verified to contain all
  91 staged locale strings.xml files and no about_save_ in any XML.
- CURRENT_MOD stays 12; next tag is still v4.0.0-mod.12 — the push
  step re-pushes the same commit line (no sync-record entry yet for
  this fix; the push step appends it after pushing).

## v4.0.0-mod.13 — 2026-11-30 (Ahmad said "لا"; 1 item: keep only Arabic and English)

Implemented in one batch; 4 files changed (2 new to the overlay), no new
strings. Staged in repo-push/ (manifest now 125 entries —
build.gradle.kts and locales_config.xml are new); next push tags
v4.0.0-mod.13 on ahmaddergham17-pixel/litube-mod. CURRENT_MOD is
still 12 — the push agent bumps it to 13 for the mod.13 release, so
the updater correctly reports up-to-date on mod.13.

Evidence: Ahmad asked (18:23 EET) "امسح كل اللغات ما عدا العربى
والانجليزى" — delete all languages except Arabic and English.

Mechanism (the project's own locale control, not resConfigs): the
app/build.gradle.kts androidResources localeFilters set — the AGP
mechanism that decides which locale resources are packaged into the
APK — is now setOf("en", "ar"). All other locale resources are
stripped from the APK at build time. Three places kept aligned (the
file's own comment says so):
1. localeFilters in build.gradle.kts: "en", "ar" only.
2. AppLocale.OPTIONS (General settings language list): System default,
   English, العربية only.
3. res/xml/locales_config.xml (manifest localeConfig — the system
   per-app language picker on API 33+): en + ar only.
The Mod additions Language row (mod.12) already offered only العربية /
English and is unchanged except a stale comment (it said the full list
stays in General settings). App.kt still seeds "ar" on first launch.

The 90 locale files staged in the mod.12 overlay are kept as-is:
they are clean of about_save_* (0 occurrences in all of res/), and
the mod.12 rebuild proved lintVitalRelease passes with them present.
Removing them from the overlay would reintroduce the upstream files
with the orphaned about_save_* strings and fail lint again.
localeFilters only affects packaging, not lint's input, so lint is
unaffected.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.13 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.14 — 2026-11-30 (Ahmad said "لا"; 2 items: version naming + translate Subscriptions chips)

Implemented in one batch; 5 files changed (3 Kotlin + 2 strings), no new
files. Staged in repo-push/ (manifest still 125 entries — no new files);
next push tags v4.0.0-mod.14 on ahmaddergham17-pixel/litube-mod.
CURRENT_MOD is still 13 — the push agent bumps it to 14 for the mod.14
release, so the updater correctly reports up-to-date on mod.14.

1. Version naming (item 1): About showed only the base version
   "4.0.0", so Ahmad could not tell which mod he was running from
   inside the app. AboutActivity now passes
   "$versionName-mod.$CURRENT_MOD" to AboutScreen (e.g. "4.0.0-mod.14"
   after the push bump), derived from CURRENT_MOD so it stays correct
   automatically on future bumps. The base version is kept — the mod
   number is appended to it. AboutScreen itself is unchanged; the only
   other versionName uses (AppLog diagnostics, JavascriptRuntime) are
   not UI and were left alone.
2. Translate the Subscriptions filter chips (item 2): the window chips
   (All / 3d / 7d / 14d / 30d / Custom) and the section filter chips
   (All / Videos / Shorts / Playlists) in the Subscriptions header
   were hardcoded English labels, so they stayed English when the app
   language is Arabic (evidence: Ahmad's 19:52 screenshot — All/30d/
   14d/7d/3d in English while the rest of the UI is Arabic; only
   "مخصص" was Arabic, because the Custom chip already used a string
   resource). Now: "All" uses new string subs_window_all ("All" /
   "الكل"); the section names use a new labelRes on the SubsSection
   enum (subs_section_videos / shorts / playlists — "Videos" /
   "فيديوهات", "Shorts" / "شورتس", "Playlists" / "قوائم التشغيل").
   The day chips keep "${days}d" (digits + unit, same in both
   languages). New strings: 4, in values/strings.xml and
   values-ar/strings.xml (both now 786 strings, zero gaps); no other
   locale files touched, so the mod.12 ExtraTranslation lesson is
   not re-triggered (new strings in the default locale exist in
   values-ar/ too; nothing was removed). Out of scope, noted: the
   section headers in the feed ("Videos (40)") and the hidden-channels
   list still use the enum's English label — only the header chips
   were in Ahmad's screenshot.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.14 on ahmaddergham17-pixel/litube-mod.

## v4.0.0-mod.15 — 2026-11-30 (Ahmad said "لا"; 1 item: translate EVERYTHING to Arabic)

Implemented in one batch; 6 files changed (4 Kotlin + 2 strings) + 2
plurals files new to the overlay. Staged in repo-push/ (manifest now
127 entries — res/values/plurals.xml and res/values-ar/plurals.xml are
new); next push tags v4.0.0-mod.15 on ahmaddergham17-pixel/litube-mod.
CURRENT_MOD is still 14 — the push agent bumps it to 15 for the mod.15
release, so the updater correctly reports up-to-date on mod.15.

Evidence: Ahmad's rule — "anything in English must translate to
Arabic when I choose Arabic — anything." Audit of all mod-added UI
surfaces found the remaining hardcoded English labels (the base app's
strings were already complete: values/ and values-ar/ both 786, zero
gaps). Fixed, all via string resources so they follow the language:

1. Feed section headers ("Videos (40)"): now
   stringResource(section.labelRes) + count. The SubsSection enum's
   English `label` field is removed entirely (its only uses were the
   header and the hidden-channels list below).
2. Hidden-channels list (Channels overlay): the "Hidden: Videos,
   Shorts" line now joins stringResource(labelRes) per section, and
   its Show button uses R.string.subs_show.
3. Per-section Hide/Show buttons in the feed: new subs_hide ("Hide" /
   "إخفاء"); Show reuses subs_show.
4. "Watched" badges + lines on video cards (4 sites): new
   subs_watched_badge ("Watched" / "تمت مشاهدته").
5. Playlist notes in the sectioned grid ("Loading playlists…",
   "Couldn't load playlists.", "No playlists from this channel.",
   "Select this channel to see its playlists."): SubsGridEntry.Note
   now holds a @StringRes resId instead of raw text (the entries list
   is built inside remember(), which cannot call stringResource, so
   the note is resolved at render time). New strings
   subs_playlists_loading / load_failed / empty / select_channel.
6. Toasts from the ViewModel ("Marked as watched / unwatched",
   "Channel shown", "No unwatched videos"): now
   AppNotice.LocalizedMessage with new subs_notice_* strings (the
   stock resource-based notice type, already used by Playlist and
   LiveChat ViewModels — the host renders it via getString). Two
   stock-path toasts in the same file got the same treatment
   ("Verification finished. Retrying…", "Removed from
   recommendations").
7. Settings → Window length row + dialog ("All time" / "7 days"):
   new subs_window_all_time ("All time" / "كل الفترات") and a
   subs_window_days plural (values/plurals.xml + values-ar/plurals.xml,
   one/two/few/many/other — "7 أيام", "14 يومًا", "1 day").
8. General settings → Language row + dialog: "System default" was
   hardcoded English from AppLocale.OPTIONS — both now resolve the
   empty tag via R.string.settings_language_system ("System default" /
   "الإعداد التلقائي للنظام"). "English" / "العربية" stay as-is
   (a language's name is shown in its own language).
- New strings: 13, in values/strings.xml and values-ar/strings.xml
  (both now 799 strings, zero gaps); new plurals: 1 in each
  plurals.xml. No other locale files touched, so the mod.12
  ExtraTranslation lesson is not re-triggered (nothing was removed).
- Deliberately NOT changed: the Downloads grouping labels (already
  string resources), the chips strip (labelResource), Load all /
  Load more / retry / empty states (already resources), the "Couldn't
  update recommendations. Try again." failure toast (goes through the
  stock diagnostics helper, which takes a plain String — error path
  only), the updater's error() messages (exceptions, not UI), and
  subs_downloads_count ("%1$d فيديو" — already Arabic, only its
  grammar is imperfect).
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.15 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-11-30 ~20:31 EET — mod.15 build failure (run 46484201233)
- Run 46484201233 (head dbd028a2) FAILED at :app:compileReleaseKotlin
  after ~3 min with exactly one compiler error:
  `SubscriptionsScreen.kt:1094:55 @Composable invocations can only happen
  from the context of a @Composable function`.
- Cause: the hidden-channels list joined the per-section labels with
  `.joinToString(", ") { stringResource(it.labelRes) }`. The enclosing
  `listItems` (Lazy `items`) lambda IS a @Composable context — the
  neighbouring stringResource calls on lines 1103/1105 compiled fine —
  but `joinToString`'s transform parameter is a NULLABLE function type
  (`((T) -> CharSequence)?`), so the Compose compiler does not treat
  its lambda as a composable context. (The `map`/`mapIndexed` lambdas
  in SettingsScreen.kt compile fine — their transform parameters are
  non-nullable, so the inline lambda is inlined into the composable
  context; that is the difference.)
- Fix (SubscriptionsScreen.kt only): resolve the three section labels
  as plain statements in the composable body first (videosLabel /
  shortsLabel / playlistsLabel via stringResource), then join the plain
  strings with `.joinToString(", ") { it.second }` — no @Composable
  call sits inside any lambda now. Same rendered text, same order
  (Videos, Shorts, Playlists), same language following.
- Audit: this was the ONLY `joinToString` + `stringResource` site in
  all staged Kotlin files; no stringResource sits inside any
  `remember`/`derivedStateOf`/`LaunchedEffect` block in the mod files
  (the entries `remember { buildList {} }` holds resId only, per the
  mod.15 design); SubscriptionsViewModel.kt has no stringResource at
  all (LocalizedMessage). Brace/paren/bracket balance 0/0/0.
- Re-staged (manifest still 127 entries — no new files); next tag is
  still v4.0.0-mod.15, CURRENT_MOD is already 15 — the push step must
  NOT bump it again.

## v4.0.0-mod.16 — 2026-11-30 (Ahmad picked 9 from 20 suggestions; "خلاص كده ابدا")

Implemented in one batch; 14 files changed (10 Kotlin + 4 resources), 2 new
to staging (DesignTokens.kt, YoutubeThumbnail.kt — manifest now 129 entries).
Staged in repo-push/; next push tags v4.0.0-mod.16 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD is still 15 — the push agent
bumps it to 16 for the mod.16 release, so the updater correctly reports
up-to-date on mod.16.

1. New-video count badge — ALREADY THERE from mod.3 (verified, not
   re-implemented): a number badge on each channel's avatar = unwatched
   videos in the loaded feed for that channel (window-filtered, hidden
   sections excluded); the old dot still shows when the server flags new
   activity but no unwatched item is loaded. Counts cover loaded items
   only — Load all loads the whole window, so the badge grows with it.
2. Reorder channels manually — long-press a channel avatar in the strip
   and drag it left/right; it follows the finger (slightly enlarged) and
   lands at the drop position on release. The order persists
   (ExtensionManager.subsChannelOrder, seeded from the strip as shown on
   the first move; new subscriptions go last in server order; fully
   hidden channels have no strip row and are excluded). Own toggle in
   Mod additions → Subscriptions ("Reorder channels",
   SUBS_CHANNEL_REORDER_ENABLED, default on). Implemented with
   detectDragGesturesAfterLongPress + LazyListState.layoutInfo (no
   drag-reorder API exists in Compose Foundation 1.9.0 — verified
   against the foundation sources jar: no detectReorder anywhere).
3. Auto-download for selected channels — master toggle in Mod additions
   → Subscriptions ("Auto-download new videos",
   SUBS_AUTO_DOWNLOAD_ENABLED, default off) + network choice row
   ("Auto-download network": Wi-Fi only (default) / Any network,
   SUBS_AUTO_DOWNLOAD_NETWORK). Per-channel opt-in from the Channels
   overlay ("All" in the strip): a download icon on each channel row
   (blue = auto-download on for that channel). After a feed load, new
   unwatched in-window videos of opted-in channels are enqueued (max 20
   per run) through the download engine with the user's default download
   config — enqueueing only records the task; the engine resolves the
   streams and applies the download settings (quality, Wi-Fi-only) when
   the worker runs. Skips live videos, watched videos, videos already
   downloaded/queued, and videos already tried (AutoDownloadStore,
   SharedPreferences "subs_auto_download", capped at 500 — so a video
   Ahmad deleted is not queued again). One notice when videos are
   queued ("Auto-downloaded N new videos"). Runs on feed refreshes
   (including the refresh-on-open); nothing runs in the background.
4. Watch Later list — long-press any video to open a sheet: "Save to
   Watch Later" (the stock save, same as the three-dot menu), "View
   thumbnail", "Mark as watched / unwatched". The list itself is the
   stock Watch Later playlist, opened from the top of the Channels
   overlay ("Watch Later" row, clock icon) — account list ("WL") when
   signed in, on-device list ("local:watch-later") otherwise. Long-press
   on a video now opens this sheet instead of toggling watched directly
   (that action is the sheet's third row).
5. Watch-progress bar on thumbnails — the same red bar as the Home feed,
   on every Subscriptions thumbnail (grid, list and large cards). The
   fraction comes from the same resume cache the player writes
   (JsonCache, PlaybackProgress.cacheKey with the current account owner)
   — so the bar shows exactly what the player would resume from, and
   opening the video again DOES resume from where he stopped (stock
   REMEMBER_LAST_POSITION behaviour, unchanged). Positions are stored
   per video with the stock 3-day TTL. Own toggle in Mod additions →
   Subscriptions ("Watch progress bar", SUBS_PROGRESS_ENABLED,
   default on).
6. Downloads work fully offline — investigated: the Downloads list, the
   batch pane, opening (external viewer on the local file URI), share
   and delete are all local already. The only network dependency was
   thumbnails: YoutubeThumbnail kept them in a 24 MB memory-only cache,
   so after an app restart every thumbnail needed the network again and
   Downloads showed blank images offline. Fix: a bounded on-disk
   thumbnail cache (64 MB, oldest first out, under cacheDir/yt-thumbs)
   in YoutubeThumbnail.kt — downloaded bytes are stored on disk and
   decoded on read, so a thumbnail seen once online renders offline
   afterwards. No download behaviour changed.
7. Enlarge thumbnail — long-press a video → "View thumbnail" in the
   sheet → a dialog shows the artwork big with the title and channel;
   tap anywhere (or Back) to close.
8. Font size — Mod additions → Appearance → "Font size": Small (85%),
   Default (100%), Large (115%), Extra large (130%), stored as
   APP_FONT_SCALE. AppTheme re-reads it on every resume and provides a
   scaled LocalDensity, so all app text (sp) scales; Settings recreates
   itself so the new size shows at once.
9. Unwatched-videos reminder — a count line under the filter bar
   ("N videos not watched yet" / Arabic plural) for the current window
   (window-filtered, hidden sections excluded, before the section
   filter and search text); hidden while the count is zero. Own toggle
   in Mod additions → Subscriptions ("Unwatched count",
   SUBS_UNWATCHED_COUNT_ENABLED, default on).
- New strings: 25, in values/strings.xml and values-ar/strings.xml
  (both now 824), + 1 plural (subs_unwatched_count) in each plurals.xml.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.16 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-11-30 ~21:58 EET — mod.16 build failure (run 46492246056)
- Run 46492246056 (head 4cf07a8f) FAILED at :app:compileReleaseKotlin
  after ~86 s with exactly 3 errors, all in SubscriptionsScreen.kt:
  - 323:26 Unresolved reference 'pointerInput'.
  - 325:29 detectDragGesturesAfterLongPress "can only be called from a
    coroutine or another suspend function" + receiver type mismatch
    (both cascading from the first error).
- Cause: the mod.16 drag-reorder code (item 2) uses
  Modifier.pointerInput(...) but the file imported
  detectDragGesturesAfterLongPress without importing pointerInput
  itself (androidx.compose.ui.input.pointer.pointerInput). Without the
  import the trailing lambda had no PointerInputScope receiver, so the
  suspend gesture call could not resolve either.
- Fix (SubscriptionsScreen.kt only, one line): added
  `import androidx.compose.ui.input.pointer.pointerInput`
  (alphabetical, after the nestedscroll imports). No other change —
  the gesture code itself was correct. LESSON: an identifier sweep
  must include Modifier extension functions (pointerInput) — the
  earlier inspection checked named references and missed this one.
- The build log was finally readable: the artifact download approval
  was granted this time (Ahmad said "ابعتها تانى" and approved the
  card). The fetcher now lives durably at
  ~/workspace/litube-mod/fetch_build_log.py (it was /tmp, wiped by
  restarts) and the log at build-log-mod16.txt (build.log extracted
  from build-log-mod16.zip). LESSON: the log artifact download needs
  an egress approval that times out when Ahmad is not watching — ask
  him to approve it while he is present, and keep the fetcher in
  ~/workspace, not /tmp.
- Re-staged (manifest still 129 entries — no new files); next tag is
  still v4.0.0-mod.16, CURRENT_MOD is already 16 — the push step must
  NOT bump it again.

## v4.0.0-mod.17 — 2026-12-01 (Ahmad said "لا ابدا"; 3 items: channel groups + nightly auto-download + backup of mod Subscriptions state)

Implemented in one batch; 16 files changed (12 Kotlin + 4 resources), 1 new
to staging (NightlyAutoDownload.kt — manifest now 130 entries). Staged in
repo-push/; next push tags v4.0.0-mod.17 on ahmaddergham17-pixel/litube-mod.
CURRENT_MOD bumped 16 → 17 in source by this batch (AboutActivity.kt), so
the updater correctly reports up-to-date on mod.17.

1. Channel groups. User-defined named groups (e.g. أخبار، تقنية) for
   subscribed channels, stored in ExtensionManager (subs_channel_groups,
   one name per line, max 20 groups of 40 chars; subs_group_of_<id> per
   channel, blank = no group; rename re-points assignments, delete only
   ungroups its channels). A group switcher sits under the filter bar in
   the Subscriptions feed ("All groups" + one chip per group, same
   ModPillRow designs): it filters the feed, the avatar strip and the
   unwatched count to that group; "All groups" shows everything,
   including ungrouped channels. Assignment happens in Settings → Mod
   additions → Channels: each checklist row has a group chip ("No group"
   when unassigned) opening a picker, and a "Manage groups" row (count
   shown) opens a dialog to create / rename / delete groups. The Channels
   overlay shows each channel's group under its name (read-only).
   Selection is session-only; opening a channel from outside its group
   (e.g. from the overlay) clears the group filter instead of showing an
   empty feed, and a selected group that was deleted/renamed in Settings
   falls back to All on the next refresh. Drag reorder still works with
   a group active: the drop index counts visible rows and is translated
   into a position in the full stored order, so other groups' channels
   keep their places. Toggle SUBS_GROUPS_ENABLED, default on, in Mod
   additions → Subscriptions.
2. Nightly auto-download. New CoroutineWorker NightlyAutoDownloadWorker
   (+ NightlyAutoDownloadScheduler) in subscriptions/additions. The app
   already depended on androidx.work (work-runtime-ktx, used by the
   download engine), so no Gradle change. Scheduled as unique periodic
   work (24h, first run next 03:00 local, then every 24h) with
   Constraints Wi-Fi only (UNMETERED) + charging; the toggle applies the
   schedule at once (SettingsActivity onToggle) and App.onCreate
   re-applies it from the stored toggle (idempotent UPDATE policy).
   The worker reuses the mod.16 foreground rules exactly: the opted-in
   channels (subs_auto_download_channels), the same fetch path the
   Subscriptions ViewModel uses (ContentRepositories.subscriptions
   .channelSubscriptions per channel, up to 3 pages per channel, with the
   mod.10 window-boundary stop), the same skip rules (live, watched via
   WatchedStore, already downloaded/queued via DownloadRepository, already
   tried via AutoDownloadStore) and the same cap (20 per run); enqueueing
   goes through DownloadCoordinator with the user's default config, so
   the engine resolves streams and applies download settings when its own
   worker runs. Only successfully queued videos are marked attempted
   (foreground mod.16 marks all fresh ones — a failed nightly enqueue is
   retried the next night instead). A failed channel read is skipped, not
   retried; the worker does nothing when signed out, when the master
   auto-download toggle is off, or when no channel opted in. Registered
   in KoinDownloadWorkerFactory (App is the WorkManager
   Configuration.Provider; the WorkManagerInitializer is removed in the
   manifest, so no manifest entry was needed). Toggle
   SUBS_NIGHTLY_DOWNLOAD_ENABLED, default off, in Mod additions →
   Subscriptions (new background behaviour defaults off).
3. Backup of mod Subscriptions state. SettingsBackupData gains an
   optional `subscriptions` section (SubsBackupData): channelOrder,
   autoDownloadChannels, hiddenSections (channel id → hidden section
   keys, derived from the persisted flags, not just the id set, so
   flags hidden in mod.1 before the set existed are covered),
   hiddenChannelNames, channelGroups, channelGroupOf. Exported in every
   backup (the backup screen has no scope/toggle — just Export/Import).
   Import goes through ExtensionManager.importSubsState (merge semantics
   like importPreferences: only what the backup carries is written; one
   version bump + one notification). Parse validates the section's shape
   (sizes, string lengths, section names restricted to
   videos/shorts/playlists); a stale group name in channelGroupOf is
   skipped on import. Old backups without the section still import fine
   (nullable field, schema version stays 1).
- New strings: 15, in values/strings.xml and values-ar/strings.xml
  (both now 839, zero gaps); new plural subs_group_count in each
  plurals.xml.
- First build FAILED fast (~3 min, run 46720904171) at
  compileReleaseKotlin: ExtensionManager.kt:285 — Return type mismatch
  (expected List<String>, got Sequence<String>; missing .toList() in the
  new subsChannelGroups() chain). One-line fix, CURRENT_MOD stayed 17;
  fix commit 5b2809ccc4423eaef6465babc352030ea357ef24, rebuild run
  46721837918 SUCCEEDED (~8 min): release v4.0.0-mod.17, APK 6,387,779
  bytes.

## v4.0.0-mod.18 — 2026-12-02 (Ahmad said "لا ابدا"; 8 items)

Implemented in one batch; 13 files staged (9 Kotlin changed + 1 new
Kotlin file + 2 strings + BUILD_NOTES.md), 1 new to staging
(SubsMod18.kt — manifest now 134 entries). Staged in
repo-push/; next push tags v4.0.0-mod.18 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD bumped 17 → 18 in source
by this batch (AboutActivity.kt), so the updater correctly reports
up-to-date on mod.18.

1. Mark as watched, three modes (reuses the mod.3 WatchedStore /
   "subs_watched" / ToggleWatched). One "Mark watched" pill in the
   Subscriptions filter bar (toggle SUBS_MARK_WATCHED_ENABLED, default
   on) opens a sheet with three choices:
   (a) "Mark all visible as watched" — marks exactly the videos the
       feed currently shows (same filters as the feed: window, section
       filter, search text, hidden sections, snoozed channels).
   (b) Multi-select — "Select videos…" enters selection mode from the
       sheet (a toolbar button was NOT used, to leave the header
       alone): taps select videos instead of opening them (selected
       cards get a link-coloured border; the count bar offers "Mark as
       watched" / Cancel), long-press STILL opens the mod.16 Watch
       Later sheet, so existing behaviour is untouched. Marking leaves
       selection mode. Works in all 3 feed layouts + the flat grid.
   (c) Date range — a dialog with two DD/MM/YYYY fields (start/end,
       inclusive); marks videos whose publication date (ISO `age`, or
       the "N days ago" metadata via publishedDaysAgo) falls inside.
       A video with unknown age is never marked. Confirm stays
       disabled until both dates are valid and start <= end.
   All three write the same WatchedStore, so badges, hide-watched and
   the unwatched count follow at once; a notice reports how many were
   marked (or "No videos in that date range").
2. Snooze a channel — Clock icon on each Channels-overlay row opens a
   picker: 7 days / 30 days. The channel vanishes from the avatar
   strip and the feed (like a fully hidden channel) until the stored
   expiry (SnoozeStore, SharedPreferences "subs_snooze", one expiry
   key per channel + id set); expired snoozes are cleared on load, so
   it returns by itself. The overlay row shows "Snoozed until
   dd/MM/yyyy" and the same picker offers "End snooze" early. Toggle
   SUBS_SNOOZE_ENABLED, default on, in Mod additions → Subscriptions.
3. Pin channels — "Pin"/"Unpin" text button on each Channels-overlay
   row (no pin icon exists in AppIcon). Pinned channels stay first in
   the avatar strip whatever the manual reorder says (the stored order
   is partitioned pinned-first on drag, and the strip partitions the
   seeded/server order the same way). Toggle
   SUBS_PIN_CHANNELS_ENABLED, default on, in Mod additions →
   Subscriptions.
4. Duration filter — All / Short / Medium / Long chips in the filter
   bar (after the section filter). Short < 4 min, medium 4–20 min,
   long > 20 min (parseDurationSeconds). Live videos BYPASS the filter
   (no fixed length) instead of being forced into "long"; videos with
   an unparsable duration bypass it too. Separate from the
   Videos/Shorts split. Toggle SUBS_DURATION_FILTER_ENABLED, default
   on, in Mod additions → Subscriptions. Also applies to Download-all
   and Play-all candidate selection.
5. Per-channel download quality — Settings → Mod additions →
   Downloads → "Download quality" row (shown only while its toggle is
   on): pick a channel, then a quality (Use global default / 144p–
   2160p, the download sheet's list). Stored per channel in
   ExtensionManager (subs_download_quality_<id>, "" = unset). Applied
   wherever a download starts for that channel: the feed's Download-all
   batch (batch + per-item config), foreground auto-download
   (mod.16), and the nightly worker (mod.17) — each falls back to the
   user's default config when unset or when the toggle is off. Toggle
   SUBS_CHANNEL_QUALITY_ENABLED, default on, in Mod additions →
   Downloads.
6. New-video notification — per-channel opt-in from the Channels
   overlay (Bell icon, blue when on; master toggle
   SUBS_NEW_VIDEO_NOTIFY_ENABLED, default OFF, in Mod additions →
   Subscriptions). Channel "subs_new_videos" ("New videos",
   IMPORTANCE_DEFAULT, same pattern as the download channel in
   AndroidDownloadNotifications). Detection hooks into the existing
   feed-refresh path only (refresh + appended pages, next to the
   mod.16 auto-download check): a video counts as new when its id was
   never seen on a refresh while its channel was opted in (seen ids
   capped at 500, SharedPreferences "subs_new_video_seen"); one
   notification per channel per refresh (channel name as title, "%1$d
   new videos" as text), tapping it opens Subscriptions. Live uploads
   count as new; watched videos do not. No new background job —
   nothing runs while the app is closed. Needs the system notification
   permission (checked via NotificationManagerCompat; nothing is
   requested in-app — the Settings Notifications page already links
   to the system settings).
7. Oldest-first sort — "Oldest first" toggle pill in the filter bar
   (after the duration chips). Sorts the loaded items by publication
   age, oldest first, unknown-age videos last; default order stays
   newest-first. Toggle SUBS_OLDEST_FIRST_ENABLED, default on, in Mod
   additions → Subscriptions.
8. Play all unwatched — "Play all unwatched" button on each channel's
   Videos section header (next to Download all). Queues that channel's
   unwatched videos (same visible filters as Download-all, live
   streams excluded — a live stream would stall the queue, capped at
   50 = the player queue's own cap) into the stock player queue
   (QueueRepository: enabled first, then add — the same path as the
   page "Add to queue") in feed order (newest first) and opens the
   first, so the player advances through the queue from there. Toggle
   SUBS_PLAY_ALL_ENABLED, default on, in Mod additions →
   Subscriptions.
- New strings: 52, in values/strings.xml and values-ar/strings.xml
  (both now 891, zero gaps); no other locale files touched, so the
  mod.12 ExtraTranslation lesson is not re-triggered (nothing was
  removed). No plurals added.
- Inspection sweep (this batch): brace/paren/bracket balance 0/0/0 in
  all 10 edited Kotlin files + the new file; all 232 R.string
  references used by the staged Kotlin resolve in both locales (0
  missing either way); every new identifier (8 preference keys, 3
  ExtensionManager method families, SubsDurationFilter /
  durationFilterOf / publishedDate / SnoozeStore / formatSnoozeUntil /
  SubsNewVideoNotifier, 12 new actions, 16 new UiState fields, 3 new
  ViewModel constructor deps) resolves at 2+ sites. Two issues found
  and fixed in the sweep: (a) a nullable `quality in list` check in
  setSubsDownloadQualityFor would not compile — rewritten with
  takeIf; (b) the per-channel-quality toggle gated nothing at apply
  time — the three apply sites (foreground auto-download, nightly,
  Download-all batch) now check it, and the Settings row hides while
  it is off. Snooze/pin toggles got the same treatment (stored state
  does not apply while the toggle is off).
- First build SUCCEEDED (run 46808052804, ~14.5 min, commit
  d854927f083ee50241730142a389fca4e358e721): release v4.0.0-mod.18
  published with litube-mod.apk (6,445,123 bytes). No fix push needed.
  NOT tested on device — needs Ahmad's on-device check.

## v4.0.0-mod.19 — 2026-12-02 (Ahmad said "لا ابدا"; 2 items: channel icon opens a separate window + remove the dropdown)

Implemented in one batch; 3 files changed (DownloadScreens.kt,
DownloadGrouping.kt, AboutActivity.kt — CURRENT_MOD bump), no new
files, no new strings. Staged in repo-push/ (manifest still 134
entries — no new files); next push tags v4.0.0-mod.19 on
ahmaddergham17-pixel/litube-mod. CURRENT_MOD bumped 18 → 19 in source
by this batch (AboutActivity.kt), so the updater correctly reports
up-to-date on mod.19.

1. Channel icon opens a separate window. In the grouped Downloads
   view, tapping a channel group's icon (avatar circle) opens a
   separate screen for that channel: the channel name is the app-bar
   title, Back (system or app-bar) returns to the grouped list, and
   the screen lists that channel's downloaded videos with the same
   structure as the old inline expansion — playlist rows (tap opens
   the batch detail), series rows (still expand inline, inside this
   separate window), "Other videos" header + video rows with
   DownloadItemRow (play/open, long-press select, row menu) and the
   same selection toolbar + delete dialog pattern the grouped list
   uses (own selection state, scoped to the channel's videos).
   Implementation: new DownloadDest.Channel(channelKey) with saver
   case "channel:<key>" (survives process death like Batch);
   the groups computation is hoisted from DownloadListPane up to
   DownloadManagerScreen so the title and the new pane share it;
   new DownloadChannelPane in DownloadGrouping.kt; a missing group
   falls back to the list. Flat list (grouping toggle off), History
   pane, batch detail pane and Settings pane are untouched.
2. Remove the dropdown (EXPLICITLY requested — no toggle, no
   preserved expansion). The expand/collapse chevron is gone from
   DownloadChannelGroupHeader and the inline video list under each
   channel group is gone: GroupedDownloads now renders header rows
   only (icon, name, video count). The collapsedChannels state and
   the whole `if (!collapsed)` block are deleted; the header row
   itself is no longer clickable — only the avatar is the tap target.
- No new strings (title is the channel name; "Other videos" and the
  count reuse existing strings, both locales already have them).
- Inspection sweep (this batch): brace/paren/bracket balance 0/0/0 in
  all 3 edited files; all 30 R.string references in the two edited
  downloader files resolve in both locales (0 missing either way);
  every new identifier (DownloadDest.Channel, DownloadChannelPane,
  onOpenChannel) resolves at 2+ sites; no leftover
  collapsedChannels / chevron references in the grouped list (the
  series rows keep their own chevron + inline expand, inside the
  separate window).
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). Next push is
  v4.0.0-mod.19 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-12-02 ~09:10 EET — mod.19 first build failed before compiling (run 46830184704) + items 3, 4, 5 folded in

- Run 46830184704 (head 96e34e86) FAILED in the "Clean LiTube v4.0.0
  plus source files" step, before any compilation: `git checkout
  62a9e01` → "pathspec '62a9e01' did not match any file(s) known to
  git". Root cause (verified via the API): upstream HydeYYHH/Litube
  rewrote its history between the mod.18 build (04:11 UTC, same step
  worked) and this run — 62a9e01 is no longer reachable from any ref,
  so a plain clone does not contain it. The commit object still
  exists, and the current HEAD cfbc3fe5 has the IDENTICAL tree
  (cd53cdb4226371e5825d038e434c4e6315ed741e for both), so it is the
  same base. Fix (workflow file only, already staged):
  `git checkout 62a9e01 2>/dev/null || git checkout cfbc3fe5` — prefer
  the original SHA, fall back to the identical-tree HEAD. The job-log
  download (no build-log artifact existed — the step failed before
  any log file was written) worked via the actions jobs logs endpoint;
  the raw log is at build-log-mod19-job.zip (plain text, not a zip).
- No release was created by the failed run, so the next tag is still
  v4.0.0-mod.19 and CURRENT_MOD stays 19.

3. Channel logos visible OFFLINE (item 3). The avatar URL source is
   SubscribedChannel.avatar, rendered in the Subscriptions strip via
   SubscriptionsArtwork → ui.design.Artwork → YoutubeThumb →
   YoutubeThumbnail.await — which already stores the bytes in the
   mod.16 disk cache (cacheDir/yt-thumbs) whenever a channel is viewed
   online. The only missing link was name → URL (Downloads groups by
   channel NAME; the directory stores id + name only). New:
   ExtensionManager.subsChannelAvatars()/setSubsChannelAvatars()
   (one pref "subs_channel_avatars", lines "name\u001furl", same
   encoding/merge rule as the directory); the Subscriptions ViewModel
   records it next to the directory write and prefetches the bytes in
   the background (viewModelScope + Dispatchers.IO, disk-first via
   YoutubeThumbnail.await, network only on a miss). Downloads reads
   the map in DownloadManagerScreen and passes it down: new
   DownloadChannelAvatar composable (memory-cache check, then
   LaunchedEffect await — never blocks the list; no bytes cached, or
   offline with no cache, falls back to the first-letter circle) is
   used in the grouped header rows AND in a new header row at the top
   of the separate channel window (avatar + name + count). No new
   Settings toggle (part of offline Downloads); no new strings.
4. Keep the cached thumbnail when a video disappears — CLARIFIED
   RULE (item 4). Size check FIRST (from the cache code + typical
   YouTube thumbnails): per-file cap 4 MB (MAX_DOWNLOAD_BYTES), whole
   directory capped at 64 MB with oldest-first eviction; a video
   thumbnail (hqdefault 480×360 JPEG) is typically ~15–50 KB, so a
   few hundred downloads retain only a few MB, and retention needs NO
   extra downloads (only bytes already fetched for display are kept).
   Cheap → implemented. Rule: explicit in-app delete → delete the
   cached thumbnail too; any other disappearance → keep it. New
   YoutubeThumbnail.deleteDisk(url) (disk entry only; the transient
   24 MB memory cache is left alone). Hooked in the ONE in-app delete
   path, DownloadCoordinator.remove() (covers the list, batch detail,
   selection toolbar and History clear — all go through it): it
   collects the thumbnailUrls of the tasks the remove actually retires
   (ownedOnly, like pause/cancel — a shared task kept by another
   batch/item keeps its thumbnail) and deletes their disk entries
   after the transaction. A file deleted outside the app only flips
   fileAvailability to MISSING (no record cleanup deletes anything),
   so its thumbnail stays — verified: nothing else deletes yt-thumbs
   entries except the 64 MB eviction and corrupt-entry drops.
5. Keep the videos' links (item 5) — ALREADY STORED, nothing to do.
   The download record keeps the video id: TaskEntity.videoId and
   ItemEntity.videoId in the download DB (DownloadEntities.kt), plus
   thumbnailUrl on both; the watch link is
   https://www.youtube.com/watch?v=<videoId>, and DownloadItemUiState
   already exposes videoId (the row menu's Copy ID uses it). Records
   are soft-deleted (removed = true), so the id survives even an
   in-app delete of the file.
- Inspection sweep (this fix batch): brace/paren/bracket balance
  0/0/0 in all 7 edited Kotlin files; all 47 R.string references in
  the edited files resolve in both locales (0 missing either way);
  every new identifier (subsChannelAvatars / setSubsChannelAvatars,
  DownloadChannelAvatar, deleteDisk) resolves at 2+ sites; no other
  in-app delete path bypasses coordinator.remove.
- Staged in repo-push/ (manifest still 134 entries — no new files);
  next push is the mod.19 fix, CURRENT_MOD stays 19.

- Rebuild SUCCEEDED (run 46831330100, ~10 min, Gradle 9m 15s, commit
  636f5b706a2aa100f88f9fac3c4f6fbcc45d7290): release v4.0.0-mod.19
  published with litube-mod.apk (6,445,123 bytes). Base commit in the
  build was cfbc3fe5 (the fallback — identical tree to 62a9e01);
  changed.txt confirms all mod.19 files were in the build, and
  lintVitalRelease passed. NOT tested on device — needs Ahmad's
  on-device check.

## v4.0.0-mod.20 — 2026-12-02 (15 items)

Implemented by four parallel agents (A: Subscriptions items 2, 3, 7, 9;
B: Downloads items 1, 4, 8, 12; C: items 5, 6, 10, 11; D: — see below)
plus an integration step that merged them, wired Settings/schedulers/
search/playlist, did item 15 (tabs) and the inspection sweep. CURRENT_MOD
bumped 19 → 20 in source by the integration step (AboutActivity.kt), so
the updater correctly reports up-to-date on mod.20.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). First-build
  status unknown yet.
- New strings: 51, in values/strings.xml and values-ar/strings.xml
  (both in sync, zero gaps); no other locale files touched.
- Defaults (PreferenceKeys): periodic refresh OFF, continue watching ON,
  blocker ON, followed-playlist auto-download OFF, scheduled auto backup
  OFF. New background behaviour defaults off, as usual.

1. Search in Downloads. A search box in Downloads (DownloadScreens.kt,
   session-only query, cleared when leaving) filters the grouped and
   flat lists by video title or channel name; "No downloads match your
   search" when nothing matches.
2. Periodic background refresh. SubsPeriodicRefreshWorker + Scheduler
   (subscriptions/additions/SubsPeriodicRefresh.kt): every 4 hours on
   Wi-Fi, fetches only the channels opted into new-video notifications
   and reuses the mod.18 notifier + seen-ids, so a video can still only
   ever notify once — this is what makes the mod.18 notifications
   actually arrive instead of only appearing on the next app open. Does
   nothing when the toggle is off, the notify master toggle is off, no
   channel opted in, or signed out. Hidden/blocked/auto-blocked videos
   never notify. Toggle SUBS_PERIODIC_REFRESH_ENABLED, default off, in
   Mod additions → Subscriptions. Applied from the Settings toggle, from
   App.onCreate, and from SubscriptionsActivity whenever Subscriptions
   opens (idempotent UPDATE policy). The worker takes only (Context,
   WorkerParameters), so WorkManager's default reflection factory runs
   it — no KoinDownloadWorkerFactory edit was needed (same for the
   item-10 and item-11 workers).
3. Hide a video. Long-press sheet "Hide video" row; HiddenVideosStore
   ("subs_hidden_videos", capped at 500 ids, oldest first out); hidden
   videos are excluded from the feed. "Hidden videos" list in Mod
   additions → Subscriptions (SubsHiddenVideosSection) with a Restore
   button per video. Hiding does NOT mark the video watched.
4. Download sizes. Per-channel byte size in the Downloads group
   headers, plus a "Total size: X" row (DownloadGrouping.kt,
   DownloadScreens.kt).
5. Export channel list. ExportChannelsRow in Mod additions → Channels:
   saves all subscribed channels as a text file ("Name —
   https://www.youtube.com/channel/<id>" per line) via the file picker;
   empty state "No channels loaded yet — open Subscriptions first".
6. Backup carries watched / snoozed / pinned. SettingsBackupData gains
   watchedVideoIds (WatchedStore), snoozedChannels (id → expiry,
   SnoozeStore) and pinned channels; old backups without them still
   import fine. The stores live in their own SharedPreferences files
   owned by a Context, so export/apply take an optional Context
   (SubsBackupStores.kt mirrors the stores' file/key layout). The
   integration step passed LocalContext.current at the two
   SettingsDataScreen.kt call sites — without it, manual export/import
   carried pinned channels but not watched/snoozed.
7. Continue watching row. A horizontal row at the top of Subscriptions
   with videos started but not finished (progress > 0, not watched),
   thumbnail + red progress bar; a tap opens the video and the stock
   player resumes from the saved position by itself. Toggle
   SUBS_CONTINUE_WATCHING_ENABLED, default on, in Mod additions →
   Subscriptions.
8. Download all in a group. A "Download all in <group>" link under the
   group switcher, shown only while a named group is selected; one
   confirmation-sheet batch of every unwatched video of every channel
   in the group (cap 500), shaped by DownloadGroupBatch.snapshot
   (downloader/ui/DownloadGroupBatch.kt). A group spans channels, so no
   per-channel download quality applies — the batch uses the default
   config and the sheet lets him change quality for the whole batch.
   The per-channel "Download all" on each Videos section header is
   untouched.
9. Video blocker. SubsBlockerStore ("subs_blocker"): block channels
   (long-press sheet / feed), keywords (matched against title or
   channel name), minimum views, title language (Arabic / non-Arabic
   script heuristic). Blocked and auto-blocked videos never show in the
   feed and never notify. Rules are managed in Mod additions →
   Subscriptions (SubsBlockerSettingsSection). Toggle
   SUBS_BLOCKER_ENABLED, default on. The integration step did the
   search-filter remainder: SearchResultsViewModel.filterBlocked drops
   blocked/auto-blocked results and shorts (playlists and channels
   untouched), gated on the toggle; the manager/store come from Koin
   (the ViewModel has no Context of its own) and nothing is filtered
   with no Koin graph (fixture builds).
10. Followed playlists. A Follow / Following button in the playlist
    hero (server playlists only — a device-stored list has nothing to
    follow); FollowedPlaylistStore; a "Followed playlists" section in
    Library (YouScreen.kt, wired by agent C). Auto-download worker
    every 24h on any network, cap 20 per run. Toggle
    SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED, default off, in Mod
    additions → Downloads.
11. Scheduled auto backup. SubsAutoBackupWorker + Scheduler
    (extension/ScheduledAutoBackup.kt): every 24h, no network or
    charging constraints (a local write), backs up subscriptions, lists
    and history to Downloads. Toggle SUBS_AUTO_BACKUP_ENABLED, default
    off, in Mod additions → Subscriptions.
12. Trim by time — SCOPED DOWN. Download only part of a video, from
    minute to minute (DownloadTrimmer.kt: the whole file downloads as
    before, then the muxed file is cut with Mp4Muxer before publishing
    — keyframe-aligned start, samples rebased so audio/video stay in
    sync, output verified, deleted on failure). Per-chapter split is
    NOT implemented: chapters live behind the extractor's in-flight
    slot (no public chapters accessor, DownloadCatalog carries no
    chapters), so the download layer cannot see chapters without
    extractor changes. Sheet fields: From (minute), To (minute — empty
    means to the end); "Start must be before the end" when invalid.
13–14. NOT identified in the code: no file in the tree cites item 13
    or 14 in a comment, and no agent report was found in the workspace
    to check them against. The parent brief's item list is the
    authority — confirm what 13 and 14 were before announcing.
15. Settings tabs (integration step). The Mod additions page is
    organised into TABS instead of one long scrolling page — one tab
    per group: Language / Subscriptions / Channels / Appearance /
    Downloads. The tab bar sits above the scrolling content (pinned
    under the top bar), so it is reachable without scrolling; the
    selected tab is session-only (plain remember). Every existing row
    is kept, same preference keys, same behaviour — only the layout
    changed. Where the new rows landed: Subscriptions tab — periodic
    refresh (next to nightly), continue watching, blocker + blocker
    settings section, scheduled auto backup, hidden-videos list;
    Channels tab — channels checklist + export row; Downloads tab —
    followed-playlist auto-download (next to the other download rows);
    Appearance and Language tabs unchanged apart from the move.

- Step 0 check (integration): agents A and B both edited
  SubscriptionsModels.kt, SubscriptionsViewModel.kt,
  SubscriptionsScreen.kt and SubscriptionsActivity.kt — INTACT, no lost
  edits. All of A's identifiers (HideVideo, BlockChannel,
  UnblockChannel, ContinueWatchingCard, hiddenVideoIds, blockedChannels,
  blockerEnabled) and B's (DownloadAllGroupUnwatched, DownloadAllGroup,
  DownloadGroupBatch) are present in the merged files. Three names in
  the check list were naming differences, not losses:
  ContinueWatchingRow does not exist (A used ContinueWatchingCard);
  SubsPeriodicRefreshWorker lives in its own file
  (subscriptions/additions/SubsPeriodicRefresh.kt); DownloadGroupBatch
  lives in downloader/ui/DownloadGroupBatch.kt.
- Inspection sweep (integration, over all 30 mod.20 files): brace/paren/
  bracket balance 0/0/0 in all 30; all 379 R.string references used by
  the staged Kotlin resolve in both locales (0 missing either way) and
  all 3 R.plurals references resolve in both plurals.xml; every new
  identifier resolves at 2+ sites (lowest: SubsPeriodicRefreshWorker,
  ScheduledAutoBackupWorker, parseViewsFromMetadata,
  FollowedPlaylistsSection, exportChannelListText, ModAdditionsTabBar,
  ContinueWatchingCard — 2 sites each); every Modifier extension used
  is imported (pointerInput, onSizeChanged, graphicsLayer,
  combinedClickable in SubscriptionsScreen.kt; .weight()/.align() are
  RowScope/BoxScope receivers, not imports); no stringResource() inside
  a nullable-function-type lambda (all call sites are plain composable-
  body statements or direct composable arguments). One fix made in the
  sweep: a wrong "item 13" comment on the ExportChannelsRow call in
  SettingsScreen.kt, corrected to item 5 (the file's own header).
- Next push tags v4.0.0-mod.20 on ahmaddergham17-pixel/litube-mod.

## Fix 2026-12-02 — mod.20 first build failed at checkout, twice (infra), then compile error; rebuild SUCCEEDED

- First push (commit 3bfe89ec, run 46844880919) FAILED fast (~20s) in the
  "Clean LiTube" step: `git checkout cfbc3fe5` → "pathspec 'cfbc3fe5' did
  not match any file(s) known to git". Cause: upstream HydeYYHH/Litube
  rewrote its history AGAIN between mod.19 and mod.20 — the new HEAD
  e9fee36 ("chore(release): release v4.0.0") is diverged from cfbc3fe5
  (compare: ahead 1, behind 1), so a plain clone no longer contains
  cfbc3fe5. Its tree (f3c782bd) also differs from the base tree
  (cd53cdb4), so the new HEAD is NOT a substitute base.
- Fix attempt 1 (commit 827f6eba, run 46845581429) FAILED the same way
  (~14s): `git fetch origin cfbc3fe5` is refused by GitHub
  ("couldn't find remote ref cfbc3fe5", reproduced locally) — the
  commit is unreachable from every ref, so the git protocol will not
  serve it, even though the API still returns the commit object (200).
- Fix attempt 2 (commit 49276662, run 46846462259): the Clean step now
  downloads the base as a tarball via codeload
  (https://codeload.github.com/HydeYYHH/Litube/legacy.tar.gz/cfbc3fe5)
  and extracts it — verified locally first: the extracted tree is
  cd53cdb4226371e5825d038e434c4e6315ed741e, identical to 62a9e01. No
  .git here, so base-commit.txt is `echo cfbc3fe5` and changed.txt is
  `find litube-mod -type f` instead of git log / git status. This run
  got past checkout but FAILED at compileReleaseKotlin (~3 min):
  DownloadEngine.kt:195 — "Suspension functions can only be called
  within coroutine body": the trim hook called
  `coroutineContext.ensureActive()` (which is currentCoroutineContext(),
  a suspend call) inside the non-suspend `check = { ... }` lambda.
- Fix attempt 3 (commit 9ca8dbc9, run 46847521042): the context is
  captured into a local `val trimContext = coroutineContext` in the
  suspend body first, and the lambda uses `trimContext.ensureActive()`.
  CURRENT_MOD stayed 20 throughout. Rebuild SUCCEEDED (~11 min):
  release v4.0.0-mod.20 published with litube-mod.apk (6,502,467
  bytes). LESSON: fetch-by-SHA does not work for commits dropped from
  every upstream ref — the tarball is the durable fallback, and the
  workflow now uses it permanently.
- NOT tested on device — needs Ahmad's on-device check.

## v4.0.0-mod.21 — 2026-12-03 (Ahmad's feedback on mod.19/mod.20 from his phone; 4 items: fixes for 1 and 3, plus 2 and 4)

Implemented by two parallel agents (A: items 1–3 in the Downloads files;
B: item 4 bottom navigation + CURRENT_MOD bump) plus an integration
inspection sweep. CURRENT_MOD bumped 20 → 21 in source by agent B
(ui/about/AboutActivity.kt), so the updater correctly reports up-to-date
on mod.21.

1. Channel logos in Downloads — FIXED (mod.19 feature was not working:
   Ahmad's 2026-12-03 screenshot showed first-letter circles only).
   DIAGNOSED root cause (four single points of failure, any one leaves
   every channel a letter):
   (a) Single-shot fetch, no retry: the mod.19 prefetch was runCatching
       YoutubeThumbnail.await once, swallowing failure; DownloadChannelAvatar
       was one cached() check + one await() in LaunchedEffect, no retry,
       no on-resume re-check — unlike stock YoutubeThumb (3 attempts with
       retryDelayMillis backoff + re-check on resume). One transient
       failure = letters forever until the row recomposes with a new URL.
   (b) Map only written from the directory, only on first page:
       loadMoreChannels() never called refreshAdditions(), so channels
       past page one were never recorded; channels whose directory
       thumbnail came back blank were filtered out; if Subscriptions
       hadn't been opened since mod.19, the map was empty and Downloads
       had no fallback at all.
   (c) Exact-name lookup only: Downloads groups by the download
       record's author, the map is keyed by the directory's name — any
       case/whitespace difference missed.
   (d) Protocol-relative URLs rejected: YoutubeThumbnail.isAllowed()
       requires an https scheme, but channel artwork can arrive as //… —
       the Subscriptions strip prefixes https: (Artwork.kt) while direct
       await()/cached() callers did not, so such a URL silently fetched
       nothing.
   Fix: YoutubeThumbnail.normalizeUrl() (//→https:) applied in await(),
   cached(), cachedForDisplay(), retryDelayMillis(), deleteDisk();
   avatar URLs normalised to https on subsChannelAvatars read/write;
   recording moved out of the directory-only block — directory avatars
   + new feedAvatarMap() (feed items' author→avatar + selected channel)
   merged, replace-only-when-fully-loaded; new prefetchChannelAvatars()
   retries up to 3× with backoff, only for newly-recorded URLs;
   loadMoreChannels() now calls refreshAdditions(); DownloadChannelAvatar
   now renders through stock YoutubeThumb (inherits 3-attempt retry +
   on-resume re-check; first-letter Text as placeholder); new avatarUrlFor()
   (exact, then trim/case-insensitive lookup) in the grouped header and
   the channel-window header; Downloads warm-up prefetches displayed
   channels' avatars on open (disk-first, network only on miss, never
   blocking the list). First-letter circle stays ONLY as fallback when an
   avatar was never cached. On first run after this build, logos appear
   only after Subscriptions has loaded channels once OR Downloads has
   warmed them (network needed once if bytes were never cached);
   already-cached bytes render offline immediately.
2. Channel NAME also opens the channel window. The whole channel header
   Row in the grouped Downloads list is now .clickable → the same
   DownloadDest.Channel navigation as the avatar tap (mod.19 had only
   the avatar tappable; the row was explicitly not clickable).
3. Thumbnails show OFFLINE, stored in the app's data — including for
   videos deleted from outside the app. DIAGNOSED: no code drops MISSING
   entries from the list (DownloadsDao.tasksForDownloads filters only
   removed = 0; the screens render MISSING rows as "File not found";
   removed = true is set only by in-app DownloadCoordinator.remove()) —
   so mod.19's premise was true at the DB level, but three gaps broke
   it in practice: (a) availability is probed once per process
   (reconcilePublishedFiles() only at App.onCreate — delete files while
   the app is alive and Downloads keeps them as playable until the next
   cold start); (b) download thumbnails lived only in the shared,
   evictable 64 MB yt-thumbs cache (oldest-first across every thumbnail
   the app shows, feed included — an old download's thumbnail could be
   evicted long before its file is deleted); (c) no thumbnail-URL
   fallback when a record never stored one.
   Fix: new PINNED thumbnail store yt-thumbs-pinned (128 MB, own budget)
   with YoutubeThumbnail.ensurePinned() (disk-first, network only on
   miss — the video is never re-downloaded); diskBitmap() reads pinned
   first; Downloads warm-up pins finished downloads' thumbnails on open;
   DownloadManagerScreen re-probes published files via the reconciler on
   open (reconcilePublishedFiles() made public, behaviour unchanged);
   DownloadUiMapper.item() falls back to VideoId.thumbnailUrl(videoId)
   (https://i.ytimg.com/vi/<id>/hqdefault.jpg) when neither item nor
   task stored a thumbnail URL. In-app delete STILL removes the
   thumbnail (deleteDisk() now clears both stores; DownloadCoordinator
   .remove() behaviour untouched). If rows are still missing on device
   after this fix, the remaining suspect is the DB record itself being
   gone (removed = true, only set by in-app delete) — that would need
   on-device data to confirm.
4. Downloads tab in the bottom navigation bar. The stock app has no
   single bottom bar — four parallel destination enums with the same
   four names, each with its own bar, all funnelling through one routing
   hub. Downloads was added to all of them (MainTab, BrowseDestination,
   HomeDestination, SearchDestination, plus PostDestination — post
   detail does PostDestination.valueOf(BrowseDestination.name), so
   omitting it would crash on tap): order Home, Shorts, Subscriptions,
   Downloads, You (You stays last); signed-out lists updated too
   (downloads are local, need no sign-in). Tap → the screen's existing
   Destination action → MainTabs.intent() → new MainTab.Downloads branch
   → DownloadActivity.intent(context) (existing activity, existing
   DownloadManagerScreen — the same screen the Library/Downloads row
   opens; no screen duplicated, no new Activity; REORDER_TO_FRONT |
   SINGLE_TOP like the other tabs). No existing destination replaced or
   removed. The bars are Rows with weight(1f) per slot, so a 5th slot
   fits by the same stock pattern. Reuses existing R.string.downloads
   ("Downloads" / "التنزيلات") and AppIcon.Download — no new strings.
   Caveat: on a narrow phone the Arabic label "التنزيلات" may
   ellipsize in the narrower slot (same as the stock labels); the
   Downloads screen itself has no bottom bar (stock behaviour — Back
   returns to the previous tab, no selected-state highlight for
   Downloads while on that screen).
- New strings: NONE. values/ and values-ar/ both 942 strings, zero gaps.
- Inspection sweep (integration, over all 16 mod.21 files): brace/paren/
  bracket balance 0/0/0 in all 16 (proper tokenizer — the first rough
  pass flagged two files, an artifact of apostrophes in comments);
  all R.string references resolve in both locales (0 missing either
  way); every new identifier resolves at 2+ sites (ensurePinned 3,
  normalizeUrl 7, avatarUrlFor 4, feedAvatarMap 2, prefetchChannelAvatars
  2, normalizeAvatarUrl 3, diskBitmap 2, evictOldest 3); clickable is
  imported in DownloadGrouping.kt; graphicsLayer imported in
  HomeScreen.kt; no stringResource() inside a nullable-function-type
  lambda (all call sites are plain composable-body statements or direct
  composable arguments); AppIcon.Download and DownloadActivity.intent()
  verified to exist in stock code; PostDestination.Downloads present.
- 8 files are new to staging (manifest 156 → 164): DownloadStartupReconciler.kt,
  DownloadUiState.kt, MainNavigation.kt, BrowseNavigationBar.kt,
  HomeModels.kt, HomeScreen.kt, PostModels.kt, LocalizedLabels.kt.
- NOT compiled and NOT tested on device — needs a GitHub Actions build
  from the pushed source files (build-from-source workflow). First-build
  status unknown yet.

## mod.23 — 2026-12-12 (Order 2 merged: 17 features)

Source: Order 2 delivery (`أمر-2-من-ميوز.zip`, 30 files: 20 mobile + 10 Windows),
written by Ahmad's second Muse on 2026-12-08 and never merged or compiled until now.

- Applied as an overlay on the existing mod.21 patch tree (`android/app/`) and on
  `windows/`; the repo base was byte-identical to the mod.21 / v6.1.0 source zips,
  so no conflicts.
- Mobile (8): transcript search, seek-bar thumbnail, per-network default quality,
  preferred codec + disable HDR, glass design, AMOLED + accent, auto-download on
  app open, history search/sort.
- New mobile files: core/NetPolicy.kt, player/additions/{Transcript,SeekPreview}.kt,
  settings/presentation/Order2SettingsRows.kt, library/presentation/HistorySearch.kt,
  ui/design/Order2Theme.kt, subscriptions/additions/AppOpenAutoDownload.kt, plus
  PlayerControls.kt / PlayerSheets.kt / ui/theme/Theme.kt (upstream files, edited here).
- Windows (14): SponsorBlock, full subtitle styling, DeArrow, chapters on the bar,
  transcript, seek preview, codec/HDR, AMOLED + accent, autostart (off by default),
  history search, own playlists, playlist download, Google sync, paste/drag a link.
- No new libraries in either app. No features removed.
- versionCode 400 -> 401 (installs over mod.22 with the same 2026-12-08 signing key).
- NOT tested on a real phone or PC; first build of this code is the mod.23 CI run.

## mod.23 — fixes folded in before the first build

- strings.xml: two new English strings had unescaped apostrophes and AAPT2
  refused the whole build (`settings_transcript_summary`, `transcript_failed`).
- Deleting a download no longer clears the watched mark: completed downloads are
  written into the persistent WatchedStore, so only the file and its download
  record go away.
- Channel drag reorder: the drop index ignored the RTL layout direction, so the
  avatar landed on the opposite side of the finger. Now direction-aware, the
  dragged row is skipped (a drag that ends where it started changes nothing),
  rows animate into place, the strip auto-scrolls near either edge, and the
  dragged avatar rises and grows.
- "Mark all as watched": the bulk handler returned early on an empty id list, so
  it silently did nothing; it now falls back to the whole feed, writes in one
  pass, and the selection-mode button is no longer disabled when nothing is
  selected.
- Feed section filter (videos / shorts / playlists / all) is remembered, default
  videos only; the window period was already persisted.
