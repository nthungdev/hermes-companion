# Execution tracker

The integration owner updates this file. Follow the [assignment briefs](implementation-plan.md#assignments) and [roadmap](roadmap.md). The design baseline is `69a1ab6`. Use the handoff branch tip or a later integrated revision for new worktrees.

Record the actual base and dependency commits when assigning work. Replace "Waiting" once the required interfaces land. Use "In progress", "In review", "Blocked", "Merged" or "Verified" as work proceeds. Link the implementation commit and evidence before marking a row verified. Record any blocked operation below.

| ID | Deliverable | Status | Agent and branch | Base and dependencies | Result and evidence |
| --- | --- | --- | --- | --- | --- |
| A | Native design roles | Ready | | | |
| B | Adaptive workspace and routing | Ready | | | |
| C | Optional gateway contracts and project operations | Ready | | | |
| D | Shared phone activity and approval state | Ready | | | |
| E | Conversation and composer | Waiting | | | |
| F | History and project picker | Waiting | | | |
| G | Tasks and alerts | Waiting | | | |
| H | Setup, preferences and sync | Waiting | | | |
| I | Standalone watch | Waiting | | | |
| J | Optional routines and composer tools | Waiting | | | |
| K | Integration and entry points | Coordinate now | | | |
| Q | Release verification | Prepare now | | | |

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
