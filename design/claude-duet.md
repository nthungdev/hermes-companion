# What Hermes can learn from Claude Duet

> Research notes only. Follow the [approved navigation](DESIGN.md#navigation-decisions) for implementation.

I inspected Claude Duet for Android 1.261218.17 on the Pixel 10 Pro Fold cover screen on December 20, 2026. I used the main channel, Chat, Tasks, Make, computer sessions, plugins, the attachment menu and settings. I did not start tasks, open private work products, connect services, send messages or change preferences. The unfolded layout below is a proposal for Hermes.

## Organize by what the user wants to do

Duet keeps Chat, Tasks and Make together in a bottom control. A separate computer button opens Sessions. The drawer contains Everything and New channel. The distinction matters here because Companion already uses “session” for a conversation. A computer, an agent and a conversation are three different things in Hermes.

| Question | Duet observation | Hermes proposal |
|---|---|---|
| Where was I? | Chat opens a running conversation. A brief links directly to proposed tasks. | Chat opens the last conversation. The drawer lists searchable chats within a gateway. Keep the existing project selector there. A brief links to the actual pending request. |
| What needs me? | Tasks separates suggestions with Start buttons from ongoing work. It offers Priority or Recent sorting and Needs input, Ready for review, Working and On hold filters. | Tasks puts pending decisions first. Show the originating agent, host and next action. Put scheduled routines in a separate section. Only show a state the gateway can verify. |
| Where is the result? | Make combines creation with a library. It shows previews, type, last opened time, search, sorting and filters. | Files shows outputs across chats for the active agent. Open a preview or return to the exact source turn. Lead with real files the app can open. |
| Which machine is acting? | A separate computer sheet explains the current environment and offers setup. | The agent header shows the active gateway and connection state. Tap to switch hosts or manage pairing. Keep watch handoff distinct because the watch is a client. |
| How do I give context? | The plus sheet gives camera, photos and files the first row. Plugins, skills and session controls follow. Dictation and live conversation have separate buttons. | Keep quick prompts alongside supported attachments. Dictation fills an editable draft. Live voice starts an explicit session. Show whether the microphone is active. |
| What can I control? | Search stays at the top of settings. Visibility, notifications and access have separate controls. Voice transcripts can collapse into short rows. | Keep permissions separate from presentation. A collapsed tool or voice row should reopen. Muting a notification must never approve a request. |

## First wireframe to test

Use the same meeting change in the [workspace study](preview/workspace.html) to compare the existing Chats and Routines & files layout with the following alternative. Keep the current study as a baseline.

| Screen | Cover display | Unfolded display |
|---|---|---|
| Chat | Agent header, brief, inline request, composer and Chat / Tasks / Files navigation | Session list beside the active conversation |
| Tasks | One pending request with a Review button, followed by running work and upcoming routines | Task list beside request details, arguments and decision buttons |
| Files | Search, type filter, previews and source chats | Results beside the selected preview and a link to its source |
| Settings | Open through the avatar. Show the active gateway, watch, voice and preferences. | Settings list beside the selected section |

Start in Chat. Tap the meeting conflict to inspect the proposed change. Switch to Tasks and find that same request. Approve once on the watch. The phone should remove the pending action, preserve the decision and wait for the tool result before claiming the meeting moved. If the connection drops, distinguish an unknown result from a failed result. Return to Chat with the draft intact.

Test the Files destination separately. Ask someone to find a report without remembering which conversation produced it. If the gateway cannot supply a useful collection of outputs, keep file previews inside chats until it can.

## What changes the previous recommendation

The [Hermes Mobile review](hermes-mobile.md) kept Sessions and Settings as primary destinations. Duet suggests a useful alternative because a scheduled routine describes future work and a file is a result. Combining those in one tab asks people to know how the agent produced something before they can retrieve it.

The current [native navigation](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/MobileDestination.kt) still uses Chat, Sessions and Settings. The [chat state](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/chat/ChatViewModel.kt) tracks a pending approval on a live turn. A durable task list across sessions requires more than displaying that value elsewhere. Validate request identity, reconnect behavior and watch resolution before adopting it. The [contract](../contract/v1/openrpc-pinned.json) lists inbox.list, kanban.run and cron.manage. Those names alone do not establish a shared task queue or searchable artifact library.
