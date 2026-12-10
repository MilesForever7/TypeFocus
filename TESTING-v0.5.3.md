# v0.5.3 — normal TypeFocus package

This branch builds the original application ID com.typefocus.app, version code 5, version name 0.5.3, with the normal TypeFocus name and icon. The local debug APK can upgrade the existing original app only if its signing certificate matches. Do not uninstall the original to work around a signing mismatch; that would lose local preferences and history. Observer and other preview packages remain separate. Disable their accessibility services before enabling the normal TypeFocus service. Smart Send is opt-in; settings from Observer do not transfer automatically.

    git fetch origin
    git switch --track origin/v0.5.3-release
    .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug

Install with adb -s SERIAL install -r app\build\outputs\apk\debug\app-debug.apk. Open TypeFocus, check accessibility and enable Smart Send in Preferences. Test harmless drafts in ChatGPT, WhatsApp, Reddit Chat, OpenBubbles and Snapchat. Verify plain Enter inserts a newline and Alt+Enter sends exactly once. Check Alt+Space, search fields, excluded apps, composition, and empty drafts. Native input connection and safe composition state are required for newline insertion; unknown editors can still pass native Enter.

Optional local debug logger: scripts\typefocus-log.ps1 -Serial SERIAL. Detailed diagnostics are disabled in non-debuggable builds. No raw draft or label logging. Do not claim delivery based solely on REQUESTED. This is the normal-package local build, not a store-signed release. Merge into stable only after validation.
