# v0.6.2 X-Ray refinement
Normal TypeFocus (com.typefocus.app), update over 0.6.1; no Observer. Local build, no cloud.
```powershell
git fetch origin
git switch --track origin/v0.6.2-xray-refinement
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```
Enable X-Ray preview if not already enabled. Run adb logcat -v time -T 1 TypeFocusXRay:I '*:S' only if needed.
## WhatsApp
- Chat toolbar/composer: icons recognizable with labels beside them. Inspect broad sticker rows and editor parent duplication. Native click identity must be unchanged.
- Attachment -> Photos and videos; verify menu rebuild, exit on external app. Emoji picker: bounded retry on incomplete scan. Microphone hold-only remains unsupported.
- Normal -> Mini Mode and back, display size/density changes while active: check no detached/misaligned labels and no wrong control activated. Test with keyboard visible and hidden.
## Instagram
- Feed: identify Like, Comment, Share, bottom navigation; select Comment or Search (avoid unnecessary likes/shares during test).
- Comments: refresh and select editor; return to typing. Reels: test visible labels, no wrong clicks after scrolling.
- Repeat with Mini Mode. No Instagram-specific rules or guarantees about exposed nodes.
## Regression
Alt+Space, Alt+Enter, notification replies, normal typing, Alt+Fn, Back, protected inputs, exclusions. Labels omitted if no safe placement or >26. Existing action validation, package boundary and 90s timeout unchanged.
Unit tests cover badge geometry, edge clipping, density, collision, failure on insufficient space. OEM transforms, accessibility geometry and actual navigation need device validation. Content-only refresh may retain old visual chips briefly, but disables key activation until verified redraw; geometry and window changes clear immediately. One extra scan on incomplete traversal, not partial targets.
