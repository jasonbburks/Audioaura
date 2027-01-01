<p align="center">
  <img src="docs/brand/app-icons_versions/app_logo_github.png" width="124" height="124" alt="Audioaura logo" />
</p>

<h1 align="center">Audioaura</h1>

<p align="center">
  <strong>A unified, dark liquid-glass audio client for Spotify, YouTube Music, SiriusXM, Live Radio, Podcasts, and Audiobooks on Android, Android Auto, Android TV, and Wear OS.</strong>
</p>

<p align="center">
  <a href="https://github.com/jasonbburks/Audioaura/releases/latest"><img src="https://raw.githubusercontent.com/rubenpgrady/get-it-on-github/refs/heads/main/get-it-on-github.png" height="54" alt="Get it on GitHub" /></a>
  <a href="https://apps.obtainium.imranr.dev/redirect?r=obtainium%3A%2F%2Fadd%2Fhttps%3A%2F%2Fgithub.com%2Fjasonbburks%2FAudioaura"><img src="https://raw.githubusercontent.com/ImranR98/Obtainium/refs/heads/main/assets/graphics/badge_obtainium.png" height="54" alt="Get it on Obtainium" /></a>
</p>

<p align="center">
  <a href="https://github.com/jasonbburks/Audioaura/releases"><img src="https://img.shields.io/endpoint?url=https%3A%2F%2Fraw.githubusercontent.com%2Fjasonbburks%2FAudioaura%2Fbadges%2Fdownloads.json&style=flat-square" alt="Total Downloads" /></a>
  <a href="https://github.com/jasonbburks/Audioaura/releases/latest"><img src="https://img.shields.io/github/v/release/jasonbburks/Audioaura?style=flat-square&color=1ED760&label=Release" alt="Latest Release" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/jasonbburks/Audioaura?style=flat-square" alt="License: GPL-3.0" /></a>
  <img src="https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 10+" />
</p>

<p align="center">
  <img src="docs/brand/banner_github_potify.png" width="100%" alt="Audioaura Banner" />
</p>

---

## Inside Audioaura

Audioaura brings every listening source into one fast, dark **liquid-glass** interface — with source badges, seamless switching, and zero clutter.

| Area | What's Built In |
| :--- | :--- |
| **Home** | Custom 3-mode greeting (*Account username*, *Custom name/title*, or *Greeting only*), optional **Pin Shortcuts on Home** (reorderable + *Show only my pins*), *Continue Listening* progress card with playback speed pill, and personalized music/podcast shelves. |
| **Search** | Multi-source search across **Spotify Music**, **YouTube Videos & Live**, **Live Radio**, **SiriusXM**, and **Audiobooks**, with quick genre filter chips and a live *Trending Now* rail. |
| **Your Library** | Unified **All / Spotify / YouTube / Radio** filters, pinned *Liked Songs* and fast-loading *New episodes* (with instant removal when played or completed), local files, and **Libby-style Audiobook tags** (*Want to Read*, *Currently Reading*, *Read*, plus unlimited custom tags). |
| **Live Radio & SiriusXM** | Separate horizontal carousels for **SiriusXM** and **Live Radio** (global Radio-Browser + custom MP3/AAC/HLS/OGG/Opus/FLAC streams). Automatic 4-tier station cover resolution plus live Icecast/ID3/Vorbis metadata and original-album artwork lookup (Spotify -> YouTube Music -> MusicBrainz/CAA). |
| **Now Playing** | Cached blurred album-art backdrop with GPU-friendly compositing, **Classic** & **Apple Music** word-synced lyrics, Genius meanings/annotations & translation, **Source / Devices** switcher pill, **Shuffle+** (Fisher-Yates true random shuffle on long-press), compact mini-player, and optional **Auto-PiP** for video & audio. |
| **Transitions & Playback** | Dual-deck Media3 **Smart Crossfade** (`Off`, `Gapless` default, or `1–12s` equal-power blend) with strict bypass for podcasts, audiobooks, radio, repeat-one, and manual skips — plus an optional **YouTube / Lossless stream for Spotify Automix** toggle. Independent persisted speeds for Songs, Podcasts, and Audiobooks, SponsorBlock, and Equalizer / Skip Silence. |
| **AudioAura Jam** | Self-contained collaborative queue with room codes, scannable QR code, LAN web guest UI, automatic off-Wi-Fi cellular relay fallback, host lock/kick controls, and a 1-tap **Start Jam / End Jam** button on Now Playing, Podcasts/Audiobooks, Queue, Drawer, and **Android Auto**. |
| **Android Auto** | 4-tab browse tree (*Home*, *Music*, *Talk & Books*, plus configurable **4th root tab**: *Offline*, *Live*, *Audiobooks*, or *Podcasts*), contiguous **SiriusXM** & **Live Radio** grids, customizable per-section sorting (*Symbols -> Letters -> Numbers* default + custom order), playback resumption, completion dots/progress bars, voice search, and `-15s/+15s` podcast controls. |
| **Audiobook Catch-Up** | Automatic chapter progress tracking, reading-status tagging, inline bookmarks/sleep timer, and optional spoiler-free **AI Catch-Up Recaps** with TTS playback after inactivity. |
| **Stats, Scrobbling & Backup** | Local-first **Listening Stats** ledger (Spotify & YouTube Takeout imports), opt-in **ListenBrainz** & **Last.fm** scrobbling with Android Keystore AES-256-GCM encryption, and unified **Full Backup & Restore (.json)** with optional rolling SAF auto-backup. |

