# TypeFocus

**Less tapping. More typing.**

A lightweight Android accessibility utility for physical keyboard users.

## Features
- Intelligent text input detection
- Search and comment field activation
- Customizable keyboard shortcuts
- Adjustable haptic feedback
- Per-app exclusions
- Light, dark and system themes
- Local activity history
- No root or Shizuku required

## Usage
1. Install TypeFocus.
2. Enable its Accessibility Service.
3. Press Alt + Space to focus a text input.

## Compatibility
Developed and tested on the Unihertz Titan 2 Elite.
Compatibility varies across applications.

## Privacy
All UI analysis is performed locally on the device.

## Build
Open in Android Studio or run gradlew.bat assembleDebug.

## Status
v0.4.2 - Personal daily-driver edition.

## License
All rights reserved.


## v0.5 Smart Send preview
Built from stable v0.4.2. Enable Smart Send in Preferences; Alt+Enter is the default independently recordable Send chord. Enter requests a newline in recognized multiline editors on Android 13+, or is consumed without sending when unsafe. Search, sensitive and excluded contexts keep native Enter. Unknown contexts can still pass Enter through; do not assume universal protection. A native Send click is requested only for a unique enabled nearby semantic target and a nonempty focused draft. No confirmation of delivery is implied. The original focus engine and haptic settings are unchanged. Toggle Focus is not included. Preview requires physical-device testing.
