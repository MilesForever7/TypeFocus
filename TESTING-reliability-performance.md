# v0.7.3 full-day trial
Normal TypeFocus, update over df2c3b5. Build with unit tests. Keep all prior preferences.
- WhatsApp: Fn+F attachment sheet; Camera must not be omitted merely because composer already had a camera. Automatic overlay must include every recognized group member or not appear; select Camera/Gallery and verify exit.
- OpenBubbles: Fn+F then select an attachment; no background call label.
- Instagram: Fn+D and select visible conversation; if content changes, overlay must cancel rather than relabel a different person. Alt+Space on Stories reply. Native story click still needs target evidence.
- Fn+S / Fn+N: recognized search editor receives focus if exposed; type immediately. Pending focus must cancel when new key arrives. Test native Fn+A/C/X/V/Z and ordinary symbols.
- Manual Alt+Fn: Space shows current profile reference; Space returns. Check labels, app colours, compact placement, Mini Mode, native typing and haptics.
- Check Reddit search/inbox, LastWave play and now playing, PhonePe navigation (no authorization), ChatGPT composer. Experimental until actually tested; mark working in profile only after observing correct result.
- Timing: adb logcat -v time -T 1 TypeFocusPerf:I TypeFocusPersonal:I TypeFocusXRay:I TypeFocus:I '*:S'. First draw and dispatch timings are measured from respective engine starts, not external app loading or full key-to-screen latency. Targets remain goals.
- Rollback: previous v0.7.2 branch remains unchanged; no new permissions. Do not bypass a failing unit test.
