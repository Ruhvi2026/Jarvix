package com.example.jarvix.ui.overlay

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.jarvix.JarvixApplication
import com.example.jarvix.MainActivity
import com.example.jarvix.di.JarvixContainer
import com.example.jarvix.domain.intent.ExitIntentGate
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttResult
import com.example.jarvix.orchestrator.AIOrchestrator
import com.example.jarvix.orchestrator.ChatRole
import com.example.jarvix.service.JarvixTileService
import com.example.jarvix.service.WakeWordService
import com.example.jarvix.ui.theme.JarvixTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Compact translucent ModalBottomSheet assistant overlay triggered via:
 * - System Assistant (`android.intent.action.ASSIST`)
 * - Text selection ("Ask JarviX" via `Intent.ACTION_PROCESS_TEXT`)
 * - Background wake-word notifications carrying `EXTRA_INITIAL_COMMAND` / `EXTRA_START_VOICE`
 */
class AssistantOverlayActivity : ComponentActivity() {

    private val overlayTriggerState = mutableStateOf<OverlayLaunchRequest?>(null)

    private fun parseLaunchIntent(intent: Intent?) {
        if (intent == null) {
            overlayTriggerState.value = OverlayLaunchRequest(autoStartVoice = true)
            return
        }
        val processText = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
        if (!processText.isNullOrEmpty()) {
            intent.removeExtra(Intent.EXTRA_PROCESS_TEXT)
            overlayTriggerState.value = OverlayLaunchRequest(initialPrompt = processText)
            return
        }
        val initialCommand = intent.getStringExtra(JarvixTileService.EXTRA_INITIAL_COMMAND)?.trim()
        if (!initialCommand.isNullOrEmpty()) {
            intent.removeExtra(JarvixTileService.EXTRA_INITIAL_COMMAND)
            overlayTriggerState.value = OverlayLaunchRequest(initialPrompt = initialCommand)
            return
        }
        val startVoice = intent.getBooleanExtra(JarvixTileService.EXTRA_START_VOICE, false) ||
            intent.action == Intent.ACTION_ASSIST
        intent.removeExtra(JarvixTileService.EXTRA_START_VOICE)
        overlayTriggerState.value = OverlayLaunchRequest(autoStartVoice = startVoice)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseLaunchIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        parseLaunchIntent(intent)

        val sharedContainer = (application as? JarvixApplication)?.container
        val container = sharedContainer ?: JarvixContainer(applicationContext).also { it.ensureStarted() }
        val ownsContainer = sharedContainer == null

        setContent {
            JarvixTheme(darkTheme = true, dynamicColor = false) {
                val orchestrator: AIOrchestrator = viewModel()
                LaunchedEffect(container) {
                    container.attachToOrchestrator(orchestrator)
                }
                DisposableEffect(container, ownsContainer) {
                    onDispose {
                        container.ttsManager.stop()
                        if (ownsContainer) container.release()
                    }
                }
                val request by overlayTriggerState
                AssistantOverlaySheet(
                    orchestrator = orchestrator,
                    container = container,
                    request = request,
                    onDismiss = { finish() },
                    onOpenFullChat = {
                        val mainIntent = Intent(this, MainActivity::class.java).apply {
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                        }
                        startActivity(mainIntent)
                        finish()
                    }
                )
            }
        }
    }
}

