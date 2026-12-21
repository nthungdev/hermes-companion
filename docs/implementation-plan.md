# Native implementation and agent handoff

Start A, B, C and D in separate worktrees at the same handoff revision. Assign K to one integration owner for the duration. K tracks dependencies and owns the shared entry points. No native assignment is complete at handoff.

## Dispatch

Give each agent this prompt with one assignment ID and the integration commit. Each assignment below includes its own completion checks.

> Implement assignment `<ID>` in docs/implementation-plan.md at `<commit>`. Read the shared rules, your assignment, its prerequisites and the linked design screens. Inspect the existing implementation first. Work on a separate branch. Other agents are working in this repository. Preserve their edits and stay within your ownership. Send any shared-file change request to K with the exact signature and caller. Add tests and run the relevant checks. Return the commit, changed paths, test results, screenshots where applicable, remaining risks and the next dependent assignment. Identify simulated versus live results. Do not mark unsupported behavior complete.

K records the owner, branch, base commit, dependency commits, status and evidence in the [execution tracker](execution-tracker.md). Only K edits the tracker. Follow [contributing](../CONTRIBUTING.md) for issue scope, migrations and verification. Merge dependency branches into the integration branch before starting dependent work. Use merge when syncing branches.

| ID | Owner's deliverable | Start after | Primary check |
| --- | --- | --- | --- |
| A | Native design roles | Ready | Phone and watch |
| B | Adaptive workspace and routing | Ready | Phone |
| C | Optional gateway contracts and project operations | Ready | Protocol |
| D | Shared phone activity and approval state | Ready | Phone |
| E | Conversation and composer | A, B, D | Phone |
| F | History and project picker | A, B, C interface | Phone |
| G | Tasks and alerts | A, B, D | Phone |
| H | Setup, preferences and sync | A, B | Phone |
| I | Standalone watch | A | Watch |
| J | Optional routines and composer tools | C, E, F, G, H | Protocol and phone |
| K | Integration and entry points | Coordinate now, integrate each completed group | All modules |
| Q | Release verification | Prepare now, run on K's candidate | Full suite and devices |

B and D can use existing theme roles and gateway events until A and C land. C should land its capability interface separately so F can use fixtures while C verifies the transport. K can integrate E through I with optional operations disabled. J can deliver each supported operation separately. Q records deferred operations explicitly.

## Shared rules

1. Use [DESIGN.md](../design/DESIGN.md) for behavior and [tokens](../design/tokens/hermes.tokens.json) for values. Compare against [workspace](../design/preview/workspace.html), [setup](../design/preview/setup.html) and the [flow map](../design/preview/wireframes.html). Earlier comparison pages and research notes are historical. Omit simulation controls, seeded conversations and demo accounts in production.
2. Read the [architecture](architecture.md), [protocol pin](../contract/README.md) and [gateway support matrix](../design/gateway-support.md). Treat an unknown capability as unavailable. Do not test permissions by sending a real mutation. Keep credentials, raw requests and personal transcripts out of logs and screenshots.
3. Phone paths below are relative to [mobile](../android/mobile/src/main/kotlin/com/hermes/mobile), watch paths to [watch](../android/app/src/main/kotlin/com/hermes/watch), protocol paths to [protocol](../android/core/protocol/src/main/kotlin/com/hermes/watch/protocol). Each owner also owns matching tests. K owns shared build files, manifests, app construction, shared fakes and final route registration. Avoid unrelated formatting changes.
4. B owns navigation state keyed by profile and session. A draft without a session needs its own stable key and captured project. D owns pending decisions keyed by profile, session and request ID. Validate against the current connection and replay epoch. E and G consume D's state and decision callback. F supplies project context to E through B. Switching profiles must clear visible data and invalidate old callbacks.
5. Keep each dependency commit buildable. Use existing screens as defaults until replacements are ready. Each owner supplies loading, empty, error and unavailable states where relevant. Include accessibility labels, focus order, scaled text and reduced motion in screen reviews.

## Assignments

### A. Native design roles

Own both `ui/theme/` packages and any token mapping checks under `design/`. Map the [visual guide](../design/preview/system.html) to existing Compose roles. Document any platform conversion. Reuse the phone's appearance settings and dynamic palette handling. Supply typography, spacing, focus, selection, status and artwork components with stable names for downstream screens.

