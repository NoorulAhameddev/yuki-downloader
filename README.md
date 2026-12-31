# Yuki Downloader

Android media downloader built with Kotlin and Jetpack Compose, powered by `yt-dlp` and `FFmpeg` via `youtubedl-android`.

## Features

- **Instant URL Probing:** Paste any `yt-dlp`-supported link (or share directly from another app) to inspect available formats and sizes.
- **Format Selection:** Download as **MP4** (video + audio), **MP3** (extracted audio with bitrate selection), or **Original** container.
- **Playlist Support:** Download an entire playlist or selectively filter and pick individual videos.
- **Sequential Background Queue:** Room-persisted download queue running 1 active job at a time through WorkManager with a persistent notification and Cancel control.
- **Scoped Storage Export:** Writes completed files into `Downloads/Yuki Downloader/` via Android `MediaStore` without requiring broad file-system permissions.
- **Power-User Controls:** In-app `yt-dlp` updater (`Stable` / `Nightly`), SponsorBlock segment removal toggle, metadata/thumbnail embedding, extra CLI flags, and per-item `yt-dlp` log inspection. No account or login required.

## Tech Stack

- Kotlin + Jetpack Compose (Material 3, AMOLED Dark + Ice Blue theme)
- `io.github.junkfood02.youtubedl-android:library:0.18.1` + `:ffmpeg:0.18.1` (includes `yt-dlp`, `FFmpeg`, `FFprobe`, and QuickJS `libqjs.so`)
- Room + WorkManager (`FOREGROUND_SERVICE_TYPE_DATA_SYNC`) + Coil + Kotlinx Serialization
- Targets `arm64-v8a` (`minSdk 26`, `targetSdk 35`)

## Building Locally

1. Install JDK 17 and Android SDK (`platforms;android-35`, `build-tools;35.0.0`).
2. Create `local.properties` in the project root pointing to your Android SDK:
   ```properties
   sdk.dir=C:\\Users\\<you>\\AppData\\Local\\Android\\Sdk
   ```
3. Run unit tests and build the debug APK:
   ```bash
   ./gradlew testDebugUnitTest assembleDebug
   ```

## Notice & License

- **License:** Licensed under the **GNU General Public License v3.0 (GPL-3.0)** — see [LICENSE](LICENSE), matching the copyleft requirements of [`youtubedl-android`](https://github.com/JunkFood02/youtubedl-android).
- **Attribution:** Built on [`yt-dlp`](https://github.com/yt-dlp/yt-dlp), [`FFmpeg`](https://ffmpeg.org/), and [`youtubedl-android`](https://github.com/JunkFood02/youtubedl-android) (originally by `yausername`, maintained by `JunkFood02`).
- **Responsibility:** Intended for personal use and offline archiving of content you own or have permission to download. Users are responsible for complying with applicable copyright laws and platform terms of service.
