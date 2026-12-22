package com.hermes.watch.ui.pairing

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem
import com.hermes.watch.ui.common.widened
import com.hermes.watch.ui.theme.HermesTheme

object PhoneLinkTags {
    const val HEADER = "phone_link_header"
    const val OPEN_PHONE = "phone_link_open"
    const val STATUS = "phone_link_status"
    const val BACK = "phone_link_back"
}

@Composable
fun PhoneLinkScreen(
    openedOnPhone: Boolean?,
    onOpenPhoneApp: () -> Unit,
    onBack: () -> Unit,
) {
    val roles = HermesTheme.roles
    val buttonPadding = ButtonDefaults.ContentPadding.widened(roles.spacing.xs)
    val statusText = when (openedOnPhone) {
        true -> "Opened on phone"
        false -> "Open Hermes app on phone"
        null -> "Open Hermes on your phone and tap Sync to Watch."
    }
    ScreenList { spec ->
        item(key = "header", contentType = "header") {
            ListHeader(
                modifier = Modifier.testTag(PhoneLinkTags.HEADER),
                transformation = rememberSurfaceTransformation(spec),
            ) {
                Text("Link phone", style = roles.typography.label, color = roles.text)
            }
        }
        item(key = "instructions", contentType = "body") {
            Text(
                statusText,
                style = roles.typography.code,
                color = if (openedOnPhone == true) roles.status.readyForReview else roles.secondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.roundSafeItem(this, spec).testTag(PhoneLinkTags.STATUS),
            )
        }
        item(key = "open_phone", contentType = "button") {
            Button(
                onClick = onOpenPhoneApp,
                colors = ButtonDefaults.buttonColors(
                    containerColor = roles.action,
                    contentColor = roles.onAction,
                    iconColor = roles.onAction,
                ),
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(PhoneLinkTags.OPEN_PHONE),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                label = { Text("Open phone app", style = roles.typography.label) },
            )
        }
        item(key = "back", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onBack,
                contentPadding = buttonPadding,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = roles.controls.primary)
                    .transformedHeight(this, spec)
                    .testTag(PhoneLinkTags.BACK),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                label = { Text("Back", style = roles.typography.label) },
            )
        }
    }
}
