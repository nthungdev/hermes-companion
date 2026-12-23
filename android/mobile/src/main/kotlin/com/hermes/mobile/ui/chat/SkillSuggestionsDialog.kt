package com.hermes.mobile.ui.chat

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import com.hermes.mobile.ui.theme.HermesRoles
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.hermes.watch.protocol.GatewaySkill

/**
 * The gateway's skills by category. Picking one only writes a line into the draft, and the dialog
 * says so: the gateway gives no way to promise that Hermes uses it.
 */
@Composable
internal fun SkillSuggestionsDialog(
    state: ComposerSkillsState,
    roles: HermesRoles,
    reduceMotion: Boolean,
    onPick: (GatewaySkill) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    ChatListDialog(
        title = "Suggest a skill",
        description = "Adds a line to your message. Hermes decides whether to use the skill.",
        closeLabel = "Close skill suggestions",
        tag = "skill-suggestions",
        roles = roles,
        onDismiss = onDismiss,
    ) {
        when {
            state.phase == SkillsPhase.LOADING ->
                item { LoadingNote("Loading skills", "skills-loading", roles, reduceMotion) }
            state.phase == SkillsPhase.ERROR ->
                item { RetryNote("Couldn't load skills.", "skills-error", "skills-retry", roles, onRetry) }
            state.phase == SkillsPhase.DENIED ->
                item { PaddedNote("This sign-in isn't allowed to list skills.", roles, "skills-denied") }
            state.phase == SkillsPhase.UNAVAILABLE ->
                item { PaddedNote("This gateway doesn't list skills.", roles, "skills-unavailable") }
            state.skills.isEmpty() ->
                item { PaddedNote("The gateway listed no skills for this profile.", roles, "skills-empty") }
            else -> state.skills.groupBy { it.category }.forEach { (category, skills) ->
                item {
                    Text(
                        text = category,
                        style = roles.typography.metadata,
                        color = roles.secondary,
                        modifier = Modifier
                            .padding(
                                start = roles.spacing.xl,
                                end = roles.spacing.xl,
                                top = roles.spacing.md,
                                bottom = roles.spacing.xs,
                            )
                            .semantics { heading() },
                    )
                }
                items(skills) { SkillRow(it, roles, onPick) }
            }
        }
    }
}

@Composable
private fun SkillRow(skill: GatewaySkill, roles: HermesRoles, onPick: (GatewaySkill) -> Unit) {
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = roles.spacing.sm)
            .heightIn(min = roles.controls.target)
            .hermesFocusRing(focused, roles.focusRing, RoundedCornerShape(roles.radii.row))
            .clickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.Button,
                onClickLabel = "Add to message",
            ) { onPick(skill) }
            // With the padding outside the ring, names line up with the title and categories.
            .padding(horizontal = roles.spacing.lg, vertical = roles.spacing.md)
            .testTag("skill-row-${skill.name}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text = skill.name, style = roles.typography.body, color = roles.text)
    }
}
