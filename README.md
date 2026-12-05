@'
# TypeFocus

**Less tapping. More typing.**

TypeFocus is a lightweight Android accessibility utility designed
for physical keyboard users. It intelligently detects and focuses
text input fields using customizable keyboard shortcuts.

Built for keyboard-first navigation.

## Features

- Universal text input detection
- Intelligent search and comment field activation
- Customizable physical keyboard shortcuts
- Haptic feedback with adjustable intensity
- Per-app exclusions
- Light, dark and system themes
- Local focus activity history
- On-device semantic UI analysis
- No root or Shizuku required

## Getting Started

1. Install the APK.
2. Enable TypeFocus in Android Accessibility settings.
3. Open an application.
4. Press Alt + Space to focus a text input.

## Compatibility

Developed and tested primarily on the Unihertz Titan 2 Elite.

Successfully tested with WhatsApp, Reddit, Slack, OpenBubbles,
Discord, Amazon, Blinkit, Zomato, YouTube, YouTube Music,
LastWave, Contacts and Android Settings.

Compatibility may vary depending on the application's UI.

## Privacy

TypeFocus processes accessibility information locally.
No accounts, analytics, cloud processing or network access
are required.

## Building from Source

Open the project in Android Studio, sync Gradle and build
the debug APK.

Alternatively, on Windows:

    gradlew.bat assembleDebug

## Development Status

Current milestone: v0.4.2

A personal daily-driver utility under active development.
Reliability, responsiveness and simplicity come first.

## License

All rights reserved. Not currently licensed for redistribution.
'@ | Set-Content -Path README.md -Encoding UTF8

@'
# Changelog

## v0.4.2

- Restored Haptic feedback terminology.
- Refined Subtle and Standard vibration intensities.
- Preserved existing haptic timing.
- Retained startup crash fix.

## v0.4.1

- Improved semantic search detection.
- Added scroll-aware candidate selection.
- Improved dynamic UI handling.
- Added bounded hierarchy rescanning.
- Fixed Android Settings focus verification.
- Improved Blinkit and Amazon compatibility.
- Refined launcher icon and interface resources.

## v0.4.0

- Introduced redesigned product interface.
- Added customizable shortcut recording.
- Added per-app exclusions.
- Added haptic feedback preferences.
- Added local activity history and diagnostics.
- Added light, dark and system themes.

## v0.3.0

- Introduced semantic UI classification.
- Added confidence-based candidate selection.
- Improved search and comment activation.
- Added safety checks and bounded execution.

## v0.2.0

- Introduced intelligent text focus engine.
- Added native focus and semantic click fallback.

## v0.1.0

- Initial accessibility service.
- Physical keyboard shortcut detection.
- Proof of concept for universal text focus.
'@ | Set-Content -Path CHANGELOG.md -Encoding UTF8
