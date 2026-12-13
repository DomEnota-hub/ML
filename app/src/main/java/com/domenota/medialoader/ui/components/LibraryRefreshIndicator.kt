package com.domenota.medialoader.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The status of a background refresh must not alter row positions or scroll bounds. */
@Composable
internal fun LibraryRefreshIndicator(active: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(4.dp)) {
        if (active) LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp))
    }
}
