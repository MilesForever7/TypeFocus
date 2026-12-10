# Changelog

## v0.5.3 (Universal Surfaces; local preview)
- Route Smart Send to a verified input-focused application or system window; allow keyboard-window routing only to a unique focused eligible window. Never select an unfocused background app or click an IME/overlay control.
- Shared surfaces: keep resolution inside a bounded local hierarchy, reject nearby competing editors and collection boundaries, require a verified native Send control, and skip broad observer snapshots.
- Recognize generic remote-input composer and Send semantics without package-specific app branches or new permissions.
- Fail closed for shared system surfaces when app exclusions are configured, because hosted editor ownership is not available through the window package alone.
- Retain v0.5.2 Enter policy, focus engine, shortcut settings and Observer debug package. Compilation and device validation pending.

## v0.5.2 (Semantic Send; local development only)
- Composer-first sibling-branch scan with one bounded read-only recovery.
- Resolve exact Send labels to compact clickable ancestors or descendants; deduplicate by action node.
- Reject unresolved, conflicting, disabled, or ambiguous targets; refresh and revalidate before one action.
- Support explicit native IME_ACTION_SEND only when no semantic target is found and the input session is verified.
- Preserve native Enter unless an explicit Send editor action indicates risk. Physical Enter behavior is not universally discoverable.
- Retain Observer debug application ID, logs, focus engine, shortcuts and existing UI. Local compilation and real-device validation pending.

## v0.5.1 (Observer; local development only)
- Separate debug application ID `com.typefocus.app.observer`.
- Per-attempt Smart Send decision, scan timing, editor metadata and rejection flags.
- Bounded read-only post-decision snapshots for failed Send target resolution; no raw text, hints, content descriptions or draft lengths logged.
- No changes to Smart Send action policy or original focus engine. Local validation pending.

## v0.5.0 (Smart Send preview)
- Independent configurable Send chord, default Alt+Enter; opt-in Smart Send.
- Native newline insertion with composition and context checks on API 33+.
- One native Send click only for a unique safe target; no synthetic Enter or Back.
- Local demo and outcome diagnostics; no draft logging.
- Built from v0.4.2; no Toggle Focus experiment.
- Android build and device validation pending.

## v0.4.2
- Improved haptic intensity.
- Restored Haptic feedback label.
- Retained startup crash fix.

## v0.4.1
- Improved semantic detection and hierarchy scanning.
- Improved Blinkit and Amazon compatibility.
- Fixed Settings focus verification.
- Refined interface and launcher icon.

## v0.4.0
- Redesigned interface.
- Custom shortcuts, exclusions and themes.
- Haptic feedback and activity history.

## v0.3.0
- Semantic classification engine.

## v0.2.0
- Intelligent text focus engine.

## v0.1.0
- Initial keyboard shortcut implementation.
