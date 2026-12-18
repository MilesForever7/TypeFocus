# TypeFocus

**Less tapping. More typing.**

TypeFocus brings physical keyboard navigation to Android. It was developed on the Unihertz Titan 2 Elite. Available actions depend on the accessibility controls exposed by each app.

**Current preview · 0.9.0** · [APK](builds/apk/TypeFocus-0.9.0.apk) · [Source bundle](builds/source/TypeFocus-0.9.0-source.zip) · [Guide and test checklist](docs/0.9.0.md) · [All builds and changelogs](CHANGELOG.md)

Open the APK link and choose **Download raw file**. The current preview installs as **TypeFocus Alpha**. Enable its accessibility service and check your app exclusions before use. Keep only one TypeFocus service active.

| Shortcut | Action |
| --- | --- |
| Alt + Space | Focus an input field |
| Alt + Enter | Request Smart Send when enabled |
| Alt + Fn | Open X-Ray. Tab expands the map |
| Fn + letter | Run a configured app action |
| Space, then T in X-Ray | Teach a shortcut |
| Hold Alt for the triple pulse, then Fn | Enter Ready to Scroll. Back exits |

## Build archive

The [manifest](builds/manifest.json) records package IDs, version codes, signer fingerprints, timestamps and SHA-256 hashes. Run `sha256sum -c builds/SHA256SUMS` from the repository root after a full checkout.

- **Alpha** uses `com.typefocus.app.blackbox` from 0.7.4 onward. These nine APKs share a signing certificate.
- **Preview** uses `com.typefocus.app.preview` for 0.4 Preview and both 0.5 previews. The original 0.5 preview has a known launch issue.
- **Original** uses `com.typefocus.app` for 0.4.2. The three package families install separately.

## Source and testing

The Android Studio project tracks 0.9.0 with namespace `com.typefocus.app` and the Alpha application ID. The repository uses Gradle to supply the package name. The original standalone build scripts, manifest, tests and build records remain in the source ZIP. Extract that ZIP into a separate directory for the Linux instructions in the [guide](docs/0.9.0.md). The distributed signing key is excluded. Local builds require their own signing key.

The archived 0.9.0 run passed 48 JVM tests. Device reports still include intermittent WhatsApp attachment labels, OpenBubbles Alt and attachment sending issues, missing Instagram DM headings, and unreliable Reels playback and scrolling in focused chats. These remain open.

Black Box records local diagnostic data when enabled. The build archive excludes user diagnostic exports and private signing keys.
