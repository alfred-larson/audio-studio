<img align="right" src="docs/icon.svg" width="44" alt="">

# Audio Studio

Music player and audio editor for Android 8.0+.

**[Stable APK](https://github.com/alfred-larson/audio-studio/releases/latest)** · [6.31.2 beta](https://github.com/alfred-larson/audio-studio/releases/tag/v6.31.2) · [Build](#build) · [Русский](README.ru.md)

## Effects

| Effect | Parameters |
| :--- | :--- |
| Speed | 0.25–2×, 0.001× steps (sweep along a custom curve) |
| Pitch | −24 to +12 semitones, linked to speed or independent |
| Reverse | Entire track or selection |
| Saturation | 0–100% |
| Bitcrusher | 0–100% |
| Equalizer | 10 draggable bands, 20 Hz to 22 kHz, ±18 dB, Q 0.1–12 |
| Bass | Low shelf / peaking, 20–400 Hz, ±24 dB, Q 0.1–6, saturation 0–100% |
| Reverb | Mix 0–100%, decay 0.1–20 s, pre-delay 0–500 ms, damping 0–100%, width 0–200%, low cut 20–2000 Hz |
| Echo | Delay 1–2000 ms, feedback 0–90%, mix 0–100%, ping-pong |
| 8D Audio | Classic, 360° rotation, stops every 90°, pendulum. Direction, 0–60 rpm, depth 0–100%, starting angle ±180°, arc 15–360°, pauses 0–5 s, X/Y/Z axes ±100% |
| Stereo | Width 0–300%, balance ±100%, channel swap |
| Filters | Low cut 20 Hz to 8 kHz, high cut 100 Hz to 22 kHz |
| Compressor | Threshold −60 to 0 dB, ratio 1:1–30:1, attack 0.1–200 ms, release 5–2000 ms, makeup gain ±24 dB |
| Limiter | Ceiling −12 to 0 dB |
| Volume | 0–300%, independent fade-in and fade-out of 0–60 s each |

<details>
<summary>Presets and algorithms</summary>

- **Custom presets** · save, rename, replace, delete, import and export JSON
- **General** · Slowed + Reverb, Super Slowed, Sped Up, Deep Bass, 8D Space, Old Radio
- **Reverb** · Hall, Small Room, Studio, Cathedral, Plate, Cave, Dream
- **Bass** · Normal, Sub Bass, Deep Bass, Punch, Warm, Bass Reduction
- **Equalizer** · Flat, Bass, Vocal, Bright, Soft, Rock
- **Speed** · Swing, Cassette, Tide, Pulse, Ramp, Dive, Two waves
- **Algorithms** · Quality (32-tap sinc + WSOLA), Performance (cubic interpolation + OLA), Legacy (linear interpolation + granular processing)

</details>

## Editing and analysis

- **Waveform** · 12× zoom, sample-accurate trimming, silence removal, loop seam matching, 256 markers
- **BPM** · automatic detection, speed-adjusted readout, beat grid, snapping and 1–64 beat loops
- **A/B** · two versions, copy settings, 64 undo/redo steps per version, effects bypass
- **Analysis** · oscilloscope, spectrum, heatmap, vectorscope, RMS, LUFS, true peak, clipping

<details>
<summary>Gestures, precision trimming, beats and meters</summary>

- Pinch to zoom, tap to seek, hold to add a marker
- Keep the selection or cut it out and join the remaining parts.
- Trim at the playhead, move edges or the selection, nudge by one sample or 1/10/100 ms
- Silence threshold −60/−48/−36 dB, quiet edges, loop seam matching
- Named, color-coded markers, jump to marker, select to next marker or end, [split into files](#export)
- BPM between time counters, manual entry at 30–320 BPM, tap tempo, ×2 and ÷2, grid offset
- Loop length in beats · 1/2/4/8/16/32/64
- Tap a value for precise input, hold A/B to copy settings
- Oscilloscope and vectorscope · 12/24/50/100 ms, L/R traces, correlation, side energy
- Spectrum · touch readout of frequency and level, peak hold, compensation, 60/90/120 dB range, decay, display refresh rate or 30–240 FPS
- Loudness · 400 ms and 3 s maxima, jump to peak, gain matching to −14/−16/−18/−23 LUFS with the limiter off

</details>

## Lyrics and translation

- **LRCLIB** · automatic lookup by title and artist, title-only fallback, duration matching, manual version selection
- **Lyrics** · embedded text, paste, TXT/LRC/SRT/WebVTT import, TXT/LRC/SRT export
- **Sync** · timed lines and words, tap to seek, manual timestamps, 100 ms offset steps
- **Translation** · 50 languages, line-by-line display, surrounding lines for context

<details>
<summary>Lyrics sources, timing and translation</summary>

- Cover → Lyrics. Saved text and ID3/FLAC/Ogg/MP4 tags first, then LRCLIB. Automatic lookup is on by default.
- Restore embedded lyrics, blur distant lines, mark line starts during playback.
- Export timestamps adjusted for trim, speed, reverse playback and offset.
- Tapping **Translate** sends lyrics to Bilibili Index Translate. Extra slang hints for Russian.
- Hide, cancel or resume translation. Results are saved locally.

</details>

## Search and recommendations

- **Search** · YouTube, SoundCloud, Bandcamp, OpenSubsonic, Jellyfin. Independent source selection, grouped results, more results on scroll.
- **yt-dlp** · preview, download to the editor without re-encoding, artwork and tags, up to 512 MB.
- **For you** · up to 50 tracks per source based on your library, favorites and listening history.
- **Library mixes** · My mix, Rediscover, Offline. Up to 30 tracks, save as a playlist.

<details>
<summary>Local search, track selection and background updates</summary>

- Search by title, artist, album, folder and filename. Typo tolerance, Cyrillic transliteration, digits in place of letters and Russian/English keyboard layout correction.
- Tap to listen. Hold for the YouTube publication date or a SoundCloud or Bandcamp link. Excerpts are for preview only.
- Related tracks from YouTube Music and SoundCloud, related albums from Bandcamp. The **Similar to** menu shows the original track.
- On-device ranking, duplicate filtering and artist rotation. Services receive titles and artists or public IDs for a few tracks. Files, ratings and listening history stay on the device.
- More like this, Not for me, Already know it (hide without rating the artist), undo hide, next mix and reset.
- Background updates after **Find music for me** for selected sources. Roughly daily or every six hours with frequent use. Toggle in **Appearance → Themes**.

</details>

## Player and library

- **Controls** · background playback, notification, lock screen, ±5 s skips, sleep timer
- **Queue** · in order, shuffle, stop at end, repeat track or playlist, preload, gapless playback, 1–10 s crossfade
- **My music** · files, folders, Android media library, playlists, favorites, history, bulk actions, offline copies
- **Network** · direct HTTPS links, M3U/M3U8, WebDAV, OpenSubsonic, Navidrome, Jellyfin

<details>
<summary>Track management, playlists and servers</summary>

- Swipe artwork to preview the next or previous track. Lyrics, queue, file details and duration before and after edits.
- Timer for 1–120 minutes or until the track or selection ends, optional 8-second fade-out. Transitions for ready local and offline tracks.
- Android sharing, albums, artists, folders, sources, sorting and offline filter.
- Create and rename playlists, pin the list, play next, reorder, hold the first and last tracks to select a range.
- Optional history of the last 40 tracks, clear history. Separate **Remove from library** and **Delete from device** actions.
- HTTPS · add links to playlists, play and edit supported files while loading.
- M3U/M3U8 · file or URL, up to 5,000 HTTPS links and 2 MB. Refresh the whole playlist or append new tracks.
- WebDAV · subfolder search. OpenSubsonic · API key. Jellyfin · Quick Connect and access to original files. Music servers support albums, playlists and mixes.
- Offline copies of tracks and playlists, download retries, removal of copies while keeping links.

</details>

## Export

| Format | Options |
| :--- | :--- |
| WAV, FLAC, ALAC, AIFF | 16/24 bit, WAV also supports 32-bit float, FLAC compression 0–12 |
| MP3, AAC, M4A (AAC) | 64–320 kbps |
| Ogg Vorbis | Quality −1 to 10 |
| Opus | 32–510 kbps |

- **Automatic** · original audio without re-encoding, 32-bit float WAV at 48 kHz after edits
- **Split at markers** · ZIP of stereo WAV files and an M3U8 playlist
- **Projects** · saved edits, ZIP transfer, playlist playback without exporting

<details>
<summary>Sample rates, peaks, tags, covers and projects</summary>

- 44.1/48/88.2/96 kHz depending on format. MP3 · 44.1/48 kHz. Opus · 48 kHz.
- Size and duration estimates, reverb and delay tails, clipping prevention, unadjusted output or unrestricted Float32.
- Continuous processing across marker cuts. Tag updates without re-encoding in Automatic mode.
- Title, artist, album, year and track number · WAV, MP3, M4A, FLAC, ALAC, Ogg Vorbis, Opus.
- Original or custom artwork · MP3, M4A, FLAC, ALAC.
- Projects · source audio, trim points, markers, beat grid, A/B edits, tags, artwork. Search, duplicate and restore.

</details>

## Customization

- **Layout** · reorder or hide sections, effects, buttons and tabs
- **Appearance** · 16 themes, light and dark modes, colors from artwork, 33 bundled fonts
- **Background** · photo, muted video loop, 14 animations, 43 presets, music response, particles
- **Styles** · Lavender with Liquid Glass, AMOLED with Material 3 Expressive
- **Panels** · blur, borders, corners, tilt, 3D parallax and scroll animations
- **Languages** · English, Russian, Ukrainian. Automatic selection on first launch.

<details>
<summary>Themes, fonts, backgrounds, particles and interface options</summary>

- Defaults · dark Lavender, Unbounded, 32 dp corners, 2% blur.
- Reset a section or the entire layout. Hold the Audio Studio title to access hidden controls.
- HEX/RGB for both background colors, accent, panels, icons and text. Solid color, vertical or diagonal gradient, glow.
- Liquid Glass · refraction, chromatic aberration, highlights, 8–164 dp rim, tint. Panels · opacity and blur.
- Panel and button corners up to 32 dp. Buttons · filled, tonal, outlined. Icons · rounded, outlined, sharp, 80–125%.
- Panel entry · follow the scroll direction, slide from either side or alternate. Easing, duration, distance and stagger.
- Haptics, animation speed 50–200%, text size 85–125%, language selection in **Appearance → Themes**.
- Background · effect versions, theme colors, hue, brightness, speed, resolution, 60/90/120 FPS, HDR on compatible Android 13+ devices.
- Snow, stars, pixel stars, fireflies, bubbles, comets. Density 10–250%, speed 25–300%. Snow and bubbles respond to tilt.
- Power saving and reduced background effects when hot, with no change to waveform or spectrum refresh rates.

**Themes** · Lavender, AMOLED, Midnight, Neon, Hologram, Glass, Sunset, Pearl, Ice, Titanium, Depth, Orbit, Porcelain, Mercury, Dawn, Frost.

**Backgrounds** · Liquid Metal, Iridescent Chrome, Holographic Waves, Rainbow Fluid, Aurora, Neon Plasma, Metallic Waves, Particles, Mesh Gradient, Nebula Galaxy, Event Horizon, Deepwater Glass, Mercury Droplet, Flowing Foil.

**Fonts** · system, Unbounded, Onest, Inter, Manrope, Rubik, Nunito, Comfortaa, Russo One, Monocraft, JetBrains Mono, Fira Code, IBM Plex Mono, Space Grotesk, Outfit, Orbitron, Exo 2, Rajdhani, Oxanium, Audiowide, Tektur, TikTok Sans, Montserrat Alternates, Rubik Glitch, Tiny5, SN Pro, Jura, Rubik Bubbles, Geist, Handjet, Oswald, Rubik Wet Paint, Gabriela, Pacifico.

</details>

## Installation

[Release APKs](https://github.com/alfred-larson/audio-studio/releases/latest) · `arm64-v8a` for most phones, `x86_64` for x86-64 devices and emulators, `universal` for both. Installing over a previous release preserves your library and projects.

## Build

JDK 17, Android SDK 37.0, NDK 28.2.13676358, CMake 3.22.1. Set `ANDROID_HOME` or `sdk.dir` in `local.properties`.

```sh
# Debug APK and unit tests
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Three unsigned release APKs
./gradlew -PsplitApks=true :app:assembleRelease
```

APKs · `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.

<details>
<summary>SoundCloud, Bandcamp and native audio tests</summary>

Python 3.10+ and the bundled yt-dlp for offline tests. C++17 and Oboe headers from the Android build for native audio tests.

```sh
python3 -B app/src/test/python/test_site_extractors.py
cmake -S app/src/test/cpp -B build/native-tests
cmake --build build/native-tests
ctest --test-dir build/native-tests --output-on-failure
```

</details>
