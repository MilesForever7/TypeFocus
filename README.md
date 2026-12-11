# TypeFocus

**Less tapping. More typing.**

A lightweight Android accessibility utility for physical keyboard users.

## Features
- Intelligent text input detection
- Toggle input focus with the same shortcut (native release where supported)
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
4. Press it again while an input is focused to request native focus release. Disable Toggle input focus in Preferences to restore the previous one-way behavior. TypeFocus does not press Back or edit your draft. App behavior and keyboard navigation after release require device testing.

## Compatibility
Developed and tested on the Unihertz Titan 2 Elite.
Compatibility varies across applications.

## Privacy
All UI analysis is performed locally on the device.

## Build
Open in Android Studio or run gradlew.bat assembleDebug.

## Status
v0.5.0 - Toggle Focus development build; pending on-device validation.

## License
All rights reserved.
