# Architecture

The Gradle project in `android/` contains a standalone Wear OS app (`:app`), an Android phone companion (`:mobile`), and a shared Kotlin gateway client (`:core:protocol`).

```mermaid
flowchart LR
    Watch[":app (Wear OS, minSdk 33)"]
    Phone[":mobile (Android phone, minSdk 26)"]
    Protocol[":core:protocol (Gateway client)"]
    Gateway["Hermes Agent Gateway"]

    Watch --> Protocol
    Phone --> Protocol
    Phone <-->|"Wear OS Data Layer (/hermes/v1/*)"| Watch
    Protocol -->|"WebSocket JSON-RPC (/api/ws)"| Gateway
    Protocol -.->|"HTTP/SSE fallback"| Gateway
```

## Module layout

| Module / Path | Responsibility |
| :--- | :--- |
| `:app` | Standalone Wear OS client: Compose for Wear OS screens, speech input and TTS output, tool approval cards, Tink token storage, Wear Tile, and watch face complication. See [android/app/README.md](../android/app/README.md) for watch-specific configuration and launch security rules. |
| `:mobile` | Android phone companion: multi-profile gateway setup, QR scanner, watch config and quick-prompt sync, session handoff, Markdown chat with Room history, voice input and TTS, turn foreground service and approval notifications, Glance widget, Quick Settings tile, and app shortcuts. |
| `:core:protocol` | Pure Kotlin/JVM library holding `HermesGatewayClient`, WebSocket JSON-RPC and HTTP/SSE transports, `TurnAssembler`, `WatchSyncContract`, DTOs, URL redaction, and `MockWebServer` tests. |
| `scripts/` | Developer tooling: wireless ADB watch installer (`install-watch.sh`) and release configuration regression checks (`check-release-config.sh`). |

## Gateway protocol (`:core:protocol`)

`:core:protocol` defines `HermesGatewayClient` and implements two transports in `DefaultHermesGatewayClient`:

