# Personal Edition v0.7.0 — one-day trial
Normal TypeFocus package, update over v0.6.4. No settings reset. Separate branch.
Build: git fetch origin; git switch --track origin/v0.7.0-personal-edition; .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
Install: adb install -r .\app\build\outputs\apk\debug\app-debug.apk

1. Open TypeFocus > Start personal trial. Read interception notice. Profiles auto-link known package IDs and unique exact launcher names for OpenBubbles/LastWave; use Link installed app if needed. Verify the linked app name/package.
2. Keep existing Focus/Send settings. Alt+A Attachments (open composer), Alt+S Search, Alt+N New chat/tab; Alt+D Inbox, Alt+H Home; Alt+P Play/pause, Alt+O Now playing where enabled. Each profile lists actual assignments. Do not assume they work in every screen.
3. Try useful shortcuts in normal use. No label overlay. A failed/ambiguous request shows a toast; accepted native action is not verified. Missing controls in ChatGPT/OpenBubbles may still be unavailable. Don't use Alt+A to send anything; it only requests opening an attachment control.
4. Add/remove functions, remap an Alt letter, try conflicting assignments, reset one profile. Switch off the personal trial and verify native Alt behaviour resumes. Verify Focus, Send, X-Ray, exclusions, normal Enter/typing and Mini Mode.
5. PhonePe: navigation only. Do not test actual payments or PIN entry via shortcuts.
6. Optional logs: adb logcat -v time -T 1 TypeFocusPersonal:I '*:S'. Fixed result messages only. No raw screen content logged.
7. At end of day: which shortcuts became muscle memory, which were missing, any wrong actions, any keys that interfered with typing, and functions worth enabling. 
Limits: Android/keyboard build and device tests pending; semantic aliases are hypotheses until tested on each app version. No guaranteed multi-step navigation, gesture fallback, calls or payment authorization. 
