# TypeFocus changelog

## Android builds

All times use India Standard Time (UTC+05:30). **APK mtime** is the original signed output file’s last modification time, a proxy for build completion. **Save** gives the first available archive timestamp where original build time is unknown. GitHub import times are separate. Select a version to open the original APK.

| Version | Code | Time in IST | Evidence | Changes |
| --- | ---: | --- | --- | --- |
| [0.9.0](builds/apk/TypeFocus-0.9.0.apk) | 22 | 2026-12-16 07:40:10 | APK mtime | Added Ready to Scroll, configurable keys, touch teaching, spatial layouts, local overlay statistics and settings backup. Retired the built-in WhatsApp Fn+O action. |
| [0.8.1](builds/apk/TypeFocus-0.8.1.apk) | 21 | 2026-12-16 01:31:02 | APK mtime | Added Back navigation, retained settings scroll positions, improved row placement and retried Story discovery. |
| [0.8.0](builds/apk/TypeFocus-0.8.0.apk) | 20 | 2026-12-15 07:33:33 | APK mtime | Introduced app dictionaries, taught shortcuts, direct-key dots, optional Story taps and editor modifier cleanup. |
| [0.7.6](builds/apk/TypeFocus-0.7.6.apk) | 19 | 2026-12-14 10:46:48 | APK mtime | Deduplicated WhatsApp attachment tiles, remapped moving inboxes and expanded sheets, and refined PhonePe Scan QR. |
| [0.7.5](builds/apk/TypeFocus-0.7.5.apk) | 18 | 2026-12-14 10:22:06 | APK mtime | Added Story selection, media-control disambiguation, OpenBubbles sheet checks and configurable X-Ray idle timing. |
| [0.7.4-alpha4](builds/apk/TypeFocus-0.7.4-alpha4.apk) | 17 | 2026-12-14 09:48:23 | APK mtime | Rechecked opening scroll events against the latest attachment scan and updated diagnostic version labels. |
| [0.7.4-alpha3](builds/apk/TypeFocus-0.7.4-alpha3.apk) | 16 | 2026-12-14 09:38:24 | APK mtime | Added an opening-scroll grace period. The footer still reads Alpha 2 and both builds use code 16. No separate source snapshot recovered. |
| [0.7.4-alpha2](builds/apk/TypeFocus-0.7.4-alpha2.apk) | 16 | 2026-12-14 08:07:00 | APK mtime | Replaced the three-key failure marker with configurable Fn+K, Fn+J or Off. |
| [0.7.4-alpha](builds/apk/TypeFocus-0.7.4-alpha.apk) | 15 | 2026-12-14 08:01:39 | APK mtime | Black Box records overlay discovery, placement, first draw, visibility samples and exit reason. |
| [0.5.0-preview.1](builds/apk/TypeFocus-v0.5-Preview-LaunchFix.apk) | 6 | 2026-12-09 22:54:19 | save | Launch fix following the AndroidX lifecycle initialisation crash. |
| [0.5.0-preview](builds/apk/TypeFocus-v0.5-Preview.apk) | 5 | 2026-12-09 22:47:17 | save | Standalone preview of the focus toggle. Known startup failure on the Titan. |
| [0.4.2](builds/apk/TypeFocus-v0.4.2.apk) | 2 | 2026-12-05 15:54:39 | save | Stable app-package snapshot after the 0.4.1 UI and focus work. Exact patch notes unavailable. |
| [0.4-preview](builds/apk/TypeFocus-v0.4-Preview.apk) | 4 | 2026-12-05 11:24:59 | save | Introduced configurable focus shortcuts, per-app exclusions, haptics and themes. |

## Existing development history

These are source milestones. Times are commit dates. A link to a commit does not imply that a signed APK was recovered for that version.

