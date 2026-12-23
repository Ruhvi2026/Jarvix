package com.example.jarvix

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.example.jarvix.accessibility.JarvixAccessibilityService
import com.example.jarvix.data.database.MemoryDatabase
import com.example.jarvix.data.datastore.CallConfirmationMode
import com.example.jarvix.data.datastore.SearchEngine
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.MobileRunBridgeAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.device.app.PackageManagerAppResolver
import com.example.jarvix.device.audio.AssistantEarconPlayer
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.controller.ExecutionRouter
import com.example.jarvix.device.stt.AndroidNativeSttProvider
import com.example.jarvix.device.stt.GoogleVoiceSttProvider
import com.example.jarvix.device.stt.SttManager
import com.example.jarvix.device.stt.WhisperSttProvider
import com.example.jarvix.device.tools.CommunicationToolsAdapter
import com.example.jarvix.device.tools.SystemToolsAdapter
import com.example.jarvix.device.tts.TtsManager
import com.example.jarvix.service.JarvixTileService
import com.example.jarvix.service.WakeWordService
import com.example.jarvix.ui.onboarding.OnboardingScreen
import com.example.jarvix.domain.autonomy.AutonomyMode
import com.example.jarvix.domain.autonomy.AutonomyPolicy
import com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.provider.AIProviderManager
import com.example.jarvix.domain.provider.CloudGatewayLlmProvider
import com.example.jarvix.domain.provider.DefaultAIProviderManager
import com.example.jarvix.domain.provider.LocalOnDeviceLlmProvider
import com.example.jarvix.domain.provider.ProviderHealth
import com.example.jarvix.domain.provider.SttCallback
import com.example.jarvix.domain.provider.SttError
import com.example.jarvix.domain.provider.SttResult
import com.example.jarvix.domain.provider.fake.FakeSttProvider
import com.example.jarvix.orchestrator.AIOrchestrator
import com.example.jarvix.orchestrator.ChatMessage
import com.example.jarvix.orchestrator.ChatRole
import com.example.jarvix.orchestrator.SpokenReplyMode
import com.example.jarvix.ui.theme.JarvixTheme
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.jarvix.domain.provider.ValidationProgressState
import com.example.jarvix.domain.provider.ValidationStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

// Navigation 3 Routes
sealed interface Route
data object OnboardingRoute : Route
data object DashboardRoute : Route
data class ChatRoute(val chatId: String = "general") : Route
data object SettingsRoute : Route

class MainActivity : ComponentActivity() {
    private val voiceLaunchTrigger = mutableIntStateOf(0)
    private val pendingWakeCommand = mutableStateOf<String?>(null)

