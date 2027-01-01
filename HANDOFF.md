# TypeFocus engineering handoff

Development source is 1.0.6, version code 43. Keep [1.0.1](assets/TypeFocus-1.0.1.apk) as the recommended download. [Build 38 source](https://github.com/MilesForever7/TypeFocus/tree/2d846362aea7a8d5b88c04a80735d256e1f58ea6) remains the fallback. Keep signing material and user diagnostics private. Further implementation, builds and releases require explicit owner approval.

See [device checks](docs/1.0.6.md). The repository uses SDK 37. Run testDebugUnitTest with the Gradle wrapper or use the standalone build and test scripts in the private source bundle. Preserve the application ID and certificate for upgrades.

XRayController.assignment shares the native list and bindings across direct Fn and overlay rendering. StructureTree reconciles native rows with proven collection targets. MappingEngine reserves meaningful letters in Essential. Keep the slot of an unresolved item empty. Preserve identity checks, native editing, personal bindings and foreground restrictions. DeviceRegressionTest uses synthetic, redacted geometry. No raw captures belong in source control.

The next evidence to collect is actual row selection across mixed widget classes, Fn+K on both WhatsApp screens, mic ownership, picker follow-up, and real Story and Reel behaviour. Check Black Box timing against what actually happened on the phone. Keep the promoted APK unchanged until device tests warrant a separate release decision.
