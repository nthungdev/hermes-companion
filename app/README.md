# Hermes Watch app

Wear OS client for a self-hosted Hermes Agent. Voice first: tap "New session", speak, and the reply is spoken back while it streams.

## Configure over ADB

```sh
adb shell am start -a com.hermes.watch.CONFIGURE \
  -e url https://nas.example.ts.net:8642 \
  -e token "$HERMES_API_SERVER_KEY" \
  -e ticket_endpoint /api/ws/ticket \
  -e model hermes-default
```

`ticket_endpoint` and `model` are optional. A QR code can carry the same values as a deep link:

```text
hermes-watch://configure?url=https%3A%2F%2Fnas.example.ts.net%3A8642&token=...
```

Rules enforced by `ConfigIntentParser`:

- Only `http` and `https`. Plain `http` is accepted for `localhost`, `127.0.0.0/8`, `10.0.0.0/8` (includes the emulator host `10.0.2.2`), `172.16.0.0/12`, `192.168.0.0/16`, the Tailscale range `100.64.0.0/10`, and `*.ts.net`. Every other host needs `https`.
- URL at most 2048 characters, token at most 1024 printable ASCII characters, model at most 128 characters.
- The token is stored as Tink AES-256-GCM ciphertext. The Tink keyset is wrapped by an Android Keystore key. The token is never logged or shown.

### Risk of the exported configure activity

Android cannot restrict an exported activity to the adb shell, so any installed app can send `com.hermes.watch.CONFIGURE` or open the deep link. A malicious app could point the watch at its own gateway, or at a ticket endpoint that collects the bearer token. The app limits this:

- The ticket endpoint must be a base-relative path or an absolute URL with the same origin (scheme, host and port) as `url`. A stored ticket endpoint is dropped when the origin changes, and `GatewayConnection` never sends the token to an off-origin ticket endpoint.
- Deep links and intents from other apps always show a confirmation screen with the full origin and the ticket endpoint, including on first setup.
- Only `adb shell am start` saves without asking (the system reports `com.android.shell` as the referrer, and no `EXTRA_REFERRER` is present). It saves silently on first setup, or when the origin, ticket endpoint and token are unchanged. Anything else asks. If a device does not report the shell referrer, adb setup shows the confirmation screen too.
- The configure and approval screens ignore touches while another window covers them.

## Launch extras

`MainActivity` accepts `com.hermes.watch.extra.ACTION` = `new_voice` (start listening) or `prompt` with `com.hermes.watch.extra.PROMPT_INDEX` (index into the saved quick prompts). These extras work only with `com.hermes.watch.extra.LAUNCH_TOKEN` set to a per-install secret (`LaunchGuard`). The tile and the complication include it. Other apps cannot read it, so their launches open the home screen and nothing else. A tile `LaunchAction` is started by the system tile host and cannot reach a non-exported activity, which is why the app uses a token instead of a hidden entry point.

## Cleartext http

`src/main/res/xml/network_security_config.xml` disables cleartext traffic in release builds so production traffic requires HTTPS. `src/debug/res/xml/network_security_config.xml` enables cleartext traffic in debug builds so LAN and Tailscale gateways work over http during development. `UrlPolicy` still restricts `http://` URLs to the private hosts listed above.

## Demo mode

Settings has a "Demo mode" switch. After a restart, the app uses `FakeHermesGatewayClient`, which plays a scripted turn: thinking, a `web_search` tool call, an approval request for a `terminal` command, then a streamed answer. Without demo mode, `AppContainer.createGatewayClient()` returns `DefaultHermesGatewayClient`.

## Tests

`./gradlew :app:testDebugUnitTest` runs plain JVM tests and Robolectric tests (SDK 35). The round screen layout tests run at 408 x 408 px (`w204dp-h204dp-round-xhdpi`) and 456 x 456 px (`w228dp-h228dp-round-xhdpi`), since xhdpi is 2 px per dp. They write screenshots to `app/build/screenshots/`.
