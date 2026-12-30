<p align="center">
  <img src="docs/icon.svg" width="88" height="88" alt="">
</p>
<h1 align="center">Audio Studio</h1>
<p align="center">An Android music player with a built-in audio editor.</p>
<p align="center">
  <strong>English</strong> · <a href="README.ru.md">Русский</a>
</p>
<p align="center">
  <a href="https://github.com/alfred-larson/audio-studio/releases/latest"><strong>Download APK</strong></a> ·
  <a href="#installation">Installation</a> ·
  <a href="#build-from-source">Build from source</a>
</p>

Open a track, slow down a difficult passage and loop it while you adjust the sound. Save the settings as a preset, come back to the project later or export a new audio file.

## Features

- **Playback** — Build playlists, queue tracks, and switch between gapless playback and crossfade. Follow synchronized lyrics where available.
- **Library** — Play files on your device, open direct HTTPS audio links or connect a WebDAV or Jellyfin library.
- **Search** — In **Search → Where to search**, choose any combination of YouTube, SoundCloud and Bandcamp. Tap a result to listen in Audio Studio. Use the download button to save audio you have permission to edit and open it in the editor. Press and hold a SoundCloud or Bandcamp result to copy its link.
- **For you** — Tap **Find music for me** to get separate recommendations from your selected sources. Audio Studio ranks tracks on your device. Each service receives track titles and artist names or public track IDs. Your audio files stay on your device.
- **Live analysis** — Watch the waveform, spectrum, peak meters and stereo field. The BPM display follows playback speed.
- **Editing** — Trim a section, snap to beats, adjust pitch and speed independently, and compare your changes with the original.
- **Effects** — Shape the sound with EQ, reverb, delay, compression, stereo balance and 8D motion.
- **Export** — Save as WAV, FLAC, ALAC, AIFF, MP3, AAC, M4A, Ogg Vorbis or Opus.
- **Appearance** — Choose a light or dark theme, change the typeface and arrange the editor controls. In **Style → Panels**, adjust background blur and 3D parallax, or switch off panel tilt.
- **Background** — Pick a photo or loop a muted video from your gallery. Add snow, stars, pixel stars, fireflies, bubbles or comets. Choose **Theme** to return to the built-in background. Power saving pauses the effects and keeps the audio meters active.

Background updates begin after you request a mix. Audio Studio aims to refresh it daily, or every six hours if you open the app often. Turn this off in **Appearance → Themes → Update For you in the background**.

Audio Studio chooses a language on first launch and remembers it. You can switch between English, Russian and Ukrainian in **Appearance → Themes**.

## Installation

Audio Studio runs on Android 8.0 or later. Open the [latest release](https://github.com/alfred-larson/audio-studio/releases/latest) and download **one APK**.

| APK | Choose this for |
| --- | --- |
| `arm64-v8a` | Most modern Android phones and tablets |
| `x86_64` | 64-bit x86 devices and Android emulators |
| `universal` | Either of the two architectures above if you are unsure |

Open the downloaded APK and follow the Android installation prompts. To update, install the new APK over the existing app. Your library and projects stay in place.

## Build from source

Use JDK 17, Android SDK 35, NDK 28.2.13676358 and CMake 3.22.1. Set `ANDROID_HOME` or specify `sdk.dir` in `local.properties`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
```

The debug APK is written to `app/build/outputs/apk/debug/`. To generate unsigned release APKs for both architectures and a universal APK, run the following command.

```sh
./gradlew -PsplitApks=true :app:assembleRelease
```

<details>
<summary>Test SoundCloud and Bandcamp offline</summary>

The tests use the bundled yt-dlp and simulated service responses. Run them with Python 3.10 or later.

```sh
python3 -B app/src/test/python/test_site_extractors.py
```

</details>

<details>
<summary>Run the native audio tests</summary>

Build the Android app first so that Gradle downloads the Oboe headers. Then use a C++17 compiler on your computer.

```sh
cmake -S app/src/test/cpp -B build/native-tests
cmake --build build/native-tests
ctest --test-dir build/native-tests --output-on-failure
```

</details>
