package com.hermes.mobile.ui.chat

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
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
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier
                .padding(roles.spacing.lg)
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("skill-suggestions"),
            shape = RoundedCornerShape(roles.radii.sheet),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(modifier = Modifier.padding(vertical = roles.spacing.md)) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = roles.spacing.xl, end = roles.spacing.sm),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "Suggest a skill",
                        style = roles.typography.title,
                        color = roles.text,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { heading() },
                    )
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .sizeIn(minWidth = roles.controls.target, minHeight = roles.controls.target)
                            .testTag("skill-suggestions-close"),
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "Close skill suggestions", tint = roles.secondary)
                    }
                }
                // Everything under the title scrolls, so large text on a short screen hides nothing.
                LazyColumn(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .fillMaxWidth()
                        .testTag("skill-suggestions-list"),
                ) {
                    item {
                        Text(
                            text = "Adds a line to your message. Hermes decides whether to use the skill.",
                            style = roles.typography.label.copy(fontWeight = FontWeight.Normal),
                            color = roles.secondary,
                            modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.xs),
                        )
                    }
                    when {
                        state.phase == SkillsPhase.LOADING -> item { LoadingNote(roles, reduceMotion) }
                        state.phase == SkillsPhase.ERROR -> item {
                            Column(
                                modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.sm),
                                verticalArrangement = Arrangement.spacedBy(roles.spacing.sm),
                            ) {
                                Note("Couldn't load skills.", roles, "skills-error")
                                OutlinedButton(
                                    onClick = onRetry,
                                    modifier = Modifier
                                        .heightIn(min = roles.controls.target)
                                        .testTag("skills-retry"),
                                ) {
                                    Text("Try again", style = roles.typography.label, color = roles.text)
                                }
                            }
                        }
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

@Composable
private fun LoadingNote(roles: HermesRoles, reduceMotion: Boolean) {
    Row(
        modifier = Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(roles.spacing.md),
    ) {
        if (!reduceMotion) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = roles.focusRing)
        }
        Note("Loading skills", roles, "skills-loading")
    }
}

@Composable
private fun PaddedNote(text: String, roles: HermesRoles, tag: String) =
    Note(text, roles, tag, Modifier.padding(horizontal = roles.spacing.xl, vertical = roles.spacing.md))

@Composable
private fun Note(text: String, roles: HermesRoles, tag: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = roles.typography.body,
        color = roles.text,
        modifier = modifier
            .semantics { liveRegion = LiveRegionMode.Polite }
            .testTag(tag),
    )
}