Pass when light, midnight, pure black, system and dynamic phone palettes have readable controls. Wear stays dark. Selected tiles use a fill without a left stripe. Show the faded portrait and circular settings crop. Verify mappings against the JSON and show phone and watch previews.

### B. Adaptive workspace and routing

Own `ui/HermesMobileRoot.kt`, `ui/MobileDestination.kt`, `ui/adaptive/` and workspace route contracts until K takes over registration. Replace the current Chat, Sessions and Settings destinations with Chat and Tasks. Preserve routes to history, setup, settings and existing launch targets. Provide callbacks for opening a session, starting a scoped draft and reviewing a request.

Compare [cover](../design/preview/workspace.html?size=cover) and [unfolded](../design/preview/workspace.html?size=fold). Pass when navigation appears once at the top or in the left panel. Exercise fold, split screen, back and rotation during dictation, streaming and approval. Preserve draft, focus, selection and request identity. Use native window and hinge information.

### C. Gateway contracts and projects

Own `:core:protocol`, contract fixtures and drift checks until J takes over optional extensions. Extend the existing feature and dialect abstractions. First deliver independent availability checks and typed results for listing, scoped creation, rename and archive. Keep existing callers operational. Then implement supported paths with MockWebServer fixtures for ordinary and authority sessions.

Use [project draft](../design/preview/workspace.html?view=project) and [chat details](../design/preview/workspace.html?view=details). Verify project IDs and primary folders. Confirm the resulting session context before submission. Use the authority revision and request ID for mutations. On conflict refresh before another decision. Do not fall back to a different workspace or call `projects.set_active`.

Pass with denied, missing, malformed, stale revision, archived project, reconnect and HTTP cases. Preserve ticket handling, resume before submit, submission IDs, execution generation and pre-turn cancellation. Report the tested version and grant type for each enabled operation.

### D. Shared activity and decisions

Own `ui/chat/ChatViewModel.kt` and the phone activity state and decision logic. Reuse the existing turn and replay handling. Expose immutable observed activity, actionable count, pending request details and a single decision function to E and G. Keep the existing foreground service working. Publish the interface and test fixtures before downstream integration.

Test [offline](../design/preview/workspace.html?view=offline), [withdrawal](../design/preview/workspace.html?view=withdrawn), [unknown result](../design/preview/workspace.html?view=unknown), [tool failure](../design/preview/workspace.html?view=failed) and [HTTP](../design/preview/workspace.html?view=http). Race two decisions. Pass when at most one reply leaves the client, cancellation clears the badge, replay cannot resurrect a resolved request and approval alone never reports tool success.

### E. Conversation and composer

Own `ui/chat/` except D's ViewModel, plus `ui/markdown/` and phone `voice/`. Implement [new chat](../design/preview/workspace.html?view=new), [brief](../design/preview/workspace.html?view=brief), [tool activity](../design/preview/workspace.html?view=activity) and editable [dictation](../design/preview/workspace.html?view=voice). Use A's artwork, D's state and B's draft key. Leave an extension point for J's Add menu.

Pass when switching chats preserves unsent text, Stop retains the partial reply and resuming history does not submit another prompt. Verify inline files, Markdown, speech playback, raw request inspection and denied microphone access. Render ordinary messages for unknown routine origins.

### F. Sessions and project picker

Own `ui/sessions/` and `data/history/`. Implement [history](../design/preview/workspace.html?view=history), project selection and chat details. Search loaded content within the profile. Distinguish cached history from live results. Keep project filtering usable when scoped creation is unavailable. Label that case before the user starts a draft.

Pass when All projects uses gateway defaults, a changed filter leaves an open chat intact and lost access preserves a scoped draft. Verify rename, archive and restore against receipts. Do not promise a full remote archive listing. Preserve the existing history limit and test any Room migration with exported schemas.

### G. Tasks and alerts

Own new `ui/tasks/` and `notifications/`. Render [Tasks](../design/preview/workspace.html?view=tasks) from D's state. Group by Needs input, Working, Ready for review and On hold. Route [in-app alerts](../design/preview/workspace.html?view=alert) and existing Android notification actions to the correct profile and session. Expose a routines section for J.

Pass when a stale alert cannot authorize an action, badge counts match actionable requests and disabling in-app alerts leaves foreground service behavior intact. Exercise notification permission denial, background completion and a decision made on another client.

### H. Setup, settings and phone sync

