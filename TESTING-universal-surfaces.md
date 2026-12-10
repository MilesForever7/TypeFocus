# Universal Surfaces — v0.5.3 local preview

This branch is a source-only candidate based on v0.5.2. No application package allowlist, notification listener, extra permissions, gestures, synthetic Enter, background polling, or cloud build. The original Alt+Space engine is unchanged.

## Local build
```powershell
git fetch origin
git switch --track origin/v0.5.3-universal-surfaces
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
adb -s "<device serial>" install -r .\app\build\outputs\apk\debug\app-debug.apk
```

The debug package stays com.typefocus.app.observer; versionCode increases to 5. Install replaces the v0.5.2 Observer build. Keep the known-good v0.5.2 APK or rebuild it for rollback (adb install -r -d for a debuggable APK where Android permits downgrades).

## Acceptance checks (when convenient; not required for routine use)
- Existing in-app message composers: Alt+Enter sends once; Alt+Space unaffected.
- Notification inline reply: type a harmless reply in the focused editor and press Alt+Enter. Verify exactly one reply to the intended recipient.
- Multiple notifications: only the focused composer is eligible; never send to adjacent notification cards.
- Empty/disabled reply, a search or password field, missing or conflicting Send controls, or a changed window: no Send action.
- Floating and split-screen application windows: only the input-focused editor can be considered; if the active window is a different non-IME surface, fail closed.
- System surfaces with any app exclusions: no automatic Send, because the notification's originating app cannot be reliably verified by accessibility window metadata alone.
- Plain Enter retains v0.5.2 behavior; apps with hidden hardware Enter handling can still differ.
- System surface scans stop at four ancestor levels, a scrollable parent or a nearby competing editor. IME-only Send fallback remains available for application windows only.
- Unsupported or OEM-hidden surfaces remain blocked; a successful ACTION_CLICK request is not proof of delivery.

Unit tests cover window route selection and generic semantic identifiers. Android window and node behavior requires real-device validation.
