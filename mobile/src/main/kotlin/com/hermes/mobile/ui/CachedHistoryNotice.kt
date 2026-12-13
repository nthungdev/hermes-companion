package com.hermes.mobile.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable

@Composable
internal fun CachedHistoryNotice(offline: Boolean = true) {
    Text(
        text = if (offline) "Offline, showing cached history" else "Showing cached history",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