1. **WebSocket JSON-RPC (`hermes-gateway-v1`).** Connects to `/api/ws` with a single-use ticket. The client POSTs the bearer token to the ticket endpoint (default `/api/auth/ws-ticket`) and passes the returned ticket as `?ticket=` on the upgrade. A gated Hermes gateway ignores `Authorization` on the upgrade, so a profile without a ticket endpoint only works on an open gateway or behind a proxy that reads the header. Ticket exchange requires a direct response and rejects HTTP redirects. A 401 or 403 from the ticket endpoint or the upgrade fails the connection with an auth error and never falls back to HTTP/SSE. The client speaks the Hermes 1.0.x contract (`gateway.v1`, picked by `GatewayDialects` from the version `/api/status` reports). Every notification arrives as `method: "event"` with `params.type`. After `gateway.ready`, the client sends `client.capabilities` (`server_requests: true` and client identity) and enables interactive tool approvals when the server lists `"approval"` in `server_requests`.
   - A turn is `message.start` (which carries the turn id, since the `prompt.submit` result has none), `message.interim`, `status.update`, `tool.start`, `tool.complete`, `message.delta` and `message.complete`. `message.complete` ends the turn as complete, failed or cancelled by its `status`.
   - Cancel sends `session.interrupt`.
   - When `gateway.ready` reports `session_authority`, session verbs follow the canonical contract. The client resumes a session on the socket before its first prompt there, sends a fresh `submission_id` with each `prompt.submit`, and sends the last `execution_generation` with `session.interrupt`.
   - A gateway with a session authority announces an approval as an `approval.request` event. The app answers with `approval.respond` and reports a decision only when the gateway returns `resolved`. An older dispatcher sends an `approval` server request, answered with `{"choice": "once" | "session" | "deny"}`. See [Approvals](../contract/README.md#approvals).
   - The app offers only the answers the gateway lists. A kind of request it does not know can only be declined.
   - `approval.settled`, `approval.cancelled` and `request.cancel` notifications dismiss stale pending cards.
   - After a reconnect, `session.events.since` (`session_id`, `last_seen`, `replay_epoch`) replays missed events and redelivers unanswered `open_requests`. A session authority lists open approvals as `prompts` in the `session.resume` result instead, and expects the session's own `replay_epoch`.
2. **HTTP/SSE fallback.** If `/api/ws` is missing (for example 404 or 426 on the upgrade), the client falls back to the Hermes API server session endpoints (`/api/sessions/{id}/chat/stream`), and then to `/v1/chat/completions`. Approval requests still render, but interactive responses are disabled and the watch home screen displays `HTTP · approvals off`.

### Upstream contract compatibility

- The live gateway runs Hermes 1.0.3. The app supports 1.0.3 up to but not including 2.0 and is tested up to 1.1.1, and CI fails when the latest upstream release changes a contract name the app reads (see [contract fixtures](../contract/README.md)).
- The HTTP/SSE endpoints and event names match the Hermes API server. Use the API server URL for that integration. See [Gateway hosts and credentials](setup.md#gateway-hosts-and-credentials) for which token goes to which host.
- In WebSocket mode, every method and server request the client uses is in both the [1.0.3](https://github.com/NousResearch/hermes-agent/blob/v1.0.3/apps/shared/src/gateway-contract.openrpc.json) and the [1.1.1](https://github.com/NousResearch/hermes-agent/blob/v1.1.1/apps/shared/src/gateway-contract.openrpc.json) OpenRPC contract, and its request params validate against both. So is every notification except `approval.request` and `approval.settled`, which upstream sends but does not list.
- 1.0.3 takes no session title in `session.create` and no per-prompt model in `prompt.submit`, so over WebSocket the server titles sessions and a model override in the app has no effect. `runtime.describe` reports no version or model list.
- Check a gateway by hand with the [live smoke test](smoke-test.md).

## Watch and phone sync

`:app` and `:mobile` share the same `applicationId` (`app.hungnguyen.hermes`) and signing key so Google Play Services Wear OS Data Layer can route messages between paired devices.

| Data Layer path | Purpose |
| :--- | :--- |
| `/hermes/v1/config` | Push gateway configuration from phone to watch (`WatchConfigListenerService`). |
| `/hermes/v1/quick-prompts` | Sync editable quick prompts from phone to watch. |
| `/hermes/v1/handoff` | Hand off an active session between watch and phone (`WatchSessionHandoff` and `MobileHandoffListenerService`). |

The phone app also handles `hermes-watch://link-watch`, `hermes-watch://configure`, and `hermes-watch://handoff` deep links in `MainActivity`.

## Phone chat history and Room schemas

The phone companion stores the 50 most recently used or updated sessions per gateway profile in app-private Room storage (`ChatHistoryDatabase`):

- **Session restore:** Chat restores the last selected session, and Chat and Sessions render cached history immediately while refreshing from the gateway.
- **Profile isolation:** Deleting a profile in Settings removes its saved history. Changing a profile's gateway URL creates a fresh cache and clears the previous gateway's saved token. Credentials remain in the Tink-backed profile store.
- **Interrupted turns:** If a turn stops mid-reply, Chat marks the partial text as interrupted. On restart, it requests missed WebSocket events using the saved sequence number and replay epoch. If replay is unavailable, it fetches the session transcript and preserves the interrupted text if no finished reply exists. The gateway numbers every event of a session, including ones the app does not show, so the transport passes those on as `TurnEvent.Progress` and only a real jump in the numbering counts as missed events.
- **Surface flows:** `ChatHistoryReader` exposes profile-scoped session summaries and the latest completed reply for the Glance widget and other surfaces.
- **Schema migrations:** Room exports schemas to [android/mobile/schemas](../android/mobile/schemas). For any database schema change, increment the Room database version, add and test a migration from the previous version, and commit the new JSON schema snapshot alongside existing snapshots.
