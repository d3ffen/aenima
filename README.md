<div align="center">

<img src="docs/brand/banner.webp" alt="Ænima — Arabic-first anime, manga & offline downloads for Android" width="100%" />

<br/>

<img src="docs/brand/icon-512.png" width="96" alt="Ænima icon" />

# Ænima

**Arabic-first anime streaming, manga reading and offline downloading for Android.**

A community fork of [**FuwaStream**](https://github.com/fuwanime/fuwastream) by fuwanime — licensed under **GPL-3.0**.

[![License: GPL-3.0](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-7.0%2B%20(API%2024%2B)-green.svg)](https://developer.android.com/about/versions)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.2-7F52FF.svg)](https://kotlinlang.org)

<a href="https://rookieenough.github.io/Orion-Data/app/?id=aenima">
  <img src="https://raw.githubusercontent.com/RookieEnough/Orion-Store/main/assets/orion-badge.png" alt="Get it on Orion Store" height="60">
</a>

[Download stable APK](https://github.com/d3ffen/aenima/releases/latest) ·
[Website](https://d3ffen.github.io/aenima/) ·
[Source code](https://github.com/d3ffen/aenima) ·
[Report an issue](https://github.com/d3ffen/aenima/issues)

</div>

---

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.webp" width="24%" alt="Home — Now Airing hero, Continue watching, Newest episodes" />
  <img src="docs/screenshots/explore.webp" width="24%" alt="Explore — search, type and sort filters, anime grid" />
  <img src="docs/screenshots/detail.webp" width="24%" alt="Detail — Arabic synopsis, genres, rating and watch button" />
  <img src="docs/screenshots/player.webp" width="24%" alt="Player — episode info, quality 1080p/720p/480p, downloads" />
</p>
<p align="center">
  <img src="docs/screenshots/schedule.webp" width="24%" alt="Schedule — weekly airing list with times" />
  <img src="docs/screenshots/manga.webp" width="24%" alt="Reading — manga tab, Sakura accent, reading schedule" />
  <img src="docs/screenshots/library.webp" width="24%" alt="Library — continue watching and history" />
  <img src="docs/screenshots/settings.webp" width="24%" alt="Settings — Arabic/English, dark theme, AMOLED, content filters" />
</p>
<p align="center">
  <img src="docs/screenshots/about.webp" width="24%" alt="About Ænima — FuwaStream credits and GPL-3.0 licence" />
</p>

| Screen | What it shows |
| --- | --- |
| **Home** | *Now Airing* hero (seasonal rail), *Continue watching*, *Newest episodes* — all fed by Anime3rb, views counters removed |
| **Explore** | Search pill, Anime / Manga / All toggle, type and genre filters, sort and random, 3-column poster grid |
| **Detail** | Backdrop, poster, Arabic synopsis, up to 5 genre chips + `+N`, episode list, download button |
| **Player** | Episode info, quality picker (1080p recommended, 720p, 480p), bookmarks, download-to-offline |
| **Schedule** | The week's airing list from AniList, matched to Anime3rb titles |
| **Reading** | Manga mode with the Sakura accent: reading schedule, 3asq source, right-to-left paged reader |
| **Library** | Watch history, favourites, downloads and reading lists |
| **Settings** | Arabic / English, theme (system / dark / light), AMOLED, dynamic colour, content filters, downloads |
| **About** | FuwaStream credit, GPL-3.0 licence, third-party notices, contact and repository links |

> Screenshots were captured from **Ænima 1.0.12-ar** on an Android 15 emulator in dark mode with the Arabic UI.

---


## About

Ænima is an independent, Arabic-first rebuild of FuwaStream: the same media engine, player, downloader, library, widgets
and settings underneath, with an Arabic catalogue, an Arabic interface (full RTL), an Arabic-first default and Ænima
branding. It is a fork, not a redistribution of FuwaStream's Indonesian catalogue.

> **Ænima is not affiliated with FuwaStream, the original FuwaStream authors, any content provider, or the copyright
> holders of the works shown.** The original application's name and logo remain the property of their authors.
> All credit for the foundation belongs to the FuwaStream project.

### Highlights

- **Anime** — Anime3rb catalogue: seasonal (airing now), top-rated, classics, latest videos and *Newest additions* rails,
  search, genres, paging, and playback of Anime3rb's signed video sources.
- **Manga** — 3asq (العاشق) as the only manga source, with a paged **right-to-left reader** by default: edge tap zones,
  pinch zoom, chapter navigation and optional double-page spreads on tablets (webtoon / single page / dual page modes
  remain available).
- **Player** — Media3/ExoPlayer with HLS, decoder fallback, constant-bitrate seeking, gesture lock, double-tap seek,
  brightness/volume side gestures that follow layout direction, RTL-mirrored transport icons, Picture-in-Picture,
  background audio, AniSkip intro skipping, sleep timer and a **"Next episode in 5s"** countdown with Cancel.
- **Downloads** — a built-in parallel Range downloader (1/2/4/6/8 threads) with pause, resume, retry (partial files kept),
  ETA and a progress notification; optional **ADM** hand-off with batch progress; **Wi-Fi-only** enforcement; failed rows
  stay visible and can be retried.
- **Schedule tab** — the week's airing list from AniList, resolved to Anime3rb titles so every card opens a playable entry.
- **Languages** — Arabic and English only (full RTL), Arabic on first launch; Settings → Language keeps العربية / English.
- **Themes** — Obsidian dark palette, Lavender accent for anime, Sakura accent in the manga reader, AMOLED black option.
- **Privacy** — no accounts, ads or trackers of our own; all data stays on the device. Optional AniList sync and
  AniSkip are opt-in.

## Download

| Channel | Where |
| --- | --- |
| **Stable** (signed universal APK) | [d3ffen/aenima → Releases](https://github.com/d3ffen/aenima/releases/latest) (`aenima.apk`) |
| Website / mirror | [d3ffen.github.io/aenima](https://d3ffen.github.io/aenima/) |
| Dev preview (debug, orange **Æ DEV** icon, label *aenima dev*) | built locally with `./gradlew :app:assembleDebug` (installs beside the stable app) |

Latest stable: **1.3** (versionCode 17) — `com.aniarab.app`, Android 7.0+ (API 24+), universal APK
(arm64-v8a, armeabi-v7a, x86, x86_64). Everything — source, releases, downloads and the website — lives in this
repository. The in-app updater checks `d3ffen/aenima` releases (`UPDATE_REPO`) and the remote source manifest is
fetched from `raw.githubusercontent.com/d3ffen/aenima/main/sources.json`.

## Credits & attribution

Ænima exists because of **FuwaStream**:

- **Original project:** [fuwanime/fuwastream](https://github.com/fuwanime/fuwastream) by **fuwanime** and contributors.
- **Fork baseline:** FuwaStream **v3.6.0** (upstream commit `33057a2`), imported 2026-12-10. Modifications by Ænima
  contributors continued through 2026-12-21 and are released under the same licence (GPL-3.0).
- **Upstream features still in use:** Media3/ExoPlayer playback, AniSkip, AniList metadata/sync, download manager,
  library, widgets, backup and most of the UI architecture.

Third-party content and services (all rights remain with their owners):

- [Anime3rb](https://anime3rb.com) — anime catalogue and video streams (`video.vid3rb.com`)
- [3asq](https://3asq.online) — manga source
- Anime Slayer — additional Arabic source adapter
- [AniList](https://anilist.co) — metadata, airing schedule, optional sync, and AniSkip

Open-source components include AndroidX, Jetpack Compose, Media3/ExoPlayer, Coil, Retrofit, OkHttp, Moshi, Room,
DataStore, WorkManager, CameraX, ZXing, Glance, Haze, material-kolor, Palette, Biometric and ProfileInstaller, each
under its own licence.

The in-app **Settings → About → About Ænima** page carries the same credits, licence and third-party notices.

<p align="center"><img src="docs/screenshots/about.webp" width="220" alt="About Ænima — credits page" /></p>

## Licence (GPL-3.0)

Ænima is distributed under the **GNU General Public License v3.0**. The full text is in [LICENSE](LICENSE).

Under the GPL-3.0, everyone who distributes Ænima (including through an app store) must:

1. keep the copyright and licence notices of FuwaStream and the other authors;
2. state that the software was modified and when — see the change list below and
   [docs/ar-fork.md](docs/ar-fork.md);
3. provide the complete corresponding source code of the version distributed — this repository is that source, and
   each release tag corresponds to the published APK;
4. license the modified work as a whole under GPL-3.0, without additional restrictions.

Original FuwaStream code keeps its authors' copyright. Ænima's modifications are © Ænima contributors, GPL-3.0.

## Changes from FuwaStream

The complete list of what this fork changes. Nothing here touches the upstream project; the upstream repository is
kept for reference only.

### Branding and identity

- Renamed **FuwaStream → Ænima** (label `aenima`; application ID `com.aniarab.app`; namespace `com.fuwanime` is kept
  for code compatibility).
- New launcher icon: the **Æ** mark traced as an adaptive vector icon (`docs/brand/aenima-icon.svg`,
  `docs/brand/aenima-icon.jpg`, brand `icon-512.png`); legacy PNG icons for API 24–25.
- Debug builds use a separate **orange Æ + DEV** icon, label **aenima dev**, and package `com.aniarab.app.debug`
  so they install beside the release app.
- Support/heart link on Home points to <https://d3ffen.github.io/aenima/#download>; crash reports open
  <https://github.com/d3ffen/aenima/issues/new>; update checks read `d3ffen/aenima` releases (`UPDATE_REPO`).
- In-app About page rewritten with FuwaStream credits, GPL-3.0, third-party notices and fork contact — visible at
  **Settings → About → About Ænima**.

### Languages and locale

- Arabic UI resources (`values-ar`) and Arabic synopses for titles; full RTL layout.
- Only **Arabic and English** remain: Indonesian (`values-in`) and Chinese (`values-zh-rCN`) resources were removed.
- Fresh installs default to **Arabic** (`ensureDefaultArabicLanguage`); the language list in Settings offers
  العربية / English only.
- English is the default resource fallback; tests updated accordingly.

### Catalogue and sources

- **Anime3rb** is the only anime catalogue and Explore source:
  - home rails from `/api/v1/home` (*Now Airing* seasonal, top rated, classics, latest videos; duplicate "latest titles"
    rail removed);
  - *Newest additions* rail (`home_newest_additions`) sourced from `/api/v1/titles?page=`;
  - search, genres, title detail and episode list, signed stream sources from `video.vid3rb.com`;
  - disk cache `a3_cache/` (`home.json`, `browse1.json`), cache-first Home, TTL memory cache, single-flight requests and
    503 retry.
- **3asq** is the only manga source and catalogue; manga search/browse is Arabic-only.
- **Anime Slayer** added as an Arabic source adapter (stream resolution works; catalogue pages are served by 3rb).
- Explore shows **3rb anime / 3asq manga only**; Kuramanime, AnimeKompi, Otakudesu, RajaDonghua and the other
  upstream sources are no longer exposed there (source code remains from upstream for GPL compliance).
- **"0 views" counters removed** everywhere: Home rails, Home grid, detail stats, episode rows and Schedule.
- The *Most popular / Most watched* rail was removed and replaced by the Anime3rb-fed *Newest additions* rail.
- **Schedule tab restored**: weekly airing from AniList `airingSchedules` (the old animein schedule API is behind
  Cloudflare) with each entry matched to an Anime3rb title (romaji/English/alternative names) so tapping opens a
  playable entry.

### Player and playback

- Decoder fallback and constant-bitrate seeking; gesture guards while locked.
- **Auto-play next episode**: a "Next episode in 5s" pill appears near the end with **Cancel**, the end-of-episode
  overlay counts down 5s; respects the existing *Auto-play next* setting and sleep timer (`autoPlayAllowed`).
- **RTL-aware gestures**: double-tap seek direction and brightness/volume sides follow layout direction (brightness on
  the leading side, volume on the trailing side in RTL).
- Directional player icons (skip next/previous, fast-forward/rewind) are mirrored in RTL with `rtlMirror()`
  (`graphicsLayer(scaleX = -1)`), because AutoMirrored variants do not exist for those glyphs in this Compose version;
  seek bubbles and start/end alignment already mirror automatically.
- Episode download row: pause/resume buttons and retry for failed downloads; ADM hand-off snackbar message.

### Downloads

- Built-in **parallel Range downloader** (`ParallelDownloader`): per-part `.partN` files, retries, throttle, pause and
  resume, failed rows kept visible with **Retry** (parts preserved), progress and **ETA**.
- Download settings: **threads** (1/2/4/6/8) and **engine** — built-in or **ADM** (`com.dv.adm`) when installed, with
  batch progress.
- **Wi-Fi-only** enforcement: the queue parks on non-Wi-Fi networks, polls until Wi-Fi/Ethernet returns, and retries.
- Progress **notification** (`downloads_progress` channel) with speed and per-file totals (min 900 ms update interval).
- Serial `DownloadManager` queue with link re-resolution at the file's turn (tokens expire).

### Manga reader

- Reader opens in **paged right-to-left** mode by default (`RIGHT_TO_LEFT`), tap zones default to **edges**, pinch
  zoom, chapter navigation with RTL arrows, dual-page spreads on tablets (`DUAL_PAGE`, `DUAL_PAGE_RTL`); webtoon and
  single-page modes still available.
- WEBTOON parser fix and `distinctBy { it.id }` chapter lists — fixes a LazyColumn duplicate-key crash (upstream
  `9019ddb`).

### UI / theme

- Upstream 4.2-era theme ported: **Obsidian** dark scheme (`#0B0A0F`), **Lavender** primary, **Sakura** manga accents
  (`ModeAccent.kt`), AMOLED black support.
- Shared components **FuwaChip** and **MicroPill** (upstream `Components.kt`); detail genres show up to 5 chips + a
  `+N` chip that expands.
- First-run screens removed (permission/onboarding); "Restore backup" banner removed; What's new dialog text rewritten
  for Ænima.
- RTL-safe layouts across screens (`supportsRtl` plus direction-aware components).
- Manga detail / reader: `distinctBy` chapter rows; Manga Explore merged-source view kept single-source (3asq).

### Not ported from upstream (intentionally)

- Profile XP/quests/levels/rewards and account-scoped levelling.
- Comment threads, username changes and comment avatars.
- Trakteer donation UI, leaderboard, goal bar and Supporter border.
- Public *Nobar* watch-together rooms and lobby (the `server/nobar` worker from upstream is kept in the tree but not
  wired into Ænima).
- Manga source-filter chips and the Komik/Novel toggle (single manga source).
- The AniList "Coming Soon" shelf and AniList-only detail page.
- The full Home/Explore layout overhaul of upstream 4.2: the fork's Home keeps the Arabic rails and its own settings.

Detailed technical notes on the fork live in [docs/ar-fork.md](docs/ar-fork.md).

## Building

Requirements: JDK 21, Android SDK (compileSdk 37), Android build-tools, the Gradle wrapper (Gradle 9.3.1).
No Rust toolchain is required when passing `-PskipRust=true`.

```bash
# debug build (package com.aniarab.app.debug, label "aenima dev", orange Æ DEV icon)
./gradlew :app:assembleDebug -PskipRust=true

# unit tests
./gradlew :app:testDebugUnitTest -PskipRust=true
```

Outputs: `app/build/outputs/apk/debug/app-<abi>-debug.apk` (arm64-v8a, armeabi-v7a, x86_64).

Release build (signed APK — you must supply your own keystore; none is stored in this repository):

```bash
export KEYSTORE_PATH=/secure/path/aenima.jks KEYSTORE_PASSWORD='…' KEY_ALIAS=aenima
VERSION_CODE=12 VERSION_NAME=1.0.11-ar \
  ./gradlew :app:assembleRelease -PabiSplits=false -PskipRust=true
```

`app/build.gradle.kts` refuses to fall back to the debug key for a release build. **Never commit keystores or
passwords.** The upstream signing documentation is in [docs/release-signing.md](docs/release-signing.md).

### Project layout

```
app/                 Android app (Kotlin 2.2, Jetpack Compose M3, Room, DataStore, Media3)
  src/main/java/com/fuwanime/       data sources, repositories, UI (home, explore, detail, player, manga, downloads…)
  src/main/res/values, values-ar, values-en
  src/debug/res/      dev-only icon + label (orange Æ DEV / "aenima dev")
  src/test/           Robolectric + JVM unit tests (1,100+)
rust/                upstream native core (skipped in this fork's build via -PskipRust=true)
server/nobar/        upstream watch-together worker (unused in this fork)
docs/                legal (privacy/terms), brand assets, screenshots, design notes, this change log
sources.json         remote source enable/disable manifest (a3, 3s, as enabled; others disabled)
```

## Privacy

The app keeps watch history, favourites, downloads and settings on the device. No account is required; no data is sent
to the developer. The full policy is in [docs/legal/privacy.md](docs/legal/privacy.md) and inside the app
(**Settings → About**).

## Disclaimer

Ænima does not host or upload any video or manga. It displays catalogues and links provided by third-party websites
and does not endorse or control their content. All works, posters and thumbnails belong to their respective rights
holders. The application is provided "as is", without warranty. See [docs/legal/terms.md](docs/legal/terms.md).

## Licence summary

| | |
| --- | --- |
| Code | GNU General Public License v3.0 — [LICENSE](LICENSE) |
| Upstream | [fuwanime/fuwastream](https://github.com/fuwanime/fuwastream) (GPL-3.0) |
| Modifications | 2026-12-10 → present, listed above and in [docs/ar-fork.md](docs/ar-fork.md) |
| Source for released APKs | this repository (tags and `main`) |
