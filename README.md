# kmpy-msteams-apps

Kotlin Multiplatform transliteration of Microsoft Teams SDK `microsoft-teams-apps`, seeded from KotlinMania template. Upstream is [microsoft/teams.py `v2.2.1`][upstream]. The unmodified Python sources and license are pinned under `tmp/teams.py-2.2.1/`. The release archive SHA-256 is `540b2820199150b8528565f426c169e4d590520abd1c9b63a8093a3fbc8c2ae1`.

## Regeneration & Verification

```sh
./scripts/regenerate-python.sh --check
./gradlew test
./gradlew build
```

[upstream]: https://github.com/microsoft/teams.py/tree/v2.2.1
