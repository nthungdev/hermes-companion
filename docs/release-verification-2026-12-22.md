# Release verification report (2026-12-22)

Recommendation: **hold** for public distribution. The [follow-up run](#follow-up-run-fold-pixel-7-preview-and-gateway-status-oma-190) on `0a8b5ca6358fef70a0e5d97687df1bd13d8cc6f8` passed the preview browser test and most Pixel 10 Pro Fold and Pixel 7 checks, and reproduced three new defects. Public release remains blocked on authenticated gateway verification, the landscape keyboard defect (Defect 3), physical hinge and posture checks, manual TalkBack and Pure Black OLED sign-off, and production keystore signing. Wear OS is skipped and deferred by the owner.

The sections from "Verification scope" through "Confirmed defects and visual observations" record the earlier run on `a1d973d9664cd394fb190154e61e6011ffd5815d`, except the `Status:` lines under Defects 1 and 2, which report the follow-up run. The "Follow-up run" section and everything after it, including "Release checklist coverage", describe `0a8b5ca6358fef70a0e5d97687df1bd13d8cc6f8`.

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

### Defect 1: duplicate read-aloud accessibility label (LOW, fixed in PR #63)

Status: `PASS (live)` on `0a8b5ca`. The Pixel 7 and the Fold cover each report one `Read message aloud` node. The text below describes the earlier candidate.

- Location: [MessageActions.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/MessageActions.kt#L166-L175).
- Evidence: `IconButton` sets `.semantics { contentDescription = readLabel }` on line 170 and its child `Icon` also sets `contentDescription = readLabel` on line 174. On Pixel 7, `uiautomator` reported two nested nodes with `desc='Read message aloud'` (`[719,862][845,988]` and `[759,902][806,949]`).
- Reproduction: open any conversation containing a Hermes reply on Pixel 7 and run `uiautomator dump`.
- Suggested fix (owner: E): set `contentDescription = null` on the nested `Icon`.

### Defect 2: History drawer IME behavior requires two Back presses (LOW, fixed in PR #63)

Status: `PASS (live)` on `0a8b5ca`. Opening History with the keyboard up hides it, and one Back closes the drawer, on the Pixel 7 and the Fold cover. The text below describes the earlier candidate.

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

## Follow-up run: Fold, Pixel 7, preview, and gateway status (`OMA-190`)

### Scope

- Candidate commit: `0a8b5ca6358fef70a0e5d97687df1bd13d8cc6f8` on `main` (includes PR #63).
- Installed APK: `mobile-debug.apk`, SHA-256 `4cbef8c062e35a73f8a1d787255ca1b248026726ca587129fb650abfc2164443`, `versionName=0.2.0` (`versionCode=2`).
- Devices: Pixel 10 Pro Fold (`rango`, Android 17, SDK 37, build `CP4A.261205.008.B3`, inner `2076x2152`, cover `1080x2364`, `390dpi`, `fontScale 1.2`) and Pixel 7 (`panther`, Android 17, SDK 37, build `CP4A.261205.008.B2`, `1080x2400`, `420dpi`, `fontScale 1.15`). Both over wireless adb, both in dark mode.
- Both phones showed `Session ended` for the gateway profile, so every app check used cached history. No prompt was sent and no sign-in was attempted.
- No emulator was started, no app data was wiped, no credential was changed, and no mutation RPC was sent. No production source changed.
- Screenshots are not committed. Checks used hierarchy dumps and captures with every non-UI string masked.
- Labels in this section: `PASS (live)`, `FAIL (defect)`, `SIMULATED` (software posture or window override, or Robolectric and MockWebServer fixtures), `UNTESTED`.

### Commands

| Command | Result | Label |
| --- | --- | --- |
| `NODE_PATH=<scratch>/node_modules node design/test-preview.cjs` | Exit 0 in 3 of 3 runs, `Preview checks passed across five widths.` (`playwright-core` 1.66.1, Chrome 159.0.8154.113, Node v26.13.1) | `PASS (live)` |
| `./android/gradlew -p android :mobile:assembleDebug` (JDK 21) | Exit 0 | `PASS (live)` |
| `./android/gradlew -p android :core:protocol:test testDebugUnitTest lintDebug`: unit, Compose, and protocol tests | Exit 0. 1,030 tests in 122 suites, 0 failed (`:core:protocol` 227, `:mobile` 588, `:app` 215). | `SIMULATED` |
| Same run: `lintDebug` | 0 lint errors. Lint's SARIF writer printed a non-fatal stack trace. | `PASS (live)` |
| `design/build_tokens.py --check`, `design/check_native_tokens.py`, `design/check_gateway.py` | Exit 0 | `PASS (live)` |
| `./android/gradlew -p android assembleDebug assembleRelease -PallowDebugSigning=true` | Exit 0 | `PASS (live)` |
| `./scripts/check-release-config.sh` | Exit 0, 9 checks | `PASS (live)` |
| `python3 -m unittest discover -s scripts/contract`, `scripts/contract/openrpc.py drift` | 12 tests passed, no drift in watched names | `PASS (live)` |

The earlier preview failure was a missing module, not a test failure. `playwright-core` stays outside the repository. To rerun:

```bash
scratch=$(mktemp -d)
npm install --prefix "$scratch" playwright-core
NODE_PATH="$scratch/node_modules" node design/test-preview.cjs
```

### Pixel 10 Pro Fold

The hinge cannot be moved over adb. Cover checks first ran under `cmd device_state state 0`, which drives the real outer panel but is a software override (`SIMULATED`). Later in the run `dumpsys device_state` reported base state `CLOSED` with no override, meaning the phone had been folded by hand, and the cover checks marked "physical" below were repeated then. No physical hinge transition was observed with a draft open.

| Check | Label | Result |
| --- | --- | --- |
| `install -r` over the 2026-12-17 build | `PASS (live)` | Success. Cached sessions were listed after the upgrade. |
| Cold launch | `PASS (live)` | Inner `COLD`, `1058 ms`. Cover (simulated posture) `COLD`, `809 ms`. |
| Unfolded layout | `PASS (live)` | Sidebar plus chat pane, one Chat/Tasks control in the sidebar. Tasks, Settings, and Appearance rendered. |
| Keyboard on the unfolded chat | `FAIL (defect)` | Opens without a tap. See Defect 4. |
| Cover layout | `PASS (live)`, physical | One top-bar Chat/Tasks control, one `Read message aloud` node, no keyboard on cold launch. |
| History drawer on the cover | `PASS (live)`, physical | Keyboard did not open and one Back closed the drawer. Closing with the keyboard already up ran under the simulated posture. |
| Unsent draft across inner, cover, inner, cover | `SIMULATED` | Draft preserved. Swipe up resumed the app after each simulated fold. |
| Physical hinge transition, half-open, tabletop, split screen | `UNTESTED` | |
| Settings round-trip | `PASS (live)` inner, `SIMULATED` cover | Draft preserved. Scroll position `UNTESTED` on the Fold because the inner transcript was too short. |
| Rotation, inner | `PASS (live)` | Draft preserved, no crash. |
| Rotation, cover landscape | `FAIL (defect)` | Keyboard cannot be dismissed, reproduced on the physically closed phone. See Defect 3. |
| Logcat | `PASS (live)` | From `19:47:11`: 0 `AndroidRuntime`, `SQLiteDatabase`, `SQLiteLog`, or `Room` errors, and 0 app entries in the crash buffer. |

### Pixel 7

| Check | Label | Result |
| --- | --- | --- |
| `install -r` and cold launch | `PASS (live)` | Success, `COLD`, `1115 ms`, no keyboard. |
| PR #63 read-aloud label | `PASS (live)` | One `Read message aloud` node. |
| PR #63 drawer keyboard and Back | `PASS (live)` | From Chat and from Tasks. |
| `font_scale 1.4`: Chat, Tasks, Settings, Appearance | `PASS (live)` | No crash. `No artwork` wraps to two lines and stays readable. |
| `font_scale 1.3` and `1.4`: History drawer | `FAIL (defect)` | `Retry` wraps. See Defect 5. |
| Reduce motion (app setting) | `PASS (live)` | Turned on, persisted across a restart, tabs and drawer worked, turned off again. The visual motion difference was not measured. |
| Pure Black | `PASS (live)` for rendered pixels | User bubble (`selectedFill` `#252957`) on `#000000` measured `1.53:1` and is distinguishable in the capture. Selected rows on sidebar and panel surfaces were not on screen. Visibility on the OLED panel by eye is `UNTESTED`. |
| Settings round-trip with draft and scroll | `SIMULATED` | Same position and draft preserved in a `wm size 1080x1500` window with the keyboard hidden. |
| Rotation to landscape | `FAIL (defect)` | See Defect 3. |
| Logcat | `PASS (live)` | 0 matching errors and 0 app entries in the crash buffer. The main buffer had rotated; the final read starts at `20:03:50` and covers a pass through Chat, History, Tasks, Settings, and Appearance. |

### Read-only gateway check

Both phones point at the same gateway. The URL was read into memory and not printed or stored.

| Check | Label | Result |
| --- | --- | --- |
| Public `GET /api/status`, no credentials | `PASS (live)` | HTTP 200. `version` 1.0.3, `release_date` 2026.9.24, `gateway_running` true, `auth_required` true. |
| Authenticated protocol and capability inspection | `UNTESTED` | Both sessions had ended. All 7 rows stay `Unverified`. |

### New defects

No production code changed. Route each to its own fix PR.

#### Defect 3: keyboard cannot be dismissed in short landscape (MEDIUM)

- Location: [HermesMobileRoot.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/HermesMobileRoot.kt#L505-L512) and `workspaceNavPlacementFor` in [AdaptiveLayout.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/adaptive/AdaptiveLayout.kt#L58).
- Reproduction: on the Pixel 7, or the Fold cover, open Chat in portrait and rotate to landscape. The composer takes focus and the keyboard opens. Press Back or use the back gesture.
- Result: the keyboard hides and the app requests it again. Pixel 7 logcat shows `HIDE_SOFT_INPUT_REQUEST_HIDE_WITH_CONTROL` (`fromUser true`), then `SHOW_SOFT_INPUT_BY_INSETS_API` (`fromUser false`) 451 ms later. Chat/Tasks, History, the chat header, and the transcript stay off screen until the phone returns to portrait.
- Likely cause, inferred from code and not yet proven by a test: keyboard visibility feeds `workspaceNavPlacementFor`. A visible keyboard in a short window selects `HIDDEN` and one pane. Hiding it restores two panes, the focused composer moves between containers, and its input session restarts.
- Suggested fix: choose the pane count without reading keyboard visibility, hide only the navigation chrome, and add a Compose test that dismisses the keyboard in a short expanded window.

#### Defect 4: unfolded Fold opens the keyboard without a tap (LOW)

- Location: not identified. The only explicit composer focus calls are in `ChatScreen.kt`, at [line 437](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/ChatScreen.kt#L437) and [line 951](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/ChatScreen.kt#L951), and no action in these reproductions should reach either one.
- Reproduction: unfold, force-stop the app, and launch it from the launcher intent. The composer is focused and the keyboard covers more than a third of the screen. It reproduced on every inner-display cold launch, including after dismissing the keyboard first. It also appeared once on returning from Settings, and once on a simulated unfold with a previously focused composer. It did not appear on the Pixel 7 or the cover.

#### Defect 5: History drawer `Retry` wraps at large text (LOW, accessibility)

- Location: the status row in [ProjectAndDetailsComponents.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/sessions/ProjectAndDetailsComponents.kt#L370-L389). The label takes its full width before the button is measured.
- Reproduction: on the Pixel 7 set `font_scale` to `1.4` while offline with cached history and open History. `Retry` renders one letter per line. Its bounds were `103x62 px` at `1.15`, `84x142 px` at `1.3`, and `36x385 px` at `1.4`.
- Suggested fix: give the status label `Modifier.weight(1f)` or use `FlowRow`.

#### Observations

- Unsent drafts live in memory only ([ChatLocalUiState.kt](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/ChatLocalUiState.kt)), so process death discards them. This matches the code. The owner can decide whether drafts should persist.
- The palette split in [Observation 3](#observation-3-materialtheme-vs-hermesthemeroles-hue-split-non-blocking-follow-up) is visibly jarring on the unfolded display in dark mode: the charcoal sidebar sits directly against the navy chat pane, with a mauve selection pill and lilac `New chat` beside the indigo send button. The Appearance preview also draws a purple user bubble while real bubbles are navy. Only the default Hermes preset is affected, because `resolveHermesRoles` derives roles from the color scheme for other presets. Recommended follow-up PR: map the Hermes preset's Material `ColorScheme` onto the design tokens in `HermesColorSchemes.kt`, without touching the 206 call sites. Light mode was not inspected on a device.

### Device state after the run

- Pixel 7: `1080x2400`, `420dpi`, `font_scale 1.15`, `accelerometer_rotation=0`, `user_rotation=0`, night mode on, `animator_duration_scale` unset, Pure black off, Reduce motion off, home screen.
- Fold: `font_scale 1.2`, `accelerometer_rotation=0`, `user_rotation=0`, night mode on, `animator_duration_scale 1.0`, no `device_state` override, home screen. It started the run unfolded and was folded by hand during it.
- Both phones keep the candidate debug build. Test drafts were deleted.

## Release checklist coverage

| Checklist area | Status | Label |
| --- | --- | --- |
| Unit, Compose, and protocol tests | Passed on `0a8b5ca` | `SIMULATED` |
| Lint, token, contract, release configuration, and release build checks | Passed on `0a8b5ca` | `PASS (live)` |
| Node preview browser test | Passed, local HTML and sample data only | `PASS (live)` |
| Pixel 7 non-destructive QA | Partial: Defects 3 and 5 open, Settings round-trip simulated, Pure Black on the OLED panel not judged | `PASS (live)` / `FAIL (defect)` / `SIMULATED` / `UNTESTED` |
| Pixel 10 Pro Fold cover and unfolded | Partial: Defects 3 and 4 open, draft continuity across fold simulated, scroll position not tested | `PASS (live)` / `FAIL (defect)` / `SIMULATED` / `UNTESTED` |
| Physical hinge transition, tabletop, split screen | Not run | `UNTESTED` |
| Public gateway status | Passed, public endpoint only; authenticated checks not run | `PASS (live)` |
| Authenticated gateway 7-row capability matrix | No signed-in session | `UNTESTED` |
| Physical Wear OS watches | Skipped / deferred by owner | `UNTESTED` |
| Manual TalkBack and Pure Black OLED sign-off | Owner review required | `UNTESTED` |

## Remaining blockers and owner-only items

1. **Sign in and verify the gateway.** On one phone open Settings, tap **Sign in again**, then run [smoke-test.md](smoke-test.md). For Project history, open History and confirm that projects and their sessions list. Scoped chat creation, rename, and archive/restore change gateway data, so run them on a disposable chat. Routines, attachments, skills, and connectors have no client until Assignment J, so those three rows cannot be verified from the app.
2. **Fix Defect 3** before public release. Defects 4 and 5 are low severity.
3. **Physical posture checks**: fold and unfold by hand with a draft and the keyboard open, half-open and tabletop posture, split screen, and microphone and TTS input on a phone.
4. **Manual TalkBack and Pure Black OLED sign-off.**
5. **Avatar distribution rights (`OMA-191`)** for `design/preview/hermes-avatar.png`.
6. **Production release keystore signing** per [release-and-signing.md](release-and-signing.md).
7. **Deferred scope**: Wear OS hardware QA (skipped / deferred by owner), Milestone 4 (`OMA-189`), and Milestone 6 (`OMA-192`).

## Release decision

**Hold** for public release until items 1 through 6 above are cleared or explicitly waived by the owner. Internal core-only testing on both phones can proceed, keeping them in portrait while typing.
