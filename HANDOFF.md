# TypeFocus engineering handoff

Current source is 1.0.5, version code 42. The recommended APK remains [1.0.1](assets/TypeFocus-1.0.1.apk) from [build 38 source](https://github.com/MilesForever7/TypeFocus/tree/2d846362aea7a8d5b88c04a80735d256e1f58ea6). Preserve the package and signing identity. Keep signing material and private device logs out of Git. New builds and releases require explicit owner approval.

Read [the current device checks](docs/1.0.5.md) and [changelog](CHANGELOG.md). Build with Android SDK 37 and run the JVM suite with the Gradle wrapper using testDebugUnitTest. Local APK signing requires a separately supplied key. The test APK was produced with the standalone Kotlin and Android toolchain.

FocusService routes Fn input. Inspector owns report timing. XRayController owns scanning, foreground filtering, mapping, continuation and live revalidation. StructureTree, MappingEngine, MenuShape and RowVisibility hold the positional rules. ViewerControls and ScrollMode handle viewer recognition and gestures. Preserve native editing, taught bindings and macros. Avoid guessed clicks, cached tap positions, cluster UI and logging message content.

Next device evidence needed is the result of Fn+K inside a WhatsApp chat, picker continuation across apps, and media-only navigation under actual device latency. Keep the public download unchanged pending device feedback.
