# kmpy-msteams-apps

Kotlin Multiplatform transliteration of Microsoft Teams SDK `microsoft-teams-apps`, seeded from KotlinMania template. Upstream is [microsoft/teams.py `v2.2.1`][upstream]. The unmodified Python sources and license are pinned under `tmp/teams.py-2.2.1/`. The release archive SHA-256 is `540b2820199150b8528565f426c169e4d590520abd1c9b63a8093a3fbc8c2ae1`.

## Port Status — Phase 1 (17 / 74 modules)

Phase 1 delivers the dependency-closed leaf modules in `io.github.kotlinmania.msteams.apps`:

- Root: `OauthConnection.kt` (`normalizeConnectionName`, `connectionLookupKey`)
- `contexts`: `ClientContext.kt`
- `diagnostics`: `kmConstants.kt`, `kmTelemetry.kt` (`TeamsBotApplicationTelemetry`, `AGENT365_BAGGAGE_KEYS`, `APP_*` constants)
- `events`: `Base.kt` (`EventProtocol`)
- `files`: `Types.kt`, `Errors.kt` (`FileError` hierarchy and guidance helpers)
- `http`: `Adapter.kt` (`HttpRouteHandler`, `HttpServerAdapter`)
- `plugins`: `PluginStartEvent.kt`, `PluginErrorEvent.kt`, `PluginActivityEvent.kt`, `PluginActivitySentEvent.kt`, `PluginActivityResponseEvent.kt`, `PluginBase.kt`, `Streamer.kt`
- `state`: `Options.kt` (`StateOptions`)
- `utils`: `Thread.kt` (`toThreadedConversationId`)

Behavioral unit tests live under `src/common/commonTest/kotlin/io/github/kotlinmania/msteams/apps/` (`ThreadTest.kt`, `FileErrorsTest.kt`, `DiagnosticsConstantsTest.kt`, `Phase1CoreTypesTest.kt`), and Swift Export tests live in `src/swift/swift-test-harness/Tests/SwiftTestHarnessTests/ExampleTests.swift`.

## Regeneration & Verification

```sh
./scripts/regenerate-python.sh --check
./gradlew test
./gradlew build
```

[upstream]: https://github.com/microsoft/teams.py/tree/v2.2.1
