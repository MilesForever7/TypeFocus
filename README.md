# TypeFocus

**Less tapping. More typing.**

TypeFocus brings physical keyboard navigation to Android. Built for the Unihertz Titan 2 Elite, it lets you focus inputs, navigate apps and recall clipboard items using the keyboard. Supported actions depend on each app's accessibility interface.

## Download

**Latest recommended download: 1.0.1 · Build 38 · Android 11+**

**Current development source: 1.0.4 · Build 41 (source only).** Versions 1.0.2–1.0.4 are experimental source snapshots, not public APK releases. See the [development changelog](CHANGELOG.md#development-source-snapshots).

[Download TypeFocus 1.0.1 APK](https://github.com/MilesForever7/TypeFocus/raw/refs/heads/main/assets/TypeFocus-1.0.1.apk) · [APK on GitHub](assets/TypeFocus-1.0.1.apk) · [What's new and settings](docs/1.0.1.md) · [Full changelog](CHANGELOG.md)

Existing users on the matching TypeFocus Alpha package with an older build code can update in place. Keep your installation to retain shortcuts and preferences. If you installed 1.0.2 or newer, Android normally blocks a downgrade to build 38. Export your settings and back up anything important before uninstalling; uninstalling may remove local history and bindings. The APK is signed with the same certificate as 0.9.9.9.

For new installations, open TypeFocus Alpha and enable its accessibility service. Keep TitanKeys enabled. Check app exclusions and allow Android to install the APK from your chosen installer. Unsupported actions may be skipped.

## What you can do

| Shortcut | Action |
| --- | --- |
| Alt + Space | Focus an input field |
| Alt + Enter | Smart Send, when enabled |
| Alt + Fn | Reveal X-Ray; hold Alt and press Fn again for Extended |
| Fn + letter | Run a configured or learned action |
| Space, then T in X-Ray | Teach a shortcut |
| Fn + Space | Recall clipboard history |
| Hold Alt until the triple pulse, then Fn | Toggle Ready to Scroll |

**Recall** remembers accessible text and images locally. Search, pin and restore items in the current app. Use Fn + V if a destination cannot paste automatically. Android limits clipboard access between openings.

**Universal X-Ray** prioritises primary actions, shows taught shortcuts and supports an Extended view. **Ready to Scroll** supports configurable keys and recognised video viewers, with R as a manual video override by default.

## Useful settings

- Your toolkit → Recall settings → ⋯. Fn + Space, text and image capture, and screenshot protection are on by default. Screenshot import and editor-selection capture start off. Screenshot import requires optional Photos access. Turn protection off if you wish to capture the Recall popup.
- Settings → X-Ray → Minimal X-Ray labels. On by default.
- Settings → Ready to Scroll. Custom keys, activation gesture, Typing first, Back exits scrolling and indicator options.
- Settings → Diagnostics. Black Box, Inspector, Logs and combined export in the development source; older APKs use their original settings layout.

## Privacy

Recall stores its history on the device. Photo access is optional and used for screenshot importing or explicit image imports. The app has no Internet permission. Android Accessibility is used to inspect interface controls and carry out selected keyboard actions. Review diagnostic exports before sharing. Do not share sensitive clipboard entries or screen captures.

## Source and build history

The Android Studio project tracks 1.0.4 (development source) with namespace `com.typefocus.app`, application ID `com.typefocus.app.blackbox`, minimum API 30 and target API 37. The exact Android project source for the recommended downloadable APK is in the [1.0.1 source snapshot](https://github.com/MilesForever7/TypeFocus/tree/2d846362aea7a8d5b88c04a80735d256e1f58ea6). Earlier source bundles and build instructions remain in the source archive. Build with your own signing key. A local rebuild signed with your key cannot update the distributed APK.

[Full changelog](CHANGELOG.md) · [APK archive](builds/apk/) · [Source archive](builds/source/) · [Manifest](builds/manifest.json) · [Checksums](builds/SHA256SUMS)

The 1.0.1 APK in assets is identical to the archived 1.0.1 APK; 0.9.9.9 remains available in the archive. Run `sha256sum -c builds/SHA256SUMS` from the repository root after a full checkout.

The 1.0.1 build passed 205 JVM tests; this is not a guarantee of compatibility across every app. Runtime behaviour varies with Android, keyboard firmware and third-party accessibility implementations. On-device testing is ongoing. Historical notes reflect each build at the time of release.

The archive excludes private signing keys and personal diagnostic reports. Older preview and original app packages install separately. No open-source license has been selected here.
