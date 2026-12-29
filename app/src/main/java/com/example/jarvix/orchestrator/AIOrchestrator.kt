package com.example.jarvix.orchestrator

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jarvix.data.datastore.CallConfirmationMode
import com.example.jarvix.data.datastore.SearchEngine
import com.example.jarvix.data.entity.PriceSnapshotEntity
import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.device.app.AppResolver
import com.example.jarvix.device.app.PackageManagerAppResolver
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.device.controller.ExecutionRouter
import com.example.jarvix.device.tools.CommunicationToolsAdapter
import com.example.jarvix.device.tools.ContactMatch
import com.example.jarvix.device.tools.SystemToolsAdapter
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.agent.AgentPauseReason
import com.example.jarvix.domain.agent.GuideOverlayHint
import com.example.jarvix.domain.agent.PauseResolution
import com.example.jarvix.domain.agent.PhoneUseAgentLoop
import com.example.jarvix.domain.autonomy.AutonomyPolicy
import com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy
import com.example.jarvix.domain.autonomy.DefaultToolRegistry
import com.example.jarvix.domain.autonomy.Tool
import com.example.jarvix.domain.autonomy.ToolRegistry
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.edition.NoOpEditionCapabilities
import com.example.jarvix.domain.execution.GuardedActionDispatcher
import com.example.jarvix.domain.execution.GuardedDispatchOutcome
import com.example.jarvix.domain.guardrails.ActionSafetyGate
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.guardrails.SafetyContext
import com.example.jarvix.domain.guardrails.SafetyGateDecision
import com.example.jarvix.domain.intent.DefaultIntentClassifier
import com.example.jarvix.domain.intent.ExitIntentGate
import com.example.jarvix.domain.intent.IntentClassifier
import com.example.jarvix.domain.intent.UserIntent
import com.example.jarvix.domain.intent.VoiceConfirmationParser
import com.example.jarvix.domain.intent.VoiceConfirmationReply
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import com.example.jarvix.domain.overlay.NoOpOverlayController
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.domain.research.AppUiMacroCache
import com.example.jarvix.domain.research.ComparisonReport
import com.example.jarvix.domain.research.ComparisonSubAgentRunner
import com.example.jarvix.domain.research.ComparisonSynthesizer
import com.example.jarvix.domain.research.ComplexTaskDecomposer
import com.example.jarvix.domain.research.DecomposeResult
import com.example.jarvix.domain.research.SavedAddressEntry
import com.example.jarvix.domain.research.SavedLocationProfile
import com.example.jarvix.service.PriceWatchWorker
import com.example.jarvix.domain.planner.AgentPlanner
import com.example.jarvix.domain.planner.DefaultAgentPlanner
import com.example.jarvix.domain.planner.ExecutionPlan
import com.example.jarvix.domain.planner.LlmAgentPlanner
import com.example.jarvix.domain.planner.LlmRouteDecision
import com.example.jarvix.domain.planner.PlanStep
import com.example.jarvix.domain.planner.StepTargetHint
import com.example.jarvix.domain.provider.AIProviderManager
import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider
import com.example.jarvix.domain.tools.LocalWeatherHelper
import com.example.jarvix.domain.tools.WebSearchTool
import com.example.jarvix.domain.verification.DefaultVerificationEngine
import com.example.jarvix.domain.verification.VerificationEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.UUID

enum class ChatRole { USER, ASSISTANT, SYSTEM }

data class ChatMessage(
    val id: String = UUID.randomUUID().toString(),
    val role: ChatRole,
    val text: String,
    val timestampMs: Long = System.currentTimeMillis()
)

enum class SpokenReplyMode {
    NONE,
    FOLLOW_UP_3S,
    CONFIRMATION_LISTEN
}

private sealed interface PendingVoiceCall {
    val aliasKey: String
    val simHint: String?
    val callApp: String?
    val isVideoCall: Boolean

    data class Confirm(
        val contact: ContactMatch,
        override val aliasKey: String,
        override val simHint: String?,
        override val callApp: String?,
        override val isVideoCall: Boolean
    ) : PendingVoiceCall

    data class Disambiguate(
        val options: List<ContactMatch>,
        override val aliasKey: String,
        override val simHint: String?,
        override val callApp: String?,
        override val isVideoCall: Boolean
    ) : PendingVoiceCall
}

private data class PendingComparisonClarification(
    val originalGoal: String,
    val savedProfile: SavedLocationProfile,
    val llmProvider: LlmProvider,
    val modelName: String?
)

private data class ActiveContextSnapshot(
    val task: String,
    val foregroundPackage: String?,
    val visibleScreenText: String,
    val timestampMs: Long = System.currentTimeMillis()
)

data class OrchestratorState(
    val currentState: ExecutionState = ExecutionState.CREATED,
    val currentTask: String = "",
    val logMessages: List<String> = emptyList(),
    val chatMessages: List<ChatMessage> = emptyList(),
    val activeAdapterName: String = "None",
    val pendingApprovalDescription: String? = null,
    val streamingResponse: String = "",
    val currentStepIndex: Int = 0,
    val totalSteps: Int = 0,
    val latestSpokenReply: String? = null,
    val spokenReplyId: Long = 0L,
    val spokenReplyMode: SpokenReplyMode = SpokenReplyMode.NONE,
    val isInstantActionReply: Boolean = false,
    val operationMode: AgentOperationMode = AgentOperationMode.DRIVE,
    val pauseReason: AgentPauseReason = AgentPauseReason.NONE,
    val guideHint: GuideOverlayHint? = null,
    val comparisonProgressText: String? = null,
    val latestComparisonReport: ComparisonReport? = null,
    val awaitingComparisonClarification: Boolean = false,
    val savedAddresses: List<SavedAddressEntry> = emptyList(),
    val priceWatchStatus: String? = null
)

private data class PendingExecution(
    val task: String,
    val controller: DeviceController,
    val plan: ExecutionPlan,
    val stepIndex: Int,
    val observationFingerprint: String
)