    private fun consumeWakeIntent(intent: Intent?) {
        if (intent == null) return
        val cmd = intent.getStringExtra(JarvixTileService.EXTRA_INITIAL_COMMAND)?.trim()
        if (!cmd.isNullOrEmpty()) {
            intent.removeExtra(JarvixTileService.EXTRA_INITIAL_COMMAND)
            pendingWakeCommand.value = cmd
            return
        }
        if (intent.getBooleanExtra(JarvixTileService.EXTRA_START_VOICE, false)) {
            intent.removeExtra(JarvixTileService.EXTRA_START_VOICE)
            voiceLaunchTrigger.intValue += 1
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeWakeIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        consumeWakeIntent(intent)
        enableEdgeToEdge()
        setContent {
            JarvixTheme(darkTheme = true, dynamicColor = false) {
                val appContext = applicationContext
                val mainOrchestrator: AIOrchestrator = viewModel()
                val providerManager = remember { createDefaultProviderManager(appContext) }
                val sttManager = remember(providerManager) {
                    SttManager(providers = providerManager.getSttProviders())
                }
                val autonomyPolicy = remember { DefaultAutonomyPolicy() }
                val memoryRepository = remember {
                    val db = MemoryDatabase.getDatabase(appContext)
                    MemoryRepository(
                        workingMemoryDao = db.workingMemoryDao(),
                        episodicMemoryDao = db.episodicMemoryDao(),
                        semanticMemoryDao = db.semanticMemoryDao(),
                        proceduralMemoryDao = db.proceduralMemoryDao(),
                        systemMemoryDataStore = SystemMemoryDataStore(appContext),
                        database = db,
                        preferredContactDao = db.preferredContactDao()
                    )
                }
                val appResolver = remember { PackageManagerAppResolver(appContext) }
                val accessibilityAdapter = remember { AccessibilityDeviceAdapter() }
                val shizukuAdapter = remember { ShizukuDeviceAdapter() }
                val mobileRunAdapter = remember { MobileRunBridgeAdapter() }
                val executionRouter = remember {
                    ExecutionRouter(
                        accessibilityAdapter = accessibilityAdapter,
                        shizukuAdapter = shizukuAdapter,
                        mobileRunBridgeAdapter = mobileRunAdapter
                    )
                }
                val systemToolsAdapter = remember { SystemToolsAdapter(appContext) }
                val communicationToolsAdapter = remember { CommunicationToolsAdapter(appContext) }
                val callStateMonitor = remember { CallStateMonitor(appContext) }
                val earconPlayer = remember { AssistantEarconPlayer() }
                val ttsManager = remember(callStateMonitor) { TtsManager(appContext, callStateMonitor) }
                val currentVoiceTrigger by voiceLaunchTrigger

                val backStack = remember { mutableStateListOf<Any>(DashboardRoute) }
                var checkedOnboarding by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    callStateMonitor.start()
                    memoryRepository.systemMemoryDataStore.migrateSecretsIfNeeded()
                    mainOrchestrator.setProviderManager(providerManager)
                    mainOrchestrator.setAutonomyPolicy(autonomyPolicy)
                    mainOrchestrator.setMemoryRepository(memoryRepository)
                    mainOrchestrator.setAppResolver(appResolver)
                    mainOrchestrator.setDeviceController(executionRouter)
                    mainOrchestrator.setSystemToolsAdapter(systemToolsAdapter)
                    mainOrchestrator.setCommunicationToolsAdapter(communicationToolsAdapter)
                    mainOrchestrator.setCallStateMonitor(callStateMonitor)
                    if (!checkedOnboarding) {
                        checkedOnboarding = true
                        val done = memoryRepository.systemMemoryDataStore.onboardingCompletedFlow.first()
                        if (!done && currentVoiceTrigger == 0) {
                            backStack.clear()
                            backStack.add(OnboardingRoute)
                        }
                    }
                    // Auto-start WakeWordService on app launch if user enabled it
                    val wakeEnabledOnLaunch = memoryRepository.systemMemoryDataStore.wakeWordEnabledFlow.first()
                    val hasMicOnLaunch = ContextCompat.checkSelfPermission(
                        appContext, Manifest.permission.RECORD_AUDIO
                    ) == PackageManager.PERMISSION_GRANTED
                    if (wakeEnabledOnLaunch && hasMicOnLaunch) {
                        WakeWordService.start(appContext)
                    }
                    appResolver.warmUp()
                }

                LaunchedEffect(currentVoiceTrigger) {
                    if (currentVoiceTrigger > 0) {
                        if (backStack.lastOrNull() !is ChatRoute) {
                            backStack.clear()
                            backStack.add(ChatRoute("jarvis-voice"))
                        }
                    }
                }

                val currentWakeCommand by pendingWakeCommand
                LaunchedEffect(currentWakeCommand) {
                    val cmd = currentWakeCommand
                    if (!cmd.isNullOrBlank()) {
                        pendingWakeCommand.value = null
                        if (backStack.lastOrNull() !is ChatRoute) {
                            backStack.clear()
                            backStack.add(ChatRoute("jarvis-voice"))
                        }
                        // Ensure orchestrator dependencies are wired before submitting
                        delay(50L)
                        mainOrchestrator.submitTask(cmd)
                    }
                }

                LaunchedEffect(memoryRepository, providerManager) {
                    val ds = memoryRepository.systemMemoryDataStore
                    combine(
                        ds.cloudApiUrlFlow,
                        ds.cloudApiKeyFlow,
                        ds.cloudModelNameFlow
                    ) { url, key, model ->
                        Triple(url, key, model)
                    }.collect { (url, key, model) ->
                        providerManager.getLlmProviders()
                            .filterIsInstance<CloudGatewayLlmProvider>()
                            .firstOrNull()
                            ?.apply {
                                endpointUrl = url
                                apiKey = key.ifBlank { null }
                                modelName = model
                            }
                    }
                }

                LaunchedEffect(memoryRepository, providerManager) {
                    val ds = memoryRepository.systemMemoryDataStore
                    combine(
                        ds.whisperEndpointUrlFlow,
                        ds.whisperApiKeyFlow,
                        ds.whisperModelNameFlow
                    ) { url, key, model ->
                        Triple(url, key, model)
                    }.collect { (url, key, model) ->
                        providerManager.getSttProviders()
                            .filterIsInstance<WhisperSttProvider>()
                            .firstOrNull()
                            ?.apply {
                                endpointUrl = url
                                apiKey = key
                                this.model = model
                            }
                    }
                }

                LaunchedEffect(memoryRepository, mobileRunAdapter) {
                    val ds = memoryRepository.systemMemoryDataStore
                    combine(
                        ds.mobileRunBridgeUrlFlow,
                        ds.mobileRunApiKeyFlow
                    ) { url, key ->
                        Pair(url, key)
                    }.collect { (url, key) ->
                        mobileRunAdapter.endpointUrl = url
                        mobileRunAdapter.apiKey = key
                    }
                }

                DisposableEffect(shizukuAdapter, providerManager, ttsManager, callStateMonitor) {
                    onDispose {
                        ttsManager.release()
                        callStateMonitor.stop()
                        shizukuAdapter.unregisterLifecycleListeners()
                        providerManager.getLlmProviders()
                            .filterIsInstance<LocalOnDeviceLlmProvider>()
                            .forEach { it.close() }
                    }
                }

                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    bottomBar = {
                        if (backStack.lastOrNull() != OnboardingRoute) {
                        NavigationBar(
                            containerColor = MaterialTheme.colorScheme.surface,
                            contentColor = MaterialTheme.colorScheme.onSurface
                        ) {
                            val currentRoute = backStack.lastOrNull()
                            NavigationBarItem(
                                selected = currentRoute == DashboardRoute,
                                onClick = dropUnlessResumed {
                                    if (currentRoute != DashboardRoute) {
                                        backStack.clear()
                                        backStack.add(DashboardRoute)
                                    }
                                },
                                icon = { Icon(Icons.Rounded.Home, contentDescription = "Dashboard") },
                                label = { Text("Dashboard") }
                            )
                            NavigationBarItem(
                                selected = currentRoute is ChatRoute,
                                onClick = dropUnlessResumed {
                                    if (currentRoute !is ChatRoute) {
                                        backStack.clear()
                                        backStack.add(ChatRoute())
                                    }
                                },
                                icon = { Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Chat") },
                                label = { Text("Chat") }
                            )
                            NavigationBarItem(
                                selected = currentRoute == SettingsRoute,
                                onClick = dropUnlessResumed {
                                    if (currentRoute != SettingsRoute) {
                                        backStack.clear()
                                        backStack.add(SettingsRoute)
                                    }
                                },
                                icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                                label = { Text("Settings") }
                            )
                        }
                        }
                    }
                ) { innerPadding ->
                    Box(modifier = Modifier.padding(innerPadding).fillMaxSize()) {
                        NavDisplay(
                            backStack = backStack,
                            onBack = {
                                if (backStack.size > 1) {
                                    backStack.removeLastOrNull()
                                } else if (backStack.firstOrNull() != DashboardRoute) {
                                    backStack.clear()
                                    backStack.add(DashboardRoute)
                                } else {
                                    finish()
                                }
                            },
                            entryProvider = { key ->
                                when (key) {
                                    is OnboardingRoute -> NavEntry(key) {
                                        OnboardingScreen(
                                            dataStore = memoryRepository.systemMemoryDataStore,
                                            onFinished = { testCommand ->
                                                backStack.clear()
                                                if (!testCommand.isNullOrBlank()) {
                                                    backStack.add(ChatRoute("jarvis-core"))
                                                    mainOrchestrator.submitTask(testCommand)
                                                } else {
                                                    backStack.add(DashboardRoute)
                                                }
                                            }
                                        )
                                    }
                                    is DashboardRoute -> NavEntry(key) {
                                        DashboardScreen(
                                            accessibilityAdapter = accessibilityAdapter,
                                            shizukuAdapter = shizukuAdapter,
                                            onNavigateToChat = dropUnlessResumed {
                                                backStack.clear()
                                                backStack.add(ChatRoute("jarvis-core"))
                                            },
                                            onNavigateToSettings = dropUnlessResumed {
                                                backStack.clear()
                                                backStack.add(SettingsRoute)
                                            }
                                        )
                                    }
                                    is ChatRoute -> NavEntry(key) {
                                        ChatScreen(
                                            chatId = key.chatId,
                                            orchestrator = mainOrchestrator,
                                            providerManager = providerManager,
                                            sttManager = sttManager,
                                            memoryRepository = memoryRepository,
                                            ttsManager = ttsManager,
                                            callStateMonitor = callStateMonitor,
                                            earconPlayer = earconPlayer,
                                            autoStartVoiceToken = currentVoiceTrigger
                                        )
                                    }
                                    is SettingsRoute -> NavEntry(key) {
                                        SettingsScreen(
                                            providerManager = providerManager,
                                            sttManager = sttManager,
                                            autonomyPolicy = autonomyPolicy,
                                            accessibilityAdapter = accessibilityAdapter,
                                            shizukuAdapter = shizukuAdapter,
                                            memoryRepository = memoryRepository,
                                            onOpenOnboarding = dropUnlessResumed {
                                                backStack.clear()
                                                backStack.add(OnboardingRoute)
                                            }
                                        )
                                    }
                                    else -> error("Unknown route: $key")
                                }
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun DashboardScreen(
    accessibilityConnected: Boolean = JarvixAccessibilityService.instance != null,
    shizukuReady: Boolean = false,
    accessibilityAdapter: AccessibilityDeviceAdapter? = null,
    shizukuAdapter: ShizukuDeviceAdapter? = null,
    onNavigateToChat: () -> Unit,
    onNavigateToSettings: () -> Unit = {}
) {
    var liveAccessibility by remember {
        mutableStateOf(accessibilityAdapter?.isServiceConnected() ?: accessibilityConnected)
    }
    var liveShizuku by remember {
        mutableStateOf(shizukuAdapter?.isShizukuAvailable() ?: shizukuReady)
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        liveAccessibility = accessibilityAdapter?.isServiceConnected() ?: (JarvixAccessibilityService.instance != null)
        liveShizuku = shizukuAdapter?.isShizukuAvailable() ?: shizukuReady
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
            text = "Welcome to JarviX Core (v${BuildConfig.VERSION_NAME})",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(16.dp))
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
        Button(
            onClick = onNavigateToChat,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text("Initialize Chat Sequence")
        }
    }
}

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
    var selectedLocale by remember { mutableStateOf("en-IN") }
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

    val sttCallback = remember(orchestrator, coroutineScope) {
        object : SttCallback {
            override fun onPartialResult(partialText: String) {
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    followUpTimerJob?.cancel()
                    inputText = partialText
                    voiceStatus = "Listening: $partialText"
                }
            }

            override fun onFinalResult(result: SttResult) {
                coroutineScope.launch(Dispatchers.Main.immediate) {
                    followUpTimerJob?.cancel()
                    isListening = false
                    voiceStatus = null
                    if (callStateMonitor?.isCallActive() == true) {
                        WakeWordService.resumeAfterActiveSession(context)
                        return@launch
                    }
                    if (result.text.isNotBlank()) {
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
                        effectiveSttManager.startListening(selectedLocale, callbackRef)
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
            effectiveSttManager.startListening(selectedLocale, sttCallback)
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
                localeTag = selectedLocale,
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // Offline Mode / Hybrid AI Status Banner & Force Offline Toggle Chip
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 10.dp),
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

        // Voice Language Selector
        val localeOptions = listOf("en-IN", "en-US", "bn-IN", "bn-BD", "hi-IN")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 8.dp),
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

        // Header Row: Session label + Logs toggle + Clear Chat
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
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

        // Status Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Text("Orchestrator State: ${state.currentState.name}", style = MaterialTheme.typography.bodyLarge)
                Text("Active Adapter: ${state.activeAdapterName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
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

        // Approval Gate Banner when WAITING_APPROVAL
        if (state.currentState == ExecutionState.WAITING_APPROVAL) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 12.dp)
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
                            text = "Approval Required",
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
                            Text("Approve")
                        }
                        OutlinedButton(onClick = { orchestrator.rejectPendingTask() }) {
                            Text("Reject")
                        }
                    }
                }
            }
        }

        // Step Progress Pill for multi-step workflows
        if (state.totalSteps > 1) {
            val stepProgress by animateFloatAsState(
                targetValue = (state.currentStepIndex.toFloat() / state.totalSteps.coerceAtLeast(1)).coerceIn(0f, 1f),
                label = "stepProgress"
            )
            Column(modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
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

        // Persistent Chat Conversation Bubbles (USER right, JarviX left) + Optional Execution Logs
        val chatListState = rememberLazyListState()
        LaunchedEffect(state.chatMessages.size, state.streamingResponse.length, showExecutionLogs) {
            val total = state.chatMessages.size +
                (if (state.streamingResponse.isNotEmpty()) 1 else 0) +
                (if (showExecutionLogs) 1 else 0)
            if (total > 0) chatListState.animateScrollToItem(total - 1)
        }
        SelectionContainer(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = chatListState,
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (state.chatMessages.isEmpty() && state.streamingResponse.isEmpty() && !showExecutionLogs) {
                    item(key = "empty_chat") {
                        Box(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Say \"JarviX\" or type a command to start chatting.",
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

@Composable
private fun ChatBubbleRow(message: ChatMessage) {
    val isUser = message.role == ChatRole.USER
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 16.dp,
                topEnd = 16.dp,
                bottomStart = if (isUser) 16.dp else 4.dp,
                bottomEnd = if (isUser) 4.dp else 16.dp
            ),
            color = if (isUser) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            modifier = Modifier.widthIn(max = 310.dp)
        ) {
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(
                    text = if (isUser) "You" else "JarviX",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (isUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = message.text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (isUser) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    providerManager: AIProviderManager = remember { createDefaultProviderManager() },
    sttManager: SttManager? = null,
    autonomyPolicy: AutonomyPolicy = remember { DefaultAutonomyPolicy() },
    accessibilityAdapter: AccessibilityDeviceAdapter? = null,
    shizukuAdapter: ShizukuDeviceAdapter? = null,
    memoryRepository: MemoryRepository? = null,
    onOpenOnboarding: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var isForceOffline by remember { mutableStateOf(providerManager.isForceOffline()) }

    val sttProviders = remember(providerManager) { providerManager.getSttProviders() }
    val llmProviders = remember(providerManager) { providerManager.getLlmProviders() }

    var activeSttId by remember {
        mutableStateOf(
            providerManager.getActiveSttProvider()?.getProviderId()
                ?: sttProviders.firstOrNull()?.getProviderId()
                ?: "android_native_stt"
        )
    }
    var activeLlmId by remember {
        mutableStateOf(
            providerManager.getActiveLlmProvider()?.getProviderId()
                ?: llmProviders.firstOrNull()?.getProviderId()
                ?: "cloud_gateway"
        )
    }
    var autonomyMode by remember {
        mutableStateOf(autonomyPolicy.getMode())
    }

    var healthStatusMap by remember {
        mutableStateOf<Map<String, ProviderHealth>>(emptyMap())
    }
    var isCheckingHealth by remember { mutableStateOf(false) }

    var accessibilityConnected by remember {
        mutableStateOf(accessibilityAdapter?.isServiceConnected() ?: (JarvixAccessibilityService.instance != null))
    }
    var shizukuInstalledAndRunning by remember {
        mutableStateOf(shizukuAdapter?.isShizukuInstalledAndRunning() ?: false)
    }
    var shizukuGranted by remember {
        mutableStateOf(shizukuAdapter?.isShizukuAvailable() ?: false)
    }
    var memoryStatusMessage by remember { mutableStateOf<String?>(null) }

    val dataStore = memoryRepository?.systemMemoryDataStore
    val cloudApiUrl by dataStore?.cloudApiUrlFlow?.collectAsState(initial = "https://api.openai.com/v1/chat/completions") ?: remember { mutableStateOf("https://api.openai.com/v1/chat/completions") }
    val cloudApiKey by dataStore?.cloudApiKeyFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val cloudModelName by dataStore?.cloudModelNameFlow?.collectAsState(initial = "gpt-4o-mini") ?: remember { mutableStateOf("gpt-4o-mini") }
    val localModelUri by dataStore?.localModelUriFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val defaultSearchEngineKey by dataStore?.defaultSearchEngineFlow?.collectAsState(initial = SearchEngine.DUCKDUCKGO.key) ?: remember { mutableStateOf(SearchEngine.DUCKDUCKGO.key) }
    val callConfirmationModeKey by dataStore?.callConfirmationModeFlow?.collectAsState(initial = CallConfirmationMode.CONFIRM_BEFORE_CALL.key) ?: remember { mutableStateOf(CallConfirmationMode.CONFIRM_BEFORE_CALL.key) }
    val ttsEnabled by dataStore?.ttsEnabledFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val handsFreeAutoListen by dataStore?.handsFreeAutoListenFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val wakeWordEnabled by dataStore?.wakeWordEnabledFlow?.collectAsState(initial = false) ?: remember { mutableStateOf(false) }
    val briefModeEnabled by dataStore?.briefModeEnabledFlow?.collectAsState(initial = false) ?: remember { mutableStateOf(false) }

    var hasContactsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasCallPhonePermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasPhoneStatePermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        )
    }
    var hasSmsPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        )
    }

    val assistantPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasContactsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        hasCallPhonePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        hasPhoneStatePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        hasSmsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
    }

    val whisperEndpointUrl by dataStore?.whisperEndpointUrlFlow?.collectAsState(initial = WhisperSttProvider.DEFAULT_ENDPOINT_URL) ?: remember { mutableStateOf(WhisperSttProvider.DEFAULT_ENDPOINT_URL) }
    val whisperApiKey by dataStore?.whisperApiKeyFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val whisperModelName by dataStore?.whisperModelNameFlow?.collectAsState(initial = WhisperSttProvider.DEFAULT_MODEL) ?: remember { mutableStateOf(WhisperSttProvider.DEFAULT_MODEL) }

    var editingUrl by remember { mutableStateOf(cloudApiUrl) }
    var editingKey by remember { mutableStateOf(cloudApiKey) }
    var hasEditedUrl by remember { mutableStateOf(false) }
    var hasEditedKey by remember { mutableStateOf(false) }
    var showApiKey by remember { mutableStateOf(false) }

    var editingWhisperUrl by remember { mutableStateOf(whisperEndpointUrl) }
    var editingWhisperKey by remember { mutableStateOf(whisperApiKey) }
    var editingWhisperModel by remember { mutableStateOf(whisperModelName) }
    var hasEditedWhisperUrl by remember { mutableStateOf(false) }
    var hasEditedWhisperKey by remember { mutableStateOf(false) }
    var hasEditedWhisperModel by remember { mutableStateOf(false) }
    var showWhisperApiKey by remember { mutableStateOf(false) }
    var whisperDebounceJob by remember { mutableStateOf<Job?>(null) }

    LaunchedEffect(cloudApiUrl) {
        if (!hasEditedUrl) editingUrl = cloudApiUrl
    }
    LaunchedEffect(cloudApiKey) {
        if (!hasEditedKey) editingKey = cloudApiKey
    }
    LaunchedEffect(whisperEndpointUrl) {
        if (!hasEditedWhisperUrl) editingWhisperUrl = whisperEndpointUrl
    }
    LaunchedEffect(whisperApiKey) {
        if (!hasEditedWhisperKey) editingWhisperKey = whisperApiKey
    }
    LaunchedEffect(whisperModelName) {
        if (!hasEditedWhisperModel) editingWhisperModel = whisperModelName
    }

    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchingModels by remember { mutableStateOf(false) }
    var fetchModelsStatus by remember { mutableStateOf<String?>(null) }
    var modelDropdownExpanded by remember { mutableStateOf(false) }
    var testResponseStatus by remember { mutableStateOf<String?>(null) }
    var localModelStatusMessage by remember { mutableStateOf<String?>(null) }

    var isValidatingLocalModel by remember { mutableStateOf(false) }
    var localModelValidationResult by remember { mutableStateOf<Boolean?>(null) }
    var localModelValidationMessage by remember { mutableStateOf<String?>(null) }
    var validationProgressState by remember { mutableStateOf<ValidationProgressState?>(null) }
    var validationJob by remember { mutableStateOf<Job?>(null) }
    var lastValidatedUri by remember { mutableStateOf<String?>(null) }
    var isTestingResponse by remember { mutableStateOf(false) }
    var debounceSaveJob by remember { mutableStateOf<Job?>(null) }
    var showClearMemoryDialog by remember { mutableStateOf(false) }
    var showWipeAllDialog by remember { mutableStateOf(false) }

    fun syncCloudProviderLive(url: String, key: String, model: String) {
        providerManager.getLlmProviders()
            .filterIsInstance<CloudGatewayLlmProvider>()
            .firstOrNull()
            ?.apply {
                endpointUrl = url
                apiKey = key.ifBlank { null }
                modelName = model
            }
    }

    fun syncWhisperProviderLive(url: String, key: String, model: String) {
        providerManager.getSttProviders()
            .filterIsInstance<WhisperSttProvider>()
            .firstOrNull()
            ?.apply {
                endpointUrl = url
                apiKey = key
                this.model = model
            }
    }

    fun refreshDiagnostics() {
        isCheckingHealth = true
        accessibilityConnected = accessibilityAdapter?.isServiceConnected() ?: (JarvixAccessibilityService.instance != null)
        shizukuInstalledAndRunning = shizukuAdapter?.isShizukuInstalledAndRunning() ?: false
        shizukuGranted = shizukuAdapter?.isShizukuAvailable() ?: false
        hasContactsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        hasCallPhonePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        hasPhoneStatePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        hasSmsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        coroutineScope.launch {
            isForceOffline = providerManager.isForceOffline()
            healthStatusMap = providerManager.getHealthStatus()
            isCheckingHealth = false
        }
    }

    // Auto-refresh Accessibility & Shizuku status when returning from System Settings or permission dialog
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        refreshDiagnostics()
    }

    DisposableEffect(shizukuAdapter) {
        val permCb: (Int, Int) -> Unit = { _, _ -> refreshDiagnostics() }
        val binderCb: (Boolean) -> Unit = { _ -> refreshDiagnostics() }
        shizukuAdapter?.addPermissionCallback(permCb)
        shizukuAdapter?.addBinderStateCallback(binderCb)
        onDispose {
            shizukuAdapter?.removePermissionCallback(permCb)
            shizukuAdapter?.removeBinderStateCallback(binderCb)
        }
    }

    fun runLocalModelValidation(uri: android.net.Uri, persistUri: Boolean, persistWarning: String? = null) {
        validationJob?.cancel()
        val uriStr = uri.toString()
        lastValidatedUri = uriStr
        isValidatingLocalModel = true
        localModelValidationResult = null
        localModelValidationMessage = "Starting validation..."
        localModelStatusMessage = persistWarning

        validationJob = coroutineScope.launch {
            if (persistUri) {
                dataStore?.setLocalModelUri(uriStr)
            }
            LocalOnDeviceLlmProvider.validateModelFileWithProgress(context, uri).collect { progress ->
                validationProgressState = progress
                localModelValidationMessage = progress.statusMessage
                if (progress.isFinished) {
                    isValidatingLocalModel = false
                    localModelValidationResult = progress.isSuccess
                    localModelStatusMessage = if (progress.isSuccess) {
                        listOfNotNull(persistWarning, "Validation finished successfully.").joinToString(" ")
                    } else {
                        "Validation failed: ${progress.errorMessage ?: progress.statusMessage}"
                    }
                    refreshDiagnostics()
                }
            }
        }
    }

    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            var warning: String? = null
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: SecurityException) {
                warning = "Temporary read access only (file may need re-selection after restart)."
            }
            runLocalModelValidation(uri, persistUri = true, persistWarning = warning)
        }
    }

    LaunchedEffect(localModelUri) {
        if (localModelUri.isNotBlank() && localModelUri != lastValidatedUri && !isValidatingLocalModel) {
            val uri = try { android.net.Uri.parse(localModelUri) } catch (_: Exception) { null }
            if (uri != null) {
                runLocalModelValidation(uri, persistUri = false)
            } else {
                localModelValidationResult = false
                localModelValidationMessage = "Invalid URI string"
            }
        }
    }

    LaunchedEffect(activeSttId, activeLlmId, isForceOffline) {
        refreshDiagnostics()
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        item {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.tertiaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                        modifier = Modifier.size(28.dp)
                    )
                }
                Spacer(modifier = Modifier.width(16.dp))
                Column {
                    Text(
                        text = "Settings & Diagnostics",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Provider selection, device permissions & safety policy",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // --- SECTION 0: Offline Mode / Hybrid AI Status Banner & Force Offline Toggle ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (isForceOffline) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primaryContainer
                )
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isForceOffline) "Offline Mode / Hybrid AI: Forced Offline" else "Offline Mode / Hybrid AI: Online (Hybrid)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (isForceOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (isForceOffline)
                                "Requests are routed strictly to LocalOnDeviceLlmProvider and AndroidNativeSttProvider / local Whisper."
                            else
                                "Cloud Gateway LLM & STT active with automatic seamless failover to Local On-Device models when offline.",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isForceOffline) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimaryContainer
                        )
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    FilterChip(
                        selected = isForceOffline,
                        onClick = {
                            val nextState = !isForceOffline
                            providerManager.setForceOffline(nextState)
                            sttManager?.setForceOffline(nextState)
                            isForceOffline = nextState
                            activeSttId = providerManager.getActiveSttProvider()?.getProviderId() ?: activeSttId
                            activeLlmId = providerManager.getActiveLlmProvider()?.getProviderId() ?: activeLlmId
                            refreshDiagnostics()
                        },
                        label = { Text("Force Offline") },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.CloudOff,
                                contentDescription = "Force Offline Toggle Chip",
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    )
                }
            }
        }

        // --- SECTION 1: STT Provider Selection ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Speech-To-Text (STT) Provider",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Select active speech recognition engine",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        sttProviders.forEach { provider ->
                            val id = provider.getProviderId()
                            val isSelected = activeSttId == id
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    providerManager.setActiveSttProvider(id)
                                    sttManager?.setPreferredProviderId(id)
                                    activeSttId = id
                                },
                                label = { Text(provider.getProviderName()) },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // --- SECTION 1.5: Whisper STT Configuration ---
        if (sttProviders.any { it is WhisperSttProvider }) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Whisper STT Configuration",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Configure custom endpoint, API key, and model for Whisper speech recognition",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = editingWhisperUrl,
                            onValueChange = {
                                hasEditedWhisperUrl = true
                                editingWhisperUrl = it
                                syncWhisperProviderLive(it, editingWhisperKey, editingWhisperModel)
                                whisperDebounceJob?.cancel()
                                whisperDebounceJob = coroutineScope.launch {
                                    delay(400L)
                                    dataStore?.setWhisperEndpointUrl(it)
                                    refreshDiagnostics()
                                }
                            },
                            label = { Text("Endpoint URL") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = editingWhisperKey,
                            onValueChange = {
                                hasEditedWhisperKey = true
                                editingWhisperKey = it
                                syncWhisperProviderLive(editingWhisperUrl, it, editingWhisperModel)
                                whisperDebounceJob?.cancel()
                                whisperDebounceJob = coroutineScope.launch {
                                    delay(400L)
                                    dataStore?.setWhisperApiKey(it)
                                    refreshDiagnostics()
                                }
                            },
                            label = { Text("API Key (Optional for self-hosted)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false
                            ),
                            visualTransformation = if (showWhisperApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showWhisperApiKey = !showWhisperApiKey }) {
                                    Icon(
                                        imageVector = if (showWhisperApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (showWhisperApiKey) "Hide API Key" else "Show API Key"
                                    )
                                }
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = editingWhisperModel,
                            onValueChange = {
                                hasEditedWhisperModel = true
                                editingWhisperModel = it
                                syncWhisperProviderLive(editingWhisperUrl, editingWhisperKey, it)
                                whisperDebounceJob?.cancel()
                                whisperDebounceJob = coroutineScope.launch {
                                    delay(400L)
                                    dataStore?.setWhisperModelName(it)
                                    refreshDiagnostics()
                                }
                            },
                            label = { Text("Model Name (e.g. whisper-1, base, large-v3)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                    }
                }
            }
        }

        // --- SECTION 2: LLM Provider Selection ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Language Model (LLM) Provider",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Select active reasoning and intelligence model",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        llmProviders.forEach { provider ->
                            val id = provider.getProviderId()
                            val isSelected = activeLlmId == id
                            FilterChip(
                                selected = isSelected,
                                onClick = {
                                    providerManager.setActiveLlmProvider(id)
                                    activeLlmId = id
                                },
                                label = { Text(provider.getProviderName()) },
                                leadingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                } else null
                            )
                        }
                    }
                }
            }
        }

        // --- SECTION 2.5: Cloud Gateway Settings ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Cloud Gateway Configuration",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Configure custom endpoint and API key for cloud LLM",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    OutlinedTextField(
                        value = editingUrl,
                        onValueChange = {
                            hasEditedUrl = true
                            editingUrl = it
                            syncCloudProviderLive(it, editingKey, cloudModelName)
                            debounceSaveJob?.cancel()
                            debounceSaveJob = coroutineScope.launch {
                                delay(400L)
                                dataStore?.setCloudApiUrl(it)
                                refreshDiagnostics()
                            }
                        },
                        label = { Text("Endpoint URL") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Uri,
                            autoCorrectEnabled = false
                        )
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = editingKey,
                        onValueChange = {
                            hasEditedKey = true
                            editingKey = it
                            syncCloudProviderLive(editingUrl, it, cloudModelName)
                            debounceSaveJob?.cancel()
                            debounceSaveJob = coroutineScope.launch {
                                delay(400L)
                                dataStore?.setCloudApiKey(it)
                                refreshDiagnostics()
                            }
                        },
                        label = { Text("API Key (Optional for localhost)") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Password,
                            autoCorrectEnabled = false
                        ),
                        visualTransformation = if (showApiKey) VisualTransformation.None else PasswordVisualTransformation(),
                        trailingIcon = {
                            IconButton(onClick = { showApiKey = !showApiKey }) {
                                Icon(
                                    imageVector = if (showApiKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                    contentDescription = if (showApiKey) "Hide API Key" else "Show API Key"
                                )
                            }
                        }
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            fetchingModels = true
                            fetchModelsStatus = null
                            coroutineScope.launch {
                                val models = CloudGatewayLlmProvider.fetchModels(editingUrl, editingKey)
                                availableModels = models
                                fetchingModels = false
                                fetchModelsStatus = if (models.isNotEmpty()) {
                                    "Loaded ${models.size} model(s)."
                                } else {
                                    "No models returned (check URL or API key)."
                                }
                            }
                        },
                        enabled = !fetchingModels,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (fetchingModels) "Fetching..." else "Fetch Models")
                    }

                    fetchModelsStatus?.let { status ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (availableModels.isNotEmpty()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Box {
                        OutlinedButton(
                            onClick = { modelDropdownExpanded = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Selected Model: $cloudModelName")
                        }
                        DropdownMenu(
                            expanded = modelDropdownExpanded,
                            onDismissRequest = { modelDropdownExpanded = false }
                        ) {
                            val menuModels = availableModels.ifEmpty {
                                listOf("gpt-4o-mini", "gpt-4o", "gemini-2.5-flash")
                            }
                            menuModels.forEach { model ->
                                DropdownMenuItem(
                                    text = { Text(model) },
                                    onClick = {
                                        syncCloudProviderLive(editingUrl, editingKey, model)
                                        coroutineScope.launch { dataStore?.setCloudModelName(model) }
                                        modelDropdownExpanded = false
                                    }
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            if (isTestingResponse) return@Button
                            coroutineScope.launch {
                                if (cloudModelName.isBlank()) {
                                    val errMsg = "Please select a model from the list first."
                                    testResponseStatus = "Test Failed: $errMsg"
                                    Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
                                    return@launch
                                }
                                isTestingResponse = true
                                testResponseStatus = "Testing response for $cloudModelName..."
                                try {
                                    val result = CloudGatewayLlmProvider.testResponse(editingUrl, editingKey, cloudModelName)
                                    result.fold(
                                        onSuccess = { responseText ->
                                            val successMsg = "Success: Model $cloudModelName responded: $responseText"
                                            testResponseStatus = successMsg
                                            Toast.makeText(context, successMsg, Toast.LENGTH_LONG).show()
                                        },
                                        onFailure = { error ->
                                            val failMsg = "Test Failed: ${error.message ?: "Unknown error"}"
                                            testResponseStatus = failMsg
                                            Toast.makeText(context, failMsg, Toast.LENGTH_LONG).show()
                                        }
                                    )
                                } finally {
                                    isTestingResponse = false
                                }
                            }
                        },
                        enabled = !isTestingResponse,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(if (isTestingResponse) "Testing..." else "Test Response")
                    }

                    testResponseStatus?.let { statusText ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (statusText.startsWith("Success")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }

        // --- SECTION 2.6: Local On-Device Model Setup ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Local On-Device Model",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Select a local model file up to 10 GB (.tflite, .gguf, .task / .litertlm).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(12.dp))

                    if (localModelUri.isNotBlank()) {
                        Text(
                            text = "Current Model URI: $localModelUri",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                val intent = Intent(
                                    Intent.ACTION_VIEW,
                                    android.net.Uri.parse("https://huggingface.co/models?search=llama-3.2-1b-tflite")
                                )
                                try {
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    localModelStatusMessage = "No browser app found to open download link."
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Download Model", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        Button(
                            onClick = {
                                documentLauncher.launch(arrayOf("*/*"))
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("Browse Model", maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    val vp = validationProgressState
                    if (isValidatingLocalModel || vp != null) {
                        Spacer(modifier = Modifier.height(12.dp))
                        val animatedProgress by animateFloatAsState(
                            targetValue = vp?.progress ?: 0.05f,
                            label = "modelValidationProgress"
                        )
                        val percent = (animatedProgress * 100).toInt().coerceIn(0, 100)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = vp?.currentStep?.title ?: "Validating...",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = if (vp?.currentStep == ValidationStep.FAILED) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.primary
                                }
                            )
                            Text(
                                text = "$percent%",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier.fillMaxWidth(),
                            color = if (vp?.currentStep == ValidationStep.FAILED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            }
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        // Visual 4-step checklist
                        val orderedSteps = listOf(
                            ValidationStep.VERIFYING_DESCRIPTOR,
                            ValidationStep.CHECKING_HEADER,
                            ValidationStep.TESTING_INTERPRETER,
                            ValidationStep.INSPECTING_TENSORS
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            orderedSteps.forEach { step ->
                                val isDone = vp?.completedSteps?.contains(step) == true
                                val isCurrent = isValidatingLocalModel && vp?.currentStep == step
                                val isFailedAtStep = vp?.currentStep == ValidationStep.FAILED && !isDone &&
                                    (vp.completedSteps.size == orderedSteps.indexOf(step))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    when {
                                        isDone -> Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = "Passed",
                                            tint = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        isFailedAtStep -> Icon(
                                            imageVector = Icons.Rounded.Error,
                                            contentDescription = "Failed",
                                            tint = MaterialTheme.colorScheme.error,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        isCurrent -> CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp
                                        )
                                        else -> Icon(
                                            imageVector = Icons.Rounded.Warning,
                                            contentDescription = "Pending",
                                            tint = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.size(14.dp)
                                        )
                                    }
                                    Text(
                                        text = step.title,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = when {
                                            isFailedAtStep -> MaterialTheme.colorScheme.error
                                            isDone -> MaterialTheme.colorScheme.onSurface
                                            isCurrent -> MaterialTheme.colorScheme.primary
                                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                                        }
                                    )
                                }
                            }
                        }

                        if (!isValidatingLocalModel && localModelValidationResult != null) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Surface(
                                color = if (localModelValidationResult == true) {
                                    MaterialTheme.colorScheme.primaryContainer
                                } else {
                                    MaterialTheme.colorScheme.errorContainer
                                },
                                shape = RoundedCornerShape(8.dp)
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        imageVector = if (localModelValidationResult == true) Icons.Rounded.CheckCircle else Icons.Rounded.Error,
                                        contentDescription = null,
                                        tint = if (localModelValidationResult == true) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = localModelValidationMessage ?: "",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = if (localModelValidationResult == true) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }

                    localModelStatusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // --- SECTION 2.7: Assistant Preferences (Search, Calls, Voice) ---
        item {
            val activeSearchEngine = SearchEngine.fromKey(defaultSearchEngineKey)
            val activeCallMode = CallConfirmationMode.fromKey(callConfirmationModeKey)
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Assistant Preferences",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Configure default in-app search engine, call safety mode & hands-free voice",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Spacer(modifier = Modifier.height(14.dp))
                    Text(
                        text = "Default In-App Search Engine",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Used when you say \"search ...\" without naming an app. Naming Google, Chrome, ChatGPT, or YouTube opens that app instead.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        SearchEngine.entries.forEach { engine ->
                            val selected = activeSearchEngine == engine
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    coroutineScope.launch { dataStore?.setDefaultSearchEngine(engine.key) }
                                },
                                label = { Text(engine.label) },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Call Confirmation Mode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = if (activeCallMode == CallConfirmationMode.CONFIRM_BEFORE_CALL)
                            "JarviX will ask for confirmation before dialing a contact."
                        else
                            "JarviX will place phone calls immediately without asking.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        CallConfirmationMode.entries.forEach { mode ->
                            val selected = activeCallMode == mode
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    coroutineScope.launch { dataStore?.setCallConfirmationMode(mode.key) }
                                },
                                label = { Text(mode.label) },
                                leadingIcon = if (selected) {
                                    {
                                        Icon(
                                            imageVector = Icons.Rounded.CheckCircle,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp)
                                        )
                                    }
                                } else null
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Voice Replies (TTS)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Speak answers aloud in English, Bengali, or Hindi",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = ttsEnabled,
                            onCheckedChange = { enabled ->
                                coroutineScope.launch { dataStore?.setTtsEnabled(enabled) }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "3-Second Follow-Up Mode",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Stay awake 3 seconds after a reply for your next instruction",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = handsFreeAutoListen,
                            enabled = ttsEnabled,
                            onCheckedChange = { enabled ->
                                coroutineScope.launch { dataStore?.setHandsFreeAutoListen(enabled) }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "\"JarviX\" / \"Jarvis\" Wake Word",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Background hands-free trigger (pauses automatically during calls)",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = wakeWordEnabled,
                            onCheckedChange = { enabled ->
                                coroutineScope.launch { dataStore?.setWakeWordEnabled(enabled) }
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (enabled && hasMic) WakeWordService.start(context) else WakeWordService.stop(context)
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(
                                text = "Brief Mode (Chime)",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Play a subtle chime instead of speaking confirmations for quick toggles",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = briefModeEnabled,
                            onCheckedChange = { enabled ->
                                coroutineScope.launch { dataStore?.setBriefModeEnabled(enabled) }
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onOpenOnboarding,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Run Setup Wizard (Alexa-Style Onboarding)")
                    }

                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = "Assistant Permissions",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (hasContactsPermission) "Contacts: Granted" else "Contacts: Needed for calls/SMS",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasContactsPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = { assistantPermissionLauncher.launch(arrayOf(Manifest.permission.READ_CONTACTS)) },
                            enabled = !hasContactsPermission
                        ) {
                            Text(if (hasContactsPermission) "Granted" else "Grant")
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val phoneOk = hasCallPhonePermission && hasPhoneStatePermission
                        Text(
                            text = when {
                                phoneOk -> "Phone & SIM: Granted"
                                hasCallPhonePermission -> "Phone: Granted (SIM hint needs Phone State)"
                                else -> "Phone & SIM: Needed for direct calling"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (phoneOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = {
                                assistantPermissionLauncher.launch(
                                    arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
                                )
                            },
                            enabled = !phoneOk
                        ) {
                            Text(if (phoneOk) "Granted" else "Grant")
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (hasSmsPermission) "SMS: Granted" else "SMS: Optional (falls back to draft)",
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasSmsPermission) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        OutlinedButton(
                            onClick = { assistantPermissionLauncher.launch(arrayOf(Manifest.permission.SEND_SMS)) },
                            enabled = !hasSmsPermission
                        ) {
                            Text(if (hasSmsPermission) "Granted" else "Grant")
                        }
                    }
                }
            }
        }

        // --- SECTION 3: Autonomy Mode Switch ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Autonomy Mode",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (autonomyMode == AutonomyMode.CONTROLLED) "CONTROLLED Mode" else "ADVANCED AUTONOMOUS Mode",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.secondary
                            )
                        }

                        Switch(
                            checked = autonomyMode == AutonomyMode.ADVANCED_AUTONOMOUS,
                            modifier = Modifier.semantics {
                                contentDescription = "Toggle Advanced Autonomous Mode"
                            },
                            onCheckedChange = { isAdvanced ->
                                val newMode = if (isAdvanced) AutonomyMode.ADVANCED_AUTONOMOUS else AutonomyMode.CONTROLLED
                                autonomyPolicy.setMode(newMode)
                                autonomyMode = newMode
                            }
                        )
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = when (autonomyMode) {
                                AutonomyMode.CONTROLLED -> "Controlled Mode: Safe execution requiring user confirmation for medium, high, and critical risk operations."
                                AutonomyMode.ADVANCED_AUTONOMOUS -> "Advanced Autonomous Mode: Automatically executes low, medium, and high risk tasks. Retains approval requirement only for critical risk tasks."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }
            }
        }

        // --- SECTION 4: Device & Permission Diagnostics ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Device & Permission Diagnostics",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT}) • App v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_COMMIT_SHA})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (accessibilityConnected) "Accessibility: Connected" else "Accessibility: Disabled",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            color = if (accessibilityConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                        )
                        OutlinedButton(onClick = {
                            try {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            } catch (_: Exception) {
                                Toast.makeText(context, "Unable to open Accessibility Settings.", Toast.LENGTH_SHORT).show()
                            }
                        }) {
                            Text("Open Settings")
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val shizukuText = when {
                            shizukuGranted -> "Shizuku: Granted & Active"
                            shizukuInstalledAndRunning -> "Shizuku: Running (Needs Permission)"
                            else -> "Shizuku: Not Running"
                        }
                        Text(
                            text = shizukuText,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            color = if (shizukuGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedButton(
                            onClick = {
                                shizukuAdapter?.requestShizukuPermission()
                            },
                            enabled = shizukuInstalledAndRunning && !shizukuGranted
                        ) {
                            Text("Grant")
                        }
                    }
                    
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Must be started via Wireless Debugging in the Shizuku app first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // --- SECTION 5: Health Status Indicators ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Provider Diagnostics & Health",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Status check for active and registered engines",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        TextButton(
                            onClick = { refreshDiagnostics() },
                            enabled = !isCheckingHealth
                        ) {
                            Text(if (isCheckingHealth) "Checking..." else "Refresh")
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val activeSttHealth = healthStatusMap[activeSttId]
                    val activeLlmHealth = healthStatusMap[activeLlmId]

                    ProviderHealthStatusRow(
                        title = "Active STT Engine",
                        providerName = sttProviders.find { it.getProviderId() == activeSttId }?.getProviderName() ?: activeSttId,
                        health = activeSttHealth
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    ProviderHealthStatusRow(
                        title = "Active LLM Engine",
                        providerName = llmProviders.find { it.getProviderId() == activeLlmId }?.getProviderName() ?: activeLlmId,
                        health = activeLlmHealth
                    )
                }
            }
        }

        // --- SECTION 6: Memory & Privacy Controls ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Memory & Privacy Controls",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                coroutineScope.launch {
                                    memoryRepository?.clearWorkingMemory()
                                    memoryStatusMessage = "Working memory cleared."
                                }
                            },
                            enabled = memoryRepository != null
                        ) {
                            Text("Clear Working")
                        }
                        OutlinedButton(
                            onClick = { showClearMemoryDialog = true },
                            enabled = memoryRepository != null
                        ) {
                            Text("Clear Memory (Room)")
                        }
                        OutlinedButton(
                            onClick = { showWipeAllDialog = true },
                            enabled = memoryRepository != null
                        ) {
                            Text("Wipe Credentials")
                        }
                    }
                    memoryStatusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }

    if (showClearMemoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearMemoryDialog = false },
            title = { Text("Clear Memory?") },
            text = { Text("This deletes all Working, Episodic, Semantic, and Procedural memories from Room. Your API keys and settings remain untouched.") },
            confirmButton = {
                TextButton(onClick = {
                    showClearMemoryDialog = false
                    coroutineScope.launch {
                        memoryRepository?.purgeAllMemory()
                        memoryStatusMessage = "All Room memory tiers cleared."
                    }
                }) { Text("Clear Memory") }
            },
            dismissButton = {
                TextButton(onClick = { showClearMemoryDialog = false }) { Text("Cancel") }
            }
        )
    }

    if (showWipeAllDialog) {
        AlertDialog(
            onDismissRequest = { showWipeAllDialog = false },
            title = { Text("Wipe All Data & Credentials?") },
            text = { Text("This permanently deletes all Room memories, encrypted API keys, and preferences.") },
            confirmButton = {
                TextButton(onClick = {
                    showWipeAllDialog = false
                    coroutineScope.launch {
                        memoryRepository?.wipeAllDataAndCredentials()
                        editingKey = ""
                        editingUrl = "https://api.openai.com/v1/chat/completions"
                        memoryStatusMessage = "All memory, credentials, and settings wiped."
                        refreshDiagnostics()
                    }
                }) { Text("Wipe Everything") }
            },
            dismissButton = {
                TextButton(onClick = { showWipeAllDialog = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun ProviderHealthStatusRow(
    title: String,
    providerName: String,
    health: ProviderHealth?
) {
    val isOnline = health?.isAvailable == true
    val statusText = health?.statusMessage ?: if (isOnline) "Ready" else "Checking"

    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    text = providerName,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = if (isOnline) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.errorContainer
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(
                                if (isOnline) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (isOnline) "Online/Available ($statusText)" else "Offline ($statusText)",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = if (isOnline) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
        }
    }
}

/**
 * Builds a default [AIProviderManager] populated with real Android STT and LLM providers
 * when [context] is supplied, or safe preview/test doubles when [context] is null.
 */
fun createDefaultProviderManager(context: Context? = null): AIProviderManager {
    return DefaultAIProviderManager().apply {
        if (context != null) {
            registerSttProvider(AndroidNativeSttProvider(context))
            registerSttProvider(GoogleVoiceSttProvider(context))
            registerSttProvider(WhisperSttProvider())
        } else {
            registerSttProvider(FakeSttProvider("android_native_stt", "Android Native Speech Recognizer", available = true))
            registerSttProvider(FakeSttProvider("google_voice_stt", "Google Voice Speech Recognizer", available = true))
            registerSttProvider(FakeSttProvider("whisper_stt", "Whisper Speech-To-Text Provider", available = true))
        }
        registerLlmProvider(CloudGatewayLlmProvider(context = context))
        registerLlmProvider(LocalOnDeviceLlmProvider(context))
    }
}

@Preview(name = "Settings Screen Light", showBackground = true)
@Composable
fun SettingsScreenLightPreview() {
    JarvixTheme(darkTheme = false) {
        SettingsScreen()
    }
}

@Preview(name = "Settings Screen Dark", showBackground = true)
@Composable
fun SettingsScreenDarkPreview() {
    JarvixTheme(darkTheme = true) {
        SettingsScreen()
    }
}
