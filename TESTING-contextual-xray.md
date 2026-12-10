# v0.6.4 Contextual X-Ray
Normal TypeFocus package, update over v0.6.3. Existing preferences retained. No Observer.

```powershell
git pull --ff-only
git fetch origin
git switch --track origin/v0.6.4-contextual-xray
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
adb install -r .\app\build\outputs\apk\debug\app-debug.apk
```

Alt+Fn starts Essential. Tab toggles Extended. Alt+Fn or Back exits. No new permissions.
## Device acceptance
- WhatsApp: chat composer and toolbar; attachment options remain; individual sticker/emoji tiles should be omitted when exposed as identifiable content. Conversation list rows remain accessible. Compare Extended.
- Instagram: feed/navigation and Reels functional controls; comments composer and panel actions remain; repeated comments and media grids suppressed where identifiable.
- OpenBubbles: conversation list, chat composer, attachment panel. Check duplicate/floating labels and actual selected action. No previous OpenBubbles X-Ray hierarchy evidence, so not a verified fix.
- ChatGPT: prompt input, composer controls, conversation/navigation; no unnecessary message content labels where identifiable.
- Chrome: toolbar, address input and page controls; distinguish repeated media grids from meaningful links. No blanket web-link suppression.
- Regression: Mini Mode, display size, normal typing, Alt+Space, Alt+Enter, notification quick replies. Existing native-click checks unchanged.
- Optional log: adb logcat -v time -T 1 TypeFocusXRay:I '*:S'. CONTEXT contains counts and fixed reasons only, no content.
## Limits
Accessibility semantics are incomplete. Essential suppression is heuristic, not visual recognition. Unrecognized content may still be labeled; ambiguous geometry still omitted; maximum 26 labels. Extended restores contextual omissions, not unsupported actions. No root/Shizuku or app-specific exceptions. Local build and real-device test required.
