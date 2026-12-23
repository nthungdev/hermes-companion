# Execution tracker

The integration owner updates this file. Follow the [assignment briefs](implementation-plan.md#assignments) and [roadmap](roadmap.md). The design baseline is `69a1ab6`. Use the handoff branch tip or a later integrated revision for new worktrees.

Record the actual base and dependency commits when assigning work. Replace "Waiting" once the required interfaces land. Use "In progress", "In review", "Blocked", "Merged" or "Verified" as work proceeds. Link the implementation commit and evidence before marking a row verified. Record any blocked operation below.

| ID | Deliverable | Status | Agent and branch | Base and dependencies | Result and evidence |
| --- | --- | --- | --- | --- | --- |
| A | Native design roles | Merged | `feat/native-a-design-roles` (PR #52) | `9dddc66` | Merge `1955955`: phone and watch Compose roles, spacing, focus, selection, status, and portrait/crop components mapped to design tokens. Verified via token checks and unit/Compose tests. |
| B | Adaptive workspace and routing | Merged | `feat/native-b-workspace` (PR #54) | `e9333a2` | Merge `8f9e96a`: adaptive Chat/Tasks workspace, `DraftKey`, `PendingRequestRef`, `WorkspaceCallbacks`, fold/tabletop/split-screen layouts. Verified via Robolectric tests. |
| C | Optional gateway contracts and project operations | Merged | `nthungdev/feat-native-c-gateway-ops` (PR #51), `nthungdev/feat-native-c-gateway-ops-c2` (PR #55) | `9dddc66`, `a4a37fd` | Merges `a4a37fd` (C1 contracts) and `e4d81fe` (C2 negotiated WebSocket operations). Verified via `:core:protocol:test` and MockWebServer fixtures; live gateway remains Unverified. |
| D | Shared phone activity and approval state | Merged | `feat/native-d-activity` (PR #53) | `9dddc66` | Merge `d0d4711`: `ActivityTracker`, `ChatActivity`, `PhoneActivity`, single decision path, and epoch/race checks. Verified via unit tests. |
| E | Conversation and composer | Merged | `nthungdev/feat/native-e-conversation` (PR #56) | `main` after A, B, D (`8f9e96a`) | Merge `ce545e0` (`OMA-184`): conversation, composer, `ChatLocalUiStore`, `BriefSection`, `ToolActivitySection`, `InlineFileCard`, `ApprovalCard`, editable dictation, and J extension point. Verified via Robolectric tests and Pixel 7 launch check. |
| F | History and project picker | Merged | `nthungdev/feat/native-f-history-projects` (PR #57) | `main` after A, B, C1 (`a4a37fd`) | Merge `d01d069` (`OMA-185`): Room v1->v2 migration, profile-scoped search, project picker, chat details, and receipt-verified rename/archive/restore (no `projects.set_active`). Verified via unit/Robolectric tests and Pixel 7 upgrade check. |
| G | Tasks and alerts | Merged | `nthungdev/feat/native-g-tasks-alerts` (PR #58) | `main` after A, B, D | Merge `8c42609` (`OMA-186`): `TasksRoute`, `TasksScreen`, `MergingActivityFeed`, `InAppAlertHost`, `deriveApprovalAlert`, and exact `(profileId, sessionId, requestId)` notification routing. Verified via unit/Compose tests. |
| H | Setup, preferences and sync | Merged | `nthungdev/feat/native-h-setup-sync` (PR #59) | `main` after A, B | Merge `0e035c1` (`OMA-187`): separated settings concerns, `DevicePreferences` DataStore bindings, explicit watch selection, QR host confirmation, native grant sync guard, and sync fixtures. Verified via unit/Compose tests and Pixel 7 launch check. |
| I | Standalone watch | Merged | `nthungdev/feat/native-i-watch` (PR #60) | `main` after A (`1955955`) | Merge `eedfdd8` (`OMA-188`): standalone Wear OS screens, 408x408 and 456x456 layouts, stacked/paired 48 dp actions, handoff, and sync fixture parity. Verified via `:app:testDebugUnitTest` and Compose tests. |
| J | Optional routines and composer tools | In progress | J1 `cron.manage` (PR #67), J2 attachments (PR #68), J3 skills (PR #69), J4 connector status (`nthungdev/feat-j4-connectors`, `OMA-189`) | C, E, F, G, H. J4 from `eb90dfb`. | J1 merged `5d5a88a`, J2 merged `920eb58`, J3 merged `eb90dfb`. J4 in review. Each control stays hidden unless the gateway advertises its capability. Live gateway remains Unverified. |
| K | Integration and entry points | Merged | `nthungdev/feat/native-k-integration` (`OMA-183`) | `eedfdd8` (A #52, B #54, C1 #51, C2 #55, D #53, E #56, F #57, G #58, H #59, I #60) | Wired H (`appearanceStore`, `selectWatch`, `devicePreferenceBindings`), E (`draftKey`, `activityState`, `onDecideActivity`, `projectContext`, `briefArtwork`, `reduceMotion`, empty J slots), F (`ProjectOperations` on `MobileGatewayManager` + `SessionsScreen` callbacks, no `projects.set_active`), and G (`TasksRoute`, `MergingActivityFeed`, `InAppAlertHost`, `TurnNotifications.approvalTargetForIntent`) in `HermesMobileRoot` / `MainActivity`. Merged as `a1d973d` (PR #61). |
| Q | Release verification | In review | `nthungdev/docs/release-verification-q` (PR #62), `nthungdev/qa/fold-pixel7-preview` (PR #64) (`OMA-190`) | PR #62 run: `a1d973d9664cd394fb190154e61e6011ffd5815d` (K PR #61). PR #64 run: `0a8b5ca6358fef70a0e5d97687df1bd13d8cc6f8` (`main` after PR #63). | Preview test, Pixel 7, Pixel 10 Pro Fold, and public gateway status checked; see [release-verification-2026-12-22.md](release-verification-2026-12-22.md). Recommendation: **hold** for public release. Defect 3 (landscape keyboard), authenticated gateway checks, physical posture checks, TalkBack and Pure Black OLED sign-off, signing, and `OMA-191` remain. Wear OS skipped / deferred by owner. |

## Gateway verification

Record the tested gateway version and grant type without hostnames or credentials. A schema check alone leaves live support unverified.

| Operation | Owner | Live status | Version and grant | Evidence or fallback |
| --- | --- | --- | --- | --- |
| Project history | C | Unverified | Public status reports 1.0.3; no grant (session ended) | Use profile history |
| Scoped chat creation | C | Unverified | 1.0.3 public status; no grant | Label history-only filters and retain scoped drafts |
| Rename | C | Unverified | 1.0.3 public status; no grant | Hide action |
| Archive and restore | C | Unverified | 1.0.3 public status; no grant | Hide unsupported actions |
| Routine listing and changes | J | Unverified | 1.0.3 public status; no grant | Hide unsupported controls individually |
| Image and document staging | J | Unverified | 1.0.3 public status; no grant | Keep text entry |
| Skill suggestions | J | Unverified | 1.0.3 public status; no grant. Neither 1.0.3 nor 1.0.8 sources advertise `skills.manage.list`. | Omit the menu item |
| Connector status | J | Unverified | 1.0.3 public status; no grant. Neither 1.0.3 nor 1.0.8 sources advertise `connectors.list`. | Omit the menu item |

## Release evidence

- Candidate commit: `0a8b5ca6358fef70a0e5d97687df1bd13d8cc6f8` (core-only candidate plus PR #63).
- Report: [release-verification-2026-12-22.md](release-verification-2026-12-22.md) (`OMA-190`).
- Automated results (JDK 21): `:core:protocol:test`, `testDebugUnitTest`, and `lintDebug` passed (1,030 tests across 122 suites, 0 failed; 0 lint errors). `build_tokens.py --check`, `check_native_tokens.py`, and `check_gateway.py` passed. `node design/test-preview.cjs` passed in 3 of 3 runs with `playwright-core` 1.66.1 installed outside the repository. Contract unit tests (12), `openrpc.py drift`, `check-release-config.sh` (9 checks), and `assembleDebug assembleRelease -PallowDebugSigning=true` passed.
- Pixel 7 (`panther`): PR #63 fixes, large text, Reduce motion, Pure Black pixels (`1.53:1` bubble on black), Settings round-trip (simulated window), and logcat passed. Failed: landscape keyboard (Defect 3), History `Retry` at large text (Defect 5).
- Pixel 10 Pro Fold (`rango`): unfolded layout, physical cover layout and drawer, rotation on the inner display, and logcat passed. Draft continuity across fold and unfold is simulated. Failed: cover landscape keyboard (Defect 3), keyboard opening unasked on the inner display (Defect 4).
- Gateway: public `GET /api/status` reports 1.0.3, running, authentication required. Both phone sessions had ended, so all 7 rows remain `Unverified`.
- Earlier run on `a1d973d9664cd394fb190154e61e6011ffd5815d` (PR #62): Pixel 7 passed non-destructive cold launch (`1102 ms`), Chat, Tasks, History drawer, Settings, Appearance, rotation, `wm size` resize stability (`1080x1600`, `1080x1200`), and clean error-level logcat. Its two LOW defects (duplicate `Read message aloud` label, History drawer keyboard and Back) were fixed in PR #63 and verified on `0a8b5ca`.
- Unresolved defects (routed for separate fix PRs): landscape keyboard cannot be dismissed (Defect 3, MEDIUM), unfolded Fold opens the keyboard without a tap (Defect 4, LOW), History `Retry` wraps at large text (Defect 5, LOW). Non-blocking follow-ups: `MaterialTheme.colorScheme` (charcoal/paper) vs `HermesRoles` (midnight/lavender) hue split (206 vs 29 references); Pure Black `selectedFill` contrast (`1.35:1` to `1.53:1`) needs physical OLED sign-off.
- Deferred operations and blockers: all 7 live gateway rows remain `Unverified` (both phone sessions ended); physical hinge transition, tabletop, split screen, and phone mic/TTS untested; Wear OS watches (`408x408`, `456x456`, Data Layer, mic/TTS) skipped / deferred by owner; manual TalkBack walkthrough untested; `OMA-191` avatar rights open (asset not bundled in APKs); production keystore signing pending; Milestone 4 (`OMA-189`, Assignment J) deferred; Milestone 6 (`OMA-192`, Apple) exploration only.
- Release decision: **hold** for public distribution until blockers clear. Internal core-only testing on both phones can proceed, keeping them in portrait while typing.
