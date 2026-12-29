# π-ui for Android

Standalone Android companion for the π-ui Studio and live wallpaper engine. Built with pure Kotlin and the Android framework, with zero third-party dependencies.

## Features

- **Edge-to-edge Studio shell**: full-screen WebView with JavaScript, DOM storage, cookie support and download handling via DownloadManager / MediaStore.
- **Configurable Studio URL**: set any http or https endpoint in the compact `URL` action. The default endpoint is `https://ui.kpihx-labs.com`, stored in SharedPreferences and exposed as a `buildConfigField`, so self-hosted or localhost instances work out of the box.
- **Floating action pill**: two subtle top-right actions, `Wallpaper` and `URL`, on a D1 Obsidienne dark shell with amber accents.
- **Live wallpaper**: `PiUiWallpaperService` plays looping silent MP4 wallpapers, switching automatically between dark and light system themes, and pauses when hidden to save battery.
- **Local MP4 import**: import `wallpaper-dark.mp4` and `wallpaper-light.mp4` through `ACTION_OPEN_DOCUMENT` into the app external files directory. Fallback videos in `/sdcard/DCIM/Pi-UI-Wallpapers/` and `/sdcard/DCIM/K-UI-Wallpapers/` are also detected.
- **JavaScript bridge (`PiUiNative`)**:
  - `applyLiveWallpaper()` opens the Android live wallpaper picker.
  - `downloadAndSetWallpaper(url, theme)` downloads an MP4 to `wallpaper-<theme>.mp4` on a background thread, reloads the wallpaper and dispatches a `piui:wallpaper-ready` event.
  - `getStatus()` returns JSON with dark/light MP4 availability, byte sizes and the current night mode.

## Adaptive Icon

Variant B Sculpted Calligraphic π: white calligraphic crossbar and left leg with an amber `#D4A15E` right leg, centered at 56dp inside the 108dp adaptive icon safe zone over a `#050507` to `#121218` obsidian gradient. Mask-safe on circle, squircle and rounded-square launchers.

## Build

Requires JDK 21, Android SDK Platform 36, Build Tools 36 and the Gradle 8.14.3 wrapper.

```bash
export JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64
export ANDROID_HOME=/home/kpihx/.local/share/android-sdk
./gradlew assembleDebug assembleRelease --offline
```

APKs are written to `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.

## Applying the Live Wallpaper

1. Open π-ui and tap `Wallpaper`, or call `PiUiNative.applyLiveWallpaper()` from Studio.
2. Import dark and light MP4 files using `Wallpaper` or `URL` when needed.
3. Choose π-ui in the Android live wallpaper picker.

## License

Business Source License 1.1. See [LICENSE](LICENSE). Change Date: 2030-12-29. Change License: AGPL-3.0-only.

## Repositories

- GitLab: https://gitlab.com/kpihx-labs/pi-ui-android
- GitHub: https://github.com/kpihx-labs/pi-ui-android
