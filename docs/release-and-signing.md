# Release builds and signing

Both `:app` and `:mobile` build R8-minified release APKs with fail-closed signing and strict HTTPS network security.

## Shared identity and versioning

`:app` and `:mobile` share:

- `applicationId`: `app.hungnguyen.hermes`
- Version properties in [gradle.properties](../android/gradle.properties): `VERSION_CODE` (positive integer) and `VERSION_NAME` (non-empty string)
- Release signing key

Sharing the application ID and signing certificate is required so the Wear OS Data Layer can deliver messages between the phone and watch apps. Missing or invalid `VERSION_CODE` or `VERSION_NAME` values fail Gradle configuration immediately.

## Signing a release build

Run the commands below at the repository root. Gradle resolves relative `HERMES_RELEASE_STORE_FILE` paths against `android/`. Use an absolute path to the existing key for upgrades.

1. Generate a keystore outside the repository. Never commit keystores or passwords.

```sh
keytool -genkeypair -v -keystore ~/hermes-release.jks -storetype PKCS12 \
  -keyalg RSA -keysize 2048 -validity 10000 -alias hermes-release
```

2. Supply all four signing properties via environment variables or `~/.gradle/gradle.properties`:

```sh
export HERMES_RELEASE_STORE_FILE="$HOME/hermes-release.jks"
export HERMES_RELEASE_STORE_PASSWORD="..."
export HERMES_RELEASE_KEY_ALIAS="hermes-release"
export HERMES_RELEASE_KEY_PASSWORD="..."
./android/gradlew -p android :app:assembleRelease :mobile:assembleRelease
```

### Fail-closed signing and local smoke tests

Release packaging tasks (`assembleRelease`, `bundleRelease`, `packageRelease`, and `installRelease`) fail closed when signing properties are missing or incomplete. Debug builds, unit tests, and lint tasks do not require signing properties.

For local smoke tests or CI runs without a release keystore, opt in to debug signing explicitly:

```sh
./android/gradlew -p android assembleRelease -PallowDebugSigning=true
# or set HERMES_ALLOW_DEBUG_SIGNING=true
```

Gradle logs a warning for each module when `allowDebugSigning` is active. Never distribute a debug-signed release APK. CI passes this flag because it has no keystore, so APKs uploaded as CI artifacts are debug-signed.

Run `./scripts/check-release-config.sh` to verify that release signing and version validation fail closed as expected.

## R8 keep rules

Release builds enable `isMinifyEnabled = true` and `isShrinkResources = true` using [android/app/proguard-rules.pro](../android/app/proguard-rules.pro) and [android/mobile/proguard-rules.pro](../android/mobile/proguard-rules.pro).

Current rules:

- **`kotlinx.serialization`:** Consumer rules bundled in `kotlinx-serialization-core` keep `Companion` and `serializer()` for every `@Serializable` class, so no package-wide serialization keep rules are needed. Both modules retain `-keepattributes InnerClasses`.
- **Room and Glance (`:mobile`):** Room and Glance ship their own consumer rules. Because Glance renders widgets through WorkManager (`work-runtime` 2.7.1), `android/mobile/proguard-rules.pro` keeps the zero-argument constructor of `androidx.work.OverwritingInputMerger` under R8 full mode so widgets do not stall on the loading layout.
- **OkHttp:** Both modules suppress optional platform warnings (`okhttp3.internal.platform.**`, `org.conscrypt.**`, `org.bouncycastle.**`, `org.openjsse.**`).
- **Adding new rules:** New `@Serializable` classes require no extra rule. Add a class-specific `-keep` rule only when a class is loaded reflectively by name (`Class.forName`).

## Cleartext HTTP and network security policy

- **Release builds:** `src/main/res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="false"` in both `:app` and `:mobile`. Production installs require HTTPS (for example, Tailscale Serve or a TLS reverse proxy).
- **Debug builds:** `src/debug/res/xml/network_security_config.xml` sets `cleartextTrafficPermitted="true"` so local, LAN, and Tailscale `http://` gateways work during development.
- **Host validation:** `UrlPolicy` restricts `http://` URLs to private hosts (`localhost`, `127.0.0.0/8`, `10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`, `100.64.0.0/10`, and `*.ts.net`) in all build variants. Public hosts always require `https://`.
