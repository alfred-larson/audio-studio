<img align="right" src="docs/icon.svg" width="44" alt="">

# Audio Studio

Audio editor and music player for Android 8.0+. Adjust speed, tweak effects and trim tracks as they play, without pausing or rendering.

**[Download APK](https://github.com/alfred-larson/audio-studio/releases/latest)** · [Installation and build](#installation-and-build) · [Русский](README.ru.md)

## Editor

| Tool | Controls |
| :--- | :--- |
| Speed | 0.25–2× in 0.001× steps, optional sweep along a custom curve |
| Pitch | −24 to +12 semitones, independent of speed or linked to it |
| Reverb | Mix, decay, pre-delay, damping, width, low cut |
| Bass | Low shelf or peaking, 20–400 Hz, ±24 dB, Q, saturation |
| Volume | 0–300%, fade-in and fade-out up to 60 s each |
| Trim | Keep the selection or cut it out and join the remaining audio |
| 8D Audio | Classic, 360° rotation, stops every 90°, pendulum, X/Y/Z axes |
| Equalizer | 10 bands, 20 Hz–22 kHz, ±18 dB, Q, draggable points |
| Delay | 1–2000 ms, feedback, mix, ping-pong |
| Stereo | Width 0–300%, balance (pan), swap left and right channels |
| Reverse | Entire track or selection |
| Saturation | 0–100% |
| Bitcrusher | 0–100% |
| Filters | Low cut and high cut |
| Compressor | Threshold, ratio, attack, release, makeup gain |
| Limiter | Ceiling from −12 to 0 dB |

- **Presets** for the effects chain, reverb, bass, EQ and speed. Import and export as JSON.
- **Waveform** with up to 12× zoom, sample-accurate trimming, silence removal and color-coded markers.
- **Tempo** · automatic BPM detection, live updates as speed changes, beat snapping and 1–64 beat loops.
- **A/B** · compare two versions, preview the original, undo and redo up to 64 edits.
- **Analysis** · oscilloscope, spectrum, heatmap, vectorscope, RMS, LUFS, True Peak.

<details>
<summary>Presets, effect ranges, editing and audio analysis</summary>

| Group | Presets |
| :--- | :--- |
| Full chain | Slowed + Reverb, Super Slowed, Sped Up, Deep Bass, 8D Space, Old Radio |
| Reverb | Hall, Small Room, Studio, Cathedral, Plate, Cave, Dream |
| Bass | Normal, Sub Bass, Deep Bass, Punch, Warm, Bass Reduction |
| Equalizer | Flat, Bass, Vocal, Bright, Soft, Rock |
| Speed | Swing, Cassette, Tide, Pulse, Ramp, Dive, Two waves |

- Reverb decay 0.1–20 s, pre-delay 0–500 ms, mix and damping 0–100%, width 0–200%, low cut 20–2000 Hz. Delay feedback 0–90%, mix 0–100%.
- Bass Q 0.1–6, EQ Q 0.1–12, bass saturation 0–100%. Low cut 20 Hz–8 kHz, high cut 100 Hz–22 kHz.
- Pan ±100%. 8D controls include direction, speed 0–60 rpm, depth 0–100%, initial angle ±180°, arc 15–360°, pauses 0–5 s and X/Y/Z position ±100%.
- Compressor threshold −60 to 0 dB, ratio 1:1 to 30:1, attack 0.1–200 ms, release 5–2000 ms, makeup gain ±24 dB.
- Tap a value to enter a number. Hold A/B to copy settings between versions. Undo and redo are available.
- Trim at the playhead or move either boundary or the selection by one sample or 1, 10 or 100 ms. Cutting a section joins the remaining parts. Silence thresholds of −60, −48 or −36 dB and automatic loop seam matching.
- Pinch to zoom or hold the waveform to add a marker. Up to 256 named, color-coded markers. Select up to the next marker or the end of the track, then export individual sections.
- Set 30–320 BPM manually, tap the tempo, double or halve it and adjust the beat grid offset.
- Oscilloscope and vectorscope with 12/24/50/100 ms windows, L/R channels, correlation and Side level. Spectrum with peak hold, touch readout of frequency and level, 60/90/120 dB ranges, display refresh rate or 30–240 FPS.
- 400 ms and 3 s maxima, clipping detection and jump to peak. Match −14, −16, −18 or −23 LUFS with the limiter off.
- Processing modes include Quality (Sinc 32 + WSOLA), Performance (cubic interpolation + OLA) and Legacy (linear interpolation + granular processing).

</details>

## Customization

**20 themes** with light and dark modes. Dark Lavender is the default.

| Style | Themes |
| :--- | :--- |
| Liquid Glass | Lavender, Prism, Onyx |
| Material 3 Expressive | AMOLED, Iris |
| Switch between both styles | Bad Trip with five animated scenes |

- 17 animated backgrounds, 55 presets, music-reactive effects, six particle types, custom photos and looping videos.
- 33 built-in fonts, cover art colors, corner radius, opacity, blur and parallax. Rearrange or hide panels, effects, buttons and tabs.
- Interface languages include English, Russian and Ukrainian.

<details>
<summary>More themes, backgrounds, particles and appearance settings</summary>

**14 more themes** · Midnight, Neon, Hologram, Glass, Sunset, Pearl, Ice, Titanium, Depth, Orbit, Porcelain, Mercury, Dawn, Frost.

**Animated backgrounds** · Liquid Metal, Iridescent Chrome, Holographic Waves, Rainbow Fluid, Aurora, Neon Plasma, Metallic Waves, Particles, Mesh Gradient, Nebula Galaxy, Event Horizon, Deepwater Glass, Mercury Droplet, Flowing Foil, Prism Flow, Liquid Onyx, Bad Trip.

- HEX and RGB colors, gradient direction, hue, brightness, speed and music response. Background animations support 60, 90 and 120 FPS.
- In Prism Flow and Liquid Onyx, bass changes the flow speed and treble moves highlights. Bad Trip can play one scene or cycle through all five.
- Snow, stars, pixel stars, fireflies, bubbles and comets with adjustable density and speed. Snow and bubbles respond to device tilt.
- Liquid Glass controls for refraction, chromatic aberration, highlights, tint and edge width from 8 to 164 dp.
- Panel borders, panel and button corners up to 32 dp, filled or outlined buttons, icon style and size. Panel entrance direction, distance, delay and easing.
- The app uses the device language on first launch. Text scale 85–125%, animation speed 50–200%, haptics and battery saver.
- Hold the Audio Studio title to access hidden controls. Reset the layout for a single section or the entire app.

**Fonts** · system, Unbounded, Onest, Inter, Manrope, Rubik, Nunito, Comfortaa, Russo One, Monocraft, JetBrains Mono, Fira Code, IBM Plex Mono, Space Grotesk, Outfit, Orbitron, Exo 2, Rajdhani, Oxanium, Audiowide, Tektur, TikTok Sans, Montserrat Alternates, Rubik Glitch, Tiny5, SN Pro, Jura, Rubik Bubbles, Geist, Handjet, Oswald, Rubik Wet Paint, Gabriela, Pacifico.

</details>

## Music and online features

- **YouTube, SoundCloud and Bandcamp** · search sources separately, preview tracks and download audio directly to the editor.
- **For you** · up to 50 recommendations per source based on your library, favorites and listening history.
- **Lyrics** · embedded lyrics and automatic LRCLIB lookup, timed line and word highlighting, line-by-line translation into 50 languages.
- **Shazam** · identify music from the microphone, another app (Android 10+) or a file. Copy the result or search for the track.
- **Stems (beta)** · vocals, drums, bass and other instruments. Each track has separate effects, volume and trim points. All four share one speed. Some sounds may be missing or bleed into other tracks.

<details>
<summary>Search, recommendations, lyrics and online processing</summary>

- **Search** · toggle sources individually and scroll for more results. Tap to preview. Hold to check a YouTube upload date or copy a SoundCloud or Bandcamp link.
- **Downloads** · yt-dlp, up to 512 MB, artwork and tags. Audio quality depends on the source. Snippets are for preview only.
- **Recommendations** · YouTube Music and SoundCloud suggest tracks, Bandcamp suggests albums. Sources receive a few track titles and artist names or public IDs. The app ranks results locally, filters duplicates and rotates artists.
- **Feedback** · “More like this”, “Not for me” and “Already know it”. Undo a dismissal or reset recommendations. After you tap “Find music for me”, selected sources refresh roughly daily or every six hours with frequent use. Turn this off in Appearance → Themes.
- **Lyrics** · saved text and file tags first, then artist and title or title alone with duration matching. Highlighting follows playback speed. Tap a line to seek.
- **Timing** · pick a version, paste lyrics, mark lines while listening or adjust timestamps in 100 ms steps. Import TXT/LRC/SRT/WebVTT. Export TXT/LRC/SRT with timestamps adjusted for trimming, speed, reverse and offset.
- **Translation** · tap “Translate” to send lyrics to Bilibili Index Translate. Surrounding lines provide context. Translations appear under each line and are saved on the device.
- **Identification** · tap the microphone in Search or choose “Identify a song” in the track menu. App audio requires Android permission and a player that allows capture. For files, the app compares up to three sections. An unofficial Shazam interface receives audio fingerprints. Recordings stay on the device. Hold the copy button to include the artist.
- **Stems** · Studio → Stems (beta) → Separate. The entire track is uploaded without tags to a public [HT-Demucs Space](https://huggingface.co/spaces/Eziamachukwu/Spleeter-HT-Demucs-Stem-Separation-2025). The app shows progress and a time estimate. Saved stems work offline.
- **Mixer** · mute, solo, “No vocals”, reset levels to 100%, master volume and original audio preview. Cutting a section of a single stem leaves silence to keep all tracks in sync.

</details>

## Listening mode

Swipe between tracks in **Artwork**, tap a line in **Lyrics** to seek, or pick the next track in **Queue**.

- Live waveform and spectrum, background playback, sleep timer, repeat, shuffle and up to 10 s of crossfade.
- Playlists, favorites, history, mixes, albums, artists, folders and offline copies.
- Direct HTTPS links, M3U/M3U8, WebDAV, OpenSubsonic, Navidrome and Jellyfin.

<details>
<summary>Library, playlists and home servers</summary>

- Search by title, artist, album, folder or filename with typo tolerance, transliteration and Russian/English keyboard layout correction.
- Android sharing, bulk selection, sorting, pinned playlists and “Play next”. Remove tracks from the library or delete them from the device.
- Reorder tracks in playlists or select a range by holding the first and last tracks. History stores up to 40 tracks and can be cleared or disabled.
- My mix, Rediscover and Offline have up to 30 tracks each. Save any mix as a playlist.
- Notification and lock screen controls, 5 s skips in either direction. Stop at the end of the track or repeat a track or playlist.
- Gapless playback and crossfade for preloaded local tracks and offline copies. Set the sleep timer for 1–120 minutes or the end of the track or selection. An 8 s fade-out is optional.
- Add direct audio links to playlists. Supported files can play in the editor while they download.
- Import and refresh M3U/M3U8 playlists from a file or URL, up to 5,000 HTTPS links and 2 MB. Browse nested WebDAV folders, connect to OpenSubsonic with an API key or use Jellyfin Quick Connect.
- Save tracks and playlists offline, retry downloads or remove offline copies while keeping the links.

</details>

## Export and projects

| Format | Quality |
| :--- | :--- |
| WAV | 16-bit, 24-bit or 32-bit float |
| FLAC, ALAC, AIFF | 16-bit or 24-bit, FLAC compression 0–12 |
| MP3, AAC, M4A (AAC) | 64–320 kbps |
| Ogg Vorbis | Quality from −1 to 10 |
| Opus | 32–510 kbps |

Export a mix, one stem or sections split at markers. Share projects as ZIP files or play them in playlists without rendering.

<details>
<summary>Sample rates, tags and cover art</summary>

- Automatic mode copies unedited audio without re-encoding and saves edited tracks as 32-bit float WAV at 48 kHz.
- Sample rates of 44.1, 48, 88.2 and 96 kHz depend on the format. MP3 supports 44.1 and 48 kHz. Opus uses 48 kHz.
- File size and duration estimates, clipping protection, unadjusted output and optional reverb and delay tails.
- Title, artist, album, year and track number tags for WAV, MP3, M4A, FLAC, ALAC, Ogg Vorbis and Opus. Custom cover art for MP3, M4A, FLAC and ALAC.
- Splitting at markers creates a ZIP with stereo WAV files and an M3U8 playlist. A project ZIP includes the original audio, trim points, markers, beat grid, A/B versions, tags, artwork and stems.

</details>

## Installation and build

In [Releases](https://github.com/alfred-larson/audio-studio/releases/latest), choose `arm64-v8a` for most phones, `x86_64` for x86-64 devices or `universal` for both. Updates preserve your library and projects.

<details>
<summary>Build from source and run tests</summary>

JDK 17, Android SDK 37.0, NDK 28.2.13676358, CMake 3.22.1. Set `ANDROID_HOME` or `sdk.dir` in `local.properties`.

```sh
# Debug APK and unit tests
./gradlew :app:assembleDebug :app:testDebugUnitTest

# Three unsigned release APKs
./gradlew -PsplitApks=true :app:assembleRelease
```

APKs · `app/build/outputs/apk/debug/` and `app/build/outputs/apk/release/`.

**SoundCloud, Bandcamp and native audio tests**

Python 3.10+ and the bundled yt-dlp for offline tests. C++17 and Oboe headers from the Android build for native audio tests.

```sh
python3 -B app/src/test/python/test_site_extractors.py
cmake -S app/src/test/cpp -B build/native-tests
cmake --build build/native-tests
ctest --test-dir build/native-tests --output-on-failure
```

</details>