| Branch at import | Commit time in IST | Change |
| --- | --- | --- |
| [v0.7.3-reliability-performance](https://github.com/MilesForever7/TypeFocus/commit/13f0d4f9b447e62d7ec2dc6cebe4096495f6462d) | 2026-12-12 04:14:52 | v0.7.3 Reliability & Performance: scoped continuation, timing, stable labels and input focus |
| [v0.7.2-communication-first](https://github.com/MilesForever7/TypeFocus/commit/df2c3b52cb584092f1c5b113a5b0edf083a43fac) | 2026-12-11 19:03:55 | Fix precise badge placement regression with safe 15dp fallback |
| [v0.7.1-contextual-flow](https://github.com/MilesForever7/TypeFocus/commit/47b585ea09f2fe63fa0e0d999a9c6e7cbab8718f) | 2026-12-11 18:36:44 | v0.7.1 Contextual Flow: Titan Fn shortcuts, themed X-Ray and bounded menu continuation |
| [v0.7.0-personal-edition](https://github.com/MilesForever7/TypeFocus/commit/83abcaac0745a25136fb789a164dfd8fda797383) | 2026-12-11 18:03:14 | v0.7.0 Personal Edition: curated profiles and semantic shortcuts |
| [v0.6.4-contextual-xray](https://github.com/MilesForever7/TypeFocus/commit/3532b71a6d54aa23564e9d443b16a1b6e4dacc82) | 2026-12-11 04:15:21 | v0.6.4: contextual X-Ray discovery and content-aware filtering |
| [v0.6.3-xray-precision](https://github.com/MilesForever7/TypeFocus/commit/f0e5503a1657babe27db9d74ea86575a013af13d) | 2026-12-11 03:58:03 | Fix X-Ray placement missing center coordinates and explicit pair types |
| [v0.6.2-xray-refinement](https://github.com/MilesForever7/TypeFocus/commit/024bf2f7c5517d2ebcb8a98420975bc27c7a5555) | 2026-12-11 03:43:14 | v0.6.2: refine X-Ray label placement, viewport safety and scan recovery |
| [v0.6.1-xray-prototype](https://github.com/MilesForever7/TypeFocus/commit/82d98aafc20760d1da016dfc9b7160e9da0c4e3d) | 2026-12-11 03:27:08 | v0.6.1: add keyboard X-Ray overlay and native click prototype |
| [v0.6.0-xray-key-probe](https://github.com/MilesForever7/TypeFocus/commit/f05df90756dd0c26a929f548bafacf6b18748342) | 2026-12-11 03:18:17 | v0.6.0: add scoped X-Ray key probe and unify Smart Send baseline |
| [v0.5.3-universal-surfaces](https://github.com/MilesForever7/TypeFocus/commit/0823b9b1f1ceed2f7fc731e57ee3ecce8dae8c9b) | 2026-12-10 18:12:26 | v0.5.3: route Semantic Send to verified focused surfaces |
| [v0.5.3-release](https://github.com/MilesForever7/TypeFocus/commit/f957f29be1fcd209067bab3ec9d3a13e60c0e1c7) | 2026-12-10 16:17:54 | v0.5.3: protect multiline Enter and restore normal TypeFocus package |
| [v0.5.2-semantic-send](https://github.com/MilesForever7/TypeFocus/commit/c88dbd378c520a6875d31b24435ce866a0abc106) | 2026-12-10 15:33:37 | v0.5.2: composer-first semantic send and native IME action |
| [v0.5.1-observer](https://github.com/MilesForever7/TypeFocus/commit/8c163e71ccfa87b894d1582747eb9c800cecd807) | 2026-12-10 15:11:26 | v0.5.1 Observer: local debug build and privacy-safe Smart Send diagnostics |
| [v0.5-smart-send](https://github.com/MilesForever7/TypeFocus/commit/9f96ef654ddeb1c149f567b840bb628aedd28c0c) | 2026-12-10 14:42:04 | v0.5 Smart Send preview from stable v0.4.2 |
| [v0.5-toggle-focus](https://github.com/MilesForever7/TypeFocus/commit/0bc861579e5fc3509a3f6198addb52c10954c30b) | 2026-12-09 22:42:34 | Build standalone v0.5 preview using stable Android 35 toolchain |
| [main](https://github.com/MilesForever7/TypeFocus/commit/1a28380e699c2401c78abc9dae3ed525a0d09cf7) | 2026-12-05 13:58:55 | Previous main snapshot, version 0.4.1. |

## Source archives

These are the original source bundles. Older ones include setup scripts and fixtures. The earliest stages progressed from keyboard focus (0.1) to broader field discovery (0.2), semantic ranking (0.3) and the settings interface (0.4). See the linked commits above for the intervening development branches.

| Bundle | Saved in IST |
| --- | --- |
| [TypeFocus-0.9.0-source.zip](builds/source/TypeFocus-0.9.0-source.zip) | 2026-12-16 07:41:01 |
| [TypeFocus-0.8.1-source.zip](builds/source/TypeFocus-0.8.1-source.zip) | 2026-12-16 01:31:11 |
| [TypeFocus-0.8.0-source.zip](builds/source/TypeFocus-0.8.0-source.zip) | 2026-12-15 07:34:11 |
| [TypeFocus-0.7.6-source.zip](builds/source/TypeFocus-0.7.6-source.zip) | 2026-12-14 10:47:16 |
| [TypeFocus-0.7.5-source.zip](builds/source/TypeFocus-0.7.5-source.zip) | 2026-12-14 10:22:22 |
| [TypeFocus-0.7.4-alpha4-source.zip](builds/source/TypeFocus-0.7.4-alpha4-source.zip) | 2026-12-14 09:48:33 |
| [TypeFocus-0.7.4-alpha2-source.zip](builds/source/TypeFocus-0.7.4-alpha2-source.zip) | 2026-12-14 08:07:20 |
| [TypeFocus-0.7.4-source.zip](builds/source/TypeFocus-0.7.4-source.zip) | 2026-12-14 08:02:03 |
| [TypeFocus-v0.4.1-source.zip](builds/source/TypeFocus-v0.4.1-source.zip) | 2026-12-05 12:55:57 |
| [TypeFocus-v0.4-Product-source.zip](builds/source/TypeFocus-v0.4-Product-source.zip) | 2026-12-05 02:38:56 |
| [TypeFocus-v0.3-Semantic-source.zip](builds/source/TypeFocus-v0.3-Semantic-source.zip) | 2026-12-05 01:08:34 |
| [TypeFocus-v0.2-source.zip](builds/source/TypeFocus-v0.2-source.zip) | 2026-12-05 00:30:21 |
| [TypeFocus-v0.1-source.zip](builds/source/TypeFocus-v0.1-source.zip) | 2026-12-05 00:15:11 |
