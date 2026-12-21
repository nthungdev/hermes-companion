# Hermes Mobile and Companion

> Research notes only. Follow the [approved navigation](DESIGN.md#navigation-decisions) for implementation.

I reviewed Hermes Mobile 1.0.0 on a Pixel 10 Pro Fold cover display on December 20, 2026. I inspected menus and settings without sending prompts or changing configuration. The unfolded layout, live voice, uploads and server actions remain untested. The [official overview](https://hermesagent.com/mobile) describes the product. The observations below come from the installed Android app.

## What fits Companion

Keep Chat, Sessions and Settings. Put time-sensitive decisions in Chat. Put work that continues across conversations under the relevant agent. A gateway profile selects a connection. An agent belongs to a host, so a profile name alone cannot identify an agent.

| Observed in Hermes Mobile | Proposal for Companion | Dependency |
| --- | --- | --- |
| The home screen groups sessions by agent or project. It can show only agents or sessions. Search covers agents and sessions. Filters include recency, sort, project and group chats. | Search cached titles within the active profile first. Show which profile owns a result. Keep separate lists for different hosts. | Room can support local search. Verify agent and project identifiers before grouping. Check the HTTP timestamp mismatch in the [contract notes](../contract/README.md) before sorting remote sessions. |
| Chat settings control streaming, thinking, link previews, memory updates and folding completed turns. | Keep the reply readable. Collapse completed tool activity into a row. Preserve the original request and actual decision. Keep live approvals above the composer and distinguish cancellation, rejection and completion. | The [prototype](preview/combined.html) simulates a decision. Native WebSocket approvals need a separate execution result before reporting success. Check what can be restored after reconnect. |
| The composer offers camera, scanner, photos, files and drawing. Its model sheet has favorites, reasoning effort, fast mode and approval options. | Put model controls near the composer. Show only supported controls. Start attachment work with images. Keep approval scope explicit. | The current dialect submits text. Verify image transport, size limits and model selection per host. The v1 prompt schema does not accept a model field. |
| Voice messages and live voice are separate. Voice settings expose engine, language, connection sound and where speech runs. | Keep existing phone dictation and speech playback. Label a continuous session separately. Preserve the active session when switching modes or handing off to the watch. | Check server audio support and interruption behavior before offering live mode. The demo uses no audio. |
| Agent settings group projects, routines, artifacts and Kanban. Routines show schedules and next runs. Artifacts index conversations and support search. Kanban has board selection, task search and filters. | Begin with a read-only list of upcoming routines and links to results. Offer artifact search when results can be scoped to one agent. Evaluate boards separately. | Verify permissions, list methods, pagination and stable IDs. A method name alone does not establish support. |
| Agent menus include providers, skills, connections, plugins, MCP, Soul, memory, usage, toolsets, config, keys and logs. The chat menu includes Terminal, Execution and Bot Screen. | Keep host administration out of the primary chat flow. Start with read-only agent identity and usage if available. | I saw menu entries only for these controls. Leave privileged operations out of the prototype. |
| Device settings include appearance, notifications, security and caching. Notification categories separate replies, approvals and questions, automations and deliveries, and gateway status. | Keep device preferences separate from agent preferences. Give actionable approvals their own notification controls and retain watch handoff. | Check existing Android channels and avoid duplicate prompts on phone and watch. |

## Visual direction

The installed app showed Midnight, Black and Gray dark backgrounds, White and Paper White light backgrounds, selectable accents, Nunito, text sizing, loading animations, reduced motion and haptics. The [combined study](preview/combined.html) uses midnight blue, blue actions and mint checks. The serif brief and landscape remain distinctive to Companion. Keep the existing native light, dark, pure black and dynamic options during iteration.

## Fold and gateway checks

Use the existing [adaptive layout](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/adaptive/AdaptiveLayout.kt) as the starting point. Test a single conversation on the cover and sessions beside chat when the inner screen has enough room. Fold and unfold with a draft, keyboard, expanded tool details and pending approval. Verify that the same session and request stay selected and no duplicate response is sent.

Compare the [current dialect](../android/core/protocol/src/main/kotlin/com/hermes/watch/protocol/GatewayDialect.kt) with the [pinned gateway contract](../contract/v1/openrpc-pinned.json). The pin lists projects.list, cron.manage, model.options and image.attach_bytes. Its canonical list includes kanban.run. Verify each operation against the connected runtime and transport before exposing it. These names do not establish that Companion implements the official app's workflows.