Own `ui/settings/`, `ui/qr/`, `ui/CompanionViewModel.kt`, `data/AppearanceStore.kt` and phone `sync/`. Extend [setup](../design/preview/setup.html), [saved gateways](../design/preview/setup.html?view=gateways) and [pairing](../design/preview/setup.html?view=pair). Separate gateway credentials, supported agent options and device preferences. Persist artwork, reduced motion and alert choices locally. Supply preference bindings to E and G through K.

Pass when QR confirmation identifies the host, expired sign-in can recover and switching profiles isolates history. Select the destination watch explicitly. Preserve token sync and the rejection of phone native sign-in grants. Verify disconnected and rejected sync without claiming success.

### I. Standalone Wear OS

Own watch `ui/` except A's theme, watch `voice/` and watch `sync/`. Preserve standalone networking, quick prompts, TTS, Tile and complication entry points. Implement [watch home](../design/preview/setup.html?view=wrist), [review](../design/preview/setup.html?view=watchReview) and [handoff](../design/preview/setup.html?view=reply) with the existing Data Layer contract.

Pass on 408x408 and 456x456 round screens with enlarged text. Stacked labeled buttons fill the same available width. Paired actions split it equally. Verify scrolling, 48 dp targets, voice cancellation, stale approvals and the matching session on the phone. H and I exchange sync fixtures before integration.

### J. Optional operations

After C hands over protocol extensions, own new adapters and components for routines, attachments, skills and connector status. Use E and G's extension points. K wires shared call sites. Deliver one operation group per change using the [support matrix](../design/gateway-support.md).

Verify list, pause, resume and confirmed removal by profile and job ID. Keep artwork local. Omit unsupported in-place schedule editing. For [Add to chat](../design/preview/workspace.html?view=add), verify staging, permission denial, size limits, acknowledgement and removal before send. Skills supply suggestions. Connections show availability only. Test each switch independently and with all optional capabilities absent.

### K. Integration owner

Maintain the integration branch and tracker. At kickoff record the base commit and agreed callback signatures. Merge A, B, C and D independently, then integrate E through I as prerequisites land. Take over root registration after B. Connect real repositories, launch intents, preference bindings and notification routing. Coordinate any shared file changes with its current owner. Integrate J one verified operation at a time.

Pass a complete core-only flow before enabling optional controls. Recheck widget, shortcuts, share target, QR launch, watch handoff and background recovery. Supply Q with the exact candidate commit and capability matrix. Keep optional changes independently reversible.

### Q. Release verification

Own the verification report and updates to [smoke testing](smoke-test.md). Prepare test identities and fixture cases during development. Run the checklist on the integrated revision. Record build, device, OS, gateway version, grant type, expected result, actual result and redacted evidence. Mark unavailable hardware or credentials as untested. Return failures to the named owner with reproduction steps.

## Release checklist

- [ ] Compare cover and unfolded Pixel Fold layouts, split screen, a small phone and both watch sizes. Check TalkBack, focus, large text, motion and phone color modes.
- [ ] Start a scoped chat, fold during a response, stop, reopen and recover a draft. Switch profiles and verify isolation. Repeat with project access disabled.
- [ ] Review one request across chat, Tasks, notification and watch. Disconnect, replay, withdraw and simulate unknown and failed results. Confirm no repeated decision.
- [ ] Verify existing setup, standalone watch, sync rejection, handoff and HTTP text fallback. Run the [live smoke test](smoke-test.md) against an authorized test gateway. Keep sample evidence separate.
- [ ] Run the commands below at the repository root. Use JDK 21 and the [Android SDK prerequisites](../CONTRIBUTING.md). Preview tests need Chrome and Node with playwright-core resolvable. The schema checks fetch public contracts.
- [ ] Record any deferred capability, asset clearance and remaining release risks. Before distribution use the [signing guide](release-and-signing.md). Debug signing below is for local verification only.

```sh
python3 design/build_tokens.py --check
python3 design/check_gateway.py
node design/test-preview.cjs
./android/gradlew -p android :core:protocol:test :mobile:testDebugUnitTest :app:testDebugUnitTest
./android/gradlew -p android testDebugUnitTest lintDebug
./android/gradlew -p android assembleDebug assembleRelease -PallowDebugSigning=true
./scripts/check-release-config.sh
python3 -m unittest discover -s scripts/contract
python3 scripts/contract/openrpc.py drift
```
