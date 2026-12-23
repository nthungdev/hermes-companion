# Gateway support for the first wireframes

[Open the prototype](preview/workspace.html) or [browse the wireframes](preview/wireframes.html). Chat and Tasks sit in the cover header, the unfolded sidebar or the right dock in the iPhone Duo concept. Files stay with the conversation that produced them. The prototype uses local examples and makes no gateway calls.

## What Tasks means

Tasks summarizes activity observed by this client for the selected gateway. It cannot claim to list every background job or every device's approvals. Identify requests by gateway, session and request ID. The chat and task views must share the same decision. An interrupted reply stays available for reading. The prototype never promises to resume an interrupted tool.

| Display | Evidence | Behavior |
|---|---|---|
| Needs input | A negotiated WebSocket approval request is still open | Show only permitted choices. Withhold actions after disconnect, cancellation or a decision on another device. Reconcile through session replay before enabling them again. |
| Working | A live turn or tool has started and has no terminal result | An approval grants permission. Wait for a subsequent tool or message result before claiming success. |
| Ready for review | A reply or decision result is available locally | Open the source conversation. This is a local presentation category, not a gateway review queue. |
| On hold | The client observed an interrupted reply | Keep the partial reply. A new prompt starts a new turn. |
| Routines | The profile returned scheduled jobs | Show the schedule and next run when supplied. Do not infer a chat link from a job title. |

The sample calendar update assumes an agent with a calendar tool. The gateway transports requests and results. It does not supply a calendar by default. Production must render the actual request, retain its arguments and support errors, cancellation and unknown outcomes. The demo simulates success or decline.

## Optional operations

The [1.0.3](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/apps/shared/src/gateway-contract.openrpc.json) and [1.0.8](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/apps/shared/src/gateway-contract.openrpc.json) OpenRPC files describe these operations. The [Android dialect](../android/core/protocol/src/main/kotlin/com/hermes/watch/protocol/gateway/v1/V1Dialect.kt) already covers sessions, text, turn events, interruption, replay and approval replies. The optional controls below need client implementation and runtime checks.

| Control | Gateway operation | Limit |
|---|---|---|
| Project history | `projects.list`, `projects.project_sessions` | Use project IDs within the selected profile. Omit archived projects. The picker never changes the shared active project. |
| [Project draft](preview/workspace.html?view=project) | Canonical `session.create` with `project_id`, `cwd` and `cwd_explicit` | Use the verified primary folder and confirm the resulting context before submission. Keep the draft if access disappears. Without creation support the selector filters history only. |
| [Chat details](preview/workspace.html?view=details) | Authority `session.mutate` with `rename` or `archive` | Supply the session ID, request ID, expected revision and a payload with `title` or `archived`. Restore with `archived=false`. Refresh on a revision conflict. |
| Routines | `cron.manage` supports list, pause, resume and remove | The walkthrough only changes sample jobs. Check profile scope, job ID and authorization before native changes. Both checked releases lack an in-place edit action. |
| Skills | `skills.manage` with `action=list` | Insert a text suggestion. Mentioning a skill cannot guarantee invocation. |
| Connections | `connectors.list` with a session owner | Check availability and session scope. Do not initiate account linking. |
| Sample document and image | `file.attach` and `image.attach_bytes` | Stage only after runtime support and permissions are confirmed. Keep the returned file reference or image acknowledgement with that session. The preview uses names only. |

The phone shows Routines only over WebSocket, when `runtime.describe.capabilities` lists `cron.manage.list`. Pause, resume and remove each need `cron.manage.pause`, `cron.manage.resume` or `cron.manage.remove`. These are client capability names. The capability lists in the 1.0.3 and 1.0.8 sources contain none of them, so the section stays hidden on both releases. Requests name the job ID and send no `profile`, which leaves the profile to the connection's sign-in.

The phone offers **Add document** only over WebSocket when `runtime.describe.capabilities` lists `file.attach`, and **Add image** only when it lists `image.attach_bytes` and `gateway.ready` reports a session authority. These are client capability names. The 1.0.3 and 1.0.8 OpenRPC files define both methods but name no capability, and the capability lists in both gateway sources contain neither name (1.0.8 adds `slash-exec-attachments-v1`, which covers `slash.exec`). Both controls stay hidden on both releases.

The phone accepts PNG, JPEG, GIF and WebP images, and text, PDF and Office documents, up to 8 MB each and 10 per prompt. A prompt sends a document as its acknowledged `@file:` reference and an image as the acknowledged `{path, mime}` in `attachments`. An authority sends only the images a prompt names, so removing a chip is enough. Without an authority the image control stays hidden, because a queued image would ride on the next prompt. A removed document stays on the gateway, unreferenced. Picking a file in a new chat creates its session before the first prompt.

Two points need a live gateway. In both releases the authority handles `image.attach_bytes` itself but leaves `file.attach` to the legacy fallback, whose session table may not hold authority sessions. How a transcript records a prompt with images is also unverified.

The phone offers **Suggest a skill** in Add to chat only over WebSocket, when `runtime.describe.capabilities` lists `skills.manage.list`. This is a client capability name. The 1.0.3 and 1.0.8 OpenRPC files define `skills.manage` with `action=list`, but the capability lists in both gateway sources name neither it nor the method, so the control stays hidden on both releases. A schema entry is not a grant.

The request is `{"action":"list"}` with no `profile`, which leaves the profile to the connection's sign-in. The result maps each category to skill names, with no descriptions. Picking a name writes `Use the <name> skill.` at the cursor and sends nothing. On a gateway with a session authority, both releases reach `skills.manage` through the legacy fallback, which needs the full interactive grant. A live gateway has not been checked.

