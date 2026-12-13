# Hermes Watch

Hermes Watch is a standalone Wear OS app for a self-hosted Hermes Agent. You tap once and speak, and Hermes replies out loud. When Hermes wants to run a sensitive tool, the watch vibrates and shows a card where you allow or decline the call. The app connects straight to your gateway over Wi-Fi or LTE, so the phone does not need to be nearby.

It targets the Pixel Watch 5: 41mm (408×408) and 45mm (456×456) round screens. It needs Wear OS 4 or later (API 33).

## What it does

- **Voice sessions.** "New session" starts listening right away. The screen moves through four states: Listening shows a live waveform and a partial transcript, Thinking or Running tools shows a status pill, and Responding shows a short summary card while text-to-speech reads the reply. You can stop or mute speech, and resume a turn after a call or notification interrupts it.
- **Tool approvals.** When Hermes asks for approval, the watch vibrates and shows the tool name and a one-line summary. "Show details" opens the full JSON arguments. You answer with Allow once, Always allow (this session), Decline, or by voice with "yes", "always" or "no".
- **Quick prompts.** A drawer offers editable canned prompts, such as "Status check", "Summarize inbox" and "Check homelab", plus typed or dictated text.
- **Tile and complication.** The Tile has a "Talk to Hermes" button and up to three quick prompt chips. The complication shows whether Hermes is connected and starts a voice session when tapped.
- **Settings.** You can set the gateway URL, auth token, ticket endpoint and a model override; the model list comes from the gateway. You can also pick the TTS voice and speed (0.8x to 1.5x), turn auto-listen on or off, and run a connection health test.

## How it talks to Hermes

`:core:protocol` holds the `HermesGatewayClient` interface and two transports:

1. **WebSocket JSON-RPC (`hermes-gateway-v1`).** The client targets `/api/ws` with a bearer header or a single-use ticket. Ticket exchange requires a direct response and rejects redirects. After `gateway.ready`, it sends `client.capabilities` (`server_requests: true` and client identity) and enables tool approvals when `"approval"` is returned in the server's `server_requests` list. Server-to-client `approval` requests (and legacy `approval.request` calls) render approval cards and reply with `{"choice": "once" | "session" | "deny"}`. `approval.cancelled` notifications dismiss stale pending cards. After a reconnect, `session.events.since` (`session_id`, `last_seen`, `replay_epoch`) replays missed events and re-delivers any unanswered `open_requests`.
2. **HTTP/SSE fallback.** If `/api/ws` is not available, the client uses the Hermes API server session endpoints (`/api/sessions/{id}/chat/stream`). If those are missing too, it uses `/v1/chat/completions`. Approval requests still appear, but you cannot answer them in this mode, and the home screen shows "HTTP · approvals off".

