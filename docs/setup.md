# Setup and installation

Build and install the Hermes Companion apps for Wear OS and Android, then connect them to your gateway.

## Prerequisites

- **JDK 21.** The phone Compose tests load the Markdown renderer, which targets Java 21.
- **Android SDK** with `platforms;android-37.1` and `platform-tools`. OkHttp 5.5 and Compose 1.13 require `compileSdk` 37.1; both apps target API 36.
- **A reachable Hermes gateway:** a LAN address, a Tailscale address (`100.64.0.0/10` or `*.ts.net`), or a public HTTPS URL.

Install the required Android SDK packages:

```sh
sdkmanager "platforms;android-37.1" "platform-tools"
```

## Build and test

For a new checkout, clone the full repository.

```sh
git clone https://github.com/nthungdev/hermes-companion.git
cd hermes-companion
```

Open `android/` in Android Studio. For an existing checkout, move the SDK path file to `android/local.properties` or export `ANDROID_HOME`. Keep the sibling `contract/` directory in the checkout for the protocol tests.

Run these commands from the repository root.

```sh
./android/gradlew -p android testDebugUnitTest   # :core:protocol tests plus Robolectric unit and Compose UI tests for :app and :mobile
./android/gradlew -p android assembleDebug       # debug APKs for :app and :mobile
./android/gradlew -p android assembleRelease     # R8-minified release APKs (requires signing properties or -PallowDebugSigning=true)
./android/gradlew -p android lintDebug           # Android lint checks
```

Android CI runs tests, debug builds and signing checks. It also builds debug-signed release APKs for build configuration changes or the `build-release` label (see [.github/workflows/android.yml](../.github/workflows/android.yml)). See [release-and-signing.md](release-and-signing.md) for release signing details.

## Gateway hosts and credentials

A Hermes deployment exposes two services. Each takes a different credential, and the app needs the right pair of URL and token.

| Service | Example host | Port | What it serves | Credential |
| :--- | :--- | :--- | :--- | :--- |
| Dashboard gateway | `https://hermes.example.com` | 8642 | `/api/ws` (WebSocket JSON-RPC, approvals) and `/api/auth/ws-ticket` | A token that `/api/auth/ws-ticket` accepts, exchanged for a ticket |
| API server | `https://hermes-api.example.com` | 8643 | HTTP/SSE session and chat endpoints. No `/api/ws`. | `API_SERVER_KEY` as a bearer header |

**Dashboard gateway.** With auth enabled, `/api/ws` reads only `?ticket=`, `?token=`, a ticket subprotocol, or native grant headers. It ignores the `Authorization` header on the upgrade. Set the ticket endpoint to `/api/auth/ws-ticket`. The app POSTs the token there, receives a single-use ticket that expires after 30 seconds, and opens `/api/ws?ticket=...`. `API_SERVER_KEY` does not work here. The ticket endpoint accepts a bearer only when a gateway auth provider verifies it. With only the `basic` provider registered, no long-lived token exists yet, so the WebSocket path cannot sign in until the gateway enables a machine credential or the app gains native sign-in. A 401 or 403 from either endpoint shows as an auth error and does not fall back to HTTP/SSE.

**API server.** Use `API_SERVER_KEY` with no ticket endpoint. The app finds no `/api/ws`, falls back to HTTP/SSE, and shows `HTTP · approvals off` because approvals cannot be answered over that transport.

Profiles saved with the old default ticket path `/api/ws/ticket` keep working: the app calls `/api/auth/ws-ticket` instead.

## Install on a Wear OS watch

Hermes Watch targets round Wear OS 4+ devices (API 33+, tested on Pixel Watch 5 at 41mm 408x408 and 45mm 456x456).

