package com.hermes.mobile.ui.markdown

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.hermes.mobile.ui.theme.HermesFonts
import com.hermes.mobile.ui.theme.HermesTheme
import com.hermes.mobile.ui.theme.forChat
import com.hermes.mobile.ui.theme.hermesFocusRing
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownPadding
import com.mikepenz.markdown.model.markdownPadding
import com.mikepenz.markdown.model.rememberMarkdownState
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.ast.getTextInNode

@Composable
internal fun HermesMarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    reduceMotion: Boolean = false,
    onCopyCode: (String) -> Unit = {},
    onLinkBlocked: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val throttled = rememberThrottledMarkdown(
        text = markdown,
        streaming = streaming,
        intervalMs = if (reduceMotion) 0L else 120L,
    )
    val markdownState = rememberMarkdownState(
        content = throttled,
        retainState = true,
    )

    val latestOnLinkBlocked by rememberUpdatedState(onLinkBlocked)
    val safeUriHandler = remember(context) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (!SafeLinkValidator.openExternalUrl(context, uri)) {
                    latestOnLinkBlocked(uri)
                }
            }
        }
    }

    val textColor = LocalContentColor.current
    val colorScheme = MaterialTheme.colorScheme
    val colors = markdownColor(
        text = textColor,
        codeBackground = colorScheme.surfaceContainerLowest,
        inlineCodeBackground = colorScheme.surfaceContainerHighest,
        dividerColor = colorScheme.outlineVariant,
        tableBackground = colorScheme.surfaceContainerLow,
    )

    // Chat text size from Appearance scales every markdown style.
    val bodyStyle = MaterialTheme.typography.bodyMedium.forChat()
    val codeStyle = HermesTheme.code.forChat()
    val h1Style = MaterialTheme.typography.titleLarge.forChat()
    val h2Style = MaterialTheme.typography.titleMedium.forChat()
    val h3Style = MaterialTheme.typography.titleSmall.forChat()
    val h4Style = MaterialTheme.typography.bodyLarge.forChat()
    val h6Style = MaterialTheme.typography.bodySmall.forChat()
    val primaryColor = colorScheme.primary
    val typography = remember(bodyStyle, codeStyle, h1Style, h2Style, h3Style, h4Style, h6Style, primaryColor) {
        com.mikepenz.markdown.model.DefaultMarkdownTypography(
            h1 = h1Style.copy(fontWeight = FontWeight.SemiBold),
            h2 = h2Style.copy(fontWeight = FontWeight.SemiBold),
            h3 = h3Style.copy(fontWeight = FontWeight.SemiBold),
            h4 = h4Style.copy(fontWeight = FontWeight.SemiBold),
            h5 = bodyStyle.copy(fontWeight = FontWeight.SemiBold),
            h6 = h6Style.copy(fontWeight = FontWeight.SemiBold),
            text = bodyStyle,
            code = codeStyle,
            inlineCode = bodyStyle.copy(fontFamily = HermesFonts.Mono),
            quote = bodyStyle,
            paragraph = bodyStyle,
            ordered = bodyStyle,
            bullet = bodyStyle,
            list = bodyStyle,
            textLink = TextLinkStyles(
                style = SpanStyle(
                    color = primaryColor,
                    textDecoration = TextDecoration.Underline,
                ),
            ),
            table = h6Style,
        )
    }

    val padding: MarkdownPadding = markdownPadding(
        block = 4.dp,
        list = 2.dp,
        listItemTop = 2.dp,
        listItemBottom = 2.dp,
    )

    val latestOnCopyCode by rememberUpdatedState(onCopyCode)
    val components = remember {
        markdownComponents(
            codeFence = { model ->
                val (code, language) = extractFenceContent(model.content, model.node)
                CodeBlockCard(
                    code = code,
                    language = language,
                    onCopyCode = { latestOnCopyCode(it) },
                )
            },
            codeBlock = { model ->
                val code = extractIndentedCodeContent(model.content, model.node)
                CodeBlockCard(
                    code = code,
                    language = null,
                    onCopyCode = { latestOnCopyCode(it) },
                )
            },
        )
    }

    CompositionLocalProvider(LocalUriHandler provides safeUriHandler) {
        Markdown(
            markdownState = markdownState,
            colors = colors,
            typography = typography,
            padding = padding,
            components = components,
            modifier = modifier,
        )
    }
}