The phone offers **Connector status** in Add to chat only over WebSocket, when `runtime.describe.capabilities` lists `connectors.list` and the chat already has a session. This is a client capability name. The 1.0.3 and 1.0.8 OpenRPC files define `connectors.list`, but the capability lists in both gateway sources do not name it, and `gateway.capabilities` reports nothing about connectors. The control stays hidden on both releases.

The request is `{"owner":{"type":"session","session_id":…}}` with no `profile`. The method also accepts an account owner, which the phone never sends. The result says whether the session has connector tools and gives one row per connector. The phone shows only the slug and a state derived from `enabled`, `connected` and `connection_status`. A name that is not a slug, as `connectors.connect` defines one, is never shown. The list counts it instead, because the result schema allows any string. It drops `status_reason`, `gateway_disabled_tools` and gateway error text, which can name accounts or links. It never calls `connectors.connect`, `connection.respond` or the account and policy methods.

Three points need a live gateway, all read from the 1.0.3 and 1.0.8 sources, where these files are the same:

- The [connector handler](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/tui_gateway/methods_connectors.py) looks the session up in the legacy session table. On a gateway with a session authority it is reached through the legacy fallback, which needs the full interactive grant, and that table may not hold authority sessions. It would then refuse with `NOT_OWNER`.
- A chat opened from History may not be attached to the connection, with the same refusal.
- A session read runs `manage_connections status`, which [creates a guest identity](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/tools/connectors/managed.py) on a gateway that has none. A gateway should not advertise `connectors.list` as read-only until this is settled.

Core only hides optional controls together for comparison. Production must check each separately. A schema entry alone cannot establish a user's grant. The [WebSocket fallback rules](https://github.com/NousResearch/hermes-agent/blob/v1.0.8/tui_gateway/ws_legacy_fallback.py) restrict optional handlers. Treat unsupported or denied operations as unavailable. Check attachment support without sending test files. Do not offer actionable approvals over HTTP streaming.

The [mutation handler](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/gateway/session_mutations.py) and [payload parser](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/persistence/authority/runtime.py) define these edits. The preview only tracks archives made during this walkthrough. It assumes ordinary user chats. It has no server archive browser. Confirm a mutation receipt before changing native history.

[Activity](preview/workspace.html?view=activity) shows completed checks independently of the interrupted reply. Match tool starts and completions by tool ID within the turn. [In-app alerts](preview/workspace.html?view=alert) open the source chat. Check the current request before showing actions. The walkthrough has one alert slot and uses no push service. Turn alerts off in Settings.

Search, text sizing, reduced motion, dictation and collapsed voice transcripts are client behaviors. Dictation only supplies editable text. The watch example represents the existing phone handoff. The demo contains no microphone input or watch traffic.

## Reproduce the contract checks

Run `python3 design/check_gateway.py` to check the selected method fields and enums in both releases. Run `python3 scripts/contract/openrpc.py drift --ref v1.0.8 --mode fail` to check the native client's watched schemas against its pin. Neither check authenticates to a deployed gateway.

## Runtime check and recovery study

On December 20, 2026, the configured dashboard's public `GET /api/status` reported Hermes 1.0.3, a running gateway and required authentication. The public response does not confirm any optional method grants. No authenticated WebSocket session was available to this check. The prototype has no access to the phone's sign-in.

Use **Simulate gateway** in the [workspace](preview/workspace.html) to select a scenario or switch optional features independently. **Core only** overrides those switches. These are preview settings, not changes to the live server.

| Wireframe | Expected behavior |
|---|---|
| [Disconnected](preview/workspace.html?view=offline) | Hide approval controls and keep the draft. The simulated reconnect returns a matching open request. A real reconnect must reconcile the session, replay epoch and open requests before restoring any decision. |
| [Cancelled](preview/workspace.html?view=withdrawn) | Remove the pending badge and buttons. Leave the request available for inspection. |
| [Missing result](preview/workspace.html?view=unknown) | Check for the original result without resending approval. This sample finds a successful result. Keep the outcome unknown if replay does not confirm it. |
| [Tool failure](preview/workspace.html?view=failed) | Report the calendar failure separately from the permission decision. This example assumes the tool confirmed no change. |
| [HTTP only](preview/workspace.html?view=http) | Allow text chat. Hide optional WebSocket features and approval controls. The simulated WebSocket reconnect checks for a pending request. |

With Chrome and `playwright-core` available to Node, run `node design/test-preview.cjs` to test these states. The tests use local HTML and sample data only.


## Setup and watch previews

The [setup walkthrough](preview/setup.html) uses sample profiles. It does not launch a browser sign-in, scan a camera feed, store credentials or send anything to a device. Profile changes last for the walkthrough. Opening the workspace starts a separate sample session.

The [watch setup](preview/setup.html?view=pair) distinguishes browser sign-in from a token profile. The current [watch listener](../android/app/src/main/kotlin/com/hermes/watch/sync/WatchConfigListenerService.kt) rejects native sign-in grants. A paired watch can receive a compatible token configuration. The [Wear OS study](preview/setup.html?view=wrist) demonstrates a voice prompt, a separate approval and a conversation handoff. It keeps permission and execution results separate.

The [cover](preview/workspace.html?size=cover), [unfolded](preview/workspace.html?size=fold) and [iPhone Duo](preview/workspace.html?size=duo) links open layout studies. The two wide layouts require at least 760 CSS pixels. At smaller widths the preview uses the cover layout. The Duo dock is a design proposal, not an Apple platform requirement.
