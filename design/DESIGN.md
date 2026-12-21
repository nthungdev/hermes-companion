# Hermes Companion design system

The approved design baseline covers the [phone workspace](preview/workspace.html), [setup and Wear OS](preview/setup.html), and [35 wireframes](preview/wireframes.html). The [visual guide](preview/system.html) compares device roles and approval states. Use this baseline for native implementation. See the [roadmap](../docs/roadmap.md) and [agent assignments](../docs/implementation-plan.md). Native clients still need device and gateway verification.

## Source of truth

Use this guide for behavior. Use [hermes.tokens.json](tokens/hermes.tokens.json) for shared values. The file uses a subset of the [DTCG 2025.10 format](https://www.designtokens.org/tr/2025.10/format/) with typed groups, sRGB colors and aliases. Components use roles such as `phone.action` and `watch.action`. Change the palette only when every role that refers to that color should change.

Run `python3 design/build_tokens.py` after changing the source. The generated [CSS](preview/tokens.css) works when opening the HTML directly from disk. Keep the source and output together. The early comparison gallery, illustration colors, grayscale wireframes and review controls have their own styling.

## Navigation decisions

Chat answers “What did we discuss?” Tasks answers “What needs my attention?” Keep files in the conversation that produced them. The project picker filters history and sets the next draft's project when the gateway supports both. Existing chats keep their project. All projects uses the gateway default for new chats. The header shows each chat's own project. Tap it to inspect the folder, rename a chat or archive it. Search checks loaded titles, questions, replies and file excerpts.

| Layout | Chat and Tasks | Other routes |
| --- | --- | --- |
| [Cover](preview/workspace.html?size=cover) | Center both buttons in the top bar. Keep them available in the open drawer. | The menu opens history. The avatar opens settings. |
| [Unfolded](preview/workspace.html?size=fold) | Place the same control below the agent in the left sidebar. | Keep the current conversation visible beside history. |
| [iPhone Duo concept](preview/workspace.html?size=duo) | Use the vertical dock on the right. | Keep the history panel on the left. Show the request count on Tasks. |
| [Wear OS](preview/setup.html?view=wrist) | Start with Speak, Quick prompts and a pending request when present. | Show the decision after resolution. Continue on phone opens the matching chat. |

The preview switches to a compact layout below 760 CSS pixels. Native clients should use available window size and hinge posture. Moving the navigation control must preserve the draft, chat, keyboard focus, voice state and pending request. Never create another approval just because the layout changed.

Selected rows use a filled background without a leading border. Keep a visible keyboard focus indicator.

## Component rules

- **Morning brief.** Address the user once. Place the sunrise above a short summary. Link a suggestion to the specific request. The presence of a suggestion alone never authorizes an action.
- **Composer.** Keep the draft editable after dictation. Show staged items before sending. While a reply streams, replace Send with Stop. Offer only supported tools under Add to chat.
- **Approval.** Show the action, affected people and change before Allow once. Keep Decline visible. Reveal the original request on demand. Use the same request identity in Chat and Tasks. Count only decisions the user can make now.
- **Activity.** Group by Needs input, Working, Ready for review and On hold. A decision allows execution. Show success only after a confirmed result. If a result is missing, check it without repeating the action. See [gateway support](gateway-support.md) for the evidence behind each state.
- **Avatar.** Fade the large portrait into new chats and onboarding. Use the small circular crop for the settings button. Keep its accessible name even when the portrait is hidden in a wireframe.
- **Setup.** Show the destination host before browser sign-in or QR confirmation. Identify the selected watch before sync. A phone browser grant cannot configure the current watch client.

## Type, color and motion

Use the reading family for brief titles and prose. Use the system family for controls, task rows and watch text. Reserve the code family for metadata, commands and arguments. The prototype uses CSS pixels. Map text to scalable native units and preserve Android's 12 sp floor and system scaling. Large replies should affect message text without changing navigation.

The phone uses midnight backgrounds and electric blue actions. The watch uses black with light blue actions. Pair every status color with a label. Keep focus visible. Use short transitions for feedback. Respect reduced motion. Preview buttons use a 44 CSS pixel target. Native implementations must follow their own platform sizing requirements.

## Verification

1. Run `python3 design/build_tokens.py --check` to verify aliases, selected contrast pairs and generated CSS.
2. With Chrome and Playwright Core available, run `node design/test-preview.cjs`. The tests open all linked wireframes, exercise layout changes and compare action colors with the guide.
3. Before native adoption, review light mode, pure black, dynamic color and system text scaling on physical devices. Recheck permissions against an authenticated gateway. The simulated controls do not establish live support.

## Appearance and adaptive layouts

Preview [light](preview/workspace.html?theme=light), [pure black](preview/workspace.html?theme=black), [dynamic light](preview/workspace.html?theme=light&seed=%23a53f25) and [dynamic dark](preview/workspace.html?seed=%23008978). System follows the browser's light preference. Use Dynamic color and choose a seed to simulate a wallpaper palette. The preview uses Google's Material Color Utilities locally. It cannot read the device wallpaper. Setup follows the phone palette. Wear OS keeps a dark background. Status roles stay independent of the seed.

The [Android phone theme](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/theme/HermesThemeComposable.kt) already uses system dynamic colors on Android 12 and later. The preview demonstrates role changes, not an exact reproduction of an OEM palette. Keep large replies and reduced motion independent of color choice.

The morning image belongs to the chat presentation. Choose Sunrise, Moonlight or No artwork through the avatar settings or the sample routine. Store a display choice separately from the gateway job. Do not use the title of a routine to recognize its output. Fall back to a normal message if the client cannot establish the origin. The demo has a fixed sample chat and resets these choices on reload.

### Platform boundaries

| Shared decision | Android and Wear OS | Apple proposal |
|---|---|---|
| Chat, Tasks, history and request identity | Use Compose window size classes and posture. Preserve state on fold and multi-window changes. | Use SwiftUI with available space, safe areas and native navigation. The right dock is an experiment for a wide layout. |
| Type and color roles | Scale text in sp and resolve Material dynamic roles when enabled. | Map text roles to Dynamic Type and colors to adaptive system colors. Preserve the Hermes accent. |
| Watch approval and handoff | Use round-screen margins and full-width labeled actions. Paired decisions share the row equally. | Use watchOS controls and account for the Digital Crown and rounded rectangular display. Test this separately. |

Keep one product specification. Split platform implementations when layout, typography, input, accessibility or system integration differs. The native [Android adaptive layout](../android/mobile/src/main/kotlin/com/hermes/mobile/ui/adaptive/AdaptiveLayout.kt) has its own breakpoints. The Apple clients remain proposals. See [Android adaptive guidance](https://developer.android.com/develop/adaptive-apps/guides/adaptive-dos-and-donts) and [Apple layout guidance](https://developer.apple.com/design/human-interface-guidelines/layout).

### Wear OS button sizing

[Google's button guidance](https://developer.android.com/design/ui/wear/guides/m2-5/components/buttons) recommends percentage margins, 48 dp minimum touch targets and fill colors for emphasis. The HTML demo uses 48 CSS pixels as a preview target and a centered column spanning 68% of the simulated round display. That width is our choice to fit the complete fixed stack. It is not a Google specification. The native app already places labeled buttons across the available list width. Test native dp sizes, clipping and font scaling on hardware.

### Rebuild dynamic color support

The offline browser bundle uses Material Color Utilities 0.4.0 under the [Apache license](preview/vendor/material.LICENSE). To rebuild it, install `@material/material-color-utilities@0.4.0` and `esbuild@0.28.2` in a temporary directory. Set NODE_PATH to that directory's node_modules. Run its esbuild binary with `design/material-source.mjs --bundle --minify --legal-comments=inline --outfile=design/preview/vendor/material.js` at the repository root.
