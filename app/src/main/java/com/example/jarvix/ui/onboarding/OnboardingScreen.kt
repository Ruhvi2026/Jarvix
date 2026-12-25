package com.example.jarvix.ui.onboarding

import android.Manifest
import android.app.role.RoleManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.jarvix.BuildConfig
import com.example.jarvix.accessibility.JarvixAccessibilityService
import com.example.jarvix.data.datastore.CallConfirmationMode
import com.example.jarvix.data.datastore.SearchEngine
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.service.WakeWordService
import kotlinx.coroutines.launch

/**
 * Alexa-style 6-step guided onboarding wizard:
 * 1. Welcome & Privacy
 * 2. Essential Runtime Permissions (Mic, Notifications, Contacts, Phone & SIM, SMS)
 * 3. Accessibility & Battery Optimization (Xiaomi HyperOS friendly - Power Edition only)
 * 4. Default Digital Assistant (ROLE_ASSISTANT)
 * 5. Wake Word, 3-sec Follow-Up, Brief Mode & Call Safety
 * 6. Quick First Win Test
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(
    dataStore: SystemMemoryDataStore,
    onFinished: (startTestCommand: String?) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    
    val visibleSteps = remember {
        if (BuildConfig.IS_POWER_EDITION) listOf(0, 1, 2, 3, 4, 5) else listOf(0, 1, 3, 4, 5)
    }
    var stepIndex by remember { mutableIntStateOf(0) }
    val totalSteps = visibleSteps.size
    val step = visibleSteps[stepIndex]

    val searchEngineKey by dataStore.defaultSearchEngineFlow.collectAsState(initial = SearchEngine.DUCKDUCKGO.key)
    val callModeKey by dataStore.callConfirmationModeFlow.collectAsState(initial = CallConfirmationMode.CONFIRM_BEFORE_CALL.key)
    val wakeEnabled by dataStore.wakeWordEnabledFlow.collectAsState(initial = false)
    val briefMode by dataStore.briefModeEnabledFlow.collectAsState(initial = false)
    val autoListen by dataStore.handsFreeAutoListenFlow.collectAsState(initial = true)

    fun hasPerm(p: String) =
        ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED

    var micOk by remember { mutableStateOf(hasPerm(Manifest.permission.RECORD_AUDIO)) }
    var notifOk by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) hasPerm(Manifest.permission.POST_NOTIFICATIONS) else true
        )
    }
    var contactsOk by remember { mutableStateOf(hasPerm(Manifest.permission.READ_CONTACTS)) }
    var phoneOk by remember {
        mutableStateOf(
            if (BuildConfig.IS_POWER_EDITION) {
                hasPerm(Manifest.permission.CALL_PHONE) && hasPerm(Manifest.permission.READ_PHONE_STATE)
            } else {
                hasPerm(Manifest.permission.READ_PHONE_STATE)
            }
        )
    }
    var smsOk by remember { mutableStateOf(hasPerm(Manifest.permission.SEND_SMS)) }
    var a11yOk by remember { mutableStateOf(JarvixAccessibilityService.instance != null) }
    var overlayOk by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var batteryIgnored by remember {
        mutableStateOf(
            context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        )
    }
    var roleHeld by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
            } else false
        )
    }

    fun refreshStates() {
        micOk = hasPerm(Manifest.permission.RECORD_AUDIO)
        notifOk = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) hasPerm(Manifest.permission.POST_NOTIFICATIONS) else true
        contactsOk = hasPerm(Manifest.permission.READ_CONTACTS)
        phoneOk = if (BuildConfig.IS_POWER_EDITION) {
            hasPerm(Manifest.permission.CALL_PHONE) && hasPerm(Manifest.permission.READ_PHONE_STATE)
        } else {
            hasPerm(Manifest.permission.READ_PHONE_STATE)
        }
        smsOk = hasPerm(Manifest.permission.SEND_SMS)
        a11yOk = JarvixAccessibilityService.instance != null
        overlayOk = Settings.canDrawOverlays(context)
        batteryIgnored = context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            roleHeld = context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refreshStates() }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshStates() }

    val roleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { refreshStates() }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Text(
                text = "JarviX Setup (${stepIndex + 1}/$totalSteps)",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { (stepIndex + 1).toFloat() / totalSteps },
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(modifier = Modifier.height(24.dp))

            when (step) {
                0 -> {
                    Icon(Icons.Rounded.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Welcome to JarviX", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Your hands-free Android AI assistant. JarviX keeps sensitive screen fields redacted, stores API keys encrypted with Android Keystore, and stays completely silent during active phone or VoIP calls.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                1 -> {
                    Text("Essential Permissions", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Grant access so JarviX can hear commands, look up contacts, and place calls or messages hands-free.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(16.dp))
                    OnboardingCheckRow("Microphone (Voice & Wake Word)", micOk)
                    OnboardingCheckRow("Notifications (Background Service)", notifOk)
                    OnboardingCheckRow("Contacts (Call & VoIP Lookup)", contactsOk)
                    OnboardingCheckRow(
                        if (BuildConfig.IS_POWER_EDITION) "Phone & SIM State (Direct Call & Call Guard)" else "Phone State (Call Guard)",
                        phoneOk
                    )
                    if (BuildConfig.IS_POWER_EDITION) {
                        OnboardingCheckRow("SMS (Optional — draft fallback)", smsOk)
                    }
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            val list = buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
                                add(Manifest.permission.READ_CONTACTS)
                                add(Manifest.permission.READ_PHONE_STATE)
                                if (BuildConfig.IS_POWER_EDITION) {
                                    add(Manifest.permission.CALL_PHONE)
                                    add(Manifest.permission.SEND_SMS)
                                }
                            }
                            permLauncher.launch(list.toTypedArray())
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Grant Recommended Permissions") }
                }
                2 -> {
                    Text("Automation & Background Health", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Enable Accessibility and Overlay so JarviX can navigate apps, show a 1-tap Stop pill, and highlight Guide targets. On Android 13–16 sideloaded APKs, if Accessibility shows 'Restricted setting', open App Info -> ⋮ -> Allow restricted settings first.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(16.dp))
                    OnboardingCheckRow("Accessibility Service", a11yOk)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            try { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Open Accessibility Settings") }
                    Spacer(modifier = Modifier.height(12.dp))
                    OnboardingCheckRow("Display Over Other Apps (Stop Pill & Guide)", overlayOk)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(
                                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:${context.packageName}")
                                    )
                                )
                            } catch (_: Exception) {
                                try { context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)) } catch (_: Exception) {}
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Allow Display Over Other Apps") }
                    Spacer(modifier = Modifier.height(16.dp))
                    OnboardingCheckRow("Battery Unrestricted", batteryIgnored)
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                        data = Uri.parse("package:${context.packageName}")
                                    }
                                )
                            } catch (_: Exception) {
                                try { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {}
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Allow Unrestricted Battery") }
                }
                3 -> {
                    Text("Default Digital Assistant", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Optional: set JarviX as your default assistant app so system assistant gestures launch JarviX.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(16.dp))
                    OnboardingCheckRow("Default Assistant Role", roleHeld)
                    Spacer(modifier = Modifier.height(12.dp))
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        Button(
                            onClick = {
                                val rm = context.getSystemService(RoleManager::class.java)
                                if (rm?.isRoleAvailable(RoleManager.ROLE_ASSISTANT) == true && !rm.isRoleHeld(RoleManager.ROLE_ASSISTANT)) {
                                    roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_ASSISTANT))
                                }
                            },
                            enabled = !roleHeld,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(if (roleHeld) "Already Set" else "Set as Default Assistant") }
                    }
                }
                4 -> {
                    Text("Voice, Wake Word & Call Safety", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(12.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("\"JarviX\" / \"Jarvis\" Wake Word", style = MaterialTheme.typography.labelLarge)
                            Text("Keep mic listening in background (auto-pauses on calls)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = wakeEnabled, onCheckedChange = { enabled ->
                            scope.launch { dataStore.setWakeWordEnabled(enabled) }
                            if (enabled && micOk) WakeWordService.start(context) else WakeWordService.stop(context)
                        })
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("3-Second Follow-Up Mode", style = MaterialTheme.typography.labelLarge)
                            Text("Stay awake 3s after a task for your next command", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = autoListen, onCheckedChange = { scope.launch { dataStore.setHandsFreeAutoListen(it) } })
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Brief Mode (Chime)", style = MaterialTheme.typography.labelLarge)
                            Text("Play a short chime instead of speaking confirmations for quick toggles", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Switch(checked = briefMode, onCheckedChange = { scope.launch { dataStore.setBriefModeEnabled(it) } })
                    }
                    Spacer(modifier = Modifier.height(14.dp))
                    Text("Call Confirmation Mode", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CallConfirmationMode.entries.forEach { mode ->
                            FilterChip(
                                selected = callModeKey == mode.key,
                                onClick = { scope.launch { dataStore.setCallConfirmationMode(mode.key) } },
                                label = { Text(mode.label) }
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Default In-App Search Engine", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        SearchEngine.entries.forEach { eng ->
                            FilterChip(
                                selected = searchEngineKey == eng.key,
                                onClick = { scope.launch { dataStore.setDefaultSearchEngine(eng.key) } },
                                label = { Text(eng.label) }
                            )
                        }
                    }
                }
                5 -> {
                    Icon(Icons.Rounded.Mic, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(48.dp))
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("You're All Set!", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onBackground)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Try your first hands-free command now. Say \"JarviX\" anytime, or tap below to test immediately.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = {
                            scope.launch {
                                dataStore.setOnboardingCompleted(true)
                                onFinished(if (BuildConfig.IS_POWER_EDITION) "take a screenshot" else "set a 1 minute timer")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (BuildConfig.IS_POWER_EDITION) "Test: \"Take a screenshot\"" else "Test: \"Set a 1 minute timer\"")
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                dataStore.setOnboardingCompleted(true)
                                onFinished("search Nehru birthday")
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("Test: \"Search Nehru birthday\"") }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = {
                if (stepIndex > 0) stepIndex -= 1
                else scope.launch {
                    dataStore.setOnboardingCompleted(true)
                    onFinished(null)
                }
            }) {
                Text(if (stepIndex > 0) "Back" else "Skip")
            }
            Button(onClick = {
                if (stepIndex < totalSteps - 1) stepIndex += 1
                else scope.launch {
                    dataStore.setOnboardingCompleted(true)
                    onFinished(null)
                }
            }) {
                Text(if (stepIndex < totalSteps - 1) "Next" else "Finish")
            }
        }
    }
}

@Composable
private fun OnboardingCheckRow(label: String, granted: Boolean) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            if (granted) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = "Granted", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
            } else {
                Text("Pending", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
            }
        }
    }
}
