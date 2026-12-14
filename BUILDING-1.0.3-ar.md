# Ænima 1.0.3-ar — source + APK

Private test repository. Contents:

* the full Android source of the **1.0.3-ar** build (commit `9cc281b`, branch `ar-sources-anime3rb-3asq`);
* **`aenima-1.0.3-ar.apk`** — the signed universal APK of that build (arm64-v8a · armeabi-v7a · x86 · x86_64,
  versionName `1.0.3-ar`, versionCode 4, 7,557,861 bytes);
* `PROJECT-MAP.md` — architecture map (written for the `master` line, see the note below);
* `SOURCE-COMMIT.txt` — provenance.

## What is in this build

* Home rails: **Most watched** (Anime Slayer `top_anime`), **Now Airing** (`currently_airing`), **Most popular**
  (3rb + Anime Slayer), **Latest Episodes**;
* Settings → About → **Updates** row (checks `d3ffen/aenima` releases);
* backup section removed (folder, auto, backup now, restore, WebDAV, QR);
* anime = Arabic catalogues only (Anime3rb + Anime Slayer); manga = **3asq only**;
* Schedule tab hidden, legal/about/support rows hidden;
* Ænima branding: label `aenima`, wordmark `Æ` + `nima`, traced Æ icon.

## Install the APK

Download `aenima-1.0.3-ar.apk` from this repo (or from the Releases page) and open it on the phone; allow
"install from this source". It installs as `com.aniarab.app` and **replaces** an older 1.0.x install (same signing key).

## Build it yourself

Requirements: JDK 21, Android SDK with `platforms;android-37.0` + `build-tools;37.0.0`, the bundled Gradle wrapper.

```bash
export JAVA_HOME=$HOME/.local/opt/jdk21
export ANDROID_HOME=$HOME/Android/Sdk

# release (needs a keystore; the build refuses to fall back to the debug key)
export KEYSTORE_PATH=$HOME/keystores/aenima.jks KEYSTORE_PASSWORD=… KEY_ALIAS=aenima
export VERSION_CODE=4 VERSION_NAME=1.0.3-ar
./gradlew :app:assembleRelease -PabiSplits=false -PskipRust=true --console=plain
# → app/build/outputs/apk/release/app-release.apk

# debug (what you want while developing)
./gradlew :app:assembleDebug -PskipRust=true --console=plain
adb install -r -d app/build/outputs/apk/debug/app-arm64-v8a-debug.apk

# tests
./gradlew :app:testDebugUnitTest -PskipRust=true --console=plain
```

`VERSION_CODE=4 VERSION_NAME=1.0.3-ar` is what makes the build report 1.0.3-ar — the project defaults to
`3.6.0` / `43006000`.

## Note on the two lines

This branch is **not** `d3ffen/aniarab`'s `master`. `master` carries a different Arabic provider layer
(`data/arab/`, chain AnimeSlayer → Anime4Up → WitAnime, URL ids, Arabic subtitles). `PROJECT-MAP.md` documents
that line; for this build the providers are the classes `Anime3rbSource` + `AnimeSlayerSource` in
`app/src/main/java/com/fuwanime/data/remote/`.
