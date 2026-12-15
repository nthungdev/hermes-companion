# Setup and installation

This guide covers building Hermes Watch from source, installing the Wear OS and phone apps, configuring a gateway connection, and enabling optional surfaces.

## Prerequisites

- **JDK 21.** The phone Compose tests load the Markdown renderer, which targets Java 21.
- **Android SDK** with `platforms;android-37.1` and `platform-tools`. OkHttp 5.5 and Compose 1.13 require `compileSdk` 37.1; both apps target API 36.
- **A reachable Hermes gateway:** a LAN address, a Tailscale address (`100.64.0.0/10` or `*.ts.net`), or a public HTTPS URL.

Install the required Android SDK packages:

```sh
sdkmanager "platforms;android-37.1" "platform-tools"
```

## Build and test

Run Gradle tasks from the repository root:

```sh
./gradlew testDebugUnitTest   # :core:protocol tests plus Robolectric unit and Compose UI tests for :app and :mobile
./gradlew assembleDebug       # debug APKs for :app and :mobile
./gradlew assembleRelease     # R8-minified release APKs (requires signing properties or -PallowDebugSigning=true)
./gradlew lintDebug           # Android lint checks
```

CI runs `testDebugUnitTest`, `assembleDebug assembleRelease -PallowDebugSigning=true`, and `./scripts/check-release-config.sh` on every pull request (see [.github/workflows/android.yml](../.github/workflows/android.yml)). See [release-and-signing.md](release-and-signing.md) for release signing details.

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
- `--no-build`: skip `./gradlew` and install the existing APK.
- `--ticket-endpoint <path-or-url>`: configure a single-use WebSocket ticket endpoint.
- `--model <id>`: set a model override.

### Configure manually over ADB or QR code

Push configuration directly with `adb`:

```sh
adb shell am start -a com.hermes.watch.CONFIGURE -n com.hermes.watch/.ConfigureActivity \
  --es url https://hermes-api.example.ts.net \
  --es token "$HERMES_TOKEN"
```

Optional extras are `ticket_endpoint` (a base-relative path or same-origin URL) and `model`. A QR code can carry the same parameters as a deep link:

```text
hermes-watch://configure?url=https%3A%2F%2Fhermes-api.example.ts.net&token=...
```

`UrlPolicy` accepts plain `http://` only for private hosts (`localhost`, `127.0.0.0/8`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `100.64.0.0/10`, and `*.ts.net`) in all builds, while the release `network_security_config.xml` blocks cleartext traffic so release installs require HTTPS (debug builds permit cleartext for those private hosts). See [app/README.md](../app/README.md) for the full `ConfigIntentParser` validation and confirmation rules.

## Install the phone companion

The phone companion (`:mobile`, minSdk 26) installs alongside the watch app:

```sh
./gradlew :mobile:installDebug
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
