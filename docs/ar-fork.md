# AniArab — الأَنمي العربي — Arabic fork of FuwaStream

This repository is a fork of [`fuwanime/fuwastream`](https://github.com/fuwanime/fuwastream) (GPL-3.0) rebuilt as an
Arabic-first anime app. The engine, player, downloader, library, widgets and settings are upstream code; this fork
changes **the language**, **the catalogue** (Arabic sources instead of Indonesian ones) and **the branding**.

Upstream commit this fork started from: `33057a2` (v3.6.0).

---

## 1. What changed

| Area | Upstream | This fork |
| --- | --- | --- |
| App name / label | FuwaStream | **FuwaArab** (`values/`, `values-ar/`) |
| Application id | `com.fuwanime.app` | **`com.aniarab.app`** |
| Deep links | `fuwastream://nobar/CODE`, `fuwastream://anilist` | **`aniarab://nobar/CODE`**, `aniarab://anilist` |
| Updater repo | `fuwanime/fuwastream` | **`d3ffen/aniarab`** (`UPDATE_REPO` override still works) |
| Remote source manifest | `raw.githubusercontent.com/fuwanime/fuwastream/main/sources.json` | **`raw.githubusercontent.com/d3ffen/aniarab/main/sources.json`** |
| Primary video source | legacy animein.net API + Otakudesu / Kuramanime / Animekompi / RajaDonghua | **Anime3rb (anime3rb.com)** first, Indonesian sources disabled in `sources.json` |
| Manga sources | Shinigami · Komiku · WEBTOON · KakaManga · MangaPark · Rawkuma | **3asq (3asq.online, Arabic)** first, then the upstream six |
| UI language | Indonesian (default), + ms / en / zh-CN | **Arabic** (`values-ar/`, 13 files, 1052 strings) + all upstream locales |
| Locale list | id, ms, en, zh-CN | **ar**, id, ms, en, zh-CN |
| Contact / crash reports / privacy table | fuwanime | `d3ffen/aniarab`, hosts table updated |
| WebDAV backup folder | `FuwaStream` | `FuwaArab` |

RTL needs no extra work: `android:supportsRtl="true"` was already in the manifest, so Compose mirrors automatically
once the Arabic resources are selected.

## 2. The new source: Anime3rb

`app/src/main/java/com/fuwanime/data/remote/Anime3rbSource.kt` (pure Kotlin, no Rust core change needed).

| Purpose | Request |
| --- | --- |
| Catalogue (newest first) | `GET /api/v1/titles?page=N[&type=tv]` → `{data[], meta{current_page,last_page}}` |
| Search (Arabic + romaji) | `GET /api/v1/search?q=<q>` |
| Detail + full episode list | `GET /api/v1/titles/<slug>` → `data.episodes[]` with Arabic titles, durations, stills |
| Genres (Arabic names) | `GET /api/v1/genres` |
| Stream | `GET /episode/<slug>/<n>` → escaped JSON with a signed `video_url` → `video.vid3rb.com/player/<uuid>?token=…` → `var video_sources = [{src,label,res,premium}]` |

Stream tiers as returned by the player: `1080p Premium` (paid, empty `src` — skipped), `1080p`, `720p`, `480p`
(free, token-signed MP4, per-request `expires`). Because the tokens expire, the existing per-episode stream cache
(`Coalescer`, no long-lived cache for stream URLs) stays correct.

Field mapping (matters, the app's filters are string-based):

| Anime3rb field | App model | Why |
| --- | --- | --- |
| `name`, `plot_summary`, `episodes[].name` | `Anime.title`, `synopsis`, `Episode.title` | stays Arabic — this is the product |
| `poster_url` (`poster_url` is often null in detail) | `poster`, `cover` | list payload carries it, detail falls back |
| `released_at` | `year` | first 4 digits |
| `status` (`running`/`finished`) | `ONGOING` / `COMPLETED` / `UPCOMING` | `Anime.isOngoing`, `statusLabel()` |
| `type.slug` (`tv`, `movie`, `ona`, `tv-special`) | `SERIES` / `MOVIE` / `ONA` / `SPECIAL` | `TypeFilter.matches()` compares raw strings |
| `genres[].slug` | `Action`, `Slice Of Life`, … | genre chips/filters come from the legacy English catalogue; Arabic labels there would empty every filtered list |
| `age_rating`, `resources`, `bulk_download`, `comments` | ignored | unused by the fork |

Wire-up, all inside the existing multi-source architecture:

* `AnimeRepository` — new constructor parameter `anime3rb`, new `anime3rbBrowse / anime3rbLatest / anime3rbSearch /
  anime3rbGenres`, plus `a3:` branches in `loadDetail`, `episodePage`, `searchEpisodes`, `locatePage`, `loadStream`.
* `catalogueBranches` — `a3` is **first**, so Arabic is chosen before any other catalogue for fallback streams.
* `FuwaApp` — `Anime3rbSource(httpClient, base = remoteBase("a3", Anime3rbSource.BASE))` (host can be moved by
  `sources.json` without shipping an APK).
* `ExploreViewModel` / `ExploreScreen` — a third additive source next to Kuramanime / Animekompi / Otakudesu; its
  results merge first (`a3 + od + legacy + kr + ak`).
* `sources.json` — `"a3": {"enabled": true}` with `od / kr / ak / rj` set to `false` (Indonesian subtitles are dead
  weight for Arabic users). Flip any of them back to `true` if you want the fallbacks.

ID scheme: `a3:<slug>` for a title, `a3:<slug>:<number>` for an episode; stored history / downloads stay stable.

## 2b. The new manga source: 3asq (العاشق)

`app/src/main/java/com/fuwanime/data/manga/Manga3asqSource.kt` — id prefix `3s`, registered **first** so Arabic wins
search/merge ties. Madara 7.1.5 on WordPress, so listings are HTML and chapters are AJAX:

| Purpose | Request |
| --- | --- |
| Search | `POST /wp-admin/admin-ajax.php` `action=wp-manga-search-manga&title=<q>` → JSON `{success, data:[{title,url}]}` |
| Browse | `GET /manga/[page/N/]?m_orderby=latest\|views` → 21 `div.page-item-detail` cards |
| Detail | `GET /manga/<slug>/` → `post-title h1`, `.summary_image`, the Arabic info rows (أسماء أخرى / الكاتب / التصنيفات / النوع / سنة الإصدار / الحالة), `.manga-excerpt` |
| Chapters | `POST /manga/<slug>/ajax/chapters/?t=<page>` → 50 `li.wp-manga-chapter` per page; page 1 carries the pagination, the rest are fetched concurrently |
| Pages | `GET /manga/<slug>/<chapterSlug>/` → `img.wp-manga-chapter-img` `data-src` (the attribute value has a stray leading space — trimmed) |

Note: `admin-ajax.php?action=manga_get_chapters&manga=<id>` is nonce-guarded on this install and answers 400, while the
per-manga `ajax/chapters/` route above answers normally. Chapter ids are `3s:<slug>/<chapterSlug>`, which is exactly the
site's reader path, so `pages()` needs no extra lookup. Dates: `26 نوفمبر، 2026` is parsed, relative `منذ يومين` is 0.

Wiring: `MangaRepository` gained the `manga3asq` parameter, the source is first in the default registry and in
`MANGA_SOURCE_IDS`, Arabic results are merged **first** in `browse()` (grid) and in the Manga-chip search
(`searchIndonesia` / `searchIndonesiaPaged`), `MangaSourceUi` maps `3s` → label/credit strings, `SourceStatus` knows the
name, `sources.json` ships `"3s": true`, and `3asq.online` is in the host table + `docs/legal/privacy.md`.

## 3. Arabic UI

`app/src/main/res/values-ar/` mirrors the upstream split resources one file per upstream file, same names, same order,
same placeholders:

```
strings.xml  strings_browse.xml  strings_common.xml  strings_legal.xml  strings_manga.xml
strings_mine.xml  strings_profile.xml  strings_reading.xml  strings_source_status.xml
strings_system.xml  strings_ux.xml  strings_watch.xml  strings_webdav.xml  strings_widgets.xml
```

Conventions used in the translation: Modern Standard Arabic, no diacritics/tatweel, Western digits, brand names
(AniList, Shinigami, MangaTranslate, WebDAV…) stay in Latin script, `%1$s / %2$d / %%` untouched, `<plurals>` kept as
the single `other` bucket the sources use.

`res/xml/locales_config.xml` lists `ar` first, so Arabic devices get Arabic on first launch (Android 13+ per-app
language picker included).

## 3b. Watch party (nobar) is off in this fork

`sources.json` carries no `baseUrl` for the `nb` relay, so `nobarHost()` returns null and the watch-party UI stays
hidden. Upstream's Cloudflare Worker is upstream's infrastructure; a rebranded app should not route its users through
it. To turn the feature on, deploy your own worker from `server/nobar/` (`wrangler deploy`, see its README) and add
`"baseUrl": "https://<your-worker>.workers.dev"` to the `nb` entry, then restart the app.

## 4. Build

```sh
# JDK 21+, Android SDK with platform 37
./gradlew :app:assembleDebug -PskipRust=true        # Kotlin-only core, no cargo needed
./gradlew :app:assembleDebug                        # full build, needs cargo + cargo-ndk
# release (upstream rule: no debug signing)
KEYSTORE_PATH=… KEYSTORE_PASSWORD=… KEY_ALIAS=… ./gradlew :app:assembleRelease
```

`VERSION_CODE` / `VERSION_NAME` / `UPDATE_REPO` env vars work as upstream documents.

## 5. Still to do before shipping

1. **Home / Beranda feed is still the legacy catalogue.** The home screen is fed by the old animein.net API
   (`AnimeApiService`). To make home fully Arabic, point `HomeViewModel` rails at `anime3rbBrowse/Latest` (or at
   `/api/v1/home` rails: أنميات الموسم، الأعلى تقييمًا، أعمال كلاسيكية، آخر الأنميات المضافة). Explore/search/streams are
   already Arabic.
2. **Arabic manga is in (3asq), but the Manga tab is still mixed.** Shingami/Komiku/WEBTOON/KakaManga/MangaPark/Rawkuma
   still fill the grid after the Arabic hits; set those to `false` in `sources.json` once 3asq covers your catalogue
   (`"3s"` alone is enough for search + browse). A second Arabic source (e.g. another Madara install) is a copy of
   `Manga3asqSource` with a new id and host.
3. **Brand assets.** `docs/brand/*`, launcher mipmaps and screenshots are upstream's. Generate your own icon/screens.
4. **Donation card.** `TRAKTEER_URL` in `ui/legal/ThirdPartyHosts.kt` now points at this repo; put your own support
   link there or hide the card.
5. **Release signing + your own `sources.json`** must be pushed to `main` of `d3ffen/aniarab` before a release, or the
   kill switch fetches a 404 (harmless: it fails open).
6. **Build verification.** This fork was authored on a machine without the Android SDK/cargo, so no APK was compiled
   here; run the two commands above and expect the usual upstream lint (`NewApi` is fatal in release).

## 6. Licence and obligations

Upstream is **GPL-3.0**; this fork stays GPL-3.0 (`LICENSE` unchanged, upstream authors keep their copyright, the
in-app credits/about text still names FuwaStream and its contributors). If you distribute an APK you must publish the
corresponding source of *this* fork, including your changes.

The app hosts no content: it only lists and plays what the third-party sources serve. `anime3rb.com` /
`video.vid3rb.com` are listed in the in-app privacy/host table (`ui/legal/ThirdPartyHosts.kt`) and in
`docs/legal/privacy.md`, which `ThirdPartyHostsTest` enforces.
