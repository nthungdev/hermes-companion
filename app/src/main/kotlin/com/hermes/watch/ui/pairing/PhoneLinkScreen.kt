package com.hermes.watch.ui.pairing

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.OutlinedButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.transformedHeight
import com.hermes.watch.ui.common.ScreenList
import com.hermes.watch.ui.common.rememberSurfaceTransformation
import com.hermes.watch.ui.common.roundSafeItem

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
                Text("Link phone")
            }
        }
        item(key = "instructions", contentType = "body") {
            Text(
                statusText,
                style = MaterialTheme.typography.bodySmall,
                color = if (openedOnPhone == true) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.roundSafeItem(this, spec).testTag(PhoneLinkTags.STATUS),
            )
        }
        item(key = "open_phone", contentType = "button") {
            Button(
                onClick = onOpenPhoneApp,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(PhoneLinkTags.OPEN_PHONE),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Share, contentDescription = null) },
                label = { Text("Open phone app") },
            )
        }
        item(key = "back", contentType = "outlined_button") {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.fillMaxWidth().transformedHeight(this, spec).testTag(PhoneLinkTags.BACK),
                transformation = rememberSurfaceTransformation(spec),
                icon = { Icon(Icons.Filled.Close, contentDescription = null) },
                label = { Text("Back") },
            )
        }
    }
}
