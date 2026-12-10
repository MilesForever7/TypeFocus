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
v0.5.3 - Smart Send, normal application package. Final device validation pending.

## License
All rights reserved.


## Smart Send
Enable Smart Send in Preferences. Alt+Enter is the default independently configurable Send shortcut. Enter requests a newline in eligible multiline editors on Android 13+, or is consumed when a recognized composer cannot safely accept one. Search, sensitive and excluded contexts retain native Enter. Unknown or unsupported contexts may still pass Enter through; universal protection is not guaranteed. Semantic Send resolves a unique enabled direct or nested Send control, or an explicitly advertised native IME Send action, with a nonempty focused draft. No automatic second send. Original Alt+Space behavior is unchanged. Detailed diagnostic logging is restricted to debuggable builds.
