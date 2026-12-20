# Hermes Watch Wear OS app (`:app`)

Standalone Wear OS client for a self-hosted Hermes Agent. For build prerequisites, watch installation, Tiles, and Demo mode usage, see [docs/setup.md](../../docs/setup.md).

## Configuration validation (`ConfigIntentParser`)

`ConfigureActivity` accepts `com.hermes.watch.CONFIGURE` intents and `hermes-watch://configure` deep links with `url`, `token`, and optional `ticket_endpoint` and `model` parameters. `ConfigIntentParser` enforces:

- **Schemes and hosts:** Only `http` and `https`. Plain `http` is accepted only for `localhost`, `127.0.0.0/8`, `10.0.0.0/8` (including the emulator host `10.0.2.2`), `172.16.0.0/12`, `192.168.0.0/16`, the Tailscale range `100.64.0.0/10`, and `*.ts.net`. Every other host requires `https`. Release builds also enforce HTTPS-only traffic via `network_security_config.xml` (see [docs/release-and-signing.md](../../docs/release-and-signing.md)).
- **Length bounds:** URL at most 2048 characters, token at most 1024 printable ASCII characters, model at most 128 characters.
- **Token storage:** The token is encrypted with Tink AES-256-GCM using a keyset wrapped by Android Keystore. The app never logs or displays the token.

### Risk of the exported configure activity

Android cannot restrict an exported activity to the `adb` shell, so any installed app can send `com.hermes.watch.CONFIGURE` or open `hermes-watch://configure`. A malicious app could attempt to point the watch at its own gateway or at a ticket endpoint that collects the bearer token. The app limits this risk:

- The ticket endpoint must be a base-relative path or an absolute URL with the same origin (scheme, host, and port) as `url`. A stored ticket endpoint is dropped when the origin changes, and `GatewayConnection` never sends the token to an off-origin ticket endpoint.
- Deep links and intents from other apps always show a confirmation screen with the full origin and ticket endpoint, including on first setup.
- Only `adb shell am start` saves without asking (when the system reports `com.android.shell` as the referrer and no `EXTRA_REFERRER` is present). It saves silently on first setup or when the origin, ticket endpoint, and token are unchanged; any other change prompts for confirmation. If a device does not report the shell referrer, `adb` setup shows the confirmation screen too.
- The configure and approval screens ignore touches while another window covers them (`HIDE_OVERLAY_WINDOWS`).

## Launch extras (`LaunchGuard`)

`MainActivity` accepts `com.hermes.watch.extra.ACTION` = `new_voice` (start listening) or `prompt` with `com.hermes.watch.extra.PROMPT_INDEX` (index into saved quick prompts).

These extras work only when `com.hermes.watch.extra.LAUNCH_TOKEN` matches the per-install secret managed by `LaunchGuard`. The Tile and complication include this token. Other apps cannot read it, so their launches open the home screen only. Because the system tile host launches `LaunchAction` intents and cannot reach a non-exported activity, `LaunchGuard` protects the exported entry point instead.

## Demo mode wiring

Enabling **Settings > Demo mode** and restarting causes `AppContainer.createGatewayClient()` to return `FakeHermesGatewayClient` instead of `DefaultHermesGatewayClient`. `FakeHermesGatewayClient` replays a scripted turn: thinking, a `web_search` tool call, a `terminal` approval request, and a streamed reply.

## Tests

`./android/gradlew -p android :app:testDebugUnitTest` runs JVM unit tests and Robolectric tests (SDK 35). Round-screen layout tests run at 408x408 px (`w204dp-h204dp-round-xhdpi`) and 456x456 px (`w228dp-h228dp-round-xhdpi`), writing screenshots to `android/app/build/screenshots/`.
