<p align="center">
  <img src="docs/assets/app-icon-512.png" alt="Hermes Companion app icon" width="128" height="128" />
</p>

<h1 align="center">Hermes Companion</h1>

<p align="center">
  Standalone Wear OS client and Android phone companion for a self-hosted <a href="https://github.com/NousResearch/hermes-agent">Hermes Agent</a>.
</p>

<p align="center">
  <a href="https://github.com/nthungdev/hermes-companion/actions/workflows/android.yml"><img src="https://github.com/nthungdev/hermes-companion/actions/workflows/android.yml/badge.svg" alt="Android CI" /></a>
  <a href="LICENSE"><img src="https://img.shields.io/badge/License-Apache_2.0-blue.svg" alt="License: Apache 2.0" /></a>
  <img src="https://img.shields.io/badge/Wear_OS-4%2B_(API_33)-4C148C" alt="Wear OS 4+ (API 33)" />
  <img src="https://img.shields.io/badge/Android-8.0%2B_(API_26)-4C148C" alt="Android 8.0+ (API 26)" />
</p>

Hermes Companion lets you talk to your self-hosted Hermes Agent from your wrist or phone. Tap once, speak, and hear the reply streamed back. When Hermes requests permission to run a sensitive tool, you can inspect the arguments and approve or decline directly from the watch or phone. The watch connects straight to your gateway over Wi-Fi or LTE without needing the phone nearby.

## Features

### Wear OS app (`:app`)

- **Voice sessions:** Starts listening immediately with a live waveform and partial transcript, shows status pills while thinking or running tools, and reads replies aloud via TTS with mute, stop, and interrupt-resume controls.
- **Tool approvals:** Vibrates on approval requests, shows the tool name and summary (with expandable full JSON arguments), and accepts Allow once, Always allow (session), Decline, or voice answers ("yes", "always", "no").
- **Quick prompts:** Editable canned prompts plus typed or dictated input.
- **Tile and complication:** Watch Tile with a voice button and up to three quick prompt chips, plus a short-text / small-image complication showing connection status.
- **Standalone settings:** Gateway URL, auth token, single-use ticket endpoint (`/api/auth/ws-ticket`), dynamic model picker, TTS voice and speed (0.8x to 1.5x), auto-listen toggle, and connection health check.
- **Round screen layout:** Designed for round Wear OS 4+ displays (tested on Pixel Watch 5 at 41mm 408x408 and 45mm 456x456).

### Phone companion (`:mobile`)

- **Chat and session history:** Markdown chat UI backed by Room storage (50 most recent sessions per gateway profile), interrupted turn recovery, and voice input / TTS.
- **Watch setup and sync:** Multi-profile gateway management, QR scanner, Wear OS Data Layer sync for gateway config and quick prompts, and watch-to-phone session handoff.
- **Notifications and background turns:** Foreground service for active turns and actionable tool approval notifications.
- **Android surfaces:** Glance home screen widget, "Ask Hermes" Quick Settings tile, launcher shortcuts, and plain-text share target.

## Quick start

### Prerequisites

- JDK 21
- Android SDK with `platforms;android-37.1` and `platform-tools`
- A reachable Hermes gateway (LAN, Tailscale `100.64.0.0/10` / `*.ts.net`, or public HTTPS URL)

```sh
sdkmanager "platforms;android-37.1" "platform-tools"
```

### Build and test

For a new checkout, clone the full repository.

```sh
git clone https://github.com/nthungdev/hermes-companion.git
cd hermes-companion
```

Open `android/` in Android Studio or run these commands at the repository root.

```sh
./android/gradlew -p android testDebugUnitTest   # unit, MockWebServer, and Robolectric Compose UI tests
./android/gradlew -p android assembleDebug       # debug APKs for :app and :mobile
./android/gradlew -p android lintDebug           # Android lint checks
```

### Install on a Wear OS watch

Enable Wireless debugging on your watch and run `scripts/install-watch.sh`:

```sh
scripts/install-watch.sh \
  --pair 192.168.1.50:37121 \
  --connect 192.168.1.50:41235 \
  --url https://hermes-api.example.ts.net
```

The token depends on the host. `API_SERVER_KEY` works only on the HTTP/SSE API server, which has no `/api/ws`. The WebSocket gateway needs a ticket endpoint. See [Gateway hosts and credentials](docs/setup.md#gateway-hosts-and-credentials).

See [docs/setup.md](docs/setup.md) for manual ADB setup, QR deep links, phone companion installation, Tiles, widgets, and Demo mode.

## Project layout

| Path | Contents |
| :--- | :--- |
| [android/app/](android/app/README.md) | Wear OS app, Compose screens, voice and TTS, settings, Tile, complication, and launch security rules |
| `android/mobile/` | Android phone companion, gateway profiles, QR setup, watch sync, Room chat history, Glance widget, Quick Settings tile, and shortcuts |
| `android/core/protocol/` | `HermesGatewayClient`, WebSocket JSON-RPC (`hermes-gateway-v1`) and HTTP/SSE transports, `TurnAssembler`, DTOs, and `MockWebServer` tests |
| [contract/](contract/README.md) | Shared gateway schemas and fixtures for protocol tests and drift checks |
| `apple/ios/`, `apple/watchos/`, `apple/macos/` | Reserved directories with README files only |
| `scripts/` | Wireless ADB watch installer (`install-watch.sh`) and release config verification (`check-release-config.sh`) |

## Documentation

- [Product roadmap](docs/roadmap.md) and [agent implementation plan](docs/implementation-plan.md)
- [Design guide](design/DESIGN.md) and [interactive wireframes](design/preview/wireframes.html)

- [Setup and installation](docs/setup.md) - SDK prerequisites, watch and phone install, Tiles, widgets, and Demo mode
- [Architecture](docs/architecture.md) - module structure, WebSocket JSON-RPC and HTTP/SSE transports, Wear OS Data Layer sync, and Room chat history
- [Live smoke test](docs/smoke-test.md) - manual checks against a real Hermes 1.0.x gateway before moving the gateway image
- [Release builds and signing](docs/release-and-signing.md) - keystore setup, fail-closed signing, R8 keep rules, and HTTPS network security policy
- [Wear OS app internals](android/app/README.md) - `ConfigureActivity` security model, `LaunchGuard` extras, and round-screen screenshot tests

## Contributing and security

- Read [CONTRIBUTING.md](CONTRIBUTING.md) before opening a pull request.
- Report security vulnerabilities privately as described in [SECURITY.md](SECURITY.md).
- Participation is governed by [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).

## License

Licensed under the [Apache License 2.0](LICENSE).
