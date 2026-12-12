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

1. **WebSocket JSON-RPC (`hermes-gateway-v1`).** The app connects to `/api/ws` with a bearer header or with a single-use ticket from the ticket endpoint. After the server sends `gateway.ready`, the client sends `client.capabilities {"server_requests": true}` and then `runtime.describe`. Prompts go out as `prompt.submit`, and the reply streams back as `turn.event` notifications. Tool approvals arrive as server-to-client `approval.request` calls. After a reconnect, the client sends `session.resume` with the last sequence number it received, so the turn picks up again without duplicate text.
2. **HTTP/SSE fallback.** If `/api/ws` is not available, the client uses the Hermes API server session endpoints (`/api/sessions/{id}/chat/stream`). If those are missing too, it uses `/v1/chat/completions`. Approval requests still appear, but you cannot answer them in this mode, and the home screen shows "HTTP · approvals off".

The HTTP/SSE endpoints and event names match Hermes 0.21.5. No public spec of the `hermes-gateway-v1` frame schema was available, so the JSON-RPC shapes are a best guess. They live only in `core/protocol/.../rpc/RpcMethods.kt` and `dto/GatewayDtos.kt`, so you can correct them without touching the app.

## Prerequisites

- JDK 17
- Android SDK with `platforms;android-37.1` and `platform-tools`. OkHttp 5.5 and Compose 1.13 need compileSdk 37.1; the app still targets API 36.
- A Hermes gateway the watch can reach: a LAN address, a Tailscale address (`100.64.0.0/10` or `*.ts.net`), or a public HTTPS URL.

```sh
sdkmanager "platforms;android-37.1" "platform-tools"
```

## Build and test

```sh
./gradlew testDebugUnitTest   # protocol tests plus Robolectric app tests, including 408 px and 456 px round-screen layout checks
./gradlew assembleDebug       # app/build/outputs/apk/debug/app-debug.apk
./gradlew assembleRelease     # minified with R8, signed with the debug key so you can sideload it
```

CI runs the same tasks on each pull request (`.github/workflows/android.yml`) and uploads both APKs as build artifacts.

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

## Project layout

| Path | Contents |
| :--- | :--- |
| `app/` | Compose screens, view models, voice and TTS, DataStore and Tink storage, `ConfigureActivity`, Tile, complication. See `app/README.md` for the configure and launch rules. |
| `core/protocol/` | `HermesGatewayClient`, WebSocket JSON-RPC and HTTP/SSE transports, `TurnAssembler`, DTOs, tests against MockWebServer |
| `scripts/install-watch.sh` | Wireless ADB pairing, install and config push |
