# Legado with MD3

<p align="left">
  <a href="./README.md">简体中文</a> ｜
  <a href="./English.md">English</a>
</p>

---

## 📖 Introduction

**Legado with MD3** is a Material Design 3–styled refactor based on the open-source project
👉 [Legado (阅读)](https://github.com/gedoor/legado).

In addition to a visual redesign of the UI, this project introduces multiple branch-specific
features.
It is also gradually migrating from the traditional **View system** to **Jetpack Compose**, aiming
to deliver a more modern, smooth, and consistent reading experience.

> [!CAUTION]
> **Important Notes**
>
> Due to the theme system being rebuilt on top of the **Monet engine**, themes from the official
> version are **not compatible** with this fork.
>
> **Devices below Android 12:**
> Custom themes and dynamic color features are currently unavailable.
> This limitation will be addressed after the Jetpack Compose migration is completed.
> (Due to limited developer resources, this process may take a considerable amount of time.)

---

## Porting branch

This repository builds on [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) and keeps the [GPL-3.0 license](LICENSE).

Porting version 1.1.2 is based on upstream 3.26.29 and includes selected fixes and interaction improvements from 3.26.30. The app checks this repository for updates.

- **Cloud Storage & Progress Sync**: S3-compatible backup & object storage (with SigV4 `x-amz-security-token`, virtual-hosted style, and paginated listing), WebDAV recursive directory creation, cross-device reading progress & offline queue replay (with single-device sequential forward reading overwriting the active resume checkpoint in place while preserving history snapshots on device switches, large chapter jumps, or manual rollbacks across Android and Go `web-reader`), chapter cache sync, and cloud library import. [Setup guide (Chinese)](docs/tutorial/cloud-storage.md).
- **Apple Liquid Glass Theme Engine (iOS 26 HIG)** (*Settings → Appearance → Theme Style → Liquid Glass*): Independent selectable Compose theme engine (`ComposeEngine.LiquidGlass`, keeping existing Material / Miuix / Mochi / COUI engines unchanged) built around Apple HIG control-layer vs. content-layer separation. On Android 13+ (API 33+), floating navigation bars, top action orbs, search orbs, spring popovers, sliding bookshelf category pills, concentric bottom sheets/dialogs, and the Reader floating bar render real-time AGSL `RuntimeShader` + `RenderEffect` backdrop refraction (`8.5–14dp` outer-rim bending with distortion-free centers), optional RGB chromatic dispersion, 45° directional specular rim highlights, spring-physics horizontal Liquid Pill dragging, and interactive liquid switches/sliders. Supports Light, Dark (with white status/navigation bar icons even when system theme is Light), and OLED True Black modes, with frosted-glass fallback on Android 8–12 (API 26–32).
- **Self-Hosted Go Companion Services & Docker**:
  - [Standalone Go Web Reader](modules/web-reader/README.md) with Android bookshelf, shelf-order, bookmarks/notes, and reading-history sync, source management, change-source, explore feed, inline chapter images, and S3/WebDAV progress & cache integration.
  - [Go Cloud Manager](modules/cloud-manager/README.md) for WebDAV/S3 browsing, folder creation, batch move/trash/restore/purge, HTTP `Range` downloads, server-side search, thumbnail grid, and live `@font-face` font previews.
  - Ready-to-run Dockerfiles and [Docker Compose stack](deploy/compose.yaml) for both services.
- **Animated Reading Skins** (*Reader Menu → Style → Animated Reading Skin*): 5 original procedural Day/Night skins (*Jade Bamboo*, *Sakura Breeze*, *Ink Mist*, *Starlit Firefly*, *Autumn Maple*) with a distraction-free **Chapter Start Only** default (gentle header artwork and 30fps battery-capped particles appear only on page 1 of each chapter and fade away on page 2+), a **Keep My Original Background Image** toggle, direct picking from existing reading wallpapers or importing custom PNG/JPG/WebP/animated GIF/looping MP4 media with auto-extracted Day/Night menu palettes, a dedicated custom skin manager, and secure `.legadoskin.zip` pack import/export.
- **Lab Enhanced Motion** (*Settings → Lab → Enable Lab → Enhanced Motion*): 4 book open/close transitions (*3D Spine Flip*, *Fluid Spring Zoom*, *Circular Ripple Reveal*, *Silk 3D Parallax*), 3 global page navigation styles, 3 motion speed presets, bookshelf elastic press feedback, and an in-settings interactive live preview card.
- **Typography & Page Turns**: Ported upstream `<ruby>` phonetic annotation rendering & cache upgrade; radial and horizontal ripple page turns ([Reading guide (Chinese)](docs/guide/reading.md#翻页动画)); shared scrollable floating menus in the Material theme.
- See [CHANGELOG.md](CHANGELOG.md) for the full list of additions and fixes on this branch.

### Build from Source

Requires JDK 21, Python 3.11+, Android SDK platforms 36 / 37, and Build Tools 36.0.0 / 37.0.0 (`sdk.dir` in `local.properties` or `ANDROID_HOME`).

```sh
git clone --recurse-submodules --branch porting https://github.com/linhony123654/legado-md3.git
cd legado-md3
python3 scripts/prepare-ui-forks.py
./gradlew :app:assembleAppCoreDebug
```

- Run `./gradlew :app:assembleAppCoreRelease` for the R8-minified Core release APK, or `:app:assembleAppComicDebug` for the Comic variant with local manga OCR/bubble models.
- Run `./gradlew verifyConfigArchitecture` for config/DAO boundary checks and `./gradlew :app:testAppCoreDebugPureJvmUnitTest` for fast parallel pure-JVM unit tests.
- See [UI fork build notes](docs/dev/ui-fork-builds.md) and [deploy/compose.yaml](deploy/compose.yaml) for CI and Docker self-hosting details.

_Updated: 2026-11-29 19:31 +08:00 · Gemini 4 Neon_

## ✨ Branch Features

Compared to the official version, this project provides the following exclusive features:

* **New Theme System:**
  A fully redesigned Material Design 3 UI, with support for **predictive back gestures** and **shared element transitions**.
* **Reading Interface:**
  More personalized reading layouts and menu configurations.
* **Reading Records:**
  Detailed reading statistics with **timeline** and **chapter-based** views.
* **Enhanced Experience:**
  Improved experiences for **comic reading**, **audiobooks**, and **discovery** pages.
* **Bookshelf Layouts:**
  More bookshelf layout options, with dedicated UI optimizations for **tablet devices**.
* **Practical Features:**
  Added book notes and **smart companion groups** (automatically categorizing read / unread books).

---

## 🛠️ Core Features

1. **Custom Book Sources**
   A powerful crawling engine with simple and flexible rules for fetching web content.
2. **Multiple Format Support**
   Supports local TXT and EPUB files, with automatic local file scanning.
3. **Highly Customizable Reading Experience**
   Font, background, line spacing, paragraph spacing, bold text, simplified/traditional Chinese
   conversion, and more.
4. **Content Subscription**
   Not limited to books — subscribe to any content you want to read.
5. **Content Filtering & Replacement**
   Powerful ad removal and content replacement rules.
6. **Page Turning Modes**
   Multiple page turning modes including cover, simulation, sliding, and scrolling.
7. **Fully Open Source**
   Ad-free and continuously improved.

---

## 🤝 Community & Support

The following communities belong to the **original project**.
Due to limited developer availability, this fork currently does **not** have an independent
community.

* **Official Wiki:**
  [Book Source Rule Tutorial](https://mgz0227.github.io/The-tutorial-of-Legado/)
* **Community Channels:**
  [Telegram](https://t.me/legado_channels) ｜ [Discord](https://discord.gg/VtUfRyzRXn) ｜ [Yuque Wiki](https://www.yuque.com/legado/wiki/community)
* **Related Documents:**
  [Disclaimer](https://gedoor.github.io/Disclaimer) 

---

## ❤️ Acknowledgements

Special thanks to the following excellent open-source projects for inspiration and technical
support:

* [gedoor/legado](https://github.com/gedoor/legado) *(the legendary original project)*
* [Luoyacheng/legado](https://github.com/Luoyacheng/legado) *(providing extended features)*
* [Kyant0/AndroidLiquidGlass](https://github.com/Kyant0/AndroidLiquidGlass) *(customizable Liquid Glass AGSL backdrop/lens refraction library for Compose)*
* [komikku-app/komikku](https://github.com/komikku-app/komikku) *(UI inspiration and Compose
  components)*
* [FoedusProgramme/Gramophone](https://github.com/FoedusProgramme/Gramophone) *(UI inspiration and
  View-based cover color extraction)*
* [jordond/MaterialKolor](https://github.com/jordond/MaterialKolor) *(excellent dynamic color
  implementation for Jetpack Compose)*
* [Calvin-LL/Reorderable](https://github.com/Calvin-LL/Reorderable) *(drag-and-drop reordering for
  Jetpack Compose)*
* And many more open-source projects...

_Updated: 2026-11-29 19:31 +08:00 · Gemini 4 Neon_

---


## ⚠️ Disclaimer

This project is a **non-official fork** of Legado and is intended for learning,
personal use, and experimentation only.