data class OverlayLaunchRequest(
    val initialPrompt: String? = null,
    val autoStartVoice: Boolean = false,
    val requestId: Long = System.nanoTime()
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AssistantOverlaySheet(
    orchestrator: AIOrchestrator,
    container: JarvixContainer,
    request: OverlayLaunchRequest?,
    onDismiss: () -> Unit,
    onOpenFullChat: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by orchestrator.state.collectAsState()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var inputText by remember { mutableStateOf("") }
    var lastSubmittedQuery by remember { mutableStateOf("") }
    var isListening by remember { mutableStateOf(false) }
    var isSpeaking by remember { mutableStateOf(false) }
    var voiceStatus by remember { mutableStateOf<String?>(null) }
    var lastHandledRequestId by remember { mutableLongStateOf(0L) }
    var lastSpokenReplyId by remember { mutableLongStateOf(state.spokenReplyId) }

    val ttsEnabled by container.memoryRepository.systemMemoryDataStore.ttsEnabledFlow.collectAsState(initial = true)
    val briefMode by container.memoryRepository.systemMemoryDataStore.briefModeEnabledFlow.collectAsState(initial = false)
    val callActive = container.callStateMonitor.isCallActiveFlow.collectAsState().value

    val sttCallback = remember(orchestrator, container, scope, context) {
        object : SttCallback {
            override fun onPartialResult(partialText: String) {
                scope.launch(Dispatchers.Main.immediate) {
                    inputText = partialText
                    voiceStatus = "Listening: $partialText"
                    if (isSpeaking && ExitIntentGate.isExitCommand(partialText)) {
                        container.ttsManager.stop()
                        isSpeaking = false
                        isListening = false
                        voiceStatus = null
                        container.sttManager.cancelListeningAsync()
                        orchestrator.submitTask(partialText)
                        inputText = ""
                        WakeWordService.resumeAfterActiveSession(context)
                    }
                }
            }

            override fun onFinalResult(result: SttResult) {
                scope.launch(Dispatchers.Main.immediate) {
                    isListening = false
                    voiceStatus = null
                    if (container.callStateMonitor.isCallActive()) {
                        WakeWordService.resumeAfterActiveSession(context)
                        return@launch
                    }
                    if (result.text.isNotBlank()) {
                        if (isSpeaking && ExitIntentGate.isExitCommand(result.text)) {
                            container.ttsManager.stop()
                            isSpeaking = false
                        }
                        lastSubmittedQuery = result.text
                        orchestrator.submitTask(result.text)
                        inputText = ""
                    } else {
                        voiceStatus = "No speech detected."
                        WakeWordService.resumeAfterActiveSession(context)
                    }
                }
            }

            override fun onError(error: SttError) {
                scope.launch(Dispatchers.Main.immediate) {
                    isListening = false
                    voiceStatus = "Voice error (${error.code}): ${error.message}"
                    WakeWordService.resumeAfterActiveSession(context)
                }
            }
        }
    }

    fun startVoiceCapture() {
        if (container.callStateMonitor.isCallActive()) {
            voiceStatus = "Silent during active call."
            return
        }
        if (isSpeaking) {
            container.ttsManager.stop()
            isSpeaking = false
        }
        WakeWordService.pauseForActiveSession(context)
        isListening = true
        voiceStatus = "Listening..."
        scope.launch {
            container.sttManager.setForceOffline(container.providerManager.isForceOffline())
            container.providerManager.getActiveSttProvider()?.getProviderId()?.let {
                container.sttManager.setPreferredProviderId(it)
            }
            container.sttManager.startListening("en-IN", sttCallback)
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) startVoiceCapture() else voiceStatus = "Microphone permission required for voice input."
    }

    LaunchedEffect(request?.requestId) {
        if (request == null || request.requestId == lastHandledRequestId) return@LaunchedEffect
        lastHandledRequestId = request.requestId

        val prompt = request.initialPrompt?.trim()
        if (!prompt.isNullOrEmpty()) {
            lastSubmittedQuery = prompt
            orchestrator.submitTask(prompt)
        } else if (request.autoStartVoice) {
            val hasMic = ContextCompat.checkSelfPermission(
                context, Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
            if (hasMic) startVoiceCapture() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    LaunchedEffect(state.spokenReplyId, ttsEnabled, briefMode) {
        val reply = state.latestSpokenReply
        if (state.spokenReplyId <= lastSpokenReplyId || reply.isNullOrBlank()) return@LaunchedEffect
        lastSpokenReplyId = state.spokenReplyId
        if (container.callStateMonitor.isCallActive()) return@LaunchedEffect

        if (briefMode && state.isInstantActionReply) {
            container.earconPlayer.playBriefDoneChime()
            WakeWordService.resumeAfterActiveSession(context)
            return@LaunchedEffect
        }

        if (ttsEnabled) {
            isSpeaking = true
            container.ttsManager.speak(reply, "en-IN") {
                scope.launch(Dispatchers.Main.immediate) {
                    isSpeaking = false
                    WakeWordService.resumeAfterActiveSession(context)
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            container.ttsManager.stop()
            container.sttManager.cancelListeningAsync()
            WakeWordService.resumeAfterActiveSession(context)
        }
    }

    val isExecuting = state.currentState in setOf(
        ExecutionState.PLANNING,
        ExecutionState.UNDERSTANDING,
        ExecutionState.RUNNING,
        ExecutionState.VERIFYING,
        ExecutionState.RECOVERING
    )

    val statePillLabel = when {
        callActive -> "Call Active (Muted)"
        isListening -> "Listening..."
        isExecuting -> "Thinking..."
        isSpeaking -> "Speaking..."
        state.currentState == ExecutionState.FAILED -> "Failed"
        state.currentState == ExecutionState.WAITING_APPROVAL -> "Approval Needed"
        state.currentState == ExecutionState.COMPLETED -> "Done"
        else -> "Ready"
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "JarviX",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.primaryContainer
                    ) {
                        Text(
                            text = statePillLabel,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                        )
                    }
                }
                AssistChip(
                    onClick = onOpenFullChat,
                    label = { Text("Full Chat") },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                            contentDescription = "Open Full Chat",
                            modifier = Modifier.size(16.dp)
                        )
                    }
                )
            }

            voiceStatus?.let { status ->
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }

            val latestAssistantText = state.streamingResponse.ifBlank {
                state.chatMessages.lastOrNull { it.role == ChatRole.ASSISTANT }?.text.orEmpty()
            }

            if (latestAssistantText.isNotBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = latestAssistantText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(14.dp)
                    )
                }
            }

            if (state.currentState == ExecutionState.FAILED && lastSubmittedQuery.isNotBlank()) {
                OutlinedButton(
                    onClick = { orchestrator.submitTask(lastSubmittedQuery) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Tap to Retry")
                }
            }

            if (state.currentState == ExecutionState.WAITING_APPROVAL) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(
                        onClick = { orchestrator.approvePendingTask() },
                        modifier = Modifier.weight(1f)
                    ) { Text("Approve") }
                    OutlinedButton(
                        onClick = { orchestrator.rejectPendingTask() },
                        modifier = Modifier.weight(1f)
                    ) { Text("Reject") }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = {
                    if (isListening) {
                        isListening = false
                        voiceStatus = "Processing..."
                        scope.launch { container.sttManager.stopListening() }
                    } else {
                        val hasMic = ContextCompat.checkSelfPermission(
                            context, Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        if (hasMic) startVoiceCapture() else micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    }
                }) {
                    Icon(
                        imageVector = if (isListening) Icons.Rounded.Mic else Icons.Rounded.MicOff,
                        contentDescription = "Voice Input",
                        tint = if (isListening) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                    )
                }

                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    modifier = Modifier
                        .weight(1f)
                        .padding(horizontal = 6.dp),
                    placeholder = { Text("Ask JarviX...") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(
                        onSend = {
                            val query = inputText.trim()
                            if (query.isNotEmpty()) {
                                lastSubmittedQuery = query
                                orchestrator.submitTask(query)
                                inputText = ""
                            }
                        }
                    )
                )

                if (isExecuting || isSpeaking) {
                    IconButton(onClick = {
                        container.ttsManager.stop()
                        isSpeaking = false
                        orchestrator.cancelTask()
                    }) {
                        Icon(
                            imageVector = Icons.Rounded.Stop,
                            contentDescription = "Stop",
                            tint = MaterialTheme.colorScheme.error
                        )
                    }
                } else {
                    IconButton(onClick = {
                        val query = inputText.trim()
                        if (query.isNotEmpty()) {
                            lastSubmittedQuery = query
                            orchestrator.submitTask(query)
                            inputText = ""
                        }
                    }) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Send,
                            contentDescription = "Send",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }

            if (isSpeaking) {
                Button(
                    onClick = {
                        container.ttsManager.stop()
                        isSpeaking = false
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("Stop Speaking")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}
