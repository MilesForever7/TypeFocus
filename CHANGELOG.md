# Changelog

## v0.7.3 (Reliability & Performance)
- Measure personal dispatch, scan and X-Ray first-render timing; reduce transition waits and redundant palette work. No measured device performance guarantee.
- Attachment continuation excludes pre-action native control identities rather than whole roles: a new menu Camera can coexist with the prior composer Camera. Group-based menu recognition, bounded retries, and complete placement required before presenting automatic choices. Start ten-second selection window at first render.
- Conversation continuation uses identified list scope and in-memory descendant identity; cancel rather than change a displayed row's meaning. Manual known controls prefer assigned keys; stop if an unrequested refresh would reuse a letter for a different target. Space in manual X-Ray shows current-app shortcut reference.
- Search/new-chat continuation requests focus of a unique recognized native search editor, cancels on intervening key input and app changes; no automatic text insertion. Story reply semantic opener refined conservatively.
- Expand exact aliases and compact native search-bar matching; ChatGPT, Reddit, LastWave, PhonePe actions remain device-unverified. No coordinate fallback for Instagram stories.
- Preserve reserved native editing keys, app colours, subtle haptics, settings and existing exclusions. Focus vibration on verified focus result; avoid duplicate pulses. Reduce quoted-message/bubble labels; geometry change cancels active automatic selection. User-confirmed reliability flags.
- Full Gradle and device testing pending. No new permissions.

## v0.7.2 (Communication First)
- Permanently reserve native Fn+A/C/X/V/Z, move Attachments to Fn+F and Saved/Bookmarks to Fn+B. Migrate conflicting personal assignments without resetting profiles. Add messaging conversation-list, back, archived and main-chat functions.
- Subtle is the default haptic setting for unset preferences; preserve explicitly chosen modes. Native X-Ray clicks also use configured feedback.
- App labels use darker solid fills, light bold text and a slightly larger precise badge.
- Attachment continuation recognizes Photo/Video and wider native rows; group-based menu isolation, modifier-only events no longer dismiss it, bounded retries and fresh group validation before one click. Instagram and messaging inbox continuation requires explicit conversation/list semantics and never guesses unnamed feed rows.
- Full device validation pending. Automatic search-to-editor focus not included. No new permissions.

## v0.7.1 (Contextual Flow)
- Personal shortcuts now use exact Ctrl modifiers from the built-in TitanKey (physical Fn); retain universal Focus/Send and Alt+Fn. Protect A/C/X/Z/V when input focus is editable or uncertain. Alt symbols pass through, including when the manual overlay is active.
- App-themed X-Ray labels by linked profile, with previous label styles selectable. Existing users migrate to App colours once.
- Attachment and overflow actions request an automatic, bounded ten-second continuation only for newly exposed, unique, known menu choices with a shared container. Native click, then stop; no arbitrary picker/photo labeling. Reject stale menus with a fresh scan; cancel on app/menu changes or unassigned/non-letter key. No gesture fallback.
- Expand conservative exact aliases and native button/compact text-child matching; structural failure diagnostics (no raw text/descriptions). Previously failed targets remain device-unverified.
- Full Android compilation and Titan testing pending. No new permissions.

## v0.7.0 (Personal Edition; normal TypeFocus package)
- Nine themed app profiles, recommended shortcuts, optional function library, editable Alt + letter bindings, per-profile reset, explicit trial toggle and linked-package selection. Exact unique launcher-label linking for OpenBubbles and LastWave if available.
- Personal actions use a bounded foreground scan with exact semantic evidence, unique native target resolution, compact parent fallback, fresh target/window validation and one native click. No coordinate injection, background polling, new permissions, or automatic retry. Native acceptance is not verification.
- Universal Focus, Smart Send and X-Ray preserved; configured universal chords take precedence; excluded apps respected. Calls and payment authorization not offered. PhonePe navigation only.
- Local status per shortcut records only fixed outcome messages. Full build and device validation pending.