The HTTP/SSE endpoints and event names match Hermes 0.21.5. For that integration, use the HTTP API server URL. In WebSocket mode, `client.capabilities`, `approval` requests and `choice` results, `approval.cancelled`, and `session.events.since` match the [Upstream OpenRPC contract](https://github.com/NousResearch/hermes-agent/blob/bbcbd50992a7b14be9588c797fa9ce390ad12c71/apps/shared/src/gateway-contract.openrpc.json). Remaining differences in WebSocket mode: the client still calls `runtime.describe` during the handshake, calls `turn.cancel` instead of `session.interrupt`, and expects streamed updates as `turn.event` notifications rather than separate `message.*` notifications.

## Prerequisites

- JDK 21. The phone Compose tests load the Markdown renderer, which targets Java 21.
- Android SDK with `platforms;android-37.1` and `platform-tools`. OkHttp 5.5 and Compose 1.13 need compileSdk 37.1; the app still targets API 36.
- A Hermes gateway the watch can reach: a LAN address, a Tailscale address (`100.64.0.0/10` or `*.ts.net`), or a public HTTPS URL.

```sh
sdkmanager "platforms;android-37.1" "platform-tools"
```

## Build and test

```sh
./gradlew testDebugUnitTest   # :core:protocol tests plus Robolectric unit and Compose UI tests for :app and :mobile
./gradlew assembleDebug       # debug APKs for :app and :mobile
./gradlew assembleRelease     # R8-minified release APKs (needs release signing props or -PallowDebugSigning=true)
./gradlew lintDebug           # Android lint checks
```

CI runs `testDebugUnitTest` and `assembleDebug assembleRelease` on each pull request (`.github/workflows/android.yml`) and uploads the watch APKs as build artifacts. The phone Compose UI tests in `:mobile` run headless under Robolectric inside `:mobile:testDebugUnitTest`.

## Release builds and signing

`:app` and `:mobile` share the same `applicationId` (`app.hungnguyen.hermes`), version properties (`VERSION_CODE` and `VERSION_NAME` in `gradle.properties`), and release signing key so the Wear OS Data Layer can deliver messages between the phone and watch.

To build release APKs signed with a release keystore:

1. Generate a keystore outside the repository (never commit keystores or passwords):

```sh
keytool -genkeypair -v -keystore ~/hermes-release.jks -storetype PKCS12 \
  -keyalg RSA -keysize 2048 -validity 10000 -alias hermes-release
```

2. Provide the signing properties via environment variables or `~/.gradle/gradle.properties`:

```sh
export HERMES_RELEASE_STORE_FILE="$HOME/hermes-release.jks"
export HERMES_RELEASE_STORE_PASSWORD="..."
export HERMES_RELEASE_KEY_ALIAS="hermes-release"
export HERMES_RELEASE_KEY_PASSWORD="..."
./gradlew :app:assembleRelease :mobile:assembleRelease
```

Release builds fail closed. If all four signing properties are absent, `assembleRelease`, `bundleRelease`, and `packageRelease` stop with an error instead of producing a debug-signed release APK. Partial signing configuration also fails the build.

For local smoke tests or CI runs that have no keystore, opt in to debug signing explicitly:

```sh
./gradlew assembleRelease -PallowDebugSigning=true   # or HERMES_ALLOW_DEBUG_SIGNING=true in the environment
```

Gradle logs a warning for each module. A debug-signed release APK is only for testing: never distribute it. CI passes this flag because it has no keystore, so APKs in the CI artifact are debug-signed. Debug builds, tests, and lint do not need signing properties or the flag.

`VERSION_CODE` (positive integer) and `VERSION_NAME` must be set in the root `gradle.properties` or passed with `-P`. A missing or invalid value fails configuration with a message naming the property.

### R8 keep rules

The `kotlinx-serialization-core` AAR ships consumer rules that keep `Companion` and `serializer()` for every `@Serializable` class, so `proguard-rules.pro` has no package-wide serialization keeps. Follow-up PRs need these additions:

- #8 / #9 (Room): none expected. Room generates its DAOs and ships consumer rules. Add a rule only if an entity or converter is loaded by reflection or by name.
- #12 / #13 (Glance widgets): none expected. Glance and WorkManager ship consumer rules. Keep `GlanceAppWidgetReceiver` subclasses only if they are not declared in the manifest.
- Any new `@Serializable` class needs no rule. A class looked up by name at runtime (`Class.forName`) needs a class-specific `-keep`.

### Cleartext HTTP policy

Release builds enforce HTTPS-only traffic via `src/main/res/xml/network_security_config.xml` (`cleartextTrafficPermitted="false"`). Use HTTPS (for example Tailscale Serve or a TLS reverse proxy) for release installs. Debug builds include `src/debug/res/xml/network_security_config.xml` with `cleartextTrafficPermitted="true"` so local, LAN, and Tailscale `http://` gateways work during development.

## Install on a Pixel Watch 5

1. On the watch, open **Settings > System > About > Versions** and tap **Build number** seven times to turn on Developer options.
2. Open **Settings > Developer options**, turn on **ADB debugging**, then **Wireless debugging**. The watch and your computer must be on the same Wi-Fi network.
3. In **Wireless debugging**, tap **Pair new device**. Note the pairing address and the 6-digit code. Also note the connect address shown on the main **Wireless debugging** screen; its port differs from the pairing port.
4. Run the install script. It pairs, connects, builds, installs, and pushes your gateway config in one step:

```sh
scripts/install-watch.sh \
  --pair 192.168.1.50:37121 \
  --connect 192.168.1.50:41235 \
  --url https://hermes-api.example.ts.net
```

The script reads the token from `$HERMES_TOKEN`, or asks for it without echoing it, so the token stays out of your shell history. Later installs skip pairing: `scripts/install-watch.sh --connect 192.168.1.50:41235`. Pass `--release` to install the minified build, `--ticket-endpoint /api/ws/ticket` to use ticket auth, and `--model <id>` to set a model override.

### Configure by hand

```sh
adb shell am start -a com.hermes.watch.CONFIGURE -n com.hermes.watch/.ConfigureActivity \
  --es url https://hermes-api.example.ts.net \
  --es token "$HERMES_TOKEN"
```

Optional extras: `ticket_endpoint` (a path, or a URL with the same origin as `url`) and `model`. A QR code can carry the same values as a deep link, `hermes-watch://configure?url=...&token=...`. Deep links and requests from other apps always show a confirmation screen with the gateway origin before anything is saved.

Plain `http` works only for private hosts: `localhost`, `10/8`, `172.16/12`, `192.168/16`, the Tailscale range and `*.ts.net`. Every other host needs `https`. The token is encrypted with Tink AES-256-GCM, and the key that protects it lives in Android Keystore. The app never logs or displays the token.

## Add the Tile and complication

- **Tile:** swipe left on the watch face to the end of your tiles, tap **+**, and choose **Hermes**.
- **Complication:** long-press the watch face, tap **Edit**, choose a complication slot, and pick **Hermes**. It supports short-text and small-image slots.

## Demo mode

**Settings > Demo mode** swaps in a scripted gateway after an app restart. It plays a thinking step, a tool call, an approval request for a `terminal` command, and a streamed reply. Use it to try the UI without a gateway.

## Phone chat history

The phone app keeps the 50 most recently used or updated sessions per gateway profile in app-private Room storage. Chat restores the last selected session. Chat and Sessions show saved history while the gateway refreshes. The Watch tab can delete a profile and its saved history. Changing a profile's gateway URL creates a fresh cache and clears the previous gateway's saved token. Credentials stay in the Tink-backed profile store. Phone Demo mode keeps scripted history in memory.

When a turn stops mid-reply, Chat shows the partial text as interrupted. On restart it requests the remaining WebSocket events using the saved sequence and replay epoch. If replay is unavailable, Chat requests the session transcript and keeps the interrupted text when that transcript has no finished reply.

The phone exposes session summaries and the latest completed reply as profile-scoped flows through `ChatHistoryReader`. Room exports the schema to [mobile/schemas](mobile/schemas). For each schema change, increment the database version, add and test the migration from the previous version, and commit the new schema snapshot alongside the existing ones.

## Project layout

| Path | Contents |
| :--- | :--- |
| `app/` | Wear OS app, Compose screens, voice and TTS, settings, Tile, and complication. See [app/README.md](app/README.md) for configuration and launch rules. |
| `mobile/` | Phone companion, gateway profiles, QR setup, watch sync, chat and session history |
| `core/protocol/` | `HermesGatewayClient`, WebSocket JSON-RPC and HTTP/SSE transports, `TurnAssembler`, DTOs, tests against MockWebServer |
| `scripts/install-watch.sh` | Wireless ADB pairing, install and config push |