## Audioaura Adaptive Icon Pack

Pick from **7 AudioAura-branded adaptive vinyl icons** inside **Settings -> Appearance -> Themes -> App icon** — complete with Android 13+ Material You `<monochrome>` support and live layered previews:

<p align="center">
  <img src="docs/brand/app_icons_showcase.png" width="100%" alt="Audioaura 7 Adaptive Launcher Icons: AudioAura, Liquid Glass, AMOLED Dark, Midnight Blue, Gold, Light Minimal, Monochrome Slate" />
</p>

## Additional Highlights

- **Two-Way Liked Music Sync** — Keeps newly liked and removed tracks aligned between Spotify and YouTube Music.
- **Extensible & Offline-Ready** — Install user extensions for additional audio sources, downloads, and lyrics, or run in **No account** mode for local music and audiobooks.
- **Battery-First Engineering** — Wake-lock safety timeouts with `try/finally`, 5-minute idle-pause service stop, lifecycle-gated UI loops/backdrop blurs, paused radio metadata polling, and off-screen video surface detachment when PiP is off.
- **Every Form Factor** — Phones, tablets, foldables, **Android Auto**, **Android TV**, and **Wear OS**, plus a resizable 4-layout Now Playing home-screen widget.

## Star History

<a href="https://star-history.com/#jasonbburks/Audioaura&Date">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=jasonbburks/Audioaura&type=Date&theme=dark" />
    <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=jasonbburks/Audioaura&type=Date" />
    <img alt="Star History Chart" src="https://api.star-history.com/svg?repos=jasonbburks/Audioaura&type=Date" />
  </picture>
</a>

## Download & Setup

<!-- RELEASE_LINKS_START -->
### Direct APK Downloads (Latest Release: `v1.5.36`)

| Architecture | Description | Direct Download |
| :--- | :--- | :--- |
| **ARMv8 (`arm64-v8a`)** | Modern 64-bit Android phones & tablets (recommended) | [`Potify-1.5.36-arm64.apk`](https://github.com/jasonbburks/Audioaura/releases/download/v1.5.36/Potify-1.5.36-arm64.apk) |
| **ARMv7 (`armeabi-v7a`)** | Older 32-bit Android devices | [`Potify-1.5.36-arm32.apk`](https://github.com/jasonbburks/Audioaura/releases/download/v1.5.36/Potify-1.5.36-arm32.apk) |
| **Universal** | Both ARMv8 + ARMv7 in one APK | [`Potify-1.5.36-universal.apk`](https://github.com/jasonbburks/Audioaura/releases/download/v1.5.36/Potify-1.5.36-universal.apk) |
| **Android TV** | TV build | [`Potify-1.5.36-TV.apk`](https://github.com/jasonbburks/Audioaura/releases/download/v1.5.36/Potify-1.5.36-TV.apk) |
<!-- RELEASE_LINKS_END -->

### Latest Development Builds (`main`, unwrapped `.apk`)

| Architecture | Direct Download |
| :--- | :--- |
| **ARMv8 (`arm64-v8a`)** | [`Potify-Debug-arm64.apk`](https://github.com/jasonbburks/Audioaura/releases/download/nightly/Potify-Debug-arm64.apk) |
| **ARMv7 (`armeabi-v7a`)** | [`Potify-Debug-arm32.apk`](https://github.com/jasonbburks/Audioaura/releases/download/nightly/Potify-Debug-arm32.apk) |
| **Universal** | [`Potify-Debug-universal.apk`](https://github.com/jasonbburks/Audioaura/releases/download/nightly/Potify-Debug-universal.apk) |
| **Android TV** | [`Potify-Debug-TV.apk`](https://github.com/jasonbburks/Audioaura/releases/download/nightly/Potify-Debug-TV.apk) |

1. Download the APK matching your device above (or browse all builds on [GitHub Releases](https://github.com/jasonbburks/Audioaura/releases)), or track this repository in **Obtainium**.
2. Install on **Android 10+** and sign in with your Spotify account (or choose **No account** for offline/extension playback).
3. Release builds check for in-app updates automatically and anytime inside **Settings -> About**.

## Building

Requires **JDK 17+** and **Android SDK**. The Android project lives in `base/`:

```bash
cd base
./gradlew assembleDebug --no-configuration-cache
./gradlew testDebugUnitTest --no-configuration-cache
```

## Disclaimer & Credits

- Not affiliated with or endorsed by Spotify, YouTube, or SiriusXM. Blocking ads may violate service Terms of Use; use at your own risk.
- Offline downloads are powered strictly by user-installed extensions, not Spotify DRM streams.
- Based on [Revera](https://github.com/caruno-git/Revera), [Orpheon](https://github.com/kota-zo/Orpheon), and [Myspoti](https://github.com/kota-zo/myspoti) (GPL-3.0). See [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md) and [`LICENSE`](LICENSE).