## v0.6.4 (Contextual X-Ray; normal TypeFocus package)
- Carry structural collection ancestry through the bounded scan. Essential suppresses explicitly identified content items, repeated comment rows, picker tiles and media grids when hierarchy and geometry support the inference; retain editable targets and functional controls outside content rows.
- Keep broad conversation row actions and omit redundant secondary image targets when a row action exists. Avoid blanket suppression of a whole comments/picker surface.
- Use the full alphabet as a safety ceiling rather than an 18-label Essential quota. If no essential targets remain, keep the session available for Tab to Extended. Extended bypasses contextual omissions, retaining existing geometry/action safeguards.
- Recognize generic functional roles using class and short semantic metadata; no package-specific conditions. Auto/Mono/Peach appearance, resolution handling and native click validation unchanged.
- Added synthetic classifier tests and expanded real-device matrix (WhatsApp, Instagram, OpenBubbles, ChatGPT, Chrome). Device validation pending.

## v0.6.3 (X-Ray precision; normal TypeFocus package)
- Essential view prioritizes editors, buttons and meaningful controls, up to 18 labels. Plain Tab toggles Extended (up to 26) while X-Ray is active; original chords retain precedence.
- Tighter owner-bound corner placement, descendant visual anchors and conservative centred glyph estimates for padded icon hit boxes. Omit ambiguous placements; native click validation unchanged.
- Semantic wrapper and sibling filtering in Essential using hierarchy, geometry and matching exposed meaning; Extended restores secondary candidates except existing redundant editor wrappers and near-identical nested targets.
- Retain keys across consecutive windows only for unique matching semantic/resource identity at nearly identical screen location; always use newly scanned nodes.
- Auto neutral light/dark styling based on system configuration; selectable Monochrome and Peach. No screenshot sampling, new permissions, or app-specific rules. Local build and device tests pending.

## v0.6.2 (X-Ray refinement; normal TypeFocus package)
- 15dp corner/edge chips with central-icon avoidance and label collision checks; omit unsafe placements rather than cover controls. Native action target stays independent of chip geometry.
- Recalculate live root, display and overlay viewport bounds, density and rotation on configuration/display/layout changes; reject stale geometry before any click.
- Suppress unnamed editor containers with actual editable descendants, restrict geometry dedupe to ancestor/descendant pairs, use visible descendant image/text anchors for wide rows when unambiguous.
- Coalesce content refreshes, avoid repainting identical labels, preserve keys for unchanged nodes even if their geometry moves. One bounded retry for incomplete dense scans, no partial or stale actions.
- WhatsApp and Instagram device acceptance suite; no app-specific rules or extra permissions. Build and device validation pending.

## v0.6.1 (X-Ray prototype; normal TypeFocus package)
- Opt-in Alt+Fn (verified scan 251, delivered keycode 113, live Alt meta) toggles a non-touchable accessibility label overlay.
- Bounded foreground application scan, unique A–Z labels, native ACTION_CLICK, fresh node/window verification, event-driven refresh only while active.
- Back/Escape or Alt+Fn exits; existing Focus/Send chords dismiss X-Ray and retain priority. Selecting an editable control returns to typing.
- No new permissions, package-specific app rules, gesture fallback or background polling. 26 labels max; unsupported, protected, cross-app or incomplete surfaces fail closed. Local compilation/device validation pending.

## v0.6.0 (X-Ray key probe; normal TypeFocus package)
- Temporary opt-in diagnostics for Alt and candidate Fn events reaching AccessibilityService.onKeyEvent; observe and explicit consume tests, 30 seconds, own activity only.
- Disarm on timeout, navigation, focus loss, activity/service teardown or manual stop. No ordinary key logging or text collection.
- Consolidate v0.5.3 release multiline Enter protection with Universal Surfaces focused-window Send routing and tests.
- Keep normal application package and existing Focus/Smart Send settings. No X-Ray overlays, scanner or active shortcut yet. No new permissions. Local build and hardware validation pending.

## v0.5.3 (Smart Send; normal application package)
- Restore controlled newline insertion for eligible multiline editors, including those that do not advertise IME_ACTION_SEND.
- Retain composer and explicit Send protection, search/sensitive/exclusion gates, composition checks and native input-session verification.
- Keep the v0.5.2 semantic Send resolver and Alt+Space engine unchanged.
- Restore original com.typefocus.app package, TypeFocus label and service name; no Observer suffix.
- Detailed diagnostics available only in debuggable builds. Local build and final device validation required before stable merge.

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
