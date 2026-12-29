package com.example.jarvix.di

import android.content.Context
import com.example.jarvix.BuildConfig
import com.example.jarvix.data.database.MemoryDatabase
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.data.remote.AuthSessionStore
import com.example.jarvix.data.remote.JarvisApiClient
import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.device.app.PackageManagerAppResolver
import com.example.jarvix.device.audio.AssistantEarconPlayer
import com.example.jarvix.device.audio.CallStateMonitor
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.device.stt.AndroidNativeSttProvider
import com.example.jarvix.device.stt.GoogleVoiceSttProvider
import com.example.jarvix.device.stt.SttManager
import com.example.jarvix.device.stt.WhisperSttProvider
import com.example.jarvix.device.tools.CommunicationToolsAdapter
import com.example.jarvix.device.tools.SystemToolsAdapter
import com.example.jarvix.device.tts.TtsManager
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.domain.provider.AIProviderManager
import com.example.jarvix.domain.provider.CloudGatewayLlmProvider
import com.example.jarvix.domain.provider.DebugLlmBridge
import com.example.jarvix.domain.provider.DefaultAIProviderManager
import com.example.jarvix.domain.provider.JarvisCloudLlmProvider
import com.example.jarvix.domain.provider.fake.FakeSttProvider
import com.example.jarvix.orchestrator.AIOrchestrator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch

/**
 * Builds a default [AIProviderManager] populated with real Android STT and LLM providers
 * when [context] is supplied, or safe preview/test doubles when [context] is null.
 * Debug-only providers (CloudGatewayLlmProvider and LocalOnDeviceLlmProvider) are registered
 * only in debug builds.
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
        if (BuildConfig.DEBUG) {
            registerLlmProvider(CloudGatewayLlmProvider(context = context))
            DebugLlmBridgeFactory.create().createLocalLlmProvider(context)?.let {
                registerLlmProvider(it)
            }
        }
    }
}

class JarvixContainer(private val appContext: Context) {
    val authSessionStore: AuthSessionStore = AuthSessionStore(appContext)
    val jarvisApiClient: JarvisApiClient = JarvisApiClient(sessionStore = authSessionStore)
    val debugLlmBridge: DebugLlmBridge = DebugLlmBridgeFactory.create()
    val editionCapabilities: EditionCapabilities = EditionExecutionFactory.createEditionCapabilities(appContext)

    val memoryRepository: MemoryRepository = run {
        val db = MemoryDatabase.getDatabase(appContext)
        MemoryRepository(
            workingMemoryDao = db.workingMemoryDao(),
            episodicMemoryDao = db.episodicMemoryDao(),
            semanticMemoryDao = db.semanticMemoryDao(),
            proceduralMemoryDao = db.proceduralMemoryDao(),
            systemMemoryDataStore = SystemMemoryDataStore(appContext),
            database = db,
            preferredContactDao = db.preferredContactDao(),
            priceHistoryDao = db.priceHistoryDao()
        )
    }

    val providerManager: AIProviderManager = createDefaultProviderManager(appContext).apply {
        val cloud = JarvisCloudLlmProvider(
            apiClient = jarvisApiClient,
            sessionStore = authSessionStore,
            consentGrantedProvider = {
                memoryRepository.systemMemoryDataStore.cloudConsentGrantedFlow.firstOrNull() ?: false
            }
        )
        registerLlmProvider(cloud)
        setActiveLlmProvider(cloud.getProviderId())
        if (!BuildConfig.DEBUG) {
            unregisterLlmProvider("local_on_device")
            unregisterLlmProvider("cloud_gateway")
        }
    }

    val sttManager: SttManager = SttManager(providers = providerManager.getSttProviders())
    val autonomyPolicy: DefaultAutonomyPolicy = DefaultAutonomyPolicy()
    val appResolver: PackageManagerAppResolver = PackageManagerAppResolver(appContext)
    val systemToolsAdapter: SystemToolsAdapter = SystemToolsAdapter(appContext)
    val communicationToolsAdapter: CommunicationToolsAdapter = CommunicationToolsAdapter(appContext)
    val callStateMonitor: CallStateMonitor = CallStateMonitor(appContext)
    val earconPlayer: AssistantEarconPlayer = AssistantEarconPlayer()
    val ttsManager: TtsManager = TtsManager(appContext, callStateMonitor)

    @Volatile
    private var customBlockedPackages: Set<String> = emptySet()

    val hardGuardrailEngine: HardGuardrailEngine = HardGuardrailEngine { customBlockedPackages }
    val screenCaptureCoordinator: ScreenCaptureCoordinator = ScreenCaptureCoordinator()
    val overlayController: OverlayController = editionCapabilities.overlayController()

    private val containerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    @Volatile
    private var started = false

    fun ensureStarted() {
        if (started) return
        started = true
        callStateMonitor.start()
        val ds = memoryRepository.systemMemoryDataStore

        containerScope.launch {
            ds.migrateSecretsIfNeeded()
            appResolver.warmUp()
        }

        if (BuildConfig.DEBUG) {
            containerScope.launch {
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
        }

        containerScope.launch {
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

        if (editionCapabilities.supportsRemoteBridge) {
            containerScope.launch {
                combine(
                    ds.mobileRunBridgeUrlFlow,
                    ds.mobileRunApiKeyFlow
                ) { url, key ->
                    Pair(url, key)
                }.collect { (url, key) ->
                    editionCapabilities.updateMobileRunConfig(url, key)
                }
            }
        }

        containerScope.launch {
            ds.customBlockedPackagesFlow.collect { pkgs ->
                customBlockedPackages = pkgs
            }
        }
    }

    fun attachToOrchestrator(orchestrator: AIOrchestrator) {
        orchestrator.setAppContext(appContext)
        orchestrator.setEditionCapabilities(editionCapabilities)
        orchestrator.setProviderManager(providerManager)
        orchestrator.setAutonomyPolicy(autonomyPolicy)
        orchestrator.setMemoryRepository(memoryRepository)
        orchestrator.setAppResolver(appResolver)
        editionCapabilities.activeDeviceControllerOrNull()?.let {
            orchestrator.setDeviceController(it)
        }
        orchestrator.setSystemToolsAdapter(systemToolsAdapter)
        orchestrator.setCommunicationToolsAdapter(communicationToolsAdapter)
        orchestrator.setCallStateMonitor(callStateMonitor)
        orchestrator.setHardGuardrailEngine(hardGuardrailEngine)
        orchestrator.setScreenCaptureCoordinator(screenCaptureCoordinator)
        orchestrator.setOverlayController(overlayController)

        containerScope.launch {
            memoryRepository.systemMemoryDataStore.agentOperationModeFlow.collect { modeKey ->
                orchestrator.setOperationMode(AgentOperationMode.fromKey(modeKey))
            }
        }
        containerScope.launch {
            memoryRepository.systemMemoryDataStore.savedAddressesFlow.collect { addrs ->
                orchestrator.setSavedAddresses(addrs)
            }
        }
    }

    fun release() {
        containerScope.cancel()
        earconPlayer.release()
        ttsManager.release()
        callStateMonitor.stop()
        editionCapabilities.release()
        debugLlmBridge.closeLocalLlmProviders(providerManager.getLlmProviders())
    }
}
