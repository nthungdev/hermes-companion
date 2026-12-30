# Live smoke test for a Hermes gateway

Run this by hand on the phone companion before moving the gateway image to a new Hermes version, and after any change to the WebSocket dialect (`android/core/protocol/.../gateway/v1`). The unit tests play recorded 1.0.3, 1.1.1 and 1.1.2 frames. This check is the only one that talks to a real gateway.

The owner's gateway runs 1.0.3. Before it moves to 1.1.1 or 1.1.2, install an app build that is tested with that version, run this test on 1.0.3, then run it again after the upgrade.

## Before you start

- Install a debug build of this branch on the phone: `./android/gradlew -p android :mobile:installDebug`.
- Use a gateway profile for the dashboard gateway, the host that serves `/api/ws` (see [Gateway hosts and credentials](setup.md#gateway-hosts-and-credentials)). The API server host has no `/api/ws`, so it tests only the HTTP fallback.
- On the gateway, set tool approvals to manual, so the agent asks before it runs a terminal command.
- Optional: follow the app log with `adb logcat | grep -i hermes`. The app redacts tokens and tickets from its log.

## Steps

Each step lists what you should see. If a step fails, stop, note the step and what the app showed, and keep the gateway image where it is.

1. **Sign in.** Open the profile and tap **Sign in with Hermes**. Finish the sign-in in the browser.
   - The app returns to the profile and shows it as connected over WebSocket.
   - The status line does not say `HTTP · approvals off`.
   - No "not supported" or "could not check the Hermes version" message appears.
2. **Send one chat message.** Open a new chat and send `What time is it? Answer in one sentence.`
   - A "thinking" or status line appears, then the reply streams in as several updates rather than all at once.
   - The turn ends with the full reply and no error.
   - The chat list shows the new session. Its title comes from the server, because 1.0.x takes no title from the app.
3. **Cancel one turn.** Send `Write a 600 word story about a lighthouse.` While the reply is still streaming, tap the stop button (**Cancel turn**).
   - Streaming stops within a few seconds.
   - The turn shows **Cancelled** and keeps the text that had arrived.
   - The next message you send works normally.
   - Send the story prompt again. Turn on airplane mode for a few seconds while it streams, then turn it off. The reply continues and ends complete, without an interrupted copy.
4. **Approve one tool call.** Send `Run the shell command "ls /tmp" and tell me how many entries it printed.`
   - An approval card appears with the `ls /tmp` command and the terminal tool.
   - Tap **Allow once**. The card closes, the tool runs, and the reply streams with the count.
   - Repeat with **Decline**. The agent reports that it could not run the command, and the turn still ends.
   - Turn on airplane mode while a card is open, then turn it off. The card comes back and can be answered.
   - On 1.1.2 or later, ask for a small change to an `AGENTS.md` file. The card shows the path and the changed lines.
   - On 1.1.0 or later, send `Suggest two different reminders I could schedule, and propose both as jobs.` One card lists both jobs. **Allow once** saves both.

## Additional core-only checks (A through K integration)

Run these checks alongside the live steps above after any change to workspace routing, history, Tasks, Settings, or Wear OS sync.

5. **Core-only workspace and composer.** Keep optional gateway controls disabled until their grants are verified.
   - Navigation shows **Chat** and **Tasks** once (top bar on compact width, sidebar on unfolded width).
   - The **Add to chat** menu shows only local quick prompts. **Connector status** appears only in a chat with a session, when the gateway advertises `connectors.list`, which Hermes 1.0.3 and 1.0.8 do not. **Suggest a skill** appears only when the gateway advertises `skills.manage.list`, which Hermes 1.0.3 and 1.0.8 do not. **Add image** and **Add document** appear only when the gateway advertises `image.attach_bytes` or `file.attach`, which Hermes 1.0.3 and 1.0.8 do not.
   - Switching between **Chat** and **Tasks**, rotating, or folding preserves unsent draft text.
6. **Tasks and alert routing.** With an open approval request from step 4, switch to **Tasks**.
   - The request appears under **Needs input** and the badge count matches the actionable count.
   - Resolving the request in **Chat**, **Tasks**, or a notification clears the badge in all three surfaces and prevents a second decision.
   - After disconnect or cancellation, approval controls disappear and session replay does not resurrect a resolved request.
7. **History drawer and profile isolation.** Open **History** from the top bar.
   - Cached history is clearly labeled when offline or signed out, and profile-scoped search returns only the active profile's sessions.
   - When scoped chat creation is unavailable, project filtering stays labeled as history-only without calling `projects.set_active`.
   - Switching gateway profiles clears visible data and invalidates callbacks from the prior profile.
   - Pressing Back with the keyboard closed dismisses the drawer cleanly.
8. **Settings and device preferences.** Tap the avatar to open **Settings**.
   - Gateway credentials (**Profiles**), **Watch** sync, **Appearance**, **Device preferences** (**Brief artwork**, **In-app alerts**, **Reduce motion**), and **Notifications** appear in distinct sections.
   - Disabling **In-app alerts** leaves foreground service notifications intact.
   - Open **Appearance** and verify Light, Dark, System, Dynamic/preset colors, Pure Black, and chat text size apply and survive rotation.
9. **Wear OS standalone and handoff.** On a paired watch or standalone watch install (`408x408` and `456x456` round screens):
   - Syncing a native browser sign-in grant to the watch is rejected honestly without claiming success; a compatible token profile syncs to the explicitly selected watch.
   - Stacked action buttons fill the available width with at least `48 dp` height, and paired actions split the width equally.
   - Sending a voice reply, canceling dictation, reviewing a stale approval, and continuing the matching session on the phone behave cleanly with enlarged text.

## Record the result

Note the gateway version (from `/api/status`, or the gateway's release tag), the app build (commit), and pass or fail for each step. Report it on the PR that asks for the smoke test, or on the issue that moves the gateway image. Keep live gateway evidence separate from simulated/Robolectric results.