class AIOrchestrator(
    private var deviceController: DeviceController? = null,
    private val intentClassifier: IntentClassifier = DefaultIntentClassifier(),
    private var aiProviderManager: AIProviderManager? = null,
    private var llmProvider: LlmProvider? = null,
    private var agentPlanner: AgentPlanner = DefaultAgentPlanner(),
    private var appResolver: AppResolver = PackageManagerAppResolver(),
    private var autonomyPolicy: AutonomyPolicy = DefaultAutonomyPolicy(),
    private var memoryRepository: MemoryRepository? = null,
    private var verificationEngine: VerificationEngine = DefaultVerificationEngine(),
    private var toolRegistry: ToolRegistry = DefaultToolRegistry()
) : ViewModel() {

    private val _state = MutableStateFlow(OrchestratorState())
    val state: StateFlow<OrchestratorState> = _state.asStateFlow()

    @Volatile private var activeJob: Job? = null
    @Volatile private var pendingExecution: PendingExecution? = null
    @Volatile private var cachedDefaultController: DeviceController? = null
    @Volatile private var appContext: Context? = null
    @Volatile private var editionCapabilities: EditionCapabilities = NoOpEditionCapabilities
    @Volatile private var systemToolsAdapter: SystemToolsAdapter? = null
    @Volatile private var communicationToolsAdapter: CommunicationToolsAdapter? = null
    @Volatile private var callStateMonitor: CallStateMonitor? = null
    @Volatile private var pendingVoiceCall: PendingVoiceCall? = null
    @Volatile private var activeContextSnapshot: ActiveContextSnapshot? = null
    @Volatile private var hardGuardrailEngine: HardGuardrailEngine = HardGuardrailEngine()
    @Volatile private var actionSafetyGate: ActionSafetyGate = ActionSafetyGate(hardGuardrailEngine)
    @Volatile private var guardedActionDispatcher: GuardedActionDispatcher = GuardedActionDispatcher(actionSafetyGate)
    @Volatile private var screenCaptureCoordinator: ScreenCaptureCoordinator = ScreenCaptureCoordinator()
    @Volatile private var overlayController: OverlayController = NoOpOverlayController
    @Volatile private var activeAgentLoop: PhoneUseAgentLoop? = null
    @Volatile private var activeComparisonRunner: ComparisonSubAgentRunner? = null
    @Volatile private var pendingComparisonClarification: PendingComparisonClarification? = null

    private val conversationHistory = ArrayDeque<Pair<String, String>>()

    fun setAppContext(context: Context) { this.appContext = context.applicationContext }
    fun setEditionCapabilities(capabilities: EditionCapabilities) { this.editionCapabilities = capabilities }
    fun setDeviceController(controller: DeviceController) { this.deviceController = controller }
    fun setProviderManager(providerManager: AIProviderManager) { this.aiProviderManager = providerManager }
    fun setLlmProvider(provider: LlmProvider) { this.llmProvider = provider }
    fun setAgentPlanner(planner: AgentPlanner) { this.agentPlanner = planner }
    fun setAppResolver(resolver: AppResolver) { this.appResolver = resolver }
    fun setAutonomyPolicy(policy: AutonomyPolicy) { this.autonomyPolicy = policy }
    fun setMemoryRepository(repository: MemoryRepository) { this.memoryRepository = repository }
    fun setVerificationEngine(engine: VerificationEngine) { this.verificationEngine = engine }
    fun setToolRegistry(registry: ToolRegistry) { this.toolRegistry = registry }
    fun setSystemToolsAdapter(adapter: SystemToolsAdapter) { this.systemToolsAdapter = adapter }
    fun setCommunicationToolsAdapter(adapter: CommunicationToolsAdapter) { this.communicationToolsAdapter = adapter }
    fun setCallStateMonitor(monitor: CallStateMonitor) { this.callStateMonitor = monitor }
    fun setHardGuardrailEngine(engine: HardGuardrailEngine) {
        this.hardGuardrailEngine = engine
        this.actionSafetyGate = ActionSafetyGate(engine)
        this.guardedActionDispatcher = GuardedActionDispatcher(this.actionSafetyGate)
    }
    fun setScreenCaptureCoordinator(coordinator: ScreenCaptureCoordinator) { this.screenCaptureCoordinator = coordinator }
    fun setOverlayController(controller: OverlayController) {
        this.overlayController = controller
        controller.setOnStopRequested { cancelTask() }
    }
    fun setOperationMode(mode: AgentOperationMode) {
        _state.update { it.copy(operationMode = mode) }
    }
    fun setSavedAddresses(addresses: List<SavedAddressEntry>) {
        _state.update { it.copy(savedAddresses = addresses) }
    }
    fun selectClarificationAddress(entry: SavedAddressEntry) {
        val pending = pendingComparisonClarification ?: return
        pendingComparisonClarification = null
        val display = entry.displayText().ifBlank { entry.label }
        appendChatMessage(ChatRole.USER, "Use ${entry.label}: $display")
        _state.update { it.copy(awaitingComparisonClarification = false) }
        activeJob = viewModelScope.launch {
            memoryRepository?.systemMemoryDataStore?.upsertSavedAddress(entry.copy(isDefault = true))
            runResearchCompareAgent(
                goal = "${pending.originalGoal} (Use location: $display)",
                llmProvider = pending.llmProvider,
                modelName = pending.modelName,
                skipClarification = true
            )
        }
    }
    fun applyDetectedGpsLocation(city: String, pincode: String, addressLine: String) {
        val entry = SavedAddressEntry(
            id = "gps_current",
            label = "Current",
            city = city,
            pincode = pincode,
            addressLine = addressLine,
            isDefault = true
        )
        val pending = pendingComparisonClarification
        if (pending != null && _state.value.awaitingComparisonClarification) {
            selectClarificationAddress(entry)
        } else {
            viewModelScope.launch {
                memoryRepository?.systemMemoryDataStore?.upsertSavedAddress(entry)
                appendLog("Updated location via GPS: ${entry.displayText()}")
            }
        }
    }
    fun skipClarificationAndRun() {
        val pending = pendingComparisonClarification ?: return
        pendingComparisonClarification = null
        _state.update { it.copy(awaitingComparisonClarification = false) }
        activeJob = viewModelScope.launch {
            runResearchCompareAgent(
                goal = pending.originalGoal,
                llmProvider = pending.llmProvider,
                modelName = pending.modelName,
                skipClarification = true
            )
        }
    }
    fun addComparisonWinnerToCart(platformName: String, items: List<String>) {
        val cleanItems = items.filter { it.isNotBlank() }.distinct()
        if (cleanItems.isEmpty()) return
        val goal = "Open $platformName and add these items to cart (do NOT clear existing cart, and STOP before Checkout/Pay): ${cleanItems.joinToString(", ")}"
        submitTask(goal)
    }
    fun watchComparisonPrice(
        context: android.content.Context,
        goal: String,
        targetPriceInr: Double? = null,
        lastBestPriceInr: Double? = null
    ) {
        viewModelScope.launch {
            val normQuery = goal.lowercase().trim().take(100)
            memoryRepository?.savePriceWatch(
                goal = goal,
                normalizedQuery = normQuery,
                targetPriceInr = targetPriceInr,
                intervalHours = 24,
                lastBestPriceInr = lastBestPriceInr
            )
            PriceWatchWorker.schedule(context, 24L)
            val msg = "Price watch scheduled (24h reminder) for: ${goal.take(50)}"
            _state.update { it.copy(priceWatchStatus = msg) }
            appendLog(msg)
        }
    }

    fun clearChatHistory() {
        synchronized(conversationHistory) { conversationHistory.clear() }
        _state.update {
            it.copy(
                chatMessages = emptyList(),
                logMessages = emptyList(),
                streamingResponse = "",
                pendingApprovalDescription = null
            )
        }
    }

    private fun appendChatMessage(role: ChatRole, text: String) {
        if (text.isBlank()) return
        _state.update { current ->
            current.copy(
                chatMessages = (current.chatMessages + ChatMessage(role = role, text = text.trim()))
                    .takeLast(MAX_CHAT_MESSAGES)
            )
        }
    }

    private fun getController(): DeviceController {
        deviceController?.let { return it }
        editionCapabilities.activeDeviceControllerOrNull()?.let { return it }
        cachedDefaultController?.let { return it }
        return ExecutionRouter().also { cachedDefaultController = it }
    }

    private suspend fun getActiveLlmProvider(): LlmProvider? {
        llmProvider?.let { return if (it.isAvailable()) it else null }
        return aiProviderManager?.selectBestAvailableLlmProvider()
    }

    private fun appendLog(vararg lines: String) {
        _state.update { current ->
            current.copy(logMessages = (current.logMessages + lines).takeLast(MAX_LOG_LINES))
        }
    }

    private fun emitSpokenReply(
        reply: String,
        mode: SpokenReplyMode = SpokenReplyMode.FOLLOW_UP_3S,
        isInstantToggle: Boolean = false
    ) {
        if (reply.isBlank()) return
        if (callStateMonitor?.isCallActive() == true) return
        _state.update {
            it.copy(
                latestSpokenReply = reply,
                spokenReplyId = it.spokenReplyId + 1L,
                spokenReplyMode = mode,
                isInstantActionReply = isInstantToggle
            )
        }
    }

    private fun updateContextSnapshot(task: String, obs: ScreenObservation?) {
        if (obs == null || obs.errorCode == ErrorCode.OBSERVATION_UNAVAILABLE) return
        val screenSafety = actionSafetyGate.evaluateScreenForReadOrCapture(
            observation = obs,
            liveForegroundPackage = editionCapabilities.liveForegroundPackageProvider().invoke()
        )
        if (screenSafety !is SafetyGateDecision.Allow) {
            // Never cache protected banking/UPI/password/CAPTCHA screen text for later LLM prompts
            activeContextSnapshot = null
            return
        }
        val summary = obs.elements
            .mapNotNull { it.text ?: it.contentDescription }
            .filter { it.isNotBlank() && it != "[REDACTED]" }
            .distinct()
            .take(35)
            .joinToString(" | ")
            .let { MemoryRepository.redactSensitiveData(it) }
            .take(1200)
        activeContextSnapshot = ActiveContextSnapshot(
            task = task,
            foregroundPackage = obs.packageName,
            visibleScreenText = summary,
            timestampMs = System.currentTimeMillis()
        )
    }

    fun submitTask(task: String) {
        val trimmedTask = task.trim()
        if (trimmedTask.isEmpty()) return

        // 0b. Handle verbal/text reply to a pending comparison clarification (e.g. confirm saved address or give new pincode/date/time)
        val compClarify = pendingComparisonClarification
        if (compClarify != null && _state.value.currentState == ExecutionState.PARTIAL) {
            appendChatMessage(ChatRole.USER, trimmedTask)
            pendingComparisonClarification = null
            _state.update { it.copy(awaitingComparisonClarification = false) }
            when (VoiceConfirmationParser.parse(trimmedTask)) {
                VoiceConfirmationReply.Cancel -> {
                    val msg = "Okay, cancelled the comparison."
                    appendChatMessage(ChatRole.ASSISTANT, msg)
                    appendLog(msg)
                    _state.update { it.copy(currentState = ExecutionState.CANCELLED, comparisonProgressText = null) }
                    emitSpokenReply(msg, SpokenReplyMode.FOLLOW_UP_3S)
                    return
                }
                VoiceConfirmationReply.Confirm -> {
                    val savedNote = if (compClarify.savedProfile.hasLocation()) {
                        " (Use saved location: ${compClarify.savedProfile.displayLocation()})"
                    } else ""
                    activeJob = viewModelScope.launch {
                        runResearchCompareAgent(
                            goal = compClarify.originalGoal + savedNote,
                            llmProvider = compClarify.llmProvider,
                            modelName = compClarify.modelName,
                            skipClarification = true
                        )
                    }
                    return
                }
                else -> {
                    val detectedPincode = ComplexTaskDecomposer.extractIndianPincode(trimmedTask)
                    val mergedGoal = "${compClarify.originalGoal} (User details: $trimmedTask)"
                    activeJob = viewModelScope.launch {
                        if (detectedPincode != null) {
                            memoryRepository?.systemMemoryDataStore?.setSavedDefaultLocation(
                                city = "",
                                pincode = detectedPincode,
                                addressLabel = trimmedTask.take(60)
                            )
                            appendLog("Saved default pincode/location on device: $detectedPincode")
                        }
                        runResearchCompareAgent(
                            goal = mergedGoal,
                            llmProvider = compClarify.llmProvider,
                            modelName = compClarify.modelName,
                            skipClarification = true
                        )
                    }
                    return
                }
            }
        }

        // 0. Handle verbal reply to a pending voice call confirmation / multi-contact disambiguation!
        val voiceCall = pendingVoiceCall
        if (voiceCall != null && _state.value.currentState == ExecutionState.WAITING_APPROVAL) {
            appendChatMessage(ChatRole.USER, trimmedTask)
            when (val reply = VoiceConfirmationParser.parse(trimmedTask)) {
                VoiceConfirmationReply.Confirm -> {
                    if (voiceCall is PendingVoiceCall.Confirm) {
                        pendingVoiceCall = null
                        pendingExecution = null
                        executeResolvedVoiceCall(voiceCall.contact, voiceCall.aliasKey, voiceCall.simHint, voiceCall.callApp, voiceCall.isVideoCall)
                        return
                    } else {
                        val msg = "Please say which number you want to call, like 1 or 2, or say cancel."
                        appendChatMessage(ChatRole.ASSISTANT, msg)
                        appendLog(msg)
                        emitSpokenReply(msg, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                }
                is VoiceConfirmationReply.SelectIndex -> {
                    if (voiceCall is PendingVoiceCall.Disambiguate && reply.zeroBasedIndex in voiceCall.options.indices) {
                        val chosen = voiceCall.options[reply.zeroBasedIndex]
                        pendingVoiceCall = null
                        pendingExecution = null
                        executeResolvedVoiceCall(chosen, voiceCall.aliasKey, voiceCall.simHint, voiceCall.callApp, voiceCall.isVideoCall)
                        return
                    } else {
                        val msg = "That option number isn't valid. Please pick a listed number or say cancel."
                        appendChatMessage(ChatRole.ASSISTANT, msg)
                        appendLog(msg)
                        emitSpokenReply(msg, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                }
                VoiceConfirmationReply.Cancel -> {
                    pendingVoiceCall = null
                    pendingExecution = null
                    val msg = "Okay, call cancelled."
                    appendChatMessage(ChatRole.ASSISTANT, msg)
                    appendLog(msg)
                    _state.update {
                        it.copy(
                            currentState = ExecutionState.CANCELLED,
                            pendingApprovalDescription = null
                        )
                    }
                    emitSpokenReply(msg, SpokenReplyMode.FOLLOW_UP_3S)
                    return
                }
                VoiceConfirmationReply.Unrecognized -> {
                    val lower = trimmedTask.lowercase()
                    val isClearlyNewCommand = lower.startsWith("open ") || lower.startsWith("search ") || lower.startsWith("take ")
                    if (!isClearlyNewCommand) {
                        val msg = if (voiceCall is PendingVoiceCall.Confirm) {
                            "Sorry, I didn't catch that. Say ok to call ${voiceCall.contact.displayName}, or say cancel."
                        } else {
                            "Sorry, please say the option number like 1 or 2, or say cancel."
                        }
                        appendChatMessage(ChatRole.ASSISTANT, msg)
                        appendLog(msg)
                        emitSpokenReply(msg, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    } else {
                        pendingVoiceCall = null
                        pendingExecution = null
                    }
                }
            }
        }

        val activeStates = setOf(
            ExecutionState.PLANNING,
            ExecutionState.UNDERSTANDING,
            ExecutionState.WAITING_APPROVAL,
            ExecutionState.HARD_PAUSED,
            ExecutionState.HANDOVER_USER,
            ExecutionState.RUNNING,
            ExecutionState.VERIFYING,
            ExecutionState.RECOVERING
        )
        val currentlyActive = _state.value.currentState in activeStates
        if (currentlyActive) {
            // Allow mid-task read-only questions using live context without aborting the running task!
            if (ExitIntentGate.isExitCommand(trimmedTask)) {
                appendChatMessage(ChatRole.USER, trimmedTask)
                cancelTask()
                return
            }
            viewModelScope.launch {
                val quickIntent = intentClassifier.classify(trimmedTask)
                if (quickIntent is UserIntent.Conversation) {
                    appendChatMessage(ChatRole.USER, trimmedTask)
                    val activeLlm = getActiveLlmProvider()
                    handleConversation(trimmedTask, quickIntent, activeLlm, isSideChannel = true)
                } else {
                    val msg = "A task is already running or awaiting approval. Please wait, approve/reject, or cancel current task."
                    _state.update { current ->
                        current.copy(logMessages = (current.logMessages + msg).takeLast(MAX_LOG_LINES))
                    }
                }
            }
            return
        }

        if (ExitIntentGate.isExitCommand(trimmedTask)) {
            appendChatMessage(ChatRole.USER, trimmedTask)
            val stopMsg = "Okay, stopped."
            appendChatMessage(ChatRole.ASSISTANT, stopMsg)
            appendLog(stopMsg)
            _state.update {
                it.copy(
                    currentState = ExecutionState.CANCELLED,
                    pendingApprovalDescription = null
                )
            }
            emitSpokenReply(stopMsg, SpokenReplyMode.NONE)
            return
        }

        var accepted = false
        _state.update { current ->
            if (current.currentState in activeStates) {
                current.copy(
                    logMessages = (current.logMessages +
                        "A task is already running or awaiting approval. Please wait, approve/reject, or cancel current task.")
                        .takeLast(MAX_LOG_LINES)
                )
            } else {
                accepted = true
                current.copy(
                    currentState = ExecutionState.PLANNING,
                    currentTask = trimmedTask,
                    pendingApprovalDescription = null,
                    streamingResponse = "",
                    currentStepIndex = 0,
                    totalSteps = 0,
                    logMessages = listOf("Received task: $trimmedTask", "Step 1: Classifying user intent & planning..."),
                    chatMessages = (current.chatMessages + ChatMessage(role = ChatRole.USER, text = trimmedTask))
                        .takeLast(MAX_CHAT_MESSAGES)
                )
            }
        }
        if (!accepted) return
        pendingExecution = null
        pendingVoiceCall = null

        activeJob = viewModelScope.launch {
            try {
                memoryRepository?.recordCheckpoint(trimmedTask, "PLANNING", "Task submitted")

                // 1. AI-First Hybrid Routing: when a real non-local LLM is online & available,
                //    let the AI understand natural language (English/Bengali/Banglish/fillers) FIRST
                //    and return structured single- or multi-step tool JSON.
                val activeLlm = getActiveLlmProvider()
                val lowerQuick = trimmedTask.lowercase().trim()
                val isInstantSafetyOrExact = lowerQuick in setOf("stop", "cancel", "back", "home", "mute", "unmute")
                if (activeLlm != null && !activeLlm.isLocal && !isInstantSafetyOrExact &&
                    systemToolsAdapter != null
                ) {
                    val cloudModel = memoryRepository?.systemMemoryDataStore?.cloudModelNameFlow?.firstOrNull()
                    val recentTurns = synchronized(conversationHistory) {
                        conversationHistory.toList().takeLast(2)
                            .joinToString("\n") { (q, a) -> "Prev User: $q | Prev Jarvis: ${a.take(160)}" }
                    }
                    val screenPart = activeContextSnapshot?.takeIf {
                        (System.currentTimeMillis() - it.timestampMs) < 5 * 60 * 1000L
                    }?.let { "task=${it.task}, app=${it.foregroundPackage ?: "unknown"}, screen=${it.visibleScreenText.take(400)}" }
                    val ctxNote = listOfNotNull(screenPart, recentTurns.takeIf { it.isNotBlank() }).joinToString("\n").ifBlank { null }
                    appendLog("AI-First Router: asking ${activeLlm.getProviderName()} to understand instruction...")
                    when (val decision = LlmAgentPlanner.routeWithLlm(trimmedTask, activeLlm, cloudModel, ctxNote, editionCapabilities.supportsPhoneAutomation)) {
                        is LlmRouteDecision.ExecutePlan -> {
                            appendLog("AI routed to ${decision.plan.steps.size} step(s): ${decision.plan.steps.joinToString { it.description }}")
                            val controller = getController()
                            val obs = try { controller.observeScreen() } catch (_: Exception) {
                                ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                            }
                            updateContextSnapshot(trimmedTask, obs)
                            _state.update {
                                it.copy(
                                    totalSteps = decision.plan.steps.size,
                                    currentStepIndex = 0
                                )
                            }
                            executeRemainingSteps(trimmedTask, controller, decision.plan, 0, obs, false)
                            return@launch
                        }
                        is LlmRouteDecision.StartUiAgent -> {
                            if (!editionCapabilities.supportsPhoneAutomation) {
                                val msg = "Phone-screen UI automation is only available in Jarvis Power Edition."
                                appendChatMessage(ChatRole.ASSISTANT, msg)
                                _state.update { it.copy(currentState = ExecutionState.FAILED) }
                                emitSpokenReply(msg, SpokenReplyMode.FOLLOW_UP_3S)
                                return@launch
                            }
                            appendLog("AI routed to Closed-Loop Phone-Use Agent: ${decision.goal}")
                            runClosedLoopUiAgent(decision.goal, activeLlm, cloudModel)
                            return@launch
                        }
                        is LlmRouteDecision.StartResearchCompareAgent -> {
                            if (!editionCapabilities.supportsPhoneAutomation) {
                                val searchPlan = ExecutionPlan(
                                    taskPrompt = trimmedTask,
                                    steps = listOf(PlanStep(1, "In-app web search for '${decision.goal}'", UIAction.InAppWebSearch(decision.goal))),
                                    isExecutable = true
                                )
                                val controller = getController()
                                val obs = ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                                executeRemainingSteps(trimmedTask, controller, searchPlan, 0, obs, false)
                                return@launch
                            }
                            appendLog("AI routed to Autonomous Comparison Sub-Agent: ${decision.goal}")
                            runResearchCompareAgent(decision.goal, activeLlm, cloudModel)
                            return@launch
                        }
                        LlmRouteDecision.AnswerAsConversation -> {
                            if (LlmAgentPlanner.isFlightComparisonQuery(trimmedTask) || LlmAgentPlanner.isMultiAppCompareQuery(trimmedTask)) {
                                if (editionCapabilities.supportsPhoneAutomation) {
                                    appendLog("AI router produced conversation but query asks for comparison/flight: starting Autonomous Sub-Agent")
                                    runResearchCompareAgent(trimmedTask, activeLlm, cloudModel)
                                } else {
                                    val searchPlan = ExecutionPlan(
                                        taskPrompt = trimmedTask,
                                        steps = listOf(PlanStep(1, "In-app web search for '$trimmedTask'", UIAction.InAppWebSearch(trimmedTask))),
                                        isExecutable = true
                                    )
                                    val controller = getController()
                                    val obs = ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                                    executeRemainingSteps(trimmedTask, controller, searchPlan, 0, obs, false)
                                }
                                return@launch
                            }
                            val localPlan = agentPlanner.createPlan(trimmedTask, null, appResolver)
                            if (localPlan.isExecutable && localPlan.steps.any { it.action is UIAction.PlayMedia }) {
                                appendLog("Local media-play override: executing ${localPlan.steps.first().description}")
                                val controller = getController()
                                val obs = try { controller.observeScreen() } catch (_: Exception) {
                                    ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                                }
                                executeRemainingSteps(trimmedTask, controller, localPlan, 0, obs, false)
                                return@launch
                            }
                            handleConversation(trimmedTask, UserIntent.Conversation(trimmedTask), activeLlm)
                            return@launch
                        }
                        LlmRouteDecision.FallbackToLocalPlanner -> {
                            appendLog("AI router unavailable; falling back to local offline planner...")
                            if (LlmAgentPlanner.isFlightComparisonQuery(trimmedTask) || LlmAgentPlanner.isMultiAppCompareQuery(trimmedTask)) {
                                if (editionCapabilities.supportsPhoneAutomation) {
                                    appendLog("Local fallback: routing flight/compare query to Autonomous Sub-Agent")
                                    runResearchCompareAgent(trimmedTask, activeLlm, cloudModel)
                                } else {
                                    val searchPlan = ExecutionPlan(
                                        taskPrompt = trimmedTask,
                                        steps = listOf(PlanStep(1, "In-app web search for '$trimmedTask'", UIAction.InAppWebSearch(trimmedTask))),
                                        isExecutable = true
                                    )
                                    val controller = getController()
                                    val obs = ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                                    executeRemainingSteps(trimmedTask, controller, searchPlan, 0, obs, false)
                                }
                                return@launch
                            }
                        }
                    }
                }

                if (LlmAgentPlanner.isFlightComparisonQuery(trimmedTask) || LlmAgentPlanner.isMultiAppCompareQuery(trimmedTask)) {
                    if (editionCapabilities.supportsPhoneAutomation) {
                        appendLog("Deterministic fallback: routing flight/compare query to Autonomous Sub-Agent")
                        val provider = activeLlm ?: getActiveLlmProvider()
                        if (provider != null) {
                            val cloudModel = memoryRepository?.systemMemoryDataStore?.cloudModelNameFlow?.firstOrNull()
                            runResearchCompareAgent(trimmedTask, provider, cloudModel)
                            return@launch
                        }
                    } else {
                        val searchPlan = ExecutionPlan(
                            taskPrompt = trimmedTask,
                            steps = listOf(PlanStep(1, "In-app web search for '$trimmedTask'", UIAction.InAppWebSearch(trimmedTask))),
                            isExecutable = true
                        )
                        val controller = getController()
                        val obs = ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
                        executeRemainingSteps(trimmedTask, controller, searchPlan, 0, obs, false)
                        return@launch
                    }
                }

                // 2. Deterministic offline / fallback path
                val userIntent = intentClassifier.classify(trimmedTask)

                when (userIntent) {
                    is UserIntent.NeedsClarification -> {
                        appendChatMessage(ChatRole.ASSISTANT, userIntent.reason)
                        _state.update { current ->
                            current.copy(
                                currentState = ExecutionState.PARTIAL,
                                logMessages = (current.logMessages + listOf(
                                    "Intent: Needs Clarification",
                                    "Reason: ${userIntent.reason}"
                                )).takeLast(MAX_LOG_LINES)
                            )
                        }
                        memoryRepository?.recordCheckpoint(trimmedTask, "NEEDS_CLARIFICATION", userIntent.reason)
                        return@launch
                    }

                    is UserIntent.Conversation -> {
                        handleConversation(trimmedTask, userIntent, activeLlm)
                        return@launch
                    }

                    is UserIntent.DeviceTask -> {
                        appendLog("Intent: DeviceTask (${userIntent.actionHint ?: trimmedTask})")
                        memoryRepository?.recordCheckpoint(trimmedTask, "DEVICE_TASK", userIntent.actionHint ?: trimmedTask)
                    }
                }

                val controller = getController()
                val adapterName = (controller as? ExecutionRouter)?.getActiveAdapter()?.javaClass?.simpleName
                    ?: if (controller is ExecutionRouter) "None Available" else controller.javaClass.simpleName
                _state.update {
                    it.copy(
                        activeAdapterName = adapterName,
                        currentState = ExecutionState.UNDERSTANDING,
                        logMessages = (it.logMessages + "Step 2: Observing screen state via ExecutionRouter ($adapterName)...")
                            .takeLast(MAX_LOG_LINES)
                    )
                }

                val screenObs: ScreenObservation = controller.observeScreen()
                updateContextSnapshot(trimmedTask, screenObs)
                appendLog("Captured screen observation: ${screenObs.elements.size} UI elements detected.")

                val executionPlan: ExecutionPlan = agentPlanner.createPlan(trimmedTask, screenObs, appResolver)
                if (!executionPlan.isExecutable || executionPlan.steps.isEmpty()) {
                    val reason = executionPlan.invalidReason ?: "TARGET_NOT_FOUND"
                    val friendlyErr = "Sorry, I couldn't plan '$trimmedTask' ($reason)."
                    appendChatMessage(ChatRole.ASSISTANT, friendlyErr)
                    _state.update { current ->
                        current.copy(
                            currentState = ExecutionState.FAILED,
                            logMessages = (current.logMessages + "Task execution failed: plan generation failed ($reason).")
                                .takeLast(MAX_LOG_LINES)
                        )
                    }
                    emitSpokenReply(friendlyErr, SpokenReplyMode.FOLLOW_UP_3S)
                    memoryRepository?.recordCheckpoint(trimmedTask, "FAILED", "Plan generation failed ($reason)")
                    return@launch
                }

                _state.update { current ->
                    current.copy(
                        totalSteps = executionPlan.steps.size,
                        currentStepIndex = 0,
                        logMessages = (current.logMessages +
                            "Generated structured plan with ${executionPlan.steps.size} step(s), overall risk: ${executionPlan.overallRisk}")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                for (step in executionPlan.steps) {
                    memoryRepository?.recordPlanStep(step.stepId, step.description, "PENDING")
                }

                executeRemainingSteps(trimmedTask, controller, executionPlan, 0, screenObs, false)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val errMsg = "Task failed with exception: ${e.message}"
                appendChatMessage(ChatRole.ASSISTANT, errMsg)
                _state.update { current ->
                    current.copy(
                        currentState = ExecutionState.FAILED,
                        pendingApprovalDescription = null,
                        streamingResponse = "",
                        logMessages = (current.logMessages + errMsg)
                            .takeLast(MAX_LOG_LINES)
                    )
                }
            }
        }
    }

    private fun executeResolvedVoiceCall(
        contact: ContactMatch,
        aliasKey: String,
        simHint: String?,
        callApp: String?,
        isVideoCall: Boolean
    ) {
        val commTools = communicationToolsAdapter ?: return
        activeJob = viewModelScope.launch {
            val (res, msg) = if (!callApp.isNullOrBlank()) {
                commTools.placeVoipOrVideoCall(contact, callApp, isVideoCall, appResolver)
            } else if (isVideoCall) {
                commTools.placeVoipOrVideoCall(contact, "whatsapp", true, appResolver)
            } else {
                commTools.placeCallToMatch(contact, simHint)
            }
            if (res.status == ExecutionState.COMPLETED) {
                val channel = when {
                    !callApp.isNullOrBlank() -> callApp
                    isVideoCall -> "whatsapp"
                    else -> "sim"
                }
                memoryRepository?.savePreferredContact(
                    alias = aliasKey,
                    displayName = contact.displayName,
                    phoneNumber = contact.phoneNumber,
                    channel = channel,
                    simHint = simHint
                )
            }
            appendLog("Action result status: ${res.status}, errorCode: ${res.errorCode}", "Response: $msg")
            appendChatMessage(ChatRole.ASSISTANT, msg)
            _state.update {
                it.copy(
                    currentState = if (res.status == ExecutionState.COMPLETED) ExecutionState.COMPLETED else ExecutionState.FAILED,
                    pendingApprovalDescription = null
                )
            }
            // Don't re-open follow-up mic if the call actually started!
            val replyMode = if (res.status == ExecutionState.COMPLETED) SpokenReplyMode.NONE else SpokenReplyMode.FOLLOW_UP_3S
            emitSpokenReply(msg, replyMode)
        }
    }

    private suspend fun handleConversation(
        task: String,
        userIntent: UserIntent.Conversation,
        activeLlm: LlmProvider?,
        isSideChannel: Boolean = false
    ) {
        memoryRepository?.recordCheckpoint(task, "CONVERSATION", "Intent classified as Conversation")
        if (activeLlm != null) {
            val cloudModelName = memoryRepository?.systemMemoryDataStore?.cloudModelNameFlow?.firstOrNull()
            val ctxSnapshot = activeContextSnapshot?.takeIf {
                (System.currentTimeMillis() - it.timestampMs) < 5 * 60 * 1000L &&
                    !actionSafetyGate.isPackageBlocked(it.foregroundPackage)
            }
            val systemPrompt = buildString {
                appendLine("You are Jarvis, a helpful bilingual Android AI assistant.")
                if (ctxSnapshot != null) {
                    appendLine("Active context:")
                    appendLine("- Recent/current task: ${ctxSnapshot.task}")
                    ctxSnapshot.foregroundPackage?.let { appendLine("- Active app package: $it") }
                    if (ctxSnapshot.visibleScreenText.isNotBlank()) {
                        appendLine("- Visible screen text (redacted): ${ctxSnapshot.visibleScreenText}")
                    }
                }
                if (conversationHistory.isNotEmpty()) {
                    appendLine("Recent conversation:")
                    conversationHistory.toList().takeLast(4).forEach { (q, a) ->
                        appendLine("User: $q\nAssistant: ${a.take(250)}")
                    }
                }
            }.trim()
            val llmOptions = LlmOptions(
                modelName = cloudModelName?.takeIf { it.isNotBlank() },
                systemInstruction = systemPrompt
            )
            appendLog("Intent: Conversation", "Generating streaming LLM response via ${activeLlm.getProviderName()}...")

            val responseBuilder = StringBuilder()
            try {
                activeLlm.generateResponseStream(task, llmOptions).collect { chunk ->
                    responseBuilder.append(chunk.text)
                    _state.update { it.copy(streamingResponse = responseBuilder.toString()) }
                }
                val finalResponse = responseBuilder.toString().ifBlank {
                    "Received empty response from ${activeLlm.getProviderName()}."
                }
                recordConversationTurn(task, finalResponse)
                appendChatMessage(ChatRole.ASSISTANT, finalResponse)
                _state.update { current ->
                    current.copy(
                        currentState = if (isSideChannel) current.currentState else ExecutionState.COMPLETED,
                        streamingResponse = "",
                        logMessages = (current.logMessages + "Response: $finalResponse").takeLast(MAX_LOG_LINES)
                    )
                }
                emitSpokenReply(finalResponse, SpokenReplyMode.FOLLOW_UP_3S)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val errMsg = "LLM provider '${activeLlm.getProviderName()}' failed: ${e.message ?: "Unknown error"}"
                appendChatMessage(ChatRole.ASSISTANT, errMsg)
                _state.update { current ->
                    current.copy(
                        currentState = if (isSideChannel) current.currentState else ExecutionState.FAILED,
                        streamingResponse = "",
                        logMessages = (current.logMessages + errMsg).takeLast(MAX_LOG_LINES)
                    )
                }
            }
        } else {
            val fallbackResponse = userIntent.response ?: DefaultIntentClassifier.NO_PROVIDER_MESSAGE
            appendChatMessage(ChatRole.ASSISTANT, fallbackResponse)
            _state.update { current ->
                current.copy(
                    currentState = if (isSideChannel) current.currentState else ExecutionState.COMPLETED,
                    logMessages = (current.logMessages + listOf(
                        "Intent: Conversation",
                        "Response: $fallbackResponse"
                    )).takeLast(MAX_LOG_LINES)
                )
            }
            emitSpokenReply(fallbackResponse, SpokenReplyMode.FOLLOW_UP_3S)
        }
    }

    private fun recordConversationTurn(userText: String, assistantText: String) {
        synchronized(conversationHistory) {
            conversationHistory.addLast(userText to assistantText)
            while (conversationHistory.size > 6) conversationHistory.removeFirst()
        }
    }

    fun approvePendingTask() {
        val pausedStates = setOf(
            ExecutionState.WAITING_APPROVAL,
            ExecutionState.HARD_PAUSED,
            ExecutionState.HANDOVER_USER
        )
        val agentLoop = activeAgentLoop
        if (agentLoop != null && _state.value.currentState in pausedStates) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            agentLoop.resolvePause(PauseResolution.RESUME)
            return
        }
        val compareRunner = activeComparisonRunner
        if (compareRunner != null && _state.value.currentState in pausedStates) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            compareRunner.resolvePause(PauseResolution.RESUME)
            return
        }
        val voiceCall = pendingVoiceCall
        if (voiceCall is PendingVoiceCall.Confirm) {
            pendingVoiceCall = null
            pendingExecution = null
            executeResolvedVoiceCall(voiceCall.contact, voiceCall.aliasKey, voiceCall.simHint, voiceCall.callApp, voiceCall.isVideoCall)
            return
        }
        val pending = pendingExecution ?: return
        if (_state.value.currentState != ExecutionState.WAITING_APPROVAL) return
        pendingExecution = null

        activeJob = viewModelScope.launch {
            try {
                _state.update {
                    it.copy(
                        pendingApprovalDescription = null,
                        logMessages = (it.logMessages + "User approved action. Re-observing screen before resuming...")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                val freshObs = pending.controller.observeScreen()
                executeRemainingSteps(pending.task, pending.controller, pending.plan, pending.stepIndex, freshObs, true)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                _state.update {
                    it.copy(
                        currentState = ExecutionState.FAILED,
                        pendingApprovalDescription = null,
                        logMessages = (it.logMessages + "Task failed with exception: ${e.message}").takeLast(MAX_LOG_LINES)
                    )
                }
            }
        }
    }

    fun rejectPendingTask() {
        val pausedStates = setOf(
            ExecutionState.WAITING_APPROVAL,
            ExecutionState.HARD_PAUSED,
            ExecutionState.HANDOVER_USER
        )
        val agentLoop = activeAgentLoop
        if (agentLoop != null && _state.value.currentState in pausedStates) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            agentLoop.resolvePause(PauseResolution.CANCEL)
            return
        }
        val compareRunner = activeComparisonRunner
        if (compareRunner != null && _state.value.currentState in pausedStates) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            compareRunner.resolvePause(PauseResolution.CANCEL)
            return
        }
        val hadVoiceCall = pendingVoiceCall != null
        pendingVoiceCall = null
        val pending = pendingExecution
        if (!hadVoiceCall && pending == null) return
        if (_state.value.currentState != ExecutionState.WAITING_APPROVAL) return
        pendingExecution = null
        appendChatMessage(ChatRole.ASSISTANT, "Action cancelled.")
        _state.update {
            it.copy(
                currentState = ExecutionState.CANCELLED,
                pendingApprovalDescription = null,
                logMessages = (it.logMessages + "User rejected high-risk action. Task cancelled.").takeLast(MAX_LOG_LINES)
            )
        }
    }

    fun skipCurrentComparisonCell() {
        val compareRunner = activeComparisonRunner ?: return
        _state.update {
            it.copy(
                pendingApprovalDescription = null,
                pauseReason = AgentPauseReason.NONE,
                guideHint = null,
                logMessages = (it.logMessages + "User skipped current comparison app/cell.").takeLast(MAX_LOG_LINES)
            )
        }
        compareRunner.resolvePause(PauseResolution.SKIP_CELL)
    }

    fun selectSecondaryPauseOption() {
        val pausedStates = setOf(
            ExecutionState.WAITING_APPROVAL,
            ExecutionState.HARD_PAUSED,
            ExecutionState.HANDOVER_USER
        )
        if (_state.value.currentState !in pausedStates) return
        val agentLoop = activeAgentLoop
        if (agentLoop != null) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            agentLoop.resolvePause(PauseResolution.SECONDARY_OPTION)
            return
        }
        val compareRunner = activeComparisonRunner
        if (compareRunner != null) {
            _state.update {
                it.copy(
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null
                )
            }
            compareRunner.resolvePause(PauseResolution.SECONDARY_OPTION)
        }
    }

    private suspend fun runResearchCompareAgent(
        goal: String,
        llmProvider: LlmProvider,
        modelName: String?,
        skipClarification: Boolean = false
    ) {
        val controller = getController()
        val adapterName = (controller as? ExecutionRouter)?.getActiveAdapter()?.javaClass?.simpleName
            ?: if (controller is ExecutionRouter) "None Available" else controller.javaClass.simpleName
        val ds = memoryRepository?.systemMemoryDataStore
        val strictConfirm = ds?.strictActionConfirmationFlow?.firstOrNull() ?: true
        val savedProfile = SavedLocationProfile(
            city = ds?.savedDefaultCityFlow?.firstOrNull().orEmpty(),
            pincode = ds?.savedDefaultPincodeFlow?.firstOrNull().orEmpty(),
            addressLabel = ds?.savedDefaultAddressLabelFlow?.firstOrNull().orEmpty(),
            flightPreference = ds?.savedFlightPreferencesFlow?.firstOrNull() ?: "1 Adult, Economy"
        )

        _state.update {
            it.copy(
                activeAdapterName = adapterName,
                currentState = ExecutionState.PLANNING,
                comparisonProgressText = "Decomposing comparison plan...",
                latestComparisonReport = null,
                pauseReason = AgentPauseReason.NONE
            )
        }

        val decomposeResult = ComplexTaskDecomposer.decomposeOrClarify(
            goal = goal,
            llmProvider = llmProvider,
            modelName = modelName,
            appResolver = appResolver,
            savedProfile = savedProfile,
            skipClarification = skipClarification
        )

        val plan = when (decomposeResult) {
            is DecomposeResult.NeedsClarification -> {
                pendingComparisonClarification = PendingComparisonClarification(
                    originalGoal = goal,
                    savedProfile = savedProfile,
                    llmProvider = llmProvider,
                    modelName = modelName
                )
                appendChatMessage(ChatRole.ASSISTANT, decomposeResult.question)
                appendLog("Comparison needs clarification: ${decomposeResult.missingFields.joinToString()}")
                _state.update {
                    it.copy(
                        currentState = ExecutionState.PARTIAL,
                        comparisonProgressText = null,
                        awaitingComparisonClarification = true
                    )
                }
                emitSpokenReply(decomposeResult.question, SpokenReplyMode.CONFIRMATION_LISTEN)
                return
            }
            is DecomposeResult.Ready -> decomposeResult.plan
        }

        // Load previous recorded prices for trend deltas (e.g., ↓ ₹40 vs last check)
        val previousBestPrices = mutableMapOf<String, Double>()
        for (cell in plan.cells) {
            val qNorm = cell.query.lowercase().trim()
            val prev = memoryRepository?.getLatestPriceSnapshot(qNorm, cell.platformName)
            if (prev != null) {
                previousBestPrices[ComparisonSynthesizer.priceKey(cell.query, cell.platformName)] = prev.priceInr
            }
        }

        val runner = ComparisonSubAgentRunner(
            guardrailEngine = hardGuardrailEngine,
            captureCoordinator = screenCaptureCoordinator,
            overlayController = overlayController,
            liveForegroundPackageProvider = editionCapabilities.liveForegroundPackageProvider(),
            macroCache = AppUiMacroCache(memoryRepository),
            actionSafetyGate = actionSafetyGate
        )
        activeComparisonRunner = runner

        try {
            val report = runner.runPlan(
                plan = plan,
                controller = controller,
                llmProvider = llmProvider,
                modelName = modelName,
                appResolver = appResolver,
                strictConfirmation = strictConfirm,
                previousBestPrices = previousBestPrices
            ) { progress ->
                val stepUpd = progress.stepUpdate
                _state.update { cur ->
                    val nextLogs = if (!stepUpd?.logLine.isNullOrBlank()) {
                        (cur.logMessages + stepUpd!!.logLine!!).takeLast(MAX_LOG_LINES)
                    } else {
                        cur.logMessages
                    }
                    cur.copy(
                        currentState = stepUpd?.state ?: ExecutionState.RUNNING,
                        currentStepIndex = progress.cellIndex + 1,
                        totalSteps = progress.totalCells,
                        comparisonProgressText = progress.label,
                        awaitingComparisonClarification = false,
                        pauseReason = stepUpd?.pauseReason ?: AgentPauseReason.NONE,
                        pendingApprovalDescription = stepUpd?.pendingMessage,
                        logMessages = nextLogs
                    )
                }
            }

            // Persist new price snapshots to Room for future delta comparisons
            val snapshots = report.cellResults.flatMap { cr ->
                cr.findings.mapNotNull { f ->
                    val p = f.priceInr ?: return@mapNotNull null
                    if (!f.available) return@mapNotNull null
                    PriceSnapshotEntity(
                        normalizedQuery = f.query.lowercase().trim(),
                        platform = f.platform,
                        title = f.title,
                        variantOrTiming = f.variantOrTiming,
                        priceInr = p
                    )
                }
            }
            if (snapshots.isNotEmpty()) {
                memoryRepository?.recordPriceSnapshots(snapshots)
            }

            appendChatMessage(ChatRole.ASSISTANT, report.markdownSummary)
            appendLog("Comparison Sub-Agent finished: ${report.bestOverallRecommendation}")
            _state.update {
                it.copy(
                    currentState = ExecutionState.COMPLETED,
                    comparisonProgressText = null,
                    awaitingComparisonClarification = false,
                    latestComparisonReport = report,
                    pendingApprovalDescription = null,
                    pauseReason = AgentPauseReason.NONE
                )
            }
            emitSpokenReply(report.spokenSummary, SpokenReplyMode.FOLLOW_UP_3S)
            memoryRepository?.saveEpisodicMemory(
                eventDescription = "Comparison Report: $goal",
                context = report.bestOverallRecommendation
            )
        } finally {
            activeComparisonRunner = null
            overlayController.hideAll()
        }
    }

    private suspend fun runClosedLoopUiAgent(
        goal: String,
        llmProvider: LlmProvider,
        modelName: String?
    ) {
        val controller = getController()
        val adapterName = (controller as? ExecutionRouter)?.getActiveAdapter()?.javaClass?.simpleName
            ?: if (controller is ExecutionRouter) "None Available" else controller.javaClass.simpleName
        val ds = memoryRepository?.systemMemoryDataStore
        val mode = ds?.agentOperationModeFlow?.firstOrNull()?.let { AgentOperationMode.fromKey(it) }
            ?: _state.value.operationMode
        val strictConfirm = ds?.strictActionConfirmationFlow?.firstOrNull() ?: true

        _state.update {
            it.copy(
                activeAdapterName = adapterName,
                operationMode = mode,
                pauseReason = AgentPauseReason.NONE,
                guideHint = null
            )
        }

        val loop = PhoneUseAgentLoop(
            guardrailEngine = hardGuardrailEngine,
            captureCoordinator = screenCaptureCoordinator,
            overlayController = overlayController,
            liveForegroundPackageProvider = editionCapabilities.liveForegroundPackageProvider(),
            safetyGate = actionSafetyGate
        )
        activeAgentLoop = loop

        try {
            var lastSpokenPauseReason: AgentPauseReason? = null
            val result = loop.run(
                goal = goal,
                controller = controller,
                llmProvider = llmProvider,
                modelName = modelName,
                mode = mode,
                appResolver = appResolver,
                strictConfirmation = strictConfirm
            ) { update ->
                _state.update { cur ->
                    val nextLogs = if (!update.logLine.isNullOrBlank()) {
                        (cur.logMessages + update.logLine).takeLast(MAX_LOG_LINES)
                    } else {
                        cur.logMessages
                    }
                    cur.copy(
                        currentState = update.state,
                        currentStepIndex = update.stepIndex,
                        totalSteps = update.maxSteps,
                        pauseReason = update.pauseReason,
                        pendingApprovalDescription = update.pendingMessage,
                        guideHint = update.guideHint,
                        logMessages = nextLogs
                    )
                }
                if ((update.state == ExecutionState.HARD_PAUSED || update.state == ExecutionState.HANDOVER_USER) &&
                    !update.pendingMessage.isNullOrBlank() &&
                    lastSpokenPauseReason != update.pauseReason
                ) {
                    lastSpokenPauseReason = update.pauseReason
                    appendChatMessage(ChatRole.ASSISTANT, update.pendingMessage)
                    emitSpokenReply(update.pendingMessage, SpokenReplyMode.NONE)
                } else if (update.state == ExecutionState.RUNNING) {
                    lastSpokenPauseReason = null
                }
            }

            appendChatMessage(ChatRole.ASSISTANT, result.summary)
            appendLog("Closed-Loop Agent finished [${result.finalState}]: ${result.summary}")
            _state.update {
                it.copy(
                    currentState = result.finalState,
                    pauseReason = result.pauseReason,
                    pendingApprovalDescription = null,
                    guideHint = null
                )
            }
            emitSpokenReply(result.summary, SpokenReplyMode.FOLLOW_UP_3S)
            memoryRepository?.recordCheckpoint(goal, result.finalState.name, result.summary)
        } finally {
            activeAgentLoop = null
            overlayController.hideAll()
        }
    }

    private suspend fun executeRemainingSteps(
        task: String,
        controller: DeviceController,
        executionPlan: ExecutionPlan,
        startIndex: Int,
        initialObs: ScreenObservation,
        skipApprovalForFirst: Boolean
    ) {
        var currentObs = initialObs

        for (i in startIndex until executionPlan.steps.size) {
            val step = executionPlan.steps[i]
            val traceId = UUID.randomUUID().toString().take(8)
            val resolvedAction = resolveActionTarget(step, currentObs)

            val tool = Tool(
                name = resolvedAction.javaClass.simpleName,
                description = step.description,
                riskLevel = step.riskLevel
            )
            if (toolRegistry.getToolByName(tool.name) == null) toolRegistry.registerTool(tool)

            if (!autonomyPolicy.canExecuteTool(tool)) {
                _state.update {
                    it.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = (it.logMessages + "Policy denied tool '${tool.name}' at step ${step.stepId}.").takeLast(MAX_LOG_LINES)
                    )
                }
                return
            }

            if ((resolvedAction is UIAction.ReadActiveScreen || resolvedAction is UIAction.TakeScreenshot) &&
                !editionCapabilities.supportsPhoneAutomation
            ) {
                val msg = "Screen reading and automated screenshots are only available in Jarvis Power Edition."
                appendChatMessage(ChatRole.ASSISTANT, msg)
                _state.update {
                    it.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = (it.logMessages + msg).takeLast(MAX_LOG_LINES)
                    )
                }
                emitSpokenReply(msg, SpokenReplyMode.FOLLOW_UP_3S)
                return
            }

            // Shared Central Safety Gate — cannot be bypassed by skipApprovalForFirst or planner mode
            val livePkg = editionCapabilities.liveForegroundPackageProvider().invoke() ?: currentObs.packageName
            if (resolvedAction !is UIAction.PlaceCall) {
                val gateDecision = actionSafetyGate.evaluateAction(
                    action = resolvedAction,
                    context = SafetyContext(
                        foregroundPackage = livePkg,
                        observation = currentObs,
                        operationMode = _state.value.operationMode,
                        strictConfirmation = true,
                        userConfirmedThisAction = skipApprovalForFirst && i == startIndex
                    )
                )
                when (gateDecision) {
                    is SafetyGateDecision.StopTask -> {
                        appendChatMessage(ChatRole.ASSISTANT, gateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HARD_PAUSED,
                                pauseReason = gateDecision.reason,
                                pendingApprovalDescription = gateDecision.message,
                                logMessages = (it.logMessages + "SafetyGate stopped step ${step.stepId}: ${gateDecision.message}").takeLast(MAX_LOG_LINES)
                            )
                        }
                        emitSpokenReply(gateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.HandoverToUser -> {
                        appendChatMessage(ChatRole.ASSISTANT, gateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HANDOVER_USER,
                                pauseReason = AgentPauseReason.CAPTCHA_HANDOVER,
                                pendingApprovalDescription = gateDecision.message,
                                logMessages = (it.logMessages + "SafetyGate handover at step ${step.stepId}: ${gateDecision.message}").takeLast(MAX_LOG_LINES)
                            )
                        }
                        emitSpokenReply(gateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.DenyAction -> {
                        appendLog("SafetyGate denied step ${step.stepId}: ${gateDecision.reason}")
                        if (step.isOptional) continue
                        appendChatMessage(ChatRole.ASSISTANT, gateDecision.reason)
                        _state.update { it.copy(currentState = ExecutionState.FAILED) }
                        return
                    }
                    is SafetyGateDecision.RequireUserConfirmation -> {
                        pendingExecution = PendingExecution(task, controller, executionPlan, i, currentObs.computeFingerprint())
                        val approveMsg = "Approval required: ${gateDecision.reason} (${step.description}). Say ok or tap Approve."
                        appendChatMessage(ChatRole.ASSISTANT, approveMsg)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.WAITING_APPROVAL,
                                currentStepIndex = i + 1,
                                pendingApprovalDescription = "${step.description} (Risk: ${gateDecision.riskLevel})"
                            )
                        }
                        emitSpokenReply(approveMsg, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                    SafetyGateDecision.Allow -> Unit
                }
            }

            // Smart Voice-Driven Call Confirmation, Multi-Contact Disambiguation & Preferred Contact Memory!
            val callMode = memoryRepository?.systemMemoryDataStore?.callConfirmationModeFlow?.firstOrNull()
                ?.let { CallConfirmationMode.fromKey(it) } ?: CallConfirmationMode.CONFIRM_BEFORE_CALL
            if (resolvedAction is UIAction.PlaceCall && communicationToolsAdapter != null && !(skipApprovalForFirst && i == startIndex)) {
                val commTools = communicationToolsAdapter!!
                val aliasKey = resolvedAction.contactOrNumber.lowercase().trim()
                val matches = commTools.resolveContacts(resolvedAction.contactOrNumber)
                if (matches.isEmpty()) {
                    val errMsg = if (!commTools.hasContactsPermission()) {
                        "Contacts permission is required to call '${resolvedAction.contactOrNumber}'. Please grant Contacts permission in Settings."
                    } else {
                        "Could not find any contact matching '${resolvedAction.contactOrNumber}'."
                    }
                    appendLog("Response: $errMsg")
                    appendChatMessage(ChatRole.ASSISTANT, errMsg)
                    _state.update { it.copy(currentState = ExecutionState.FAILED, pendingApprovalDescription = null) }
                    emitSpokenReply(errMsg, SpokenReplyMode.FOLLOW_UP_3S)
                    return
                }
                val preferred = memoryRepository?.getPreferredContact(aliasKey)
                val preferredMatch = preferred?.let { pref ->
                    val prefDigits = pref.phoneNumber.filter { it.isDigit() }.takeLast(10)
                    matches.firstOrNull { it.phoneNumber.filter { d -> d.isDigit() }.takeLast(10) == prefDigits }
                }
                val isSavedPreferredDirect = callMode == CallConfirmationMode.DIRECT_CALL && preferredMatch != null
                val callGateDecision = actionSafetyGate.evaluateAction(
                    action = resolvedAction,
                    context = SafetyContext(
                        foregroundPackage = livePkg,
                        observation = currentObs,
                        operationMode = _state.value.operationMode,
                        strictConfirmation = true,
                        isSavedPreferredDirectCall = isSavedPreferredDirect
                    )
                )
                when (callGateDecision) {
                    is SafetyGateDecision.StopTask -> {
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HARD_PAUSED,
                                pauseReason = callGateDecision.reason,
                                pendingApprovalDescription = callGateDecision.message
                            )
                        }
                        emitSpokenReply(callGateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.HandoverToUser -> {
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HANDOVER_USER,
                                pauseReason = AgentPauseReason.CAPTCHA_HANDOVER,
                                pendingApprovalDescription = callGateDecision.message
                            )
                        }
                        emitSpokenReply(callGateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.DenyAction -> {
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.reason)
                        _state.update { it.copy(currentState = ExecutionState.FAILED) }
                        return
                    }
                    SafetyGateDecision.Allow,
                    is SafetyGateDecision.RequireUserConfirmation -> Unit
                }

                val chosenApp = resolvedAction.callApp ?: preferred?.lastUsedChannel?.takeIf { it != "sim" && resolvedAction.isVideoCall }
                val effectiveSim = resolvedAction.simHint ?: preferred?.lastSimHint
                val actionWord = if (resolvedAction.isVideoCall) "video call" else "call"
                val viaWord = when {
                    !chosenApp.isNullOrBlank() -> " on $chosenApp"
                    !effectiveSim.isNullOrBlank() -> " via $effectiveSim"
                    else -> ""
                }

                when {
                    // Single match or remembered preferred contact
                    preferredMatch != null || matches.size == 1 -> {
                        val targetContact = preferredMatch ?: matches.first()
                        // Direct Call allowed ONLY when ActionSafetyGate returns Allow (saved preferred contact in DIRECT_CALL mode)
                        if (callGateDecision is SafetyGateDecision.Allow && isSavedPreferredDirect) {
                            executeResolvedVoiceCall(targetContact, aliasKey, effectiveSim, chosenApp, resolvedAction.isVideoCall)
                            return
                        }
                        val numHint = VoiceConfirmationParser.formatSpokenNumberHint(targetContact.phoneNumber)
                        val prompt = "Should I $actionWord ${targetContact.displayName}, $numHint$viaWord? Say ok to call or cancel."
                        pendingVoiceCall = PendingVoiceCall.Confirm(targetContact, aliasKey, effectiveSim, chosenApp, resolvedAction.isVideoCall)
                        appendLog("Voice confirmation: $prompt")
                        appendChatMessage(ChatRole.ASSISTANT, prompt)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.WAITING_APPROVAL,
                                currentStepIndex = i + 1,
                                pendingApprovalDescription = prompt
                            )
                        }
                        emitSpokenReply(prompt, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                    // Multiple contacts match and no preferred choice saved yet
                    else -> {
                        val shown = matches.take(4)
                        val optionsText = shown.mapIndexed { idx, c ->
                            "${idx + 1}: ${c.displayName} (${c.typeLabel}, ${VoiceConfirmationParser.formatSpokenNumberHint(c.phoneNumber)})"
                        }.joinToString(". ")
                        val prompt = "I found ${shown.size} contacts for ${resolvedAction.contactOrNumber}. $optionsText. Which one should I $actionWord?"
                        pendingVoiceCall = PendingVoiceCall.Disambiguate(shown, aliasKey, effectiveSim, chosenApp, resolvedAction.isVideoCall)
                        appendLog("Voice disambiguation: $prompt")
                        appendChatMessage(ChatRole.ASSISTANT, prompt)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.WAITING_APPROVAL,
                                currentStepIndex = i + 1,
                                pendingApprovalDescription = prompt
                            )
                        }
                        emitSpokenReply(prompt, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                }
            } else if (resolvedAction is UIAction.PlaceCall) {
                val callGateDecision = actionSafetyGate.evaluateAction(
                    action = resolvedAction,
                    context = SafetyContext(
                        foregroundPackage = livePkg,
                        observation = currentObs,
                        operationMode = _state.value.operationMode,
                        strictConfirmation = true,
                        userConfirmedThisAction = skipApprovalForFirst && i == startIndex
                    )
                )
                when (callGateDecision) {
                    is SafetyGateDecision.StopTask -> {
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HARD_PAUSED,
                                pauseReason = callGateDecision.reason,
                                pendingApprovalDescription = callGateDecision.message,
                                logMessages = (it.logMessages + "SafetyGate stopped step ${step.stepId}: ${callGateDecision.message}").takeLast(MAX_LOG_LINES)
                            )
                        }
                        emitSpokenReply(callGateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.HandoverToUser -> {
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.message)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.HANDOVER_USER,
                                pauseReason = AgentPauseReason.CAPTCHA_HANDOVER,
                                pendingApprovalDescription = callGateDecision.message,
                                logMessages = (it.logMessages + "SafetyGate handover at step ${step.stepId}: ${callGateDecision.message}").takeLast(MAX_LOG_LINES)
                            )
                        }
                        emitSpokenReply(callGateDecision.message, SpokenReplyMode.NONE)
                        return
                    }
                    is SafetyGateDecision.DenyAction -> {
                        appendLog("SafetyGate denied step ${step.stepId}: ${callGateDecision.reason}")
                        if (step.isOptional) continue
                        appendChatMessage(ChatRole.ASSISTANT, callGateDecision.reason)
                        _state.update { it.copy(currentState = ExecutionState.FAILED) }
                        return
                    }
                    is SafetyGateDecision.RequireUserConfirmation -> {
                        pendingExecution = PendingExecution(task, controller, executionPlan, i, currentObs.computeFingerprint())
                        val approveMsg = "Approval required: ${callGateDecision.reason} (${step.description}). Say ok or tap Approve."
                        appendChatMessage(ChatRole.ASSISTANT, approveMsg)
                        _state.update {
                            it.copy(
                                currentState = ExecutionState.WAITING_APPROVAL,
                                currentStepIndex = i + 1,
                                pendingApprovalDescription = "${step.description} (Risk: ${callGateDecision.riskLevel})"
                            )
                        }
                        emitSpokenReply(approveMsg, SpokenReplyMode.CONFIRMATION_LISTEN)
                        return
                    }
                    SafetyGateDecision.Allow -> Unit
                }
            }

            val needsApproval = if (resolvedAction is UIAction.PlaceCall) {
                callMode == CallConfirmationMode.CONFIRM_BEFORE_CALL
            } else {
                autonomyPolicy.shouldRequireUserApproval(tool) || step.requiresUserApproval
            }

            val shouldSkipApproval = skipApprovalForFirst && i == startIndex
            if (!shouldSkipApproval && needsApproval) {
                pendingExecution = PendingExecution(task, controller, executionPlan, i, currentObs.computeFingerprint())
                val approveMsg = "Approval required: ${step.description}. Say ok or tap Approve."
                appendChatMessage(ChatRole.ASSISTANT, approveMsg)
                _state.update {
                    it.copy(
                        currentState = ExecutionState.WAITING_APPROVAL,
                        currentStepIndex = i + 1,
                        pendingApprovalDescription = "${step.description} (Risk: ${step.riskLevel})",
                        logMessages = (it.logMessages +
                            "High-risk action requires user approval: ${step.description} (Risk: ${step.riskLevel})")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                emitSpokenReply(approveMsg, SpokenReplyMode.CONFIRMATION_LISTEN)
                return
            }

            val precheck = verificationEngine.verifyPrecondition(step, currentObs)
            if (!precheck.verified && !isNativeInstantAction(resolvedAction)) {
                if (step.isOptional) {
                    appendLog("Skipping optional step ${step.stepId} (${step.description}): ${precheck.reason}")
                    continue
                }
                val failMsg = "Couldn't complete step ${step.stepId} (${step.description}): ${precheck.reason}"
                appendChatMessage(ChatRole.ASSISTANT, failMsg)
                _state.update {
                    it.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = (it.logMessages + "Task execution failed at step ${step.stepId}: TARGET_NOT_FOUND (${precheck.reason}).")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                emitSpokenReply(failMsg, SpokenReplyMode.FOLLOW_UP_3S)
                return
            }

            _state.update {
                it.copy(
                    currentState = ExecutionState.RUNNING,
                    currentStepIndex = i + 1,
                    pendingApprovalDescription = null,
                    logMessages = (it.logMessages +
                        "Step ${step.stepId}/${executionPlan.steps.size} [$traceId]: Executing -> ${formatAction(resolvedAction)}")
                        .takeLast(MAX_LOG_LINES)
                )
            }

            val (actionResult, toolMessage) = executeNativeOrControllerAction(
                action = resolvedAction,
                controller = controller,
                currentObs = currentObs,
                traceId = traceId,
                userConfirmedThisAction = shouldSkipApproval
            )
            appendLog("Action result status: ${actionResult.status}, errorCode: ${actionResult.errorCode}")
            if (!toolMessage.isNullOrBlank()) {
                appendLog("Response: $toolMessage")
                appendChatMessage(ChatRole.ASSISTANT, toolMessage)
                val isBriefToggle = resolvedAction is UIAction.ToggleFlashlight ||
                    resolvedAction is UIAction.AdjustVolume ||
                    resolvedAction is UIAction.TakeScreenshot ||
                    resolvedAction is UIAction.SystemGlobal
                emitSpokenReply(toolMessage, SpokenReplyMode.FOLLOW_UP_3S, isInstantToggle = isBriefToggle)
            }

            if (actionResult.status != ExecutionState.COMPLETED) {
                if (step.isOptional) {
                    appendLog("Optional step ${step.stepId} skipped (${actionResult.errorCode}).")
                    continue
                }
                val finalState = if (actionResult.status == ExecutionState.CANCELLED) ExecutionState.CANCELLED else ExecutionState.FAILED
                val failMsg = toolMessage?.takeIf { it.isNotBlank() }
                    ?: "Couldn't complete step ${step.stepId} (${step.description}): ${actionResult.errorCode}."
                if (toolMessage.isNullOrBlank()) {
                    appendChatMessage(ChatRole.ASSISTANT, failMsg)
                    emitSpokenReply(failMsg, SpokenReplyMode.FOLLOW_UP_3S)
                }
                _state.update {
                    it.copy(
                        currentState = finalState,
                        logMessages = (it.logMessages +
                            "Task execution failed at step ${step.stepId} with status=${actionResult.status}, error=${actionResult.errorCode}.")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                return
            }

            // Skip screen-stability verification for instant native actions (flashlight, web search, read screen, etc.)
            if (isNativeInstantAction(resolvedAction)) {
                memoryRepository?.recordPlanStep(step.stepId, step.description, "COMPLETED")
                continue
            }

            _state.update {
                it.copy(
                    currentState = ExecutionState.VERIFYING,
                    logMessages = (it.logMessages + "Step ${step.stepId}: Waiting for screen stability & verifying...")
                        .takeLast(MAX_LOG_LINES)
                )
            }
            if (step.settleDelayMs > 0L) delay(step.settleDelayMs)
            val isStable = controller.waitForStableScreen(2500L)
            val postObservation = controller.observeScreen()
            updateContextSnapshot(task, postObservation)

            val verification = verificationEngine.verifyPostcondition(step, currentObs, postObservation, actionResult)
            appendLog("Post-observation: ${postObservation.elements.size} elements. Stable: $isStable. Verified: ${verification.verified} (${verification.reason})")

            if (!verification.verified) {
                if (step.isOptional) {
                    currentObs = postObservation
                    continue
                }
                val failMsg = "Couldn't verify step ${step.stepId}: ${verification.reason}"
                appendChatMessage(ChatRole.ASSISTANT, failMsg)
                _state.update {
                    it.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = (it.logMessages + "Task execution failed: postcondition verification failed (${verification.reason}).")
                            .takeLast(MAX_LOG_LINES)
                    )
                }
                emitSpokenReply(failMsg, SpokenReplyMode.FOLLOW_UP_3S)
                return
            }
            memoryRepository?.recordPlanStep(step.stepId, step.description, "COMPLETED")
            currentObs = postObservation
        }

        if (executionPlan.steps.none { isNativeInstantAction(it.action) }) {
            appendChatMessage(ChatRole.ASSISTANT, "Done: $task")
            emitSpokenReply("Done.", SpokenReplyMode.FOLLOW_UP_3S, isInstantToggle = true)
        }
        _state.update {
            it.copy(
                currentState = ExecutionState.COMPLETED,
                pendingApprovalDescription = null,
                logMessages = (it.logMessages + "Task completed successfully.").takeLast(MAX_LOG_LINES)
            )
        }
        memoryRepository?.recordCheckpoint(task, "COMPLETED", "Task completed successfully")
    }

    private fun isNativeInstantAction(action: UIAction): Boolean = when (action) {
        is UIAction.ToggleFlashlight,
        is UIAction.AdjustVolume,
        is UIAction.SetAlarm,
        is UIAction.SetTimer,
        is UIAction.OpenSettingsPanel,
        is UIAction.PlaceCall,
        is UIAction.SendSms,
        is UIAction.SendWhatsAppMessage,
        is UIAction.OpenMapsNavigation,
        is UIAction.InAppWebSearch,
        is UIAction.ReadActiveScreen,
        is UIAction.TakeScreenshot,
        is UIAction.SystemGlobal,
        is UIAction.PlayMedia,
        is UIAction.SearchInApp -> true
        else -> false
    }

    private suspend fun executeNativeOrControllerAction(
        action: UIAction,
        controller: DeviceController,
        currentObs: ScreenObservation,
        traceId: String,
        userConfirmedThisAction: Boolean = false
    ): Pair<ActionResult, String?> {
        val sysTools = systemToolsAdapter
        val commTools = communicationToolsAdapter
        val livePkg = editionCapabilities.liveForegroundPackageProvider().invoke() ?: currentObs.packageName
        val baseSafetyCtx = SafetyContext(
            foregroundPackage = livePkg,
            observation = currentObs,
            operationMode = _state.value.operationMode,
            strictConfirmation = true,
            userConfirmedThisAction = userConfirmedThisAction
        )
        return when (action) {
            is UIAction.TakeScreenshot -> {
                if (!editionCapabilities.supportsPhoneAutomation) {
                    return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to
                        "Automated screenshots require Jarvis Power Edition."
                }
                val res = controller.takeScreenshot()
                val msg = if (res.status == ExecutionState.COMPLETED) "Screenshot captured." else "Could not take screenshot (${res.errorCode}). Ensure Accessibility Service is enabled."
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SystemGlobal -> {
                val res = controller.performSystemGlobal(action.action)
                res.copy(traceId = traceId) to if (res.status == ExecutionState.COMPLETED) "Performed ${action.action}." else "Could not perform ${action.action}."
            }
            is UIAction.ToggleFlashlight -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.toggleFlashlight(action.enabled)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.AdjustVolume -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.adjustVolume(action.direction, action.stream)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SetAlarm -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.setAlarm(action.hour, action.minute, action.label)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SetTimer -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.setTimer(action.seconds, action.label)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.OpenSettingsPanel -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.openSettingsPanel(action.panel)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.OpenMapsNavigation -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg) = sysTools.openMapsNavigation(action.destination)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.PlaceCall -> {
                if (commTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "Communication tools unavailable."
                val (res, msg) = if (!action.callApp.isNullOrBlank()) {
                    val match = commTools.resolveContact(action.contactOrNumber)
                        ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND, traceId = traceId) to
                            "Could not find a contact matching '${action.contactOrNumber}'."
                    commTools.placeVoipOrVideoCall(match, action.callApp, action.isVideoCall, appResolver)
                } else {
                    commTools.placeCall(action.contactOrNumber, action.simHint)
                }
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SendSms -> {
                if (commTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "Communication tools unavailable."
                val (res, msg) = commTools.sendSms(action.contactOrNumber, action.message)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SendWhatsAppMessage -> {
                if (commTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "Communication tools unavailable."
                val (res, msg, _) = commTools.openWhatsAppMessage(action.contact, action.message, appResolver)
                res.copy(traceId = traceId) to msg
            }
            is UIAction.LaunchTarget -> {
                val res = when (val outcome = guardedActionDispatcher.dispatch(controller, action, context = baseSafetyCtx)) {
                    is GuardedDispatchOutcome.Executed -> outcome.result
                    is GuardedDispatchOutcome.Blocked -> guardedActionDispatcher.blockedActionResult(outcome.decision, traceId)
                }.let { r -> if (r.traceId.isBlank()) r.copy(traceId = traceId) else r }
                res to null
            }
            is UIAction.PlayMedia -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val defaultMusicPkg = memoryRepository?.systemMemoryDataStore?.defaultMusicAppFlow?.firstOrNull()
                val (res, msg, followUpPkg) = sysTools.playMedia(action.query, action.appNameOrPackage, defaultMusicPkg, appResolver)
                if (followUpPkg == "com.google.android.youtube" && res.status == ExecutionState.COMPLETED) {
                    appendLog("YouTube search opened for '${action.query}'; attempting auto-play of first result...")
                    kotlinx.coroutines.delay(1800L)
                    val liveObs = controller.observeScreen()
                    val firstVideoStep = PlanStep(
                        stepId = 99,
                        description = "Tap first matching video result for '${action.query}'",
                        action = UIAction.Tap(
                            UiTarget(
                                contentDescription = action.query,
                                alternativeLabels = listOf("video", "Play", action.query)
                            )
                        ),
                        targetHint = StepTargetHint.FIRST_VIDEO_RESULT
                    )
                    val tapAction = resolveActionTarget(firstVideoStep, liveObs)
                    val tapOutcome = guardedActionDispatcher.dispatch(
                        controller = controller,
                        action = tapAction,
                        context = SafetyContext(
                            foregroundPackage = editionCapabilities.liveForegroundPackageProvider().invoke() ?: liveObs.packageName,
                            observation = liveObs,
                            strictConfirmation = true
                        )
                    )
                    when (tapOutcome) {
                        is GuardedDispatchOutcome.Executed -> if (tapOutcome.result.status == ExecutionState.COMPLETED) {
                            return tapOutcome.result.copy(traceId = traceId) to "Playing '${action.query}' on YouTube."
                        }
                        is GuardedDispatchOutcome.Blocked -> {
                            return guardedActionDispatcher.blockedActionResult(tapOutcome.decision, traceId) to
                                safetyDecisionMessage(tapOutcome.decision)
                        }
                    }
                }
                res.copy(traceId = traceId) to msg
            }
            is UIAction.SearchInApp -> {
                if (sysTools == null) return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to "System tools unavailable."
                val (res, msg, pkg) = sysTools.launchAppWithSearch(action.appNameOrPackage, action.query, appResolver)
                
                // Fallback for non-native search apps (like Blinkit, Swiggy)
                if (pkg != null && res.status == ExecutionState.COMPLETED && msg.startsWith("Opened ") && 
                    !msg.contains("YouTube") && !msg.contains("Chrome") && !msg.contains("Google") && !msg.contains("ChatGPT")) {
                    
                    appendLog("Generic app launched. Executing manual search fallback...")
                    kotlinx.coroutines.delay(1500L) // Wait for app to render
                    
                    // Tap search bar only after passing GuardedActionDispatcher
                    val liveObsForSearch = try { controller.observeScreen() } catch (_: Exception) { currentObs }
                    val tapTarget = UiTarget(text = "Search", viewIdResourceName = "search")
                    val tapAction = UIAction.Tap(tapTarget)
                    val searchSafetyCtx = SafetyContext(
                        foregroundPackage = editionCapabilities.liveForegroundPackageProvider().invoke() ?: liveObsForSearch.packageName,
                        observation = liveObsForSearch,
                        strictConfirmation = true
                    )
                    val tapOutcome = guardedActionDispatcher.dispatch(
                        controller = controller,
                        action = tapAction,
                        context = searchSafetyCtx
                    )
                    if (tapOutcome is GuardedDispatchOutcome.Blocked) {
                        return guardedActionDispatcher.blockedActionResult(tapOutcome.decision, traceId) to
                            safetyDecisionMessage(tapOutcome.decision)
                    }
                    
                    kotlinx.coroutines.delay(1000L)
                    
                    // Input the text and submit through GuardedActionDispatcher
                    val postTapObs = try { controller.observeScreen() } catch (_: Exception) { liveObsForSearch }
                    val inputAction = UIAction.InputText(action.query, UiTarget(), submit = true)
                    val inputOutcome = guardedActionDispatcher.dispatch(
                        controller = controller,
                        action = inputAction,
                        context = SafetyContext(
                            foregroundPackage = editionCapabilities.liveForegroundPackageProvider().invoke() ?: postTapObs.packageName,
                            observation = postTapObs,
                            strictConfirmation = true
                        )
                    )
                    when (inputOutcome) {
                        is GuardedDispatchOutcome.Blocked -> {
                            return guardedActionDispatcher.blockedActionResult(inputOutcome.decision, traceId) to
                                safetyDecisionMessage(inputOutcome.decision)
                        }
                        is GuardedDispatchOutcome.Executed -> {
                            if (inputOutcome.result.status == ExecutionState.COMPLETED) {
                                return inputOutcome.result.copy(traceId = traceId) to
                                    "Searched '${action.query}' manually in ${action.appNameOrPackage}."
                            }
                        }
                    }
                }
                
                res.copy(traceId = traceId) to msg
            }
            is UIAction.InAppWebSearch -> {
                val engineKey = memoryRepository?.systemMemoryDataStore?.defaultSearchEngineFlow?.firstOrNull()
                val engine = SearchEngine.fromKey(engineKey)
                appendLog("Searching '${action.query}' in-app using ${engine.label}...")
                val searchResult = if (LocalWeatherHelper.isLocalWeatherQuery(action.query) && appContext != null) {
                    LocalWeatherHelper.searchLocalWeather(appContext!!, engine)
                } else {
                    WebSearchTool.search(action.query, engine)
                }
                val activeLlm = getActiveLlmProvider()
                val contextText = buildString {
                    if (searchResult.summary.isNotBlank()) appendLine(searchResult.summary)
                    searchResult.snippets.take(3).forEach { appendLine("- $it") }
                    searchResult.sourceUrl?.let { appendLine("Source: $it") }
                }
                val finalAnswer = if (activeLlm != null && !activeLlm.isLocal && contextText.isNotBlank()) {
                    try {
                        activeLlm.generateResponse(
                            prompt = "Question: ${action.query}\n\nSearch Results (${engine.label}):\n$contextText\n\nAnswer concisely and invite follow-up discussion.",
                            options = LlmOptions(temperature = 0.4f, modelName = memoryRepository?.systemMemoryDataStore?.cloudModelNameFlow?.firstOrNull())
                        )
                    } catch (_: Exception) {
                        contextText.ifBlank { "No instant results found for '${action.query}' on ${engine.label}." }
                    }
                } else {
                    contextText.ifBlank { "No instant results found for '${action.query}' on ${engine.label}." }
                }
                recordConversationTurn(action.query, finalAnswer)
                ActionResult(ExecutionState.COMPLETED, traceId = traceId) to finalAnswer
            }
            is UIAction.ReadActiveScreen -> {
                if (!editionCapabilities.supportsPhoneAutomation) {
                    return ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE, traceId = traceId) to
                        "Screen reading requires Jarvis Power Edition."
                }
                val readSafety = actionSafetyGate.evaluateScreenForReadOrCapture(
                    observation = currentObs,
                    liveForegroundPackage = editionCapabilities.liveForegroundPackageProvider().invoke()
                )
                if (readSafety !is SafetyGateDecision.Allow) {
                    return ActionResult(ExecutionState.HARD_PAUSED, ErrorCode.PERMISSION_NOT_GRANTED, traceId = traceId) to
                        safetyDecisionMessage(readSafety)
                }
                val screenText = currentObs.elements
                    .mapNotNull { it.text ?: it.contentDescription }
                    .filter { it.isNotBlank() && it != "[REDACTED]" }
                    .distinct()
                    .take(40)
                    .joinToString("\n")
                if (screenText.isBlank()) {
                    return ActionResult(ExecutionState.FAILED, ErrorCode.OBSERVATION_UNAVAILABLE, traceId = traceId) to
                        "No readable text detected on screen."
                }
                val activeLlm = getActiveLlmProvider()
                val reply = if (activeLlm != null && !activeLlm.isLocal) {
                    try {
                        activeLlm.generateResponse(
                            prompt = "Summarize the key text visible on my Android screen:\n$screenText",
                            options = LlmOptions(temperature = 0.3f, modelName = memoryRepository?.systemMemoryDataStore?.cloudModelNameFlow?.firstOrNull())
                        )
                    } catch (_: Exception) {
                        screenText.take(600)
                    }
                } else {
                    screenText.take(600)
                }
                recordConversationTurn("Read active screen", reply)
                ActionResult(ExecutionState.COMPLETED, traceId = traceId) to reply
            }
            else -> {
                val res = when (val outcome = guardedActionDispatcher.dispatch(controller, action, context = baseSafetyCtx)) {
                    is GuardedDispatchOutcome.Executed -> outcome.result
                    is GuardedDispatchOutcome.Blocked -> guardedActionDispatcher.blockedActionResult(outcome.decision, traceId)
                }.let { r -> if (r.traceId.isBlank()) r.copy(traceId = traceId) else r }
                res to null
            }
        }
    }

    private fun safetyDecisionMessage(decision: SafetyGateDecision): String = when (decision) {
        is SafetyGateDecision.StopTask -> decision.message
        is SafetyGateDecision.HandoverToUser -> decision.message
        is SafetyGateDecision.DenyAction -> decision.reason
        is SafetyGateDecision.RequireUserConfirmation -> decision.reason
        SafetyGateDecision.Allow -> ""
    }

    private fun resolveActionTarget(step: PlanStep, liveObs: ScreenObservation): UIAction {
        val action = step.action
        if (action is UIAction.LaunchTarget) {
            return UIAction.LaunchTarget(appResolver.resolvePackageName(action.packageName) ?: action.packageName)
        }
        val hint = step.targetHint ?: return action
        if (liveObs.elements.isEmpty()) return action

        return when (hint) {
            StepTargetHint.FIRST_VIDEO_RESULT -> if (action is UIAction.Tap) {
                val query = action.target.text ?: action.target.contentDescription.orEmpty()
                val bestVideo = liveObs.elements.firstOrNull { elem ->
                    elem.isVisible && elem.isEnabled && elem.isClickable && !elem.bounds.isEmpty &&
                        elem.bounds.top > liveObs.screenHeight * 0.14 && elem.bounds.height() > 140 &&
                        elem.bounds.width() > liveObs.screenWidth * 0.5 &&
                        elem.contentDescription?.contains("Ad", ignoreCase = true) != true &&
                        (query.isBlank() ||
                            elem.contentDescription?.contains(query, ignoreCase = true) == true ||
                            elem.text?.contains(query, ignoreCase = true) == true ||
                            elem.contentDescription?.contains("minutes", ignoreCase = true) == true)
                }
                if (bestVideo != null) action.copy(target = UiTarget(bestVideo.text, bestVideo.viewIdResourceName, bestVideo.contentDescription, bounds = bestVideo.bounds)) else action
            } else action

            StepTargetHint.SEARCH_INPUT_FIELD -> if (action is UIAction.InputText) {
                val editable = liveObs.elements.firstOrNull { it.isVisible && it.isEnabled && it.isEditable && it.isFocused }
                    ?: liveObs.elements.firstOrNull { it.isVisible && it.isEnabled && it.isEditable }
                if (editable != null) action.copy(target = UiTarget(viewIdResourceName = editable.viewIdResourceName, contentDescription = editable.contentDescription, bounds = editable.bounds)) else action
            } else action

            StepTargetHint.YOUTUBE_SEARCH_BUTTON,
            StepTargetHint.GENERIC_SEARCH_BUTTON,
            StepTargetHint.CAMERA_PHOTO_MODE,
            StepTargetHint.CAMERA_SHUTTER_BUTTON,
            StepTargetHint.CAMERA_VIDEO_MODE,
            StepTargetHint.CAMERA_RECORD_BUTTON -> if (action is UIAction.Tap) {
                val labels = action.target.allCandidateLabels()
                val matched = liveObs.elements.firstOrNull { elem ->
                    elem.isVisible && elem.isEnabled && (
                        (action.target.viewIdResourceName != null && elem.viewIdResourceName?.contains(action.target.viewIdResourceName, ignoreCase = true) == true) ||
                            labels.any { label ->
                                elem.contentDescription?.contains(label, ignoreCase = true) == true ||
                                    elem.text?.contains(label, ignoreCase = true) == true
                            }
                        )
                }
                if (matched != null) action.copy(target = action.target.copy(text = matched.text ?: action.target.text, contentDescription = matched.contentDescription ?: action.target.contentDescription, viewIdResourceName = matched.viewIdResourceName ?: action.target.viewIdResourceName, bounds = matched.bounds)) else action
            } else action
        }
    }

    fun cancelTask() {
        val isPausedOrWaiting = _state.value.currentState in setOf(
            ExecutionState.WAITING_APPROVAL,
            ExecutionState.HARD_PAUSED,
            ExecutionState.HANDOVER_USER
        )
        if (activeJob?.isActive == true || isPausedOrWaiting || activeAgentLoop != null || activeComparisonRunner != null) {
            val currentTask = _state.value.currentTask
            pendingExecution = null
            pendingVoiceCall = null
            pendingComparisonClarification = null
            activeAgentLoop?.resolvePause(PauseResolution.CANCEL)
            activeAgentLoop = null
            activeComparisonRunner?.resolvePause(PauseResolution.CANCEL)
            activeComparisonRunner = null
            overlayController.hideAll()
            activeJob?.cancel()
            _state.update {
                it.copy(
                    currentState = ExecutionState.CANCELLED,
                    pendingApprovalDescription = null,
                    comparisonProgressText = null,
                    awaitingComparisonClarification = false,
                    pauseReason = AgentPauseReason.NONE,
                    guideHint = null,
                    streamingResponse = "",
                    logMessages = (it.logMessages + "Task was cancelled by user.").takeLast(MAX_LOG_LINES)
                )
            }
            viewModelScope.launch { memoryRepository?.recordCheckpoint(currentTask, "CANCELLED", "Task cancelled by user") }
        }
    }

    override fun onCleared() {
        super.onCleared()
    }

    private fun formatAction(action: UIAction): String = when (action) {
        is UIAction.Tap -> "Tap(target=${action.target.text ?: action.target.contentDescription ?: action.target.viewIdResourceName ?: "target"})"
        is UIAction.TapNormalized -> "TapXY(${action.xNorm}, ${action.yNorm})"
        is UIAction.GuideHighlight -> "Guide(${action.label})"
        is UIAction.HandoverUser -> "Handover(${action.reasonType})"
        is UIAction.RequestScreenshot -> "RequestScreenshot(${action.reason})"
        is UIAction.OpenWebUrl -> "OpenWebUrl(${action.url})"
        is UIAction.RecordFinding -> "RecordFinding(${action.title}, ₹${action.priceInr ?: "-"})"
        is UIAction.OldCartFound -> "OldCartFound(${action.summary})"
        is UIAction.LoginWall -> "LoginWall(${action.message})"
        is UIAction.LongPress -> "LongPress(target=${action.target.text ?: action.target.contentDescription ?: "target"})"
        is UIAction.InputText -> {
            val lowerTarget = action.target.allCandidateLabels().joinToString(" ").lowercase()
            val safeText = if (lowerTarget.contains("password") || lowerTarget.contains("pin") || lowerTarget.contains("otp")) "[REDACTED]" else action.text
            "InputText(text=$safeText, submit=${action.submit})"
        }
        is UIAction.Swipe -> "Swipe((${action.startX},${action.startY})->(${action.endX},${action.endY}))"
        is UIAction.Scroll -> "Scroll(forward=${action.forward})"
        is UIAction.PressBack -> "PressBack"
        is UIAction.LaunchTarget -> "LaunchTarget(package=${action.packageName})"
        is UIAction.TakeScreenshot -> "TakeScreenshot"
        is UIAction.SystemGlobal -> "SystemGlobal(${action.action})"
        is UIAction.ToggleFlashlight -> "ToggleFlashlight(enabled=${action.enabled})"
        is UIAction.AdjustVolume -> "AdjustVolume(${action.direction}, ${action.stream})"
        is UIAction.SetAlarm -> "SetAlarm(${"%02d:%02d".format(action.hour, action.minute)})"
        is UIAction.SetTimer -> "SetTimer(${action.seconds}s)"
        is UIAction.OpenSettingsPanel -> "OpenSettingsPanel(${action.panel})"
        is UIAction.PlaceCall -> "PlaceCall(${action.contactOrNumber}, sim=${action.simHint ?: "default"})"
        is UIAction.SendSms -> "SendSms(${action.contactOrNumber})"
        is UIAction.SendWhatsAppMessage -> "SendWhatsApp(${action.contact})"
        is UIAction.OpenMapsNavigation -> "Navigate(${action.destination})"
        is UIAction.PlayMedia -> "PlayMedia('${action.query}', app=${action.appNameOrPackage ?: "default"})"
        is UIAction.SearchInApp -> "SearchInApp(${action.appNameOrPackage}, '${action.query}')"
        is UIAction.InAppWebSearch -> "InAppWebSearch('${action.query}')"
        is UIAction.ReadActiveScreen -> "ReadActiveScreen"
    }

    companion object {
        private const val MAX_LOG_LINES = 200
        private const val MAX_CHAT_MESSAGES = 100
    }
}
