# v0.6.3 X-Ray Precision
Normal TypeFocus package, update over v0.6.2. Existing preferences remain.

Build locally:
```powershell
git fetch origin
git switch --track origin/v0.6.3-xray-precision
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

- Alt+Fn: Essential (up to 18, priorities are heuristic). Tab: Extended (up to 26), Tab again: Essential. Back or Alt+Fn exits; Alt+Space/Alt+Enter still retain original functionality.
- WhatsApp chat, attachment sheet and sticker picker: labels should stay close to their own icon/row. Compare duplicate-looking options in Essential and Extended. Distinct actions must remain independently selectable where exposed and placeable.
- Instagram DMs, feed, Explore: check row ownership and bottom navigation. Try moving between adjacent tabs; unique controls at the same location may retain keys, not guaranteed for recycled nodes or different semantics.
- Preferences > X-Ray label style: Auto follows system light/dark, Monochrome fixed light neutral, Peach original. No per-app theme sampling.
- Normal/Mini Mode: viewport and node validation retained. Hidden or ambiguous placements omitted; Extended cannot restore controls that do not expose ACTION_CLICK or lack safe geometry.
- Debug log: adb logcat -v time -T 1 TypeFocusXRay:I '*:S'. MODE and LABELS count/mode, native click result. No message text logged.
- Local compilation and real-device verification required; generic accessibility metadata is not a precise rendered-icon map. No Shizuku, touch injection, or app-specific rules.
