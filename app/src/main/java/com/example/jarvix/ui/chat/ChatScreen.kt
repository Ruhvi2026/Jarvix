package com.example.jarvix.ui.chat

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.jarvix.BuildConfig
import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.di.createDefaultProviderManager
import com.example.jarvix.device.audio.AssistantEarconPlayer
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.location.LocationDetectResult
import com.example.jarvix.device.location.LocationPincodeHelper
import com.example.jarvix.device.stt.SttManager
import com.example.jarvix.device.tts.TtsManager
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.intent.ExitIntentGate
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.provider.AIProviderManager
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttResult
import com.example.jarvix.orchestrator.AIOrchestrator
import com.example.jarvix.orchestrator.ChatMessage
import com.example.jarvix.orchestrator.ChatRole
import com.example.jarvix.orchestrator.SpokenReplyMode
import com.example.jarvix.service.WakeWordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ChatScreen(
    chatId: String,
    orchestrator: AIOrchestrator = viewModel(),
    providerManager: AIProviderManager = remember { createDefaultProviderManager() },
    sttManager: SttManager? = null,
    memoryRepository: MemoryRepository? = null,
    ttsManager: TtsManager? = null,
    callStateMonitor: CallStateMonitor? = null,
    earconPlayer: AssistantEarconPlayer? = null,
    autoStartVoiceToken: Int = 0
) {
    val state by orchestrator.state.collectAsState()
    var inputText by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var showExecutionLogs by remember { mutableStateOf(false) }
    var followUpTimerJob by remember { mutableStateOf<Job?>(null) }
    var retriedServerDisconnect by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    var isForceOffline by remember { mutableStateOf(providerManager.isForceOffline()) }
    var selectedLocale by remember { mutableStateOf("Auto") }
    var lastHandledVoiceToken by remember { mutableIntStateOf(0) }
    var lastSpokenReplyId by remember { mutableLongStateOf(state.spokenReplyId) }

    val dataStore = memoryRepository?.systemMemoryDataStore
    val ttsEnabled by dataStore?.ttsEnabledFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val handsFreeAutoListen by dataStore?.handsFreeAutoListenFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val briefModeEnabled by dataStore?.briefModeEnabledFlow?.collectAsState(initial = false) ?: remember { mutableStateOf(false) }
    val callActive = callStateMonitor?.isCallActiveFlow?.collectAsState()?.value ?: false

    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val effectiveSttManager = remember(sttManager, providerManager) {
        sttManager ?: SttManager(providers = providerManager.getSttProviders())
    }

    val sttCallback = remember(orchestrator, coroutineScope, ttsManager, effectiveSttManager, context) {
        object : SttCallback {
            override fun onPartialResult(partialText: String) {
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    followUpTimerJob?.cancel()
                    inputText = partialText
                    voiceStatus = "Listening: $partialText"
                    val isTaskActive = orchestrator.state.value.currentState in setOf(
                        ExecutionState.PLANNING,
                        ExecutionState.UNDERSTANDING,
                        ExecutionState.WAITING_APPROVAL,
                        ExecutionState.HARD_PAUSED,
                        ExecutionState.HANDOVER_USER,
                        ExecutionState.RUNNING,
                        ExecutionState.VERIFYING,
                        ExecutionState.RECOVERING
                    )
                    if ((isSpeaking || isTaskActive) && ExitIntentGate.isExitCommand(partialText)) {
                        ttsManager?.stop()
                        isSpeaking = false
                        isListening = false
                        voiceStatus = null
                        effectiveSttManager.cancelListeningAsync()
                        orchestrator.submitTask(partialText)
                        inputText = ""
                        WakeWordService.resumeAfterActiveSession(context)
                    }
                }
            }

            override fun onFinalResult(result: SttResult) {
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    followUpTimerJob?.cancel()
                    val wasListening = isListening
                    isListening = false
                    voiceStatus = null
                    if (callStateMonitor?.isCallActive() == true) {
                        WakeWordService.resumeAfterActiveSession(context)
                        return@launch
                    }
                    if (!wasListening && result.text.isBlank()) {
                        WakeWordService.resumeAfterActiveSession(context)
                        return@launch
                    }
                    if (result.text.isNotBlank()) {
                        if (isSpeaking && ExitIntentGate.isExitCommand(result.text)) {
                            ttsManager?.stop()
                            isSpeaking = false
                        }
                        inputText = result.text
                        orchestrator.submitTask(result.text)
                        inputText = ""
                    } else {
                        voiceStatus = "No speech detected."
                        WakeWordService.resumeAfterActiveSession(context)
                    }
                }
            }

            override fun onError(error: SttError) {
                val callbackRef = this
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    followUpTimerJob?.cancel()
                    isListening = false
                    // Auto-retry once on Android ERROR_SERVER_DISCONNECTED (11)
                    if (error.code == 11 && !retriedServerDisconnect && callStateMonitor?.isCallActive() != true) {
                        retriedServerDisconnect = true
                        voiceStatus = "Speech server disconnected; retrying..."
                        delay(450L)
                        isListening = true
                        val targetLocale = if (selectedLocale == "Auto") "" else selectedLocale
                        effectiveSttManager.startListening(targetLocale, callbackRef)
                        return@launch
                    }
                    retriedServerDisconnect = false
                    voiceStatus = "Voice error (${error.code}): ${error.message}"
                    WakeWordService.resumeAfterActiveSession(context)
                }
            }
        }
    }

    fun startSttListening(isFollowUp3s: Boolean = false) {
        if (callStateMonitor?.isCallActive() == true) {
            voiceStatus = "Silent during active call."
            return
        }
        followUpTimerJob?.cancel()
        WakeWordService.pauseForActiveSession(context)
        isListening = true
        val activeName = providerManager.getActiveSttProvider()?.getProviderName() ?: "STT"
        voiceStatus = if (isFollowUp3s) {
            "Follow-up listening (3s window)..."
        } else {
            "Listening ($selectedLocale via $activeName)..."
        }
        coroutineScope.launch {
            effectiveSttManager.setForceOffline(providerManager.isForceOffline())
            providerManager.getActiveSttProvider()?.getProviderId()?.let {
                effectiveSttManager.setPreferredProviderId(it)
            }
            val targetLocale = if (selectedLocale == "Auto") "" else selectedLocale
            effectiveSttManager.startListening(targetLocale, sttCallback)
        }
        if (isFollowUp3s) {
            followUpTimerJob = coroutineScope.launch {
                delay(3000L)
                if (isListening && inputText.isBlank()) {
                    isListening = false
                    voiceStatus = null
                    effectiveSttManager.cancelListeningAsync()
                    earconPlayer?.playFollowUpEndChime()
                    WakeWordService.resumeAfterActiveSession(context)
                }
            }
        }
    }

    LaunchedEffect(callActive) {
        if (callActive) {
            followUpTimerJob?.cancel()
            ttsManager?.stop()
            isSpeaking = false
            if (isListening) {
                isListening = false
                effectiveSttManager.cancelListeningAsync()
            }
            voiceStatus = "Mic & voice replies paused during call."
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (isGranted) {
            startSttListening()
        } else {
            voiceStatus = "Microphone permission denied. Use text input."
        }
    }

    LaunchedEffect(autoStartVoiceToken) {
        if (autoStartVoiceToken > 0 && autoStartVoiceToken != lastHandledVoiceToken) {
            lastHandledVoiceToken = autoStartVoiceToken
            val hasPermission = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasPermission) {
                startSttListening()
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    LaunchedEffect(state.spokenReplyId, ttsEnabled, handsFreeAutoListen, briefModeEnabled, selectedLocale) {
        val reply = state.latestSpokenReply
        val mode = state.spokenReplyMode
        if (state.spokenReplyId <= lastSpokenReplyId || reply.isNullOrBlank()) return@LaunchedEffect
        lastSpokenReplyId = state.spokenReplyId

        if (callStateMonitor?.isCallActive() == true) return@LaunchedEffect

        val hasMic = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        fun afterReply() {
            if (!hasMic || isListening || callStateMonitor?.isCallActive() == true) return
            when (mode) {
                SpokenReplyMode.CONFIRMATION_LISTEN -> startSttListening(isFollowUp3s = false)
                SpokenReplyMode.FOLLOW_UP_3S -> if (handsFreeAutoListen) startSttListening(isFollowUp3s = true)
                SpokenReplyMode.NONE -> WakeWordService.resumeAfterActiveSession(context)
            }
        }

        if (briefModeEnabled && state.isInstantActionReply) {
            earconPlayer?.playBriefDoneChime()
            afterReply()
            return@LaunchedEffect
        }

        if (ttsEnabled && ttsManager != null) {
            isSpeaking = true
            ttsManager.speak(
                text = reply,
                localeTag = if (selectedLocale == "Auto") "" else selectedLocale,
                onDone = {
                    coroutineScope.launch(Dispatchers.Main.immediate) {
                        isSpeaking = false
                        afterReply()
                    }
                }
            )
        } else {
            afterReply()
        }
    }

    DisposableEffect(effectiveSttManager, ttsManager) {
        onDispose {
            ttsManager?.stop()
            // Safe: runs on SttManager's own scope instead of the disposed composition scope
            effectiveSttManager.cancelListeningAsync()
        }
    }

    fun toggleVoiceInput() {
        // Instant barge-in: tapping Mic while JarviX is speaking stops TTS and immediately listens!
        if (isSpeaking && ttsManager != null) {
            ttsManager.stop()
            isSpeaking = false
        }
        if (isListening) {
            isListening = false
            followUpTimerJob?.cancel()
            voiceStatus = "Processing voice..."
            coroutineScope.launch {
                effectiveSttManager.stopListening()
            }
        } else {
            val hasPermission = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED

            if (hasPermission) {
                retriedServerDisconnect = false
                startSttListening()
            } else {
                permissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val locationPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { map ->
        if (map.values.any { it }) {
            coroutineScope.launch {
                when (val res = LocationPincodeHelper.detectCurrentLocation(context)) {
                    is LocationDetectResult.Success -> orchestrator.applyDetectedGpsLocation(
                        res.location.city, res.location.pincode, res.location.addressLine
                    )
                    else -> Unit
                }
            }
        }
    }

    val localeOptions = remember { listOf("Auto", "en-IN", "en-US", "bn-IN", "bn-BD", "hi-IN") }
    val chatListState = rememberLazyListState()
    LaunchedEffect(state.chatMessages.size, state.streamingResponse.length, showExecutionLogs) {
        val total = chatListState.layoutInfo.totalItemsCount
        if (total > 0) chatListState.animateScrollToItem(total - 1)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = chatListState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Offline Mode / Hybrid AI Status Banner & Force Offline Toggle Chip (Debug only)
                if (BuildConfig.DEBUG) {
                    item(key = "top_ai_status_banner") {
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 4.dp),
                            shape = RoundedCornerShape(16.dp),
                            color = if (isForceOffline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = if (isForceOffline) Icons.Rounded.CloudOff else Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        tint = if (isForceOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column {
                                        Text(
                                            text = if (isForceOffline) "Offline Mode Active" else "Hybrid AI Mode: Online",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isForceOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                        Text(
                                            text = if (isForceOffline) "Routing: Local LLM & Native/Local STT" else "Cloud Gateway + Local Fallback",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = if (isForceOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
                                        )
                                    }
                                }

                                FilterChip(
                                    selected = isForceOffline,
                                    onClick = {
                                        val nextState = !isForceOffline
                                        providerManager.setForceOffline(nextState)
                                        effectiveSttManager.setForceOffline(nextState)
                                        isForceOffline = nextState
                                    },
                                    label = { Text(if (isForceOffline) "Offline" else "Force Offline") },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Rounded.CloudOff,
                                            contentDescription = "Toggle Force Offline Mode",
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                )
                            }
                        }
                    }
                }

                // Voice Language Selector
                item(key = "voice_language_selector") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(bottom = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Voice:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        localeOptions.forEach { loc ->
                            FilterChip(
                                selected = selectedLocale == loc,
                                onClick = { selectedLocale = loc },
                                label = { Text(loc, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                        if (isSpeaking && ttsManager != null) {
                            AssistChip(
                                onClick = {
                                    ttsManager.stop()
                                    isSpeaking = false
                                },
                                label = { Text("Mute", style = MaterialTheme.typography.labelSmall) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                                        contentDescription = "Stop speaking",
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            )
                        }
                    }
                }

                // Header Row: Session label + Logs toggle + Clear Chat
                item(key = "session_header_row") {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = "Session: $chatId",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick = { showExecutionLogs = !showExecutionLogs }) {
                                Text(if (showExecutionLogs) "Hide Logs" else "Logs (${state.logMessages.size})", style = MaterialTheme.typography.labelSmall)
                                Icon(
                                    imageVector = if (showExecutionLogs) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                    contentDescription = "Toggle Execution Logs",
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                            IconButton(onClick = { orchestrator.clearChatHistory() }) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteSweep,
                                    contentDescription = "Clear Chat History",
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                }

                // Orchestrator Status Card
                item(key = "orchestrator_status_card") {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                    ) {
                        Column(modifier = Modifier.padding(14.dp)) {
                            Text("Orchestrator State: ${state.currentState.name}", style = MaterialTheme.typography.bodyLarge)
                            Text("Active Adapter: ${state.activeAdapterName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            if (BuildConfig.IS_POWER_EDITION) {
                                Spacer(modifier = Modifier.height(6.dp))
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text("Agent Mode:", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    AgentOperationMode.entries.forEach { mode ->
                                        FilterChip(
                                            selected = state.operationMode == mode,
                                            onClick = {
                                                orchestrator.setOperationMode(mode)
                                                coroutineScope.launch { dataStore?.setAgentOperationMode(mode.key) }
                                            },
                                            label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                                        )
                                    }
                                }
                            }
                            if (state.currentTask.isNotEmpty()) {
                                Text("Current Task: ${state.currentTask}", style = MaterialTheme.typography.bodyMedium)
                            }
                            voiceStatus?.let { status ->
                                Spacer(modifier = Modifier.height(4.dp))
                                Text("Voice Status: $status", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            if (isSpeaking && ttsManager != null) {
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        ttsManager.stop()
                                        isSpeaking = false
                                        WakeWordService.resumeAfterActiveSession(context)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.VolumeOff,
                                        contentDescription = "Stop speaking",
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Stop Speaking")
                                }
                            }
                        }
                    }
                }

                // Approval / Handover / Guardrail Pause Banner
                if (state.currentState in setOf(
                        ExecutionState.WAITING_APPROVAL,
                        ExecutionState.HARD_PAUSED,
                        ExecutionState.HANDOVER_USER
                    )
                ) {
                    item(key = "approval_banner_card") {
                        val isExistingCart = state.pauseReason == AgentPauseReason.EXISTING_CART_DECISION
                        val isLoginChoice = state.pauseReason == AgentPauseReason.LOGIN_CHOICE
                        val isLoginRequired = state.pauseReason == AgentPauseReason.LOGIN_REQUIRED_BLOCKED

                        val bannerTitle = when (state.currentState) {
                            ExecutionState.HARD_PAUSED -> when (state.pauseReason) {
                                AgentPauseReason.BANKING_BLOCKED -> "Protected Screen — Paused"
                                AgentPauseReason.PAYMENT_CONFIRM -> "Payment Blocked"
                                AgentPauseReason.NETWORK_LOST -> "Network Disconnected"
                                AgentPauseReason.FLAG_SECURE_BLOCKED -> "Protected Window (FLAG_SECURE)"
                                AgentPauseReason.LOGIN_REQUIRED_BLOCKED -> "Login Required"
                                else -> "Agent Paused"
                            }
                            ExecutionState.HANDOVER_USER -> when (state.pauseReason) {
                                AgentPauseReason.EXISTING_CART_DECISION -> "Existing Cart Found"
                                AgentPauseReason.LOGIN_CHOICE -> "Login Optional / Required"
                                else -> "Manual Action Required"
                            }
                            else -> "Approval Required"
                        }
                        val primaryText = when {
                            isExistingCart -> "Clear Old Cart"
                            isLoginChoice || isLoginRequired -> "I Logged In"
                            state.currentState == ExecutionState.HANDOVER_USER -> "Continue"
                            state.currentState == ExecutionState.HARD_PAUSED -> if (state.pauseReason == AgentPauseReason.NETWORK_LOST) "Retry" else "Resume"
                            else -> if (state.operationMode == AgentOperationMode.GUIDE) "Done, Next" else "Approve"
                        }
                        val secondaryText = when {
                            isExistingCart -> "Keep Existing"
                            isLoginChoice -> "Without Login"
                            state.currentState == ExecutionState.WAITING_APPROVAL -> "Reject"
                            else -> "Stop"
                        }

                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp)
                                .semantics { liveRegion = LiveRegionMode.Assertive },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        imageVector = Icons.Rounded.Warning,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = bannerTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = state.pendingApprovalDescription ?: "Confirm this device action?",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { orchestrator.approvePendingTask() }) {
                                        Text(primaryText)
                                    }
                                    if (isExistingCart || isLoginChoice) {
                                        OutlinedButton(onClick = { orchestrator.selectSecondaryPauseOption() }) {
                                            Text(secondaryText)
                                        }
                                    } else {
                                        if (state.comparisonProgressText != null || isLoginRequired) {
                                            OutlinedButton(onClick = { orchestrator.skipCurrentComparisonCell() }) {
                                                Text("Skip App")
                                            }
                                        }
                                        OutlinedButton(onClick = { orchestrator.rejectPendingTask() }) {
                                            Text(secondaryText)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Live Comparison Sub-Agent Progress Pill
                state.comparisonProgressText?.let { progressLabel ->
                    item(key = "comparison_progress_pill") {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "Comparing: $progressLabel",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { orchestrator.skipCurrentComparisonCell() }) {
                                    Text("Skip", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }

                // Quick Clarification Chips Bar (Saved Home/Office + Detect GPS + Search Now)
                if (state.awaitingComparisonClarification) {
                    item(key = "clarification_chips_bar") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(bottom = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            state.savedAddresses.forEach { addr ->
                                AssistChip(
                                    onClick = { orchestrator.selectClarificationAddress(addr) },
                                    label = { Text("Use ${addr.label} (${addr.pincode.ifBlank { addr.city }})") }
                                )
                            }
                            AssistChip(
                                onClick = {
                                    if (LocationPincodeHelper.hasLocationPermission(context)) {
                                        coroutineScope.launch {
                                            when (val res = LocationPincodeHelper.detectCurrentLocation(context)) {
                                                is LocationDetectResult.Success -> orchestrator.applyDetectedGpsLocation(
                                                    res.location.city, res.location.pincode, res.location.addressLine
                                                )
                                                else -> Unit
                                            }
                                        }
                                    } else {
                                        val perms = if (BuildConfig.IS_POWER_EDITION) {
                                            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                                        } else {
                                            arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
                                        }
                                        locationPermLauncher.launch(perms)
                                    }
                                },
                                label = { Text("Detect GPS") }
                            )
                            AssistChip(
                                onClick = { orchestrator.skipClarificationAndRun() },
                                label = { Text("Search Now") }
                            )
                        }
                    }
                }

                // Step Progress Pill for multi-step workflows
                if (state.totalSteps > 1) {
                    item(key = "step_progress_pill") {
                        val stepProgress by animateFloatAsState(
                            targetValue = (state.currentStepIndex.toFloat() / state.totalSteps.coerceAtLeast(1)).coerceIn(0f, 1f),
                            label = "stepProgress"
                        )
                        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
                            Text(
                                text = "Workflow Step ${state.currentStepIndex}/${state.totalSteps}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { stepProgress },
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                }
                if (state.chatMessages.isEmpty() && state.streamingResponse.isEmpty() && !showExecutionLogs) {
                    item(key = "empty_chat") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Say \"Hey Jarvis\" or type a command to start chatting.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                items(
                    items = state.chatMessages,
                    key = { it.id }
                ) { msg ->
                    ChatBubbleRow(msg)
                }
                if (state.streamingResponse.isNotEmpty()) {
                    item(key = "streaming_response") {
                        ChatBubbleRow(
                            ChatMessage(
                                id = "streaming",
                                role = ChatRole.ASSISTANT,
                                text = state.streamingResponse
                            )
                        )
                    }
                }
                state.latestComparisonReport?.let { report ->
                    item(key = "comparison_report_card") {
                        ComparisonReportCard(
                            report = report,
                            onWatchPrice = {
                                val minPrice = report.itemComparisonRows
                                    .mapNotNull { it.priceInr }
                                    .minOrNull()
                                orchestrator.watchComparisonPrice(
                                    context = context,
                                    goal = report.goal,
                                    lastBestPriceInr = minPrice
                                )
                            },
                            onAddWinnerToCart = { platform, items ->
                                orchestrator.addComparisonWinnerToCart(platform, items)
                            }
                        )
                    }
                }
                if (showExecutionLogs && state.logMessages.isNotEmpty()) {
                    item(key = "execution_logs_card") {
                        Card(
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                        ) {
                            Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "Execution Trace",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                state.logMessages.forEach { logLine ->
                                    Text(
                                        text = logLine,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // Input Area
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = { toggleVoiceInput() }) {
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                    contentDescription = "Toggle Voice Input",
                    tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                )
            }

            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 8.dp),
                placeholder = { Text(if (isListening) "Listening..." else "Enter command or question...") },
                enabled = !isListening,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (inputText.isNotBlank()) {
                            orchestrator.submitTask(inputText)
                            inputText = ""
                        }
                    }
                )
            )

            val isActiveExecution = state.currentState in listOf(
                ExecutionState.PLANNING,
                ExecutionState.UNDERSTANDING,
                ExecutionState.WAITING_APPROVAL,
                ExecutionState.HARD_PAUSED,
                ExecutionState.HANDOVER_USER,
                ExecutionState.RUNNING,
                ExecutionState.VERIFYING,
                ExecutionState.RECOVERING
            )

            if (isActiveExecution) {
                IconButton(
                    onClick = { orchestrator.cancelTask() },
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.error)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Stop,
                        contentDescription = "Cancel Task"
                    )
                }
            } else {
                IconButton(
                    onClick = {
                        if (inputText.isNotBlank()) {
                            orchestrator.submitTask(inputText)
                            inputText = ""
                        }
                    },
                    colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Send,
                        contentDescription = "Send"
                    )
                }
            }
        }
    }
}
