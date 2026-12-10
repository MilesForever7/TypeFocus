# X-Ray key probe — v0.6.0

Normal TypeFocus app (com.typefocus.app), no Observer suffix. Based on v0.5.3 Release plus Universal Surfaces Smart Send routing. The build is a diagnostic candidate, not an X-Ray implementation.

Build locally:
```powershell
git fetch origin
git switch --track origin/v0.6.0-xray-key-probe
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

If multiple devices, use adb -s with the current serial. Enable normal TypeFocus Accessibility, disable Observer. Open Privacy & diagnostics. Start:
```powershell
adb logcat -v time -T 1 TypeFocusXRay:I '*:S'
```

1. Tap Observe Alt + Fn (30 sec). Stay on this page.
2. Press/release Alt; press/release Fn; hold Alt, press/release Fn, release Alt. Repeat once.
3. Tap Consume Alt + Fn test (30 sec). Hold Alt and tap Fn once. Stop.
4. Verify Alt+Space and Alt+Enter still operate outside the probe. No ordinary keys are logged.

Expected: SERVICE ALT and FN lines, scan=251 (or standard KEYCODE_FUNCTION), altMeta=true and/or altObserved=true for the chord; consume=true on candidate down in consume test only. Paired up/repeat is handled by existing key consumption and need not produce a separate probe record. If no FN candidate is observed, the service did not receive the expected scan/keycode; hardware mapping alone is not proof of delivery. Do not infer that consuming the event prevents all OEM or IME side effects; observe on device.

Probe is memory-only, limited to the visible diagnostic activity and candidate key events. It times out after 30 seconds and disarms on losing focus or leaving. No X-Ray click or overlay exists yet. Unit tests cover inherited routing and newline policy; hardware behavior requires device test.
