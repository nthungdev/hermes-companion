# Security policy

## Reporting a vulnerability

Do not open a public GitHub issue for security vulnerabilities.

Report vulnerabilities privately through [GitHub Security Advisories](https://github.com/nthungdev/hermes-companion/security/advisories/new) for this repository. Include:

- Affected module (`:app`, `:mobile`, or `:core:protocol`) and app version (`VERSION_NAME` / commit SHA)
- Clear reproduction steps or proof of concept
- Potential impact and any suggested mitigation

## Security architecture

The Android apps handle gateway bearer tokens, tool execution approvals, and exported Android entry points. Key implemented controls are documented at their source:

- **Token storage:** Gateway tokens are encrypted with Tink AES-256-GCM using a keyset wrapped by Android Keystore. Tokens are never logged or displayed.
- **Transport security:** Release builds enforce HTTPS-only traffic via `network_security_config.xml` (`cleartextTrafficPermitted="false"`), and `UrlPolicy` restricts `http://` URLs to private hosts in all builds. Ticket exchange rejects HTTP redirects and never sends tokens to off-origin endpoints. See [docs/release-and-signing.md](docs/release-and-signing.md).
- **Exported activity and launch guards:** `ConfigureActivity` requires explicit user confirmation for deep links and third-party app intents, and `ConfigureActivity` and `ApprovalScreen` ignore obscured touches (`HIDE_OVERLAY_WINDOWS`). `MainActivity` launch extras require a per-install secret (`LaunchGuard`). See [android/app/README.md](android/app/README.md).
- **Release signing:** Release packaging tasks fail closed if signing credentials are missing or partial. See [docs/release-and-signing.md](docs/release-and-signing.md).
