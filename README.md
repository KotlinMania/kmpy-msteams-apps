# kmpy-msteams-apps

Kotlin Multiplatform transliteration of Microsoft Teams SDK `microsoft-teams-apps`, seeded from KotlinMania template. Upstream is [microsoft/teams.py `v2.2.1`][upstream]. The unmodified Python sources and license are pinned under `tmp/teams.py-2.2.1/`. The release archive SHA-256 is `540b2820199150b8528565f426c169e4d590520abd1c9b63a8093a3fbc8c2ae1`.

## Port Status — Phase 2 (29 / 74 modules)

Phase 1 + Phase 2 deliver 29 dependency-closed modules in `io.github.kotlinmania.msteams.apps`:

- Root: `OauthConnection.kt` (`normalizeConnectionName`, `connectionLookupKey`)
- `contexts`: `ClientContext.kt`
- `diagnostics`: `kmConstants.kt`, `kmTelemetry.kt`, `kmHelpers.kt` (`TeamsBotApplicationTelemetry`, `AGENT365_BAGGAGE_KEYS`, `APP_*` constants, OpenTelemetry metric/trace helpers)
- `events`: `Base.kt` (`EventProtocol`)
- `files`: `Types.kt`, `Errors.kt`, `GraphShare.kt`, `InlineImage.kt`
- `http`: `Adapter.kt` (`HttpRouteHandler`, `HttpServerAdapter`)
- `plugins`: `PluginStartEvent.kt`, `PluginErrorEvent.kt`, `PluginActivityEvent.kt`, `PluginActivitySentEvent.kt`, `PluginActivityResponseEvent.kt`, `PluginBase.kt`, `Streamer.kt`
- `routing`: `ActivityRouteConfigs.kt` (`ACTIVITY_ROUTES`, event/agent-lifecycle route selectors)
- `socketmode`: `Types.kt`, `Signalr.kt`, `Envelope.kt`
- `state`: `Options.kt`, `TurnState.kt`, `Container.kt`, `Loader.kt`
- `utils`: `Thread.kt`, `ActivityUtils.kt`, `Retry.kt`

Transpiler-generated tests (`FilesErrorsTest.kt`) and KMP behavioral parity suites (`ThreadTest.kt`, `FileErrorsTest.kt`, `DiagnosticsConstantsTest.kt`, `Phase1CoreTypesTest.kt`, `ActivityUtilsTest.kt`, `RetryTest.kt`, `GraphShareTest.kt`, `InlineImageTest.kt`, `AppsDiagnosticsTest.kt`, `StateTest.kt`, `SocketModeSignalRTest.kt`, `SocketModeEnvelopeTest.kt`, `ActivityRouteConfigsTest.kt`) live under `src/common/commonTest/kotlin/io/github/kotlinmania/msteams/apps/`, and Swift Export tests live in `src/swift/swift-test-harness/Tests/SwiftTestHarnessTests/ExampleTests.swift`.

## Regeneration & Verification

```sh
./scripts/regenerate-python.sh --check
./scripts/regenerate-python-tests.sh --check
./gradlew test
./gradlew build
```

[upstream]: https://github.com/microsoft/teams.py/tree/v2.2.1
