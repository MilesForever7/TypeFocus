# v0.5.1 Observer — Windows local build

Use existing Android Studio SDK 37 and Gradle wrapper. Debug APK uses com.typefocus.app.observer; original and smartpreview packages remain separate. Disable their accessibility services before enabling Observer. Smart Send remains opt-in.

From a clean existing project, in PowerShell:

    git fetch origin
    git switch --track origin/v0.5.1-observer
    .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
    adb devices

Choose the correct serial if multiple devices appear. Install app\build\outputs\apk\debug\app-debug.apk using adb -s SERIAL install -r. Enable Observer accessibility, then Smart Send. Test harmless drafts in local Quick Test, WhatsApp, Reddit Chat, OpenBubbles, ChatGPT and Slack; test Enter and Alt+Enter separately. REQUESTED does not prove delivery or newline.

Run scripts\observer-log.ps1 in a second PowerShell window, optionally with -Serial SERIAL. Stop with Ctrl+C. Log saved to TEMP. Rerun after service restart.

TypeFocusObserver logs per-attempt app, editor type/flags, rejection flags, scan timing and bounded post-decision snapshots (not necessarily the exact original hierarchy). No raw labels, hints, draft contents or draft lengths. Resource IDs, class names, app names and bounds are logged. Snapshot cap: 900 nodes, 250 ms, 48 rows; may be partial or skipped if focus changes. Original send scan limits and action policy unchanged. Local compilation and device validation required.
