package com.example.jarvix.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.jarvix.BuildConfig
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.edition.NoOpEditionCapabilities

@Composable
fun DashboardScreen(
    editionCapabilities: EditionCapabilities = NoOpEditionCapabilities,
    accessibilityConnected: Boolean = editionCapabilities.isAccessibilityConnected(),
    shizukuReady: Boolean = editionCapabilities.isShizukuGranted(),
    onNavigateToChat: () -> Unit,
    onNavigateToSettings: () -> Unit = {}
) {
    var liveAccessibility by remember { mutableStateOf(accessibilityConnected) }
    var liveShizuku by remember { mutableStateOf(shizukuReady) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        liveAccessibility = editionCapabilities.isAccessibilityConnected()
        liveShizuku = editionCapabilities.isShizukuGranted()
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Box(
            modifier = Modifier
                .size(120.dp)
                .clip(RoundedCornerShape(32.dp))
                .background(MaterialTheme.colorScheme.primaryContainer),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.Home,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(64.dp)
            )
        }
        Spacer(modifier = Modifier.height(32.dp))
        Text(
            text = "System Online",
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.primary,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Welcome to Jarvis Core (v${BuildConfig.VERSION_NAME})",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(16.dp))
        if (BuildConfig.IS_POWER_EDITION) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AssistChip(
                    onClick = onNavigateToSettings,
                    label = { Text(if (liveAccessibility) "Accessibility: Ready" else "Accessibility: Off") }
                )
                AssistChip(
                    onClick = onNavigateToSettings,
                    label = { Text(if (liveShizuku) "Shizuku: Ready" else "Shizuku: Off") }
                )
            }
            Spacer(modifier = Modifier.height(32.dp))
        } else {
            Spacer(modifier = Modifier.height(16.dp))
        }
        Button(
            onClick = onNavigateToChat,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text("Initialize Chat Sequence")
        }
    }
}
