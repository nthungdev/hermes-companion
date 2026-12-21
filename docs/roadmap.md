# Hermes Companion roadmap

The design is approved for implementation. Start with Android and Wear OS. The first release should let someone start a chat on the cover screen, unfold during a reply, review a tool request once and return to the same conversation. This flow must work without optional project or routine APIs.

Use the [implementation plan](implementation-plan.md) to assign work. The milestone order describes what users can try. Agents can start independent work earlier.

## Starting point

The [existing clients](architecture.md) already support authenticated chat, local history, voice, approval notifications, replay, adaptive layouts, appearance preferences and watch handoff. Keep these paths working while replacing the navigation and presentation. The [35 wireframes](../design/preview/wireframes.html) use sample data. No authenticated test has established which optional operations the deployment grants.

| Milestone | Status | User outcome and exit check | Assignments |
| --- | --- | --- | --- |
| 0. Design | Approved | The [guide](../design/DESIGN.md), [tokens](../design/tokens/hermes.tokens.json) and [interactive prototype](../design/preview/workspace.html) agree on navigation, appearance and recovery. | Design baseline |
| 1. Native foundations | Ready | Open existing screens in the new theme. Resize without losing a draft. Replay a pending request without duplicating it. Unsupported gateway operations stay unavailable. | A, B, C, D |
| 2. Core phone experience | Planned | Complete setup, search history, dictate and interrupt a reply. Open the same request through Chat, Tasks and an alert. Verify one decision and a separate execution result. | E, F, G, H, K |
| 3. Standalone watch and handoff | Planned | Speak, review and continue on the phone. Confirm standalone use without a paired phone. Verify both round sizes. | I, K |
| 4. Optional gateway operations | Conditional per operation | Start a scoped chat and manage its title and archive state. Verify each routine, attachment, skill and connection control separately. Keep unavailable actions hidden. | C, J, K |
| 5. Release candidate | Pending verification | Pass the integrated checks, record device evidence and list enabled operations by tested host and grant type. Defer any unverified optional operation without holding up core chat. | K, Q |
| 6. Apple clients | Exploration only | Review SwiftUI navigation, Dynamic Type, authentication, watchOS input and handoff against the same product behavior. Decide the first Apple target before creating native projects. | Unassigned |

## Product boundaries

- Chat and Tasks are the only persistent destinations. History lives in the drawer or sidebar. The avatar opens settings. Files stay beside their messages.
- A gateway profile selects the connection. A project filters history and can scope a new draft. Opening a chat preserves its original project. Never change the profile's active project as a side effect.
- Tasks reflects activity the client has observed. Keep existing Android background notifications. In-app alerts open the source chat. This release assumes no new push service or global task queue.
- Artwork is a local preference for a recognized routine. Show a normal message when the source is unknown. Never assume a job named "Morning brief" exists.
- The iPhone Duo dock is a layout study. The Android client uses available space and posture. Continuous live audio, agent administration and a persistent Files tab are outside this release.

## Decisions before release

Record evidence in the [release checklist](implementation-plan.md#release-checklist). Verify distribution rights for the supplied avatar before packaging it in a public build. Keep a local placeholder available for builds that lack an approved asset. Review changes to product behavior in the guide and prototype before updating the corresponding native tests.
