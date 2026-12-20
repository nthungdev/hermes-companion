# Live smoke test for a Hermes 1.0.x gateway

Run this by hand on the phone companion before moving the gateway image to a new Hermes version, and after any change to the WebSocket dialect (`android/core/protocol/.../gateway/v1`). The unit tests play recorded 1.0.3 frames. This check is the only one that talks to a real gateway.

The gateway image stays on 1.0.3 until this test passes with the D2 build. Then it can move to 1.0.5, and you run the test again on 1.0.5.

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
4. **Approve one tool call.** Send `Run the shell command "ls /tmp" and tell me how many entries it printed.`
   - An approval card appears with the `ls /tmp` command and the terminal tool.
   - Tap **Allow once**. The card closes, the tool runs, and the reply streams with the count.
   - Optional: repeat with **Decline**. The agent reports that it could not run the command, and the turn still ends.

## Record the result

Note the gateway version (from `/api/status`, or the gateway's release tag), the app build (commit), and pass or fail for each step. Report it on the PR that asks for the smoke test, or on the issue that moves the gateway image.
