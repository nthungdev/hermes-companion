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
| J | Optional routines and composer tools | Waiting | | C, E, F, G, H | Out of scope for core-only candidate K. All optional extension slots remain disabled/empty until verified against a live gateway. |
| K | Integration and entry points | In review | `nthungdev/feat/native-k-integration` (`OMA-183`) | `eedfdd8` (A #52, B #54, C1 #51, C2 #55, D #53, E #56, F #57, G #58, H #59, I #60) | Wired H (`appearanceStore`, `selectWatch`, `devicePreferenceBindings`), E (`draftKey`, `activityState`, `onDecideActivity`, `projectContext`, `briefArtwork`, `reduceMotion`, empty J slots), F (`ProjectOperations` on `MobileGatewayManager` + `SessionsScreen` callbacks, no `projects.set_active`), and G (`TasksRoute`, `MergingActivityFeed`, `InAppAlertHost`, `TurnNotifications.approvalTargetForIntent`) in `HermesMobileRoot` / `MainActivity`. Core-only candidate awaiting Q verification and PR review. |
| Q | Release verification | Prepare now | | Candidate from K (`OMA-183`) | Run [release checklist](implementation-plan.md#release-checklist) on K's integrated commit with live gateway verification matrix recorded separately from simulated checks. |

## Gateway verification

Record the tested gateway version and grant type without hostnames or credentials. A schema check alone leaves live support unverified.

| Operation | Owner | Live status | Version and grant | Evidence or fallback |
| --- | --- | --- | --- | --- |
| Project history | C | Unverified | | Use profile history |
| Scoped chat creation | C | Unverified | | Label history-only filters and retain scoped drafts |
| Rename | C | Unverified | | Hide action |
| Archive and restore | C | Unverified | | Hide unsupported actions |
| Routine listing and changes | J | Unverified | | Hide unsupported controls individually |
| Image and document staging | J | Unverified | | Keep text entry |
| Skill suggestions and connector status | J | Unverified | | Omit unavailable menu items |

## Release evidence

Q supplies the [release checklist](implementation-plan.md#release-checklist) results. K records the candidate commit, report link, deferred operations, unresolved defects and release decision here. No native candidate has been verified yet.
