# v0.5.2 Semantic Send — local Windows preview

Same debug application ID as Observer (com.typefocus.app.observer), so adb install -r updates it and preserves its preferences. Stable and smartpreview remain separate. No cloud workflow is triggered. Keep only the Observer accessibility service enabled.

    git fetch origin
    git switch --track origin/v0.5.2-semantic-send
    .\gradlew.bat :app:testDebugUnitTest :app:assembleDebug

Stop the old log monitor. Install the debug APK with adb -s SERIAL install -r, reopen Observer, confirm service and Smart Send enabled, and restart scripts\observer-log.ps1 -Serial SERIAL.

Test with harmless self-chat or local demo drafts:
- WhatsApp: fresh typed text, cold and repeated scans, no Send when draft empty or whitespace only.
- OpenBubbles: exact label resolves to its compact clickable ancestor.
- Reddit Chat: outer and inner exact labels resolve to the same clickable descendant/ancestor; one action. Also test switching focus.
- Snapchat: explicit native IME Send with a verified input session, no visible semantic target. Verify actual delivery.
- Plain Enter: native behavior when no explicit IME Send; newline request only for an explicit Send editor with safe multiline connection. Test search and sensitive editors, single-line editors, excluded apps, composing text.
- Alt+Space regression: focus existing field and semantic opener as before.
- Repeated/held Alt+Enter, disabled or ambiguous controls, attachment/voice controls, and foreground changes: no unintended click or second send.

Observer logs record local/recovery scan stats, signal count, unresolved signals, action relation, and early editor rejection flags. REQUESTED is not proof of delivery or newline. No raw draft or label logging. The cooperative 350ms budget can be exceeded by a blocking Android IPC. The engine may block unsupported hierarchies; it does not guess coordinates, click generic unlabeled controls, or fall back to a second action. Physical Enter can still send in apps that do not advertise IME_ACTION_SEND; test and report such cases rather than claiming universal protection.

No change to InputFocusEngine or stable main. Unit tests cover policy and captured geometry, not live Android traversal or delivery.
