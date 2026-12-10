# X-Ray v0.6.1 — prototype
Normal TypeFocus package com.typefocus.app; update over v0.6.0. Keep Observer disabled.

Build: git fetch origin; git switch --track origin/v0.6.1-xray-prototype; .\\gradlew.bat :app:testDebugUnitTest :app:assembleDebug. Install app/build/outputs/apk/debug/app-debug.apk with adb install -r. Enable Preferences > X-Ray Mode (preview).

## First acceptance
- Open WhatsApp chat. Hold Alt, tap Fn, release both. Verify unique labels positioned over actual visible controls, especially emoji, attachment and mic if exposed as clickable.
- Press label for attachment, no additional chord. Observe menu labels after refresh. Press Photos and videos label; verify correct picker opens. If it is an external package, X-Ray exits intentionally; invoke again there if supported.
- Test Back, repeat Alt+Fn, selecting editor, existing Alt+Space / Alt+Enter and ordinary typing after dismissal. Verify no stale click while screen updates.
- If mic is long-press-only or a control lacks a visible clickable node and ACTION_CLICK, no label is guaranteed. Disabled controls omitted. No coordinate or gesture fallback, no Shizuku.
- Maximum 26 controls; dense screens prioritize compact targets, overlapping labels omitted. Incomplete scan, protected input, locked screen, excluded app, changed package or unsupported window exit. Inactivity timeout 90 seconds.
- Optional log: adb logcat -v time -T 1 TypeFocusXRay:I '*:S'. Scan counts, safe resource IDs in debug, label and click request status only; no message text or ordinary typing logged. ACTION_CLICK true is not proof of final UI outcome.

Unit tests cover verified shortcut mapping and stable key allocation. Actual accessibility exposure, positioning, menu refresh and OEM behavior are device tests.
