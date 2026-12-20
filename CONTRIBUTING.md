# Contributing to Hermes Companion

Contributions are welcome. Before opening a pull request, read [docs/architecture.md](docs/architecture.md) and [docs/setup.md](docs/setup.md) to understand the module layout and local environment requirements.

## Development environment

- Install **JDK 21** and Android SDK packages `platforms;android-37.1` and `platform-tools`.
- Follow the official Kotlin code style (`kotlin.code.style=official` in [gradle.properties](android/gradle.properties)).
- Never commit keystores, passwords, gateway tokens, or personal hostnames.

## Verification before submitting

Run the local checks that match CI:

```sh
./android/gradlew -p android testDebugUnitTest
./android/gradlew -p android lintDebug
./android/gradlew -p android assembleDebug assembleRelease -PallowDebugSigning=true
./scripts/check-release-config.sh
python3 -m unittest discover -s scripts/contract
python3 scripts/contract/openrpc.py drift
```

### Module-specific requirements

- **`:core:protocol`:** Cover transport, parsing, and replay behavior with `MockWebServer` tests.
- **`:app`:** Run `./android/gradlew -p android :app:testDebugUnitTest` to verify Robolectric unit tests and round-screen layout tests (`408x408` and `456x456`).
- **`:mobile` (Room schemas):** When changing `ChatHistoryDatabase`, increment the database version, add and test a migration from the previous version, and commit the newly exported JSON schema in [android/mobile/schemas](android/mobile/schemas) alongside existing snapshots.
- **Release minification:** If a change introduces reflective class loading (`Class.forName`), add a class-specific `-keep` rule in `android/app/proguard-rules.pro` or `android/mobile/proguard-rules.pro` and verify the release build.

## Pull request guidelines

- Open an issue first for large architectural changes or protocol changes so we can agree on scope.
- Keep pull requests focused on a single concern with clear commit messages.
- Fill out the pull request template and note which devices, emulators, or tests you ran.
- All contributions are licensed under the [Apache License 2.0](LICENSE) and must follow the [Code of Conduct](CODE_OF_CONDUCT.md).
