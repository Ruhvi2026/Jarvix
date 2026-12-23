package com.example.jarvix

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.dropUnlessResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.ui.NavDisplay
import com.example.jarvix.di.JarvixContainer
import com.example.jarvix.device.stt.WhisperSttProvider
import com.example.jarvix.domain.provider.CloudGatewayLlmProvider
import com.example.jarvix.orchestrator.AIOrchestrator
import com.example.jarvix.service.JarvixTileService
import com.example.jarvix.service.WakeWordService
import com.example.jarvix.ui.chat.ChatScreen
import com.example.jarvix.ui.dashboard.DashboardScreen
import com.example.jarvix.ui.navigation.ChatRoute
import com.example.jarvix.ui.navigation.DashboardRoute
import com.example.jarvix.ui.navigation.OnboardingRoute
import com.example.jarvix.ui.navigation.SettingsRoute
import com.example.jarvix.ui.onboarding.OnboardingScreen
import com.example.jarvix.ui.settings.SettingsScreen
import com.example.jarvix.ui.theme.JarvixTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first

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
                val container = remember { JarvixContainer(appContext) }
                val providerManager = container.providerManager
                val sttManager = container.sttManager
                val autonomyPolicy = container.autonomyPolicy
                val memoryRepository = container.memoryRepository
                val appResolver = container.appResolver
                val accessibilityAdapter = container.accessibilityAdapter
                val shizukuAdapter = container.shizukuAdapter
                val mobileRunAdapter = container.mobileRunAdapter
                val executionRouter = container.executionRouter
                val systemToolsAdapter = container.systemToolsAdapter
                val communicationToolsAdapter = container.communicationToolsAdapter
                val callStateMonitor = container.callStateMonitor
                val earconPlayer = container.earconPlayer
                val ttsManager = container.ttsManager
                val currentVoiceTrigger by voiceLaunchTrigger

                val backStack = remember { mutableStateListOf<Any>(DashboardRoute) }
                var checkedOnboarding by remember { mutableStateOf(false) }

                LaunchedEffect(Unit) {
                    callStateMonitor.start()
                    memoryRepository.systemMemoryDataStore.migrateSecretsIfNeeded()
                    container.attachToOrchestrator(mainOrchestrator)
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

                DisposableEffect(container) {
                    onDispose {
                        container.release()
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
