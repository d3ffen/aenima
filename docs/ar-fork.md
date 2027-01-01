# Ænima — fork change log (baseline FuwaStream v3.6.0)

Ænima is an Arabic-first fork of [**FuwaStream**](https://github.com/fuwanime/fuwastream) (GPL-3.0) by fuwanime and
contributors. This file is the technical record of **everything this fork changes** relative to the upstream baseline.

- **Upstream baseline:** `fuwanime/fuwastream` commit `33057a2` (v3.6.0), imported 2026-12-10
- **Fork author:** Ænima contributors (2026-12-10 → present)
- **Licence:** GNU GPL v3.0 — see [../LICENSE](../LICENSE). Original FuwaStream code keeps its authors' copyright;
  all modifications below are released under the same licence.
- **Fork repository:** <https://github.com/d3ffen/aenima>
- **Release APKs:** <https://github.com/d3ffen/aenima/releases> · <https://d3ffen.github.io/aenima/>
- **Upstream acknowledgement:** upstream `main` continued to be read as a reference only (reviewed `37a1cfd`, 2026-12-21,
  and `7e5dca7`, 2026-12-31 for the Murasaki UI port). The upstream changes listed under "Imported from upstream" were
  ported manually; this repository does not merge upstream branches.

---

## 1. Identity and branding

| Item | Upstream | Ænima |
| --- | --- | --- |
| App name / label | FuwaStream | **Ænima** (`aenima`) |
| Application ID | `com.fuwanime.app` | **`com.aniarab.app`** (debug: `com.aniarab.app.debug`) |
| Deep links | `fuwastream://…` | documented as `aniarab://…` (manifest still registers `fuwastream://` for compatibility) |
| Launcher icon | upstream mark | **Æ** mark traced from `docs/brand/aenima-icon.svg`; adaptive icon + legacy PNGs |
| Debug build | upstream icon | **orange Æ + DEV** icon, label **aenima dev** (`app/src/debug/res/`) |
| Update repo | `fuwanime/fuwastream` | `d3ffen/aenima` (`BuildConfig.UPDATE_REPO`, overridable) |
| Crash reports | upstream issues | <https://github.com/d3ffen/aenima/issues/new> |
| Support / heart link | Trakteer | <https://d3ffen.github.io/aenima/#download> |

## 2. Language and locale

- Added full Arabic UI (`app/src/main/res/values-ar/`, 1,000+ strings) and Arabic synopses for titles; full RTL.
- Kept only **Arabic + English**: `values-in` (Indonesian) and `values-zh-rCN` (Chinese) were deleted.
  Remaining resource sets: `values`, `values-ar`, `values-en`.
- First launch defaults to **Arabic** (`ensureDefaultArabicLanguage`, LocaleManager on API 33+, prefs otherwise).
- Settings → Language lists only العربية / English.
- App locale resolution (`AppLocale.kt`) supports only `ar`, `en`.

## 3. Catalogue and sources

### Anime3rb — the only anime catalogue (`data/remote/Anime3rbSource.kt`)

| Purpose | Endpoint |
| --- | --- |
| Home rails | `GET https://anime3rb.com/api/v1/home` → `catalog:seasonal`, `catalog:top-rated`, `catalog:classics`, `latest_titles`, `latest_videos` |
| Newest additions / browse | `GET /api/v1/titles?page=N` |
| Search | `GET /api/v1/search?q=<q>` |
| Title detail + episodes | `GET /api/v1/titles/<slug>` |
| Genres | `GET /api/v1/genres` |
| Playback | episode page → signed `video_url` (`video.vid3rb.com/player/…`) → `video_sources[]` (1080p/720p/480p; premium entries skipped) |

Fork behaviour: single-flight home request (`arabicHome()`), 5-minute memory cache, disk cache
(`filesDir/a3_cache/home.json`, `browse1.json`) and a cache-first Home loader on failure; 503 retry; home rails are
built from the 3rb payload instead of the legacy Indonesian API.

### Manga — 3asq only

- `3asq.online` (العاشق) is the only manga source exposed; `MangaRepository` browse/search route to 3asq and Arabic
  chapter language only.
- Other upstream manga adapters remain in the tree (GPL source preservation) but are not listed in Explore.

### Anime Slayer

- `AnimeSlayerSource` added as an Arabic source adapter (stream resolution + details). Catalogue pages in Explore
  come from Anime3rb only.

### Explore

- Explore is **3rb / 3asq only**: anime side uses `anime3rbBrowse` / `searchAnime3rb` with paging (`page=3…`);
  manga side uses `searchArabicOnly`; Kuramanime, AnimeKompi, Otakudesu, RajaDonghua and Donghua are no longer loaded
  in Explore (`ExploreViewModel` rewritten).

### Removed / restored UI data

- **Views counters removed**: the "0 views" row appears nowhere — Home rails captions, Home grid, detail stats,
  episode rows, Schedule.
- Removed the *Most popular / Most watched* rail; *Newest additions* is the Anime3rb-driven rail with subtitle
  (`home_newest_additions`, `home_newest_additions_subtitle`).
- **Schedule tab restored** (`SHOW_SCHEDULE_TAB = true` in `FuwaNavHost.kt`): weekly airing schedule from AniList
  `airingSchedules` (`data/meta/AniListScheduleRepository.kt`, query in `AniListApi.kt`), each entry resolved to the
  Anime3rb title with the same name (romaji/English/alternative) and `nextAirTime` filled; AniList-only entries are
  dropped so every card opens a playable 3rb detail. (The legacy `xyz-api.animein.net` schedule answers with a
  Cloudflare challenge and Animekompi is not in this catalogue.)

## 4. Player

- Decoder fallback + constant-bitrate seeking; gesture lock guards for video gestures.
- **Auto-play next episode**: 5-second countdown pill near the end (`NEXT_COUNTDOWN_MS = 5_000L`,
  `watch_next_countdown`, `watch_cancel`), end overlay counts 6→5; respects `autoPlayNext` and the sleep timer
  (`autoPlayAllowed` in `SleepTimer.kt`); sleep timer and custom minutes remain.
- **RTL**: double-tap seek direction, brightness/volume sides follow `LocalLayoutDirection` (`leftSide = (start.x <
  width/2) != rtl`); directional icons (FastForward, FastRewind, SkipNext, SkipPrevious) mirrored with
  `Modifier.rtlMirror()` (`graphicsLayer(scaleX = -1f)` in RTL) since AutoMirrored variants do not exist for these
  glyphs in this Compose version; `TransportButton(..., mirror = true)`.
- Episode download row gained pause/resume buttons; failed download visible with Retry; ADM hand-off snackbar.

## 5. Downloads

- **Built-in parallel Range downloader** — `data/ParallelDownloader.kt`: part files `.partN`, throttle 250 ms,
  `Outcome.Done/Failed(retryable)`, pause/cancel sets.
- **Serial DownloadManager queue** with per-file link re-resolution at its turn (signed URLs expire).
- Pause / resume per episode (`DownloadRepository.pause/resume/retry`), `PAUSED`/`FAILED` states, failed rows keep their
  parts and stay visible; `enqueue` reuses existing rows without deleting parts.
- **ETA**, speed in the list, `download_eta_left`, progress in a **notification** (`DownloadNotifier`, channel
  `downloads_progress`, id `0x0D01`, min interval 900 ms, cancelled when the queue empties).
- **Wi-Fi-only**: `DownloadRepository.onWifi()` (TRANSPORT_WIFI/ETHERNET); pump parks while `wifiOnly && !onWifi()`
  (poll `WIFI_POLL_MS = 3_000L`), retries wait for Wi-Fi.
- **Settings → Downloads**: threads 1/2/4/6/8 (`mine_download_threads`) and engine built-in / ADM
  (`mine_download_engine`, ADM only shown when `com.dv.adm` is installed) with batch progress.
- Removed the first-run permission screens and the "Restore backup" banner.

## 6. Manga reader

- Default reader mode changed `WEBTOON` → **`RIGHT_TO_LEFT`** (paged RTL) in `MangaReaderScreen.kt` (both the state
  initial value and the stored-preference fallback).
- Default tap zones changed `OFF` → **`EDGES`** (`SettingsStore.mangaTapZones`); pinch zoom (`ReaderZoom.kt`),
  double-page spreads on tablets (`DUAL_PAGE`, `DUAL_PAGE_RTL` in `effectiveReaderMode`), chapter arrows use
  `Icons.AutoMirrored.Rounded.*`.
- WEBTOON chapter parser fix (`parseWebtoonEpisodes`: each object is read from its own slice; a missing number/link is
  skipped instead of borrowing the neighbour's link) and `distinctBy { it.id }` in
  `MangaModels`, `MangaDetailScreen`, `MangaReaderScreen` — fixes the duplicate-key crash.

## 7. UI / theme

- Theme ported from upstream 4.2-era: **Obsidian** dark (`#0B0A0F`), **Lavender** primary, **Sakura** manga accents
  (`ui/theme/Theme.kt`, `AnimeTheme.kt`, `ModeAccent.kt`, `ModeAccentTest.kt`), AMOLED black support.
- Added `FuwaChip`, `MicroPill`, `LiveDot` (upstream `Components.kt`); detail genre row shows 5 chips + `+N` expand
  (`DetailScreen.kt`).
- Added `AniListScheduleRepository` and AniList model fields (`coverImage`, `description`, `status`, `genres`,
  `airingSchedules`, `FuzzyDate.month/day`) used by the Schedule tab.
- Removed first-run screens, restore banner; What's new dialog updated
  (`whats_new_body_current`); views removed; About & credits page published inside the app
  (Settings → About → About Ænima: FuwaStream credit, GPL-3.0, third-party notices, contact & repository).

## 8. Imported from upstream after the baseline (manual ports)

| Upstream commit | Ported change |
| --- | --- |
| `9019ddb` | WEBTOON duplicate chapter key crash fix + `distinctBy` chapter lists |
| theme files (4.2-era `Theme.kt`, `AnimeTheme.kt`, `ModeAccent.kt`) | new palette and manga accent roles |
| `Components.kt` (`FuwaChip`, `MicroPill`) | chip component look, detail genre chip row |

Not imported (deliberately): profile XP/quests/levels/rewards, comment threads, username changes and avatars,
Trakteer donation UI/leaderboard/goal bar/Supporter border, public Nobar rooms and lobby, manga source chips and
Komik/Novel toggle, the AniList "Coming Soon" shelf/AniList-only detail page, the full Home/Explore layout overhaul
of upstream 4.2 (the fork keeps its Arabic rails).

## 9. Tests and QA

- Unit tests updated for the fork's resources and English default: 1,100+ tests (Robolectric + JVM) covering parsers,
  repositories, the string completeness of `values-ar` against default `values`, the third-party host table and the
  legal about text (FuwaStream credit + GPL-3.0).
- `strings_mine.xml` additions (all three locales): `watch_next_countdown`, `watch_cancel`, `watch_resume`,
  `watch_fastest` (unused in this release), `download_eta_left`, `download_notification_*`, `home_newest_additions*`,
  `whats_new_body_current`, `mine_download_threads`, `mine_download_engine*`, `legal_about_upstream`.

## 10. Build notes

```bash
# debug (com.aniarab.app.debug, "aenima dev", orange Æ DEV icon)
./gradlew :app:assembleDebug -PskipRust=true

# tests
./gradlew :app:testDebugUnitTest -PskipRust=true

# signed release (keystore never in this repo)
export KEYSTORE_PATH=/secure/path/aenima.jks KEYSTORE_PASSWORD='…' KEY_ALIAS=aenima
VERSION_CODE=13 VERSION_NAME=1.0.12-ar \
  ./gradlew :app:assembleRelease -PabiSplits=false -PskipRust=true
```

See the top-level [README](../README.md) for the user-facing description, credits and licence.

## 11. Version 1.2 — Murasaki UI port (2027-01-01)

Ported the upstream Murasaki redesign (upstream commits `f8aa758`, `0a6e6c3`, `ff69625`, `14e829e`, plus the
detail-page layout from `3e4407e`) on top of this fork. The fork's catalogue (Anime3rb + 3asq), Arabic/English
strings, downloader features and "no views counters" rule stay unchanged.

- **Theme (`ui/theme/`)**: `Theme.kt`, `AnimeTheme.kt`, `ModeAccent.kt` replaced with the upstream Murasaki
  versions; new `ShelfColors.kt` (per-mode shelf palette: header/stage/glow/floor/spine/button/layers/navBar, anime
  versus manga shelves, AMOLED variant); `LocalMurasaki` (fixed dark palette when dynamic colour is off),
  `BlackPages` (settings pages black in the app's own dark palette), `PanelShape`. Widget + window colours updated
  (`values/colors.xml`, `values-night/widget_colors.xml`). Light theme unchanged.
- **Home (`ui/home/`)**: new `ShelfHero.kt` (3D looping poster shelf), `ShelfGeometry.kt`, `HomeLayers.kt` (pinned
  shelf + stacked purple box layers + `LocalHomeLayerTracker`), `HomeRows.kt` (`TodayStrip`, `PopularCapsules`),
  `TodayLineup.kt` (NEXT/LATER/AIRED/UNKNOWN phases, Jakarta clock), updated `HeroSize.kt`. `HomeScreen.kt` rebuilt
  in the layered structure using this fork's rails (airing, top rated, classics, newest additions, latest); the
  1.0.13 duplicate-key fix for the latest rail is kept (`distinctBy { anime.id }`). `HomeViewModel.kt` now carries
  `favoriteIds` + `toggleFavorite` for the shelf's favourite button and a `today` lineup fetched from the AniList
  schedule (`AniListScheduleRepository`) resolved to Anime3rb titles.
- **Navigation**: floating glass capsule bottom bar (`NavCapsule = RoundedCornerShape(36.dp)`, shadow, outline,
  Haze `tintedGlass`, shelf nav colours), `LocalHomeLayerTracker` provider, content `hazeSource` while the bar is
  visible; `ModeTopBar.kt` takes its header colour from the shelf (`tint`); Settings / Storage / Source status
  routes wrapped in `BlackPages`.
- **Library (`ui/library/`)**: new `LibraryHeader.kt` (pinned tab row, title/weekly line scroll away, dividers,
  `LibraryFilterSheet` for status + sort, `WeekLine`, `LibraryBody`, `LibraryFrame`); `LibraryScreen.kt` merged
  with the new header while keeping the fork's download list (pause/resume, ETA, running-speed text) and
  `pauseDownload`/`resumeDownload` on the view model.
- **Components (`ui/components/`)**: upstream `Components.kt`, new `Frosted.kt`, `ProgressLine.kt`; `PosterCard` /
  `PosterRow` gain the `flat` style (22dp poster), `ProgressLine` used on continue-watching cards.
- **Anime detail (`ui/detail/DetailScreen.kt`)**: new Episodes / About tabs (`PrimaryTabRow`), top-bar Share button
  + `ui/share/ShareTitleDialog.kt` / `TitleShareCard.kt` (Ænima wordmark, `aenima-*.png`, share link to
  `https://d3ffen.github.io/aenima/`), solid-bar threshold 180dp, `FuwaChip` page-range chips, Murasaki poster-wash
  guard. Still no view counters (fork rule) and no comments section (not in this fork).
- **Player / Schedule / Manga**: new `ui/player/PlayerLook.kt` (`PlayerTheme`, `PlayerTitleBlock`, calmer purple
  page, episode label/button colours) + `PlayerScreen.kt` updated; new `ui/schedule/ScheduleLook.kt` (sink gradient,
  transparent tab colour, divider, `SchedulePages`) + `ScheduleScreen.kt` updated; `MangaHome.kt` gets the
  `ShelfHero` manga hero.
- **Strings**: `home_live_next`, `home_live_aired`, `mine_filter_sort`, `share_title`, `share_caption`,
  `share_latest_episode`, `share_failed` added in `values`, `values-en`, `values-ar`; `whats_new_body_current`
  now holds the 1.2 notes.
- **Tests**: `ModeAccentTest` replaced with the upstream Murasaki contrast tests; `HeroItemsTest` keeps the
  duplicate-id regression test; the Ænima wordmark still comes from `wordmark_brand`/`wordmark_suffix` resources so
  `HardcodedUiTextTest` passes. Full suite green (1,127 tests, 4 skipped).
- **Version**: 1.2 (versionCode 16), signed universal APK `aenima.apk` on release `v1.2`.

## 12. Version 1.3 — Anime3rb filters + Mirai Anime schedule (2027-01-01)

- **Explore filters now reach the Anime3rb API.** `GET /api/v1/titles` accepts `type=` (lowercase site slugs: tv, movie,
  ova, ona, special, tv-special, music, unknown, cm, pv), `status[]=running|finished` (array form), `sort_by=rate|name|
  release_date|addition_date` + `sort_dir`, and one `genre=` slug. The Explore chips were previously applied to the newest
  page client-side; they are now sent: Popular → `sort_by=rate&sort_dir=desc`, Title → `name asc`, Latest →
  `addition_date desc`, Airing/Finished → `status[]`, and the selected genre's slug. Type chips are limited to the 3rb
  types for anime (series/movie/ona/ova/special) and to manga types when the manga kind is on.
- **Arabic genre names.** `Anime3rbParse.toAnime` keeps the payload's Arabic `genres[].name` (أكشن، شونين، غموض…)
  instead of title-casing the English slug. Explore's genre sheet lists the 77 genres from `/api/v1/genres` with their
  Arabic names (cached in memory in `Anime3rbSource.genres()`); Home's `QuickGenres` use the matching Arabic names.
  Mature detection (`MATURE_ANIME_GENRE_KEYS`) also knows the Arabic explicit genre names (إيتشي، ايروتيكا، …).
- **Anime detail from the full 3rb payload.** The About synopsis uses the full `plot` (list rows keep `plot_summary`);
  `released_at` fills `airedStart`; `age_rating`, `release_season` and Studio (first `creators[]` studio) appear in the
  info grid; `recommendations[]` feed the "similar" rail; `related_titles[]` fill the related/seasons rail.
- **Episode rows** show the Arabic episode title, length from `duration_seconds`, a filler marker from `is_filler`, and a
  "merged" note when `merged_count > 1`.
- **Schedule source is now Mirai Anime** (`https://miraianime.net/schedule/`). `MiraiScheduleRepository` reads the page's
  inline `schedule_vars.nonce`, POSTs `action=get_anime_schedule&day=all&_ajax_nonce=<nonce>` to `admin-ajax.php`,
  parses the week's cards (title, Arabic day, Riyadh time from `data-airing`, next episode), and resolves each title to
  an Anime3rb entry (exact normalised title/alternative name, or the base name without a "2nd Season"/year suffix)
  before showing it. The Schedule tab and the Home "today" strip use it; "today" and the lineup clock use Asia/Riyadh.
  Titles only on Mirai Anime (no 3rb match) are dropped, as before with AniList-only titles.
- **Privacy**: `miraianime.net` added to `THIRD_PARTY_HOSTS` and `docs/legal/privacy.md`.
- **Version**: 1.3 (versionCode 17).