1. On the watch, open **Settings > System > About > Versions** and tap **Build number** seven times to enable Developer options.
2. Open **Settings > Developer options**, enable **ADB debugging**, then enable **Wireless debugging**. Keep the watch and your computer on the same Wi-Fi network.
3. In **Wireless debugging**, tap **Pair new device**. Note the pairing address and 6-digit code, plus the connect address on the main **Wireless debugging** screen (its port differs from the pairing port).
4. Run `scripts/install-watch.sh` to pair, connect, build, install, and push your gateway configuration:

```sh
scripts/install-watch.sh \
  --pair 192.168.1.50:37121 \
  --connect 192.168.1.50:41235 \
  --url https://hermes-api.example.ts.net
```

The script reads the bearer token from `$HERMES_TOKEN` or prompts without echoing so it stays out of shell history. Subsequent installs can skip `--pair`:

```sh
scripts/install-watch.sh --connect 192.168.1.50:41235
```

Supported flags:

- `--release`: build and install the release APK instead of debug.
- `--no-build`: skip `./android/gradlew -p android` and install the existing APK.
- `--ticket-endpoint <path-or-url>`: configure a single-use WebSocket ticket endpoint, normally `/api/auth/ws-ticket`. Required for the dashboard gateway.
- `--model <id>`: set a model override.

### Configure manually over ADB or QR code

Push configuration directly with `adb`:

```sh
adb shell am start -a com.hermes.watch.CONFIGURE -n com.hermes.watch/.ConfigureActivity \
  --es url https://hermes-api.example.ts.net \
  --es token "$HERMES_TOKEN"
```

Optional extras are `ticket_endpoint` (a base-relative path such as `/api/auth/ws-ticket`, or a same-origin URL) and `model`. Pick the URL and token pair from [Gateway hosts and credentials](#gateway-hosts-and-credentials). A QR code can carry the same parameters as a deep link:

```text
hermes-watch://configure?url=https%3A%2F%2Fhermes-api.example.ts.net&token=...
```

`UrlPolicy` accepts plain `http://` only for private hosts (`localhost`, `127.0.0.0/8`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `100.64.0.0/10`, and `*.ts.net`) in all builds, while the release `network_security_config.xml` blocks cleartext traffic so release installs require HTTPS (debug builds permit cleartext for those private hosts). See [android/app/README.md](../android/app/README.md) for the full `ConfigIntentParser` validation and confirmation rules.

## Install the phone companion

The phone companion (`:mobile`, minSdk 26) installs alongside the watch app:

```sh
./android/gradlew -p android :mobile:installDebug
```

When both `:app` and `:mobile` are signed with the same key and share `applicationId` (`app.hungnguyen.hermes`), the phone companion can push gateway profiles, quick prompts, and session handoffs to the watch over the Wear OS Data Layer.

## Watch and phone surfaces

### Wear OS Tile and complication

- **Tile:** Swipe left on the watch face to the end of your tiles, tap **+**, and select **Talk to Hermes**. It provides a voice button and up to three quick prompt chips.
- **Complication:** Long-press the watch face, tap **Edit**, select a complication slot, and select **Hermes**. It supports short-text and small-image slots, shows connection status, and starts a voice session on tap.

### Phone companion surfaces

- **Home screen widget:** Add the **Hermes** Glance widget to view the latest reply and launch quick prompts.
- **Quick Settings tile:** Add **Ask Hermes** from the Android Quick Settings editor to jump straight into a new chat.
- **App shortcuts:** Long-press the Hermes launcher icon to start a new chat or launch saved quick prompts.
- **Share to Hermes:** Share plain text (`text/plain`) from any Android app directly into a Hermes chat.

## Demo mode

Both apps include a scripted Demo mode so you can try the UI without a running gateway:

- **Watch (`:app`):** Enable **Settings > Demo mode** and restart the app. It swaps in `FakeHermesGatewayClient` and plays a scripted thinking step, `web_search` tool call, `terminal` approval request, and streamed reply.
- **Phone (`:mobile`):** Enable Demo mode to run against `DemoHermesGatewayClient` with in-memory scripted history.
