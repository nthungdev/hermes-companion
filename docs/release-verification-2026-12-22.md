# Release verification report (2026-12-22)

Recommendation: **hold** for public distribution. Candidate `a1d973d9664cd394fb190154e61e6011ffd5815d` passes the automated Android, protocol, contract, token, and release configuration checks, and passes non-destructive Pixel 7 QA with zero crashes or database errors. Public release remains blocked on live authenticated gateway verification, physical Pixel Fold and Wear OS hardware QA, manual TalkBack and Pure Black OLED sign-off, production keystore signing, and the `playwright-core` preview test run.

## Verification scope

- Candidate commit: `a1d973d9664cd394fb190154e61e6011ffd5815d` on `main` (Assignment K integration, PR #61, `OMA-183`).
- App version: `app.hungnguyen.hermes` `versionCode=2`, `versionName=0.2.0` (`minSdk=26` mobile, `minSdk=33` watch, `targetSdk=36`).
- Runtime toolchain: OpenJDK `21.0.11` (`JBR-21.0.11+10-1163.116-nomod`), Node.js `v26.13.1`, Python 3.
- Live hardware used: Google Pixel 7 (`panther`), USB serial `2A301FDH2000EH`, Android 17 (SDK 37, build `CP4A.261205.008.B2`).
- Constraints observed: no emulators started, no app data wiped, no owner credentials altered, no live gateway mutations sent, no release signing keys touched, no `hermes-agent` bump, no production source edits.
- Evidence labels:
  - `PASS (verified)`: executed directly in this run with exit code 0 or confirmed on the Pixel 7.
  - `FAIL (defect)`: executed directly and reproduced a product or test defect.
  - `SIMULATED/ROBOLECTRIC`: executed in unit tests, Compose tests, Robolectric, or MockWebServer fixtures without live hardware or gateway auth.
  - `UNTESTED`: skipped or blocked due to unavailable dependency, hardware, credentials, or licensing rights.

## Command verification matrix

All commands ran from the repository root with `JAVA_HOME` set to JDK 21.

| Command | Result | Label | Notes and counts |
| --- | --- | --- | --- |
| `python3 design/build_tokens.py --check` | Exit 0 | `PASS (verified)` | 88 color pairs passed (lowest contrast 5.65 to 1). 98 tokens verified. |
| `python3 design/check_gateway.py` | Exit 0 | `PASS (verified)` | Hermes 1.0.3 and 1.0.8 preview schema checks passed. |
| `node design/test-preview.cjs` | Exit 1 | `UNTESTED` | `MODULE_NOT_FOUND` for `playwright-core`. Google Chrome is present at `/Applications/Google Chrome.app`, but `node_modules` and `design/node_modules` are absent. |
| `./android/gradlew -p android :core:protocol:test :mobile:testDebugUnitTest :app:testDebugUnitTest` | Exit 0 | `SIMULATED/ROBOLECTRIC` | 1,028 tests passed across 122 suites (0 failed, 0 errors, 0 skipped). `:core:protocol`: 21 suites, 227 tests. `:mobile`: 76 suites, 586 tests. `:app`: 25 suites, 215 tests. |
| `./android/gradlew -p android testDebugUnitTest lintDebug` | Exit 0 | `PASS (verified)` | 0 lint errors. `:app` reported 22 warnings. `:mobile` reported 14 warnings and 1 hint. |
| `./android/gradlew -p android assembleDebug assembleRelease -PallowDebugSigning=true` | Exit 0 | `PASS (verified)` | Debug and R8-minified release APKs built with explicit debug signing opt-in (local verification only). Artifacts: `app-debug.apk` (58 MB), `app-release.apk` (4.4 MB), `mobile-debug.apk` (30 MB), `mobile-release.apk` (4.1 MB). |
| `./scripts/check-release-config.sh` | Exit 0 | `PASS (verified)` | All 9 fail-closed signing and version validation checks passed (`assembleRelease`, `packageRelease`, `assR`, `bundleRelease`, debug/lint exemption, opt-in flag, missing/non-numeric `VERSION_CODE`, empty `VERSION_NAME`). |
| `python3 -m unittest discover -s scripts/contract` | Exit 0 | `PASS (verified)` | 12 tests ran in 0.019 s (`OK`). |
| `python3 scripts/contract/openrpc.py drift` | Exit 0 | `PASS (verified)` | No drift in watched names between pinned `v1.0.3` and `v1.0.8`. Unwatched delta: `methods +4/-0`, `x-canonical-methods +4/-0`, `x-notifications +2/-0`. 7 compatible schema changes reported. |
| `python3 design/check_native_tokens.py` (additional check) | Exit 0 | `PASS (verified)` | 88 color pairs passed (lowest contrast 5.65 to 1). Native phone and watch tokens match `hermes.tokens.json`. No bundled `hermes-avatar` file found under Android modules. |

### Lint warning summary

No lint errors occurred. Existing non-blocking warnings:

- `:app` (22 warnings): `GradleDependency` (8), `IntentFilterUniqueDataAttributes` (3), `UseKtx` (3), `UnusedResources` (2), `WearRecents` (2), `NewerVersionAvailable` (1), `InsecureBaseConfiguration` (1), `DataExtractionRules` (1), `ObsoleteSdkInt` (1).
- `:mobile` (14 warnings, 1 hint): `UnusedAttribute` (3), `UseKtx` (3), `InlinedApi` (1), `OldTargetApi` (1), `ModifierParameter` (1), `InsecureBaseConfiguration` (1), `DataExtractionRules` (1), `ObsoleteSdkInt` (1), `Overdraw` (1), `UnusedResources` (1), hint `ReportShortcutUsage` (1).

## Connected Pixel 7 device QA

Device metadata and baseline settings were recorded before installing the candidate debug APK:

- Device: Google Pixel 7 (`panther`), Android 17, SDK 37, build `CP4A.261205.008.B2`.
- Display: `1080x2400` at `420dpi`, `fontScale: 1.15`, `sw411dp w411dp h914dp`, night mode enabled.
- Original orientation settings: `accelerometer_rotation=0`, `user_rotation=0`.
- Install command: `adb -s 2A301FDH2000EH install -r android/mobile/build/outputs/apk/debug/mobile-debug.apk` (`Success`, data preserved).
- Installed flags: `versionCode=2`, `versionName=0.2.0`, `flags=[ DEBUGGABLE HAS_CODE ALLOW_CLEAR_USER_DATA ]`.
- Preserved runtime permissions: `POST_NOTIFICATIONS` granted, `ACCESS_LOCAL_NETWORK` granted, `CAMERA` denied, `RECORD_AUDIO` denied.
- Screenshots: omitted because the existing device profile contains live hostname and cached transcript data. Inspection used redacted `uiautomator` hierarchy dumps.

| Check | Label | Result |
| --- | --- | --- |
| Cold launch (`am start -S -W`) | `PASS (verified)` | `LaunchState: COLD`, `TotalTime: 1102 ms`, `WaitTime: 1105 ms`, `Status: ok`. Initial `am force-stop` launch reported `WARM` with `TotalTime: 1377 ms`. |
| Chat screen | `PASS (verified)` | Single top navigation bar (`Open history`, `Chat`, `Tasks`, settings avatar). Cached history banner, `Sign in` prompt, `Continue on watch`, `New chat`, `Chat options`, `Voice input`, and `Send prompt` rendered. `Add to chat` menu contained only local quick prompts (`Status check`, `Summarize inbox`, `Check homelab`) with no optional gateway items. |
| Tasks screen (`TasksRoute`) | `PASS (verified)` | Rendered cleanly with empty observed state (`Task activity`, `QUIET`, `No active tasks observed`). |
| History drawer | `PASS (verified)` | Rendered `History`, `Open settings`, `Close history`, `Recent sessions`, `Search chats`, `Retry`, and `New chat`. `Close history` closed the drawer cleanly. See low-severity Back/IME note below. |
| Settings screen | `PASS (verified)` | Separated sections rendered cleanly: `Profiles` (credentials and connection), `Watch` (sync and quick prompts), `Appearance` link, `Device preferences` (`Brief artwork`: `Sunrise`/`Moonlight`/`No artwork`, `In-app alerts`, `Reduce motion`), `Notifications`, and `About` (`Version 0.2.0 (2)`). |
| Appearance screen | `PASS (verified)` | Rendered preview (`Needs you`, `Review`), `Mode` (`System`/`Light`/`Dark`), `Colors` (`Hermes`/`Wallpaper`/`Blue`/`Teal`/`Green`/`Amber`/`Rose`), `Background` (`Pure black`), and `Chat text size` (`Small`/`Medium`/`Large`). |
| Rotation (portrait, landscape, portrait) | `PASS (verified)` | Verified on both `Appearance` and `Chat` via `user_rotation` (`0 -> 1 -> 0`). Active screen and window focus remained on `MainActivity` with no crash. In landscape `Chat` with IME open, 28 nodes remained visible including composer actions at `y=290..344`. |
| Resize stability | `PASS (verified)` | Verified via `wm size 1080x1600` (`411dp x 610dp`) and `wm size 1080x1200` (`411dp x 457dp`), then reset to `1080x2400`. Navigation bar, cached banner, `Sign in`, and composer remained visible with no crash. True split-screen CLI (`cmd activity task set-windowing-mode`) is unavailable on Android 17 (`Error: unknown command 'set-windowing-mode'`). |
| Logcat errors | `PASS (verified)` | Zero entries in `AndroidRuntime:E`, `SQLiteDatabase:E`, `SQLiteLog:E`, `Room:E`, and app PID error-level logs. Only two benign INFO `hiddenapi` lines appeared for `androidx.sqlite.db.framework.FrameworkSQLiteDatabase` (platform-allowed reflection). |
| Device state restoration | `PASS (verified)` | Verified `Physical size: 1080x2400`, `420dpi`, `accelerometer_rotation=0`, `user_rotation=0`, and `MainActivity` focused. |

## Confirmed defects and visual observations

No production code was changed in this verification PR. Route the items below to separate follow-up PRs.

### Defect 1: duplicate read-aloud accessibility label (LOW)

- Location: [MessageActions.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/MessageActions.kt#L166-L175).
- Evidence: `IconButton` sets `.semantics { contentDescription = readLabel }` on line 170 and its child `Icon` also sets `contentDescription = readLabel` on line 174. On Pixel 7, `uiautomator` reported two nested nodes with `desc='Read message aloud'` (`[719,862][845,988]` and `[759,902][806,949]`).
- Reproduction: open any conversation containing a Hermes reply on Pixel 7 and run `uiautomator dump`.
- Suggested fix (owner: E): set `contentDescription = null` on the nested `Icon`.

### Defect 2: History drawer IME behavior requires two Back presses (LOW)

- Location: History drawer opened from `Open history` (no explicit `requestFocus` call exists in `ui/sessions/*.kt`).
- Evidence: logcat recorded `ImeTracker: app.hungnguyen.hermes:92c25d54: onRequestShow at ORIGIN_CLIENT reason SHOW_SOFT_INPUT_BY_INSETS_API` when opening History from Tasks, shortening the drawer bounds to `y=1447`. Sending `keyevent 4` once hid the soft keyboard and restored drawer bounds to `y=2337`, leaving the drawer open.
- Reproduction: open `Tasks`, tap `Open history`, observe keyboard open, press Back once.
- Suggested fix (owner: F / B): inspect drawer focus traversal so `Search chats` does not raise the IME automatically on open.

### Observation 3: MaterialTheme vs HermesTheme.roles hue split (non-blocking follow-up)

- Locations: [HermesThemeComposable.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesThemeComposable.kt), [HermesPalette.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesPalette.kt), [HermesColorSchemes.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesColorSchemes.kt), and [HermesRoles.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesRoles.kt).
- Findings (confirming K's integration note):
  - `HermesRoles.Midnight` uses midnight navy from `design/tokens/hermes.tokens.json` (`background=#060725`, `sidebar=#0E1032`, `panel=#1C1D43`, `separator=#2B2D57`, `selectedFill=#252957`, `action=#3035EE`).
  - `MaterialTheme.colorScheme` for `AccentPreset.HERMES` in dark mode uses legacy charcoal/graphite hues from `HermesPalette` (`background=#0F1115`, `surfaceContainerLow=#13161C`, `surfaceContainer=#171A21`, `outlineVariant=#3A3F4B`, `secondaryContainer=#6C6185`, `primary=#C9B1F5`). Contrast between `#060725` and `#0F1115` is `1.04:1`.
  - In light mode, `HermesRoles.Light` uses cool lavender-tinted surfaces (`#FBFAFF`, `#EFEFFA`) while `MaterialTheme.colorScheme` uses warm paper surfaces (`#FBFAF7`, `#F5F2EC`). Contrast between `#FBFAFF` and `#FBFAF7` is `1.01:1`, and `#EFEFFA` vs `#F5F2EC` is `1.02:1`.
  - Across `android/mobile/src/main/kotlin/com/hermes/mobile/ui/`, there are 206 references to `MaterialTheme.colorScheme` and 29 references to `LocalHermesRoles` / `HermesTheme.roles` (across 12 files). Both schemes pass unit contrast tests independently, so this is a visual consistency polish item rather than a contrast defect.

### Observation 4: Pure Black OLED selection separation (owner sign-off required)

- Location: `HermesRoles.PureBlack` in [HermesRoles.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesRoles.kt#L305-L310) and `pureBlackSelectedVisibilityAndContrastCapture` in [ThemeRecompositionAndPureBlackTest.kt](../android/mobile/src/test/kotlin/com/hermes/mobile/ui/theme/ThemeRecompositionAndPureBlackTest.kt#L341-L369).
- Calculated contrast ratios (`selectedFill=#252957` inherited from `Midnight`):
  - Pure Black `selectedFill` vs `background` (`#000000`): `1.53:1` (Midnight: `1.44:1`).
  - Pure Black `selectedFill` vs `sidebar` (`#0B0B0D`): `1.44:1` (Midnight: `1.35:1`).
  - Pure Black `selectedFill` vs `panel` (`#121318`): `1.35:1` (Midnight: `1.17:1`).
  - Pure Black `onSelectedFill` (`#F4F4FF`) vs `selectedFill`: `12.54:1`.
  - Pure Black `selectedSupporting` (`#B4BCFF`) vs `selectedFill`: `7.55:1`.
- Label: `SIMULATED/ROBOLECTRIC`. The automated test passes because Pure Black separation meets or exceeds Midnight on all three surfaces, but non-text selection separation (`1.35:1` to `1.53:1`) is below `3.0:1`. The owner must inspect Pure Black selection states on a physical OLED panel before approving release.

## Release checklist coverage

| Checklist area | Status | Label |
| --- | --- | --- |
| Automated unit, Compose, protocol, contract, token, and release-config checks | Complete except preview test | `PASS (verified)` / `SIMULATED/ROBOLECTRIC` |
| Pixel 7 non-destructive QA (cold launch, Chat, Tasks, History, Settings, Appearance, rotation, resize, logcat) | Complete | `PASS (verified)` |
| True Android dual-app split screen | Not run via CLI (`set-windowing-mode` removed in Android 17) | `UNTESTED` |
| Node preview browser test (`node design/test-preview.cjs`) | Missing `playwright-core` | `UNTESTED` |
| Live authenticated gateway 7-row capability matrix (`docs/smoke-test.md`) | No test credentials authorized | `UNTESTED` |
| Physical Pixel Fold (cover, unfolded, hinge posture) | Hardware unavailable | `UNTESTED` |
| Physical Wear OS watches (`408x408`, `456x456`, live Data Layer, mic/TTS) | Hardware unavailable | `UNTESTED` |
| Manual TalkBack / assistive tech walkthrough and Pure Black OLED sign-off | Owner review required | `UNTESTED` |

## Remaining blockers and owner-only items

1. **Live authenticated gateway verification (7 rows in [execution-tracker.md](execution-tracker.md#gateway-verification))**: no test credentials were authorized for this run. Keep all 7 rows `Unverified` until an authorized test gateway is exercised with [smoke-test.md](smoke-test.md).
2. **Physical Pixel Fold and Wear OS hardware QA**: verify cover/unfolded/hinge posture transitions, small phone width, and both `408x408` and `456x456` Wear OS round watches with live Data Layer sync, microphone input, and TTS playback.
3. **Manual TalkBack and Pure Black OLED sign-off**: complete a spoken navigation walkthrough (after fixing Defect 1 if desired) and confirm Pure Black `selectedFill` visibility (`1.35:1` to `1.53:1`) on OLED hardware.
4. **Avatar distribution rights (`OMA-191`)**: resolve licensing/distribution rights for `design/preview/hermes-avatar.png` before bundling any copy in a public build. `design/check_native_tokens.py` confirms no copy is bundled in the Android modules today.
5. **Production release keystore signing**: follow [release-and-signing.md](release-and-signing.md) before distribution. This verification built release APKs with `-PallowDebugSigning=true` for local inspection only.
6. **Node preview browser test**: install or make `playwright-core` resolvable and run `node design/test-preview.cjs`.
7. **Deferred scope (not holding up core chat)**:
   - Milestone 4 (`OMA-189`, Assignment J: optional routines, attachments, skills, and connectors) remains deferred until live gateway grants are confirmed.
   - Milestone 6 (`OMA-192`: Apple clients) remains exploration only.

## Release decision

**Hold** for public release until items 1 through 6 above are cleared or explicitly waived by the owner. Internal core-only testing of candidate `a1d973d9664cd394fb190154e61e6011ffd5815d` on Pixel 7 can proceed.
