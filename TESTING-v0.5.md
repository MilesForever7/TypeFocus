# Toggle Focus device acceptance checklist

Build with the existing local debug signing key (do not uninstall the working app or clear its data).
Run `gradlew.bat testDebugUnitTest assembleDebug` first. The pure policy tests do not exercise Android's accessibility implementation.

1. In Preferences confirm Toggle input focus is on and existing shortcut/haptic settings are unchanged.
2. In Quick test, press Alt+Space to focus, type a disposable draft, press again, then press again to refocus. Verify draft, focus and physical navigation.
3. Repeat in ChatGPT with an unsent test draft. Confirm keyboard scrolling resumes and the conversation stays open. Check Privacy & diagnostics for the exact latest result. A RELEASED result means the exposed input focus was absent in two fresh observations, not that keyboard scrolling or draft retention was proven.
4. Repeat in Reddit comments, WhatsApp composer, YouTube Music search, Settings search and a browser address bar. Test already-focused fields entered manually as well.
5. Turn Toggle input focus off; second shortcut should report ALREADY FOCUSED, without releasing.
6. Test a non-sensitive dummy password field: no release. Test an excluded app, rapid repeated chords, and switching apps during an attempt. No navigation, text modification or actions in another window should occur.
7. Check focus activity: release counts separately from newly focused; failures are not counted as verified.
8. Export diagnostics if release is unsupported or not verified, or if keyboard navigation does not resume. Do not send actual drafts or passwords.

No generic fallback has been enabled. If an app rejects native release or immediately restores focus, investigate its exposed hierarchy and action list before considering a fallback. Do not use global Back, blind clicks, or persistent IME hiding.
