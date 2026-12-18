# Legado Max · 阅读 Max

<div align="center">

[简体中文](README.md) ｜ **English**

[![License](https://img.shields.io/badge/license-GPL--3.0-blue.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/platform-Android%205.0%2B-3DDC84.svg)](#61-requirements)
[![Status](https://img.shields.io/badge/status-personal%20project-orange.svg)](#2-important-notice--disclaimer)

<img width="125" height="125" src="app/src/main/res/mipmap-xxxhdpi/ic_launcher.png" alt="Legado Max"/>

An ad-free, fully local-first open-source e-book reader for Android<br/>
Inherited from Legado and Sigma (lyc edition), with substantial functional and debugging additions

[Project page](https://loyc.xyz/c/legado.html) ｜ [Issues](https://github.com/Suml-1/Legado_Max/issues) ｜ [Changelog](app/src/main/assets/web/help/md/updateLog.md)

</div>

---

## Contents

- [1. Overview](#1-overview)
- [2. Important Notice & Disclaimer](#2-important-notice--disclaimer)
- [3. Features](#3-features)
- [4. Feature Provenance & Acknowledgements](#4-feature-provenance--acknowledgements)
- [5. Build Flavors](#5-build-flavors)
- [6. Installation & Usage](#6-installation--usage)
- [7. Configuration](#7-configuration)
- [8. Usage Examples](#8-usage-examples)
- [9. Screenshots](#9-screenshots)
- [10. Contributing](#10-contributing)
- [11. License](#11-license)
- [12. Contact & Community](#12-contact--community)
- [13. Related Documents](#13-related-documents)

---

## 1. Overview

**Legado Max (阅读 Max)** is an open-source e-book reader for Android, maintained in the `legado_Max` repository. Its defining idea is that **content sources are entirely user-defined**: book source rules written by users fetch data from web pages, and together with RSS-style subscriptions, local files and online text-to-speech they form a complete reading workflow covering search, serial updates, typesetting and backup.

Key characteristics:

- **Content sources under user control.** The app ships with, hosts and distributes no book content; book sources and subscriptions are imported by the user.
- **No ads, no accounts, local-first.** Bookshelf, reading progress, book sources and themes live on the device and can be backed up locally or to WebDAV.
- **Rule-driven.** Book source rules support declarative selectors (CSS, XPath, JSONPath, regular expressions) and JavaScript, covering search, explore, detail, table of contents and content parsing.
- **Extensible interfaces.** A built-in web service (HTTP / WebSocket), a web API, deep-link import and an MCP service let external tools and agents integrate.
- **Built for long-term use.** Reading records, a heat-map calendar, full backup and cache management help maintain data over time.

This is a **personal reading tool**. It is open-sourced for learning and technical exchange. Please read the notice below before use.

---

## 2. Important Notice & Disclaimer

### 2.1 Development Context

1. This branch was completed by the developer with the assistance of AI programming tools.
2. The developer does not have a computer science background and has not formally studied Kotlin, Java, or fundamentals such as computer organization and architecture.
3. Given the above, the code may be deficient in architectural design, standardization, performance optimization and test coverage. Please be aware of this.

### 2.2 Terms of Use

- This project is a personal reading tool developed for the developer's own use. It is open-sourced solely for learning and technical exchange.
- The developer makes no warranties or guarantees regarding user experience, data security, or device compatibility.
- If you have high expectations for code quality or are concerned about the above, please evaluate carefully before deciding to use this project.

### 2.3 Content and Compliance

- This software is a **reading tool**. It does not provide, host or distribute any books or news content. All content is obtained by the user through self-imported book sources, subscriptions or local files.
- Book sources, subscriptions and the sites they point to are written and maintained by third parties or the user, and are unrelated to the developer. Verify their legality and availability yourself.
- Please respect copyright and support legitimate editions. Any legal liability arising from the use of this software rests with the user.
- This project is provided "AS IS", without any express or implied warranty. The complete terms are in [GPL-3.0](LICENSE).

---

## 3. Features

### 3.1 Additions in Legado Max

On top of everything inherited from upstream, this branch adds or enhances the following:

| Area                          | Features                                                                                                                                                                                                                                                                                                                                                                                                                                                                    |
| ----------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Reading experience            | Adjustable page-turn speed; independent header/footer font settings; wavy and dashed underlines; separate forward/backward pre-download ranges; four reading-record views plus search                                                                                                                                                                                                                                                                                       |
| Debugging and developer tools | Integrated debug console; enhanced code editor (rule quick-jump, rule switching, full-screen editing); TTS source debugging; dictionary and font-weight debug screens; floating debug log ball; redesigned book source check screen; global help search; error line/column highlighting for JS rules                                                                                                                                                                        |
| Data and records              | Heat-map calendar; reading records and URL records; full backup with backup verification; enhanced cache management; bookmark search                                                                                                                                                                                                                                                                                                                                        |
| UI and theming                | HTML cover template engine; application theme management (one-tap day/night switching across top bar, bottom bar and cover collections); top bar management (style, wallpaper, corner radius, tab colors); bottom bar management (layout mode, transition effect, custom icons); paragraph comment bubble management (SVG templates, day/night palettes); cover collections; theme pinning and batch operations; `useWeb` display on the explore page; help document picker |
| Extensibility                 | `@webjs` rule type; smart import; auto update; enhanced JavaScript functions and a JS packages guide                                                                                                                                                                                                                                                                                                                                                                        |

### 3.2 Inherited Core Features

1. Custom book sources with user-defined rules for scraping web data; rules are simple and documented inside the app.
2. List and grid bookshelf layouts, freely switchable.
3. Book source rules support both search and explore; the entire book-finding and reading flow is customizable.
4. Subscriptions for any content you want to follow.
5. Replace-and-purify rules to strip ads and rewrite content.
6. Local TXT and EPUB reading, with manual browsing and smart scanning.
7. Highly customizable reading UI: font, color, background, line spacing, paragraph spacing, bold text, Simplified/Traditional conversion.
8. Multiple page-turn modes: cover, simulation, slide, scroll and more.
9. Online text-to-speech (TTS) and timed reading.
10. Dark mode, E-Ink mode and web service support.
11. Backup to local storage or a WebDAV server.
12. Open source, continuously improved, ad-free.

---

## 4. Feature Provenance & Acknowledgements

Most features here were not written from scratch but built on upstream and peer branches. Every source below is **explicitly credited**; copyright in the relevant code and design ideas belongs to the original authors and contributors.

### 4.1 Project Lineage

| Tier            | Project             | Link                                                                                                      | Notes                                                                |
| --------------- | ------------------- | --------------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------- |
| Original        | Legado / 开源阅读   | [gedoor/legado](https://github.com/gedoor/legado)                                                         | Base framework, reading engine, rule engine, web service             |
| Second tier     | Sigma (lyc edition) | [Luoyacheng/legado-E](https://github.com/Luoyacheng/legado-E) ／ [Gitee](https://gitee.com/lyc486/legado) | Direct upstream of this project                                      |
| Third tier      | Legado Max          | [youfengknight/Legado_Max](https://github.com/youfengknight/Legado_Max)                                   | Main Legado Max line                                                 |
| This repository | Legado Max          | [Suml-1/Legado_Max](https://github.com/Suml-1/Legado_Max)                                                 | Currently maintained repository                                      |
| Sibling branch  | GEd520 branch       | [GEd520/legados](https://github.com/GEd520/legados)                                                       | Parallel Legado Max branch; some implementations compared against it |

### 4.2 Referenced Branches

| Source project  | Link                                                                  | What this project references                                                                                                                                    |
| --------------- | --------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Legado NG       | [joestar817/legado_NG](https://github.com/joestar817/legado_NG)       | JavaScript engine and JS book source work, including the JS source runtime capabilities and the v2 login UI                                                     |
| LegadoT         | [skybbk1001/legadoT](https://github.com/skybbk1001/legadoT)           | Scheduled task management; enhanced Rhino error rendering with line and column locations                                                                        |
| Legado with MD3 | [HapeLee/legado-with-MD3](https://github.com/HapeLee/legado-with-MD3) | Home page feature layout; theme package format compatibility; end-of-line and start-of-line reservation for bubble highlights                                   |
| archive branch  | [rimvoid/legado](https://github.com/rimvoid/legado)                   | Compose-based rewrite of the main shell (bookshelf, explore, subscriptions, profile); first-frame and smoothness techniques; theme package import compatibility |
| Legado R        | [refgd/legado](https://github.com/refgd/legado)                       | Reference implementation for audio/video offline caching                                                                                                        |

> Note: most of the projects above share **no commit history** with this repository. What was borrowed is typically the feature intent, interaction design and algorithmic approach, with implementations rewritten for this repository's theme system and engineering rules. Changes that do port code verbatim are credited in the changelog.

### 4.3 Open-Source Dependencies

Thanks to the following open-source projects:

`org.jsoup:jsoup`, `cn.wanghaomiao:JsoupXpath`, `com.jayway.jsonpath:json-path`, `com.github.gedoor:rhino-android`, `org.htmlunit:htmlunit-core-js` (the HtmlUnit fork of Rhino, Legado custom build), `com.squareup.okhttp3:okhttp`, `com.github.bumptech.glide:glide`, `androidx.media3`, `org.nanohttpd:nanohttpd`, `org.nanohttpd:nanohttpd-websocket`, `cn.bingoogolapple:bga-qrcode-zxing`, `com.jaredrummler:colorpicker`, `org.apache.commons:commons-text`, `io.noties.markwon:core`, `io.noties.markwon:image-glide`, `com.hankcs:hanlp`, `com.positiondev.epublib:epublib-core`, `com.github.Moriafly:LyricViewX`, `io.github.rosemoe:editor`.

### 4.4 Contributors

This repository is a fork, and GitHub does not render the Contributors card on fork repository pages, so the contributor wall is embedded here:

[![Contributors](https://contrib.rocks/image?repo=Suml-1/Legado_Max)](https://github.com/Suml-1/Legado_Max/graphs/contributors)

Avatars include authors of commit history inherited from upstream; the complete list and commit statistics are on the [contributors page](https://github.com/Suml-1/Legado_Max/graphs/contributors).

---

## 5. Build Flavors

The same source tree produces three product flavors with **distinct application IDs that can coexist**. Check which one you are installing:

| Flavor      | Application ID          | Notes                                                      |
| ----------- | ----------------------- | ---------------------------------------------------------- |
| `appLegacy` | `io.legado.app`         | Same ID as the original app; can overwrite it              |
| `appMax`    | `io.legado.app.yuedu`   | **Primary development target**; coexists with the original |
| `appS`      | `io.legado.app.yuedu.a` | Another coexisting application ID                          |

- Official releases cover `appMax` (debug and release), `appS` (release) and `appLegacy` (release).
- Debug builds add an application ID and version suffix, so they can be installed alongside release builds for comparison.

---

## 6. Installation & Usage

> This section describes **scope and prerequisites only**. For step-by-step guidance, refer to the in-app help documentation.

### 6.1 Requirements

| Item         | Requirement                                                                                                      |
| ------------ | ---------------------------------------------------------------------------------------------------------------- |
| OS           | Android 5.0 (API 23) or later; Android 8.0 or later is recommended for full notification and background behavior |
| Architecture | Common ARM / ARM64 devices                                                                                       |
| Network      | Required for online book sources, subscriptions and WebDAV backup; unreachable sites cannot be parsed            |
| Storage      | Free space for imported local books, chapter and media caches, and backups                                       |
| Optional     | Online TTS relies on a system TTS engine; a third-party engine can be installed if the default is unsatisfactory |

### 6.2 Getting the App

- **Official builds**: download from this repository's Releases page and pick the flavor by application ID as described in the previous section; releases are mirrored on Gitee.
- **Building from source**: see [CONTRIBUTING.md](CONTRIBUTING.md) and [`docs/project-rules/build-commands.md`](docs/project-rules/build-commands.md) for the toolchain, flavor selection and verification commands.
- Install packages only from the sources above. Third-party repackaged builds may be tampered with.

### 6.3 Before First Use

- The app **ships with no book content**. On first run you need to import book sources or subscriptions, or add local TXT / EPUB files.
- Book sources are the central concept: they determine what you can search for and read. Read the in-app help and rule documentation before importing third-party sources.
- Book sources and subscriptions are written by third parties; availability changes whenever the target site is redesigned, which is expected.
- **Always make a backup** before upgrading, switching devices or uninstalling. Restore supports both local files and WebDAV.

### 6.4 Overwriting an Existing Install

> ⚠️ **Important**: always back up before installing Legado Max.

<details>
<summary>Things to know when installing over another edition</summary>

**1. Bookshelf group compatibility with the MD3 edition**

Bookshelf groups backed up from the MD3 edition may not display correctly in Legado Max: they are visible in "Group management" but not elsewhere. MD3 changed the backup data format for groups, so other editions cannot load them properly.

**2. Upgrading across many versions may lose data**

Installing the latest Legado Max directly over a lyc-edition build (including Sigma and Plus) may lose the bookshelf and other data, because Legado Max has changed substantially and spans many versions, creating data-format compatibility risk. In that case both WebDAV restore and local restore may fail.

**Recommended handling**

- Uninstall the old edition, install the new one, then restore your data.
- Export a backup before routine upgrades and keep several historical backup points.

</details>

---

## 7. Configuration

This section describes the configuration areas users need to understand and maintain, and their boundaries. For exact fields and values, refer to the in-app screens and help documentation.

### 7.1 Content Sources

- **Book sources**: declarative rules (CSS selectors, XPath, JSONPath, regular expressions) or JavaScript scripts, covering search, explore, detail, table of contents, content and images; single-file JS sources and the `@webjs` rule type are supported.
- **Subscriptions**: for news, columns and other non-book content, browsable by category and refreshable on a schedule.
- **Local files**: TXT and EPUB; TXT supports encoding and table-of-contents rules, EPUB supports the embedded table of contents and styles.
- **Replace-and-purify rules**: regular-expression replacements for ad removal, typesetting fixes and punctuation normalization.

### 7.2 Reading and Typesetting

- Font, size, weight, line spacing, paragraph spacing, indentation, background and page-turn animation are independently configurable.
- Header and footer support independent font settings, plus wavy and dashed underlines.
- Pre-download ranges can be set separately for forward and backward chapters, balancing traffic against reading continuity.
- TTS supports online engine configuration, sleep timers and audio playback controls.

### 7.3 UI and Theming

- **Application themes**: bundle typesetting, top bar, bottom bar and cover collections into an exportable/importable theme package, with one-tap day/night switching; theme packages exported by MAX, archive and MD3 builds can be imported.
- **Top bar management**: style, wallpaper, corner radius and tab colors; text and icon colors are chosen from the composited background so contrast stays readable.
- **Bottom bar management**: layout mode, transition effect and custom icons.
- **Paragraph comment bubbles**: SVG templates with day/night palettes.
- **Appearance modes**: dark mode and E-Ink mode; E-Ink mode only removes color and keeps the user-configured translucent top/bottom bars.

### 7.4 Backup and Sync

- Local and WebDAV backup for book sources, subscriptions, bookshelf, reading progress, typesetting and themes.
- Full backup (including additional auxiliary data) and backup verification to confirm a backup is complete and usable.
- Confirm current data is retained elsewhere before restoring; restoring across major versions carries compatibility risk, see [6.4 Overwriting an Existing Install](#64-overwriting-an-existing-install).

### 7.5 External Interfaces

| Capability       | Description                                                                                                                                                                                       |
| ---------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Web service      | Built-in HTTP / WebSocket service exposing a web bookshelf and source editor front end; must be enabled in settings, default port 1234                                                            |
| Web API          | Two interface styles: `Web` and `Content Provider`; see [api.md](api.md)                                                                                                                          |
| Deep-link import | Import book sources, subscriptions, replacement rules, TOC rules, TTS engines, themes, typesetting and dictionary rules, or add a book to the shelf, via `legado://import/{path}?src={url}` links |
| MCP service      | Exposes book sources, bookshelf, subscriptions, settings and debugging over the Model Context Protocol; see [docs/MCP_API.md](docs/MCP_API.md)                                                    |

> The web service and MCP service open local ports. Enable them only on trusted networks and never expose them to the public internet.

### 7.6 Debugging and Development

- Integrated debug console for logs, rule debugging and network inspection.
- Book source debugging prints the offending line of a JS rule with surrounding source and pinpoints the line and column.
- Dedicated screens for TTS source, dictionary and font-weight debugging.
- A floating debug log ball overlays live logs on any screen.

---

## 8. Usage Examples

The scenarios below describe what the app supports. They are **not tutorials**; refer to the in-app help documentation for concrete steps.

| Scenario                     | Description                                                                                                                                                                               |
| ---------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Following serialized fiction | Import book sources, search for a title and add it to the shelf, then rely on TOC updates and pre-download for new chapters; review pacing with reading records and the heat-map calendar |
| Building a subscription feed | Add subscriptions, browse by category, and set refresh frequency as needed                                                                                                                |
| Reading a local library      | Import TXT / EPUB files, build a TOC with smart scanning, then adjust typesetting and page-turn mode to taste                                                                             |
| Syncing across devices       | Use WebDAV backup and restore to migrate bookshelf, book sources, reading progress and typesetting between devices                                                                        |
| Integrating external tools   | Use the web API, deep links or the MCP service so scripts or agents can manage book sources, the shelf and reading state                                                                  |
| Personalizing the look       | Switch day/night appearance with an application theme, then tune the top bar, bottom bar, comment bubbles and cover collections                                                           |

---

## 9. Screenshots

The repository does not bundle screenshots. See the [project page](https://loyc.xyz/c/legado.html) and the Releases page for UI demonstrations, current screenshots and release notes. The in-app help documentation also describes each feature screen.

---

## 10. Contributing

Issues and pull requests are welcome. The full process, environment requirements and quality gates are in [CONTRIBUTING.md](CONTRIBUTING.md); key points:

- **Discuss first.** Open an issue to align on direction for new features; use the issue templates for bug reports.
- **Respect the rules.** [CLAUDE.md](CLAUDE.md) is the engineering contract (architecture, build commands, coding conventions); mandatory standards live in [`docs/project-rules/`](docs/project-rules/README.md).
- **Verify locally.** Run unit tests and lint before submitting (tests first, then lint); passing lint in CI is part of "done".
- **Localize user-facing text.** UI strings must be maintained in Simplified Chinese, Traditional Chinese (Taiwan), Traditional Chinese (Hong Kong) and English.
- **Commit messages.** Follow the Conventional Commits adaptation used by this repository; an interactive helper is available.
- **Review.** Changes are reviewed on two independent axes: conformance to project standards, and conformance to the requirement.
- **Manage expectations.** This is a voluntarily maintained personal project; review and merge timelines are not guaranteed. Fork and maintain your own build if you need changes urgently.

---

## 11. License

This project is licensed under the **GNU General Public License v3.0 (GPL-3.0)**. See [LICENSE](LICENSE) for the full text.

- You may use, modify and distribute this project freely, but distributed modifications must be released under the same license with corresponding source code.
- The project is provided "AS IS", without warranty of any kind; the author accepts no liability for consequences of use.
- Copyright in upstream Legado, Sigma and the referenced branches belongs to their original authors and contributors. Credit here does not transfer any rights.

---

## 12. Contact & Community

| Channel         | Link                                                                           | Purpose                                                         |
| --------------- | ------------------------------------------------------------------------------ | --------------------------------------------------------------- |
| GitHub Issues   | [Suml-1/Legado_Max/issues](https://github.com/Suml-1/Legado_Max/issues)        | **Preferred channel**: bug reports, feature requests, questions |
| Discord         | [Join server](https://discord.gg/VtUfRyzRXn)                                   | Real-time discussion (upstream Legado community)                |
| Telegram        | [Group](https://t.me/yueduguanfang) ／ [Channel](https://t.me/legado_channels) | Upstream Legado community channels                              |
| Yuque community | [legado/wiki/community](https://www.yuque.com/legado/wiki/community)           | Upstream community hub and documentation                        |
| Project page    | [loyc.xyz/c/legado.html](https://loyc.xyz/c/legado.html)                       | Feature overview and download guidance                          |

> When reporting a bug, include the version, application ID (Legado / Max / S), Android version and reproduction steps; for book source issues, include the source name and the relevant rule fragment.

---

## 13. Related Documents

| Document             | Path                                                         | Contents                                                                           |
| -------------------- | ------------------------------------------------------------ | ---------------------------------------------------------------------------------- |
| Contributing guide   | [CONTRIBUTING.md](CONTRIBUTING.md)                           | Environment, coding standards, submission flow                                     |
| Engineering contract | [CLAUDE.md](CLAUDE.md)                                       | Architecture, build commands, conventions (also the AI collaboration contract)     |
| Mandatory standards  | [docs/project-rules/](docs/project-rules/README.md)          | Coroutines, data layer, API compatibility, event bus, Compose and other hard rules |
| Architecture notes   | [docs/architecture/](docs/architecture/README.md)            | Long-lived module design notes and verification methodology                        |
| Web API              | [api.md](api.md)                                             | Web and Content Provider interfaces                                                |
| MCP interface        | [docs/MCP_API.md](docs/MCP_API.md)                           | MCP tool list and semantic conventions                                             |
| Changelog            | [updateLog.md](app/src/main/assets/web/help/md/updateLog.md) | Release-by-release changes                                                         |
| In-app help          | [appHelp.md](app/src/main/assets/web/help/md/appHelp.md)     | End-user feature documentation                                                     |