@Composable
private fun CodeBlockCard(
    code: String,
    language: String?,
    onCopyCode: (String) -> Unit,
) {
    val roles = HermesTheme.roles
    val copyInteraction = remember { MutableInteractionSource() }
    val copyFocused by copyInteraction.collectIsFocusedAsState()
    var copied by remember(code) { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500L)
            copied = false
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(roles.radii.small),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = language?.takeIf { it.isNotBlank() } ?: "code",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                IconButton(
                    onClick = {
                        onCopyCode(code)
                        copied = true
                    },
                    interactionSource = copyInteraction,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .hermesFocusRing(
                            focused = copyFocused,
                            color = roles.focusRing,
                            shape = RoundedCornerShape(roles.radii.small),
                        ),
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                        contentDescription = if (copied) "Code copied" else "Copy code",
                        modifier = Modifier.size(18.dp),
                        tint = if (copied) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Text(
                    text = code,
                    style = HermesTheme.code.forChat(),
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

@Composable
internal fun rememberThrottledMarkdown(
    text: String,
    streaming: Boolean,
    intervalMs: Long = 120L,
): String {
    if (!streaming) return text
    var rendered by remember { mutableStateOf(text) }
    val latestText by rememberUpdatedState(text)
    LaunchedEffect(Unit) {
        var lastEmitMs = SystemClock.uptimeMillis()
        snapshotFlow { latestText }
            .conflate()
            .collect { candidate ->
                if (candidate == rendered) return@collect
                if (candidate.isEmpty()) {
                    rendered = ""
                    lastEmitMs = SystemClock.uptimeMillis()
                } else {
                    val now = SystemClock.uptimeMillis()
                    val remaining = intervalMs - (now - lastEmitMs)
                    if (remaining > 0L) delay(remaining)
                    rendered = latestText
                    lastEmitMs = SystemClock.uptimeMillis()
                }
            }
    }
    return rendered
}

internal fun extractFenceContent(content: String, node: ASTNode): Pair<String, String?> {
    val language = node.findChildOfType(MarkdownTokenTypes.FENCE_LANG)
        ?.getTextInNode(content)
        ?.toString()
        ?.trim()
        ?.takeIf { it.isNotEmpty() }

    val children = node.children
    val firstEolIdx = children.indexOfFirst { it.type == MarkdownTokenTypes.EOL }
    val startOffset = when {
        firstEolIdx >= 0 && firstEolIdx + 1 < children.size -> children[firstEolIdx + 1].startOffset
        else -> return "" to language
    }
    val hasClosingFence = children.lastOrNull()?.type == MarkdownTokenTypes.CODE_FENCE_END
    val endIdx = if (hasClosingFence) children.size - 2 else children.size - 1
    if (endIdx < firstEolIdx + 1) return "" to language
    val endOffset = children[endIdx].endOffset.coerceAtLeast(startOffset).coerceAtMost(content.length)
    val raw = content.substring(startOffset, endOffset)
    return raw.trimEnd('\r', '\n') to language
}

internal fun extractIndentedCodeContent(content: String, node: ASTNode): String {
    val start = node.startOffset.coerceIn(0, content.length)
    val end = node.endOffset.coerceIn(start, content.length)
    return content.substring(start, end)
        .lines()
        .joinToString("\n") { line ->
            when {
                line.startsWith("    ") -> line.drop(4)
                line.startsWith("\t") -> line.drop(1)
                else -> line
            }
        }
        .trimEnd('\n')
}
