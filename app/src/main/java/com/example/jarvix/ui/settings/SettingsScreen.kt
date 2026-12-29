package com.example.jarvix.ui.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.jarvix.BuildConfig
import com.example.jarvix.data.datastore.ActivationMode
import com.example.jarvix.data.datastore.CallConfirmationMode
import com.example.jarvix.data.datastore.DEFAULT_MUSIC_APP_AUTO
import com.example.jarvix.data.datastore.SearchEngine
import com.example.jarvix.data.remote.JarvisAccountInfo
import com.example.jarvix.data.remote.JarvisApiClient
import com.example.jarvix.data.remote.JarvisUsageInfo
import com.example.jarvix.data.repository.MemoryRepository
import com.example.jarvix.device.location.LocationDetectResult
import com.example.jarvix.device.location.LocationPincodeHelper
import com.example.jarvix.device.stt.SttManager
import com.example.jarvix.device.stt.WhisperSttProvider
import com.example.jarvix.device.wake.WakeWordEngineMode
import com.example.jarvix.di.createDefaultProviderManager
import com.example.jarvix.domain.agent.AgentOperationMode
import com.example.jarvix.domain.autonomy.AutonomyPolicy
import com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy
import com.example.jarvix.domain.edition.EditionCapabilities
import com.example.jarvix.domain.edition.NoOpEditionCapabilities
import com.example.jarvix.domain.provider.AIProviderManager
import com.example.jarvix.domain.provider.CloudGatewayLlmProvider
import com.example.jarvix.domain.provider.DebugLlmBridge
import com.example.jarvix.domain.provider.NoOpDebugLlmBridge
import com.example.jarvix.domain.provider.ProviderHealth
import com.example.jarvix.domain.provider.ValidationProgressState
import com.example.jarvix.domain.provider.ValidationStep
import com.example.jarvix.domain.research.SavedAddressEntry
import com.example.jarvix.service.WakeWordService
import com.example.jarvix.ui.theme.JarvixTheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    providerManager: AIProviderManager = remember { createDefaultProviderManager() },
    sttManager: SttManager? = null,
    autonomyPolicy: AutonomyPolicy = remember { DefaultAutonomyPolicy() },
    editionCapabilities: EditionCapabilities = NoOpEditionCapabilities,
    debugLlmBridge: DebugLlmBridge = NoOpDebugLlmBridge,
    apiClient: JarvisApiClient? = null,
    memoryRepository: MemoryRepository? = null,
    onOpenOnboarding: () -> Unit = {},
    onSignedOut: () -> Unit = {}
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
                ?: "jarvis_cloud"
        )
    }

    var accountInfo by remember { mutableStateOf<JarvisAccountInfo?>(null) }
    var usageInfo by remember { mutableStateOf<JarvisUsageInfo?>(null) }
    var accountLoading by remember { mutableStateOf(false) }
    var accountError by remember { mutableStateOf<String?>(null) }

    var healthStatusMap by remember {
        mutableStateOf<Map<String, ProviderHealth>>(emptyMap())
    }
    var isCheckingHealth by remember { mutableStateOf(false) }

    var accessibilityConnected by remember {
        mutableStateOf(editionCapabilities.isAccessibilityConnected())
    }
    var overlayGranted by remember {
        mutableStateOf(Settings.canDrawOverlays(context))
    }
    var shizukuInstalledAndRunning by remember {
        mutableStateOf(editionCapabilities.isShizukuInstalledAndRunning())
    }
    var shizukuGranted by remember {
        mutableStateOf(editionCapabilities.isShizukuGranted())
    }
    var memoryStatusMessage by remember { mutableStateOf<String?>(null) }

    val dataStore = memoryRepository?.systemMemoryDataStore
    val cloudApiUrl by dataStore?.cloudApiUrlFlow?.collectAsState(initial = "https://api.openai.com/v1/chat/completions") ?: remember { mutableStateOf("https://api.openai.com/v1/chat/completions") }
    val cloudApiKey by dataStore?.cloudApiKeyFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val cloudModelName by dataStore?.cloudModelNameFlow?.collectAsState(initial = "gpt-4o-mini") ?: remember { mutableStateOf("gpt-4o-mini") }
    val localModelUri by dataStore?.localModelUriFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val defaultSearchEngineKey by dataStore?.defaultSearchEngineFlow?.collectAsState(initial = SearchEngine.DUCKDUCKGO.key) ?: remember { mutableStateOf(SearchEngine.DUCKDUCKGO.key) }
    val defaultMusicAppPkg by dataStore?.defaultMusicAppFlow?.collectAsState(initial = DEFAULT_MUSIC_APP_AUTO) ?: remember { mutableStateOf(DEFAULT_MUSIC_APP_AUTO) }
    val activationModeKey by dataStore?.activationModeFlow?.collectAsState(initial = ActivationMode.MANUAL_BUTTON.key) ?: remember { mutableStateOf(ActivationMode.MANUAL_BUTTON.key) }
    val installedMusicApps = remember(context) {
        com.example.jarvix.device.app.PackageManagerAppResolver(context).getInstalledMusicApps()
    }
    val callConfirmationModeKey by dataStore?.callConfirmationModeFlow?.collectAsState(initial = CallConfirmationMode.CONFIRM_BEFORE_CALL.key) ?: remember { mutableStateOf(CallConfirmationMode.CONFIRM_BEFORE_CALL.key) }
    val ttsEnabled by dataStore?.ttsEnabledFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val handsFreeAutoListen by dataStore?.handsFreeAutoListenFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val wakeWordEnabled by dataStore?.wakeWordEnabledFlow?.collectAsState(initial = false) ?: remember { mutableStateOf(false) }
    val briefModeEnabled by dataStore?.briefModeEnabledFlow?.collectAsState(initial = false) ?: remember { mutableStateOf(false) }
    val agentOperationModeKey by dataStore?.agentOperationModeFlow?.collectAsState(initial = AgentOperationMode.DRIVE.key) ?: remember { mutableStateOf(AgentOperationMode.DRIVE.key) }
    val customBlockedPackages by dataStore?.customBlockedPackagesFlow?.collectAsState(initial = emptySet()) ?: remember { mutableStateOf(emptySet()) }
    val strictConfirmation by dataStore?.strictActionConfirmationFlow?.collectAsState(initial = true) ?: remember { mutableStateOf(true) }
    val savedDefaultPincode by dataStore?.savedDefaultPincodeFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val savedDefaultAddressLabel by dataStore?.savedDefaultAddressLabelFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val savedAddresses by dataStore?.savedAddressesFlow?.collectAsState(initial = emptyList()) ?: remember { mutableStateOf(emptyList()) }
    val priceWatches by memoryRepository?.priceWatchesFlow?.collectAsState(initial = emptyList()) ?: remember { mutableStateOf(emptyList()) }
    var showAddressDialog by remember { mutableStateOf(false) }
    var addrLabelInput by remember { mutableStateOf("Home") }
    var addrCityInput by remember { mutableStateOf("") }
    var addrPinInput by remember { mutableStateOf("") }
    var addrLineInput by remember { mutableStateOf("") }
    var gpsStatusMsg by remember { mutableStateOf<String?>(null) }
    var newBlockedPackageInput by remember { mutableStateOf("") }

    val settingsLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { map ->
        val granted = map.values.any { it }
        if (granted) {
            coroutineScope.launch {
                when (val res = LocationPincodeHelper.detectCurrentLocation(context)) {
                    is LocationDetectResult.Success -> {
                        addrCityInput = res.location.city
                        addrPinInput = res.location.pincode
                        addrLineInput = res.location.addressLine
                        gpsStatusMsg = "Detected: ${res.location.addressLine} (${res.location.pincode})"
                    }
                    is LocationDetectResult.Unavailable -> gpsStatusMsg = res.reason
                    LocationDetectResult.PermissionMissing -> gpsStatusMsg = "Location permission required"
                }
            }
        } else {
            gpsStatusMsg = "Location permission denied"
        }
    }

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
    val wakeWordEngineModeKey by dataStore?.wakeWordEngineModeFlow?.collectAsState(initial = WakeWordEngineMode.VAD_ACOUSTIC.key) ?: remember { mutableStateOf(WakeWordEngineMode.VAD_ACOUSTIC.key) }
    val sileroModelPresent = remember(context) {
        try {
            context.assets.open("models/silero_vad.onnx").use { it.available() > 0 }
        } catch (_: Exception) {
            false
        }
    }
    val mobileRunBridgeUrl by dataStore?.mobileRunBridgeUrlFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }
    val mobileRunApiKey by dataStore?.mobileRunApiKeyFlow?.collectAsState(initial = "") ?: remember { mutableStateOf("") }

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

    var editingMobileRunUrl by remember { mutableStateOf(mobileRunBridgeUrl) }
    var editingMobileRunKey by remember { mutableStateOf(mobileRunApiKey) }
    var hasEditedMobileRunUrl by remember { mutableStateOf(false) }
    var hasEditedMobileRunKey by remember { mutableStateOf(false) }
    var showMobileRunKey by remember { mutableStateOf(false) }
    var mobileRunDebounceJob by remember { mutableStateOf<Job?>(null) }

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
    LaunchedEffect(mobileRunBridgeUrl) {
        if (!hasEditedMobileRunUrl) editingMobileRunUrl = mobileRunBridgeUrl
    }
    LaunchedEffect(mobileRunApiKey) {
        if (!hasEditedMobileRunKey) editingMobileRunKey = mobileRunApiKey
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

    var cachedModelsBytes by remember {
        mutableStateOf(debugLlmBridge.getCachedModelsSizeBytes(llmProviders))
    }

    fun loadAccountAndUsage() {
        val client = apiClient ?: return
        accountLoading = true
        accountError = null
        coroutineScope.launch {
            val accRes = client.fetchAccount()
            val usgRes = client.fetchUsage()
            accRes.onSuccess { accountInfo = it }
            usgRes.onSuccess { usageInfo = it }
            val firstFailure = accRes.exceptionOrNull() ?: usgRes.exceptionOrNull()
            if (firstFailure != null) {
                accountError = firstFailure.message ?: "Unable to load account details."
            }
            accountLoading = false
        }
    }

    LaunchedEffect(apiClient) {
        if (apiClient != null) {
            loadAccountAndUsage()
        }
    }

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

    fun syncMobileRunLive(url: String, key: String) {
        editionCapabilities.updateMobileRunConfig(url, key)
    }

    fun refreshDiagnostics() {
        isCheckingHealth = true
        accessibilityConnected = editionCapabilities.isAccessibilityConnected()
        overlayGranted = Settings.canDrawOverlays(context)
        shizukuInstalledAndRunning = editionCapabilities.isShizukuInstalledAndRunning()
        shizukuGranted = editionCapabilities.isShizukuGranted()
        hasContactsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        hasCallPhonePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        hasPhoneStatePermission = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        hasSmsPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED
        cachedModelsBytes = debugLlmBridge.getCachedModelsSizeBytes(llmProviders)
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

    DisposableEffect(editionCapabilities) {
        val permCb: (Int, Int) -> Unit = { _, _ -> refreshDiagnostics() }
        val binderCb: (Boolean) -> Unit = { _ -> refreshDiagnostics() }
        editionCapabilities.addShizukuCallbacks(permCb, binderCb)
        onDispose {
            editionCapabilities.removeShizukuCallbacks(permCb, binderCb)
        }
    }

    fun runLocalModelValidation(uri: Uri, persistUri: Boolean, persistWarning: String? = null) {
        if (!BuildConfig.DEBUG || !debugLlmBridge.isDebugModelSupported) return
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
            debugLlmBridge.validateModelFileWithProgress(context, uri).collect { progress ->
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
    ) { uri: Uri? ->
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
        if (BuildConfig.DEBUG && debugLlmBridge.isDebugModelSupported && localModelUri.isNotBlank() && localModelUri != lastValidatedUri && !isValidatingLocalModel) {
            val uri = try { Uri.parse(localModelUri) } catch (_: Exception) { null }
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

        // --- ACCOUNT & USAGE CARD ---
        if (apiClient != null) {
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
                            Text(
                                text = "Account & Usage",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            TextButton(
                                onClick = { loadAccountAndUsage() },
                                enabled = !accountLoading
                            ) {
                                Text(if (accountLoading) "Refreshing..." else "Refresh")
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Account: ${accountInfo?.email ?: accountInfo?.userId ?: "Signed in"}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Plan: ${(accountInfo?.plan ?: usageInfo?.plan ?: "free").replaceFirstChar { it.uppercase() }} • Edition: ${(accountInfo?.edition ?: if (BuildConfig.IS_POWER_EDITION) "power" else "standard").replaceFirstChar { it.uppercase() }}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        usageInfo?.let { usage ->
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Daily AI Request Limit: ${usage.dailyRequestLimit}" +
                                    if (usage.resetAtIso.isNotBlank()) " (Resets: ${usage.resetAtIso})" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        accountError?.let { err ->
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        }
                        Spacer(modifier = Modifier.height(12.dp))
                        OutlinedButton(
                            onClick = {
                                coroutineScope.launch {
                                    apiClient.signOut()
                                    onSignedOut()
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Sign Out")
                        }
                    }
                }
            }
        }

        // --- SECTION 0: Offline Mode / Hybrid AI Status Banner & Force Offline Toggle (Debug only) ---
        if (BuildConfig.DEBUG) {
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
                                    "Requests are routed strictly to Local On-Device LLM and AndroidNativeSttProvider / local Whisper."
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

        // --- SECTION 2.5: Cloud Gateway Settings (Debug only) ---
        if (BuildConfig.DEBUG) {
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
        }

        // --- SECTION 2.6: Local On-Device Model Setup (Debug only) ---
        if (BuildConfig.DEBUG && debugLlmBridge.isDebugModelSupported) {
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
                            text = "Select a local model file up to 10 GB (.task, .litertlm, .tflite, .gguf).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))

                        Surface(
                            color = MaterialTheme.colorScheme.surface,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Text(
                                    text = "Format Compatibility:",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "• .task / .litertlm (MediaPipe GenAI / LiteRT-LM): Full on-device chat inference",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = "• .tflite / .gguf: Header & integrity validation only (requires Cloud API key for chat)",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }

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
                                        Uri.parse("https://huggingface.co/models?search=mediapipe+llm")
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

                        Spacer(modifier = Modifier.height(10.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Cached on device: ${debugLlmBridge.formatByteSize(cachedModelsBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            OutlinedButton(
                                onClick = {
                                    coroutineScope.launch {
                                        val freed = debugLlmBridge.clearLocalModelCache(llmProviders)
                                        cachedModelsBytes = debugLlmBridge.getCachedModelsSizeBytes(llmProviders)
                                        localModelStatusMessage = if (freed > 0) {
                                            "Freed ${debugLlmBridge.formatByteSize(freed)} from local cache."
                                        } else {
                                            "Local model cache is already empty."
                                        }
                                    }
                                },
                                enabled = cachedModelsBytes > 0L
                            ) {
                                Text("Clear Local Model Cache")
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
                        text = "Default Music & Media App",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Used when you say \"play <song>\". Auto prefers YouTube, then YouTube Music.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        val autoSelected = defaultMusicAppPkg == DEFAULT_MUSIC_APP_AUTO || defaultMusicAppPkg.isBlank()
                        FilterChip(
                            selected = autoSelected,
                            onClick = {
                                coroutineScope.launch { dataStore?.setDefaultMusicApp(DEFAULT_MUSIC_APP_AUTO) }
                            },
                            label = { Text("Auto (YouTube / YT Music)") },
                            leadingIcon = if (autoSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null
                        )
                        installedMusicApps.forEach { app ->
                            val selected = defaultMusicAppPkg == app.packageName
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    coroutineScope.launch { dataStore?.setDefaultMusicApp(app.packageName) }
                                },
                                label = { Text(app.displayLabel) },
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
                            "Jarvis will ask for confirmation before dialing a contact."
                        else
                            "Jarvis will place phone calls to saved preferred contacts immediately without asking.",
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
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = "Wake-Up Mode",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Choose how you want to wake Jarvis up",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    val activeActivationMode = ActivationMode.fromKey(activationModeKey)
                    val isVoiceWakeSelected = activeActivationMode != ActivationMode.MANUAL_BUTTON
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        FilterChip(
                            selected = isVoiceWakeSelected,
                            onClick = {
                                coroutineScope.launch { dataStore?.setActivationMode(ActivationMode.WAKE_WORD.key) }
                                val hasMic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                                if (hasMic) WakeWordService.start(context)
                            },
                            label = { Text("Voice Wake-Up") },
                            leadingIcon = if (isVoiceWakeSelected) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.CheckCircle,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            } else null
                        )
                        FilterChip(
                            selected = !isVoiceWakeSelected,
                            onClick = {
                                coroutineScope.launch { dataStore?.setActivationMode(ActivationMode.MANUAL_BUTTON.key) }
                                WakeWordService.stop(context)
                            },
                            label = { Text("Manual Power Button") },
                            leadingIcon = if (!isVoiceWakeSelected) {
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

                    Spacer(modifier = Modifier.height(8.dp))
                    if (!isVoiceWakeSelected) {
                        Text(
                            text = "Background microphone is OFF so videos on Facebook/YouTube never pause. Set Jarvis as your default Digital Assistant below to launch with a long-press of the Power button.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = {
                                try {
                                    val intent = Intent(Settings.ACTION_VOICE_INPUT_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    try {
                                        context.startActivity(Intent(Settings.ACTION_SETTINGS).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        })
                                    } catch (_: Exception) {
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Set Jarvis as Default Digital Assistant")
                        }
                    } else {
                        Text(
                            text = if (sileroModelPresent) {
                                "ONNX Silero VAD active — listens for \"Hey Jarvis\" without continuous polling."
                            } else {
                                "ONNX Runtime ready — add assets/models/silero_vad.onnx for neural VAD (energy VAD fallback currently active)."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        val activeWakeMode = WakeWordEngineMode.fromKey(wakeWordEngineModeKey)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            WakeWordEngineMode.entries.forEach { mode ->
                                val selected = activeWakeMode == mode
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        coroutineScope.launch { dataStore?.setWakeWordEngineMode(mode.key) }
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
                            text = if (hasContactsPermission) "Contacts: Granted" else "Contacts: Needed for calls",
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
                        val phoneOk = if (BuildConfig.IS_POWER_EDITION) {
                            hasCallPhonePermission && hasPhoneStatePermission
                        } else {
                            hasPhoneStatePermission
                        }
                        Text(
                            text = when {
                                !BuildConfig.IS_POWER_EDITION && phoneOk -> "Phone State (Call Guard): Granted"
                                !BuildConfig.IS_POWER_EDITION -> "Phone State: Needed for Call Guard silence"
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
                                val perms = if (BuildConfig.IS_POWER_EDITION) {
                                    arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
                                } else {
                                    arrayOf(Manifest.permission.READ_PHONE_STATE)
                                }
                                assistantPermissionLauncher.launch(perms)
                            },
                            enabled = !phoneOk
                        ) {
                            Text(if (phoneOk) "Granted" else "Grant")
                        }
                    }

                    if (BuildConfig.IS_POWER_EDITION) {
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
        }

        // --- SECTION 3: Safety & Confirmation Policy (Non-bypassable) ---
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Safety & Confirmation Policy",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Calls to new/ambiguous contacts, SMS, WhatsApp messages, send, publish, delete, and submit actions always require your explicit confirmation. Banking, UPI, wallet, password-manager apps and payments are always blocked. Saved preferred contacts can use Direct Call if selected above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // --- SECTION 3.5: Phone-Use Agent Mode & Protected Apps (Power Edition) ---
        if (BuildConfig.IS_POWER_EDITION) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Phone-Use Screen Agent",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Banking, UPI, password apps and payment buttons are always paused automatically.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Operation Mode", style = MaterialTheme.typography.labelLarge)
                        Spacer(modifier = Modifier.height(6.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AgentOperationMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = agentOperationModeKey == mode.key,
                                    onClick = {
                                        coroutineScope.launch { dataStore?.setAgentOperationMode(mode.key) }
                                    },
                                    label = { Text(mode.label) }
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text("Confirm Send / Delete / Post", style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "Require tap approval before irreversible or outbound actions",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Switch(
                                checked = strictConfirmation,
                                onCheckedChange = { enabled ->
                                    coroutineScope.launch { dataStore?.setStrictActionConfirmation(enabled) }
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Extra Excluded App Packages", style = MaterialTheme.typography.labelLarge)
                        Spacer(modifier = Modifier.height(6.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedTextField(
                                value = newBlockedPackageInput,
                                onValueChange = { newBlockedPackageInput = it },
                                label = { Text("Package (e.g. com.whatsapp)") },
                                modifier = Modifier.weight(1f),
                                singleLine = true
                            )
                            OutlinedButton(
                                onClick = {
                                    val pkg = newBlockedPackageInput.trim()
                                    if (pkg.isNotBlank()) {
                                        coroutineScope.launch {
                                            dataStore?.setCustomBlockedPackages(customBlockedPackages + pkg)
                                        }
                                        newBlockedPackageInput = ""
                                    }
                                },
                                enabled = newBlockedPackageInput.isNotBlank()
                            ) {
                                Text("Block")
                            }
                        }
                        if (customBlockedPackages.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                customBlockedPackages.sorted().forEach { pkg ->
                                    AssistChip(
                                        onClick = {
                                            coroutineScope.launch {
                                                dataStore?.setCustomBlockedPackages(customBlockedPackages - pkg)
                                            }
                                        },
                                        label = { Text("$pkg ×", style = MaterialTheme.typography.labelSmall) }
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Saved Addresses (Home / Office)", style = MaterialTheme.typography.labelLarge)
                            TextButton(onClick = {
                                addrLabelInput = if (savedAddresses.any { it.label.equals("Home", ignoreCase = true) }) "Office" else "Home"
                                addrCityInput = ""
                                addrPinInput = ""
                                addrLineInput = ""
                                gpsStatusMsg = null
                                showAddressDialog = true
                            }) {
                                Text("+ Add")
                            }
                        }
                        if (savedAddresses.isEmpty()) {
                            val fallbackText = listOf(savedDefaultAddressLabel, savedDefaultPincode).filter { it.isNotBlank() }.joinToString(", ")
                            Text(
                                text = fallbackText.ifBlank { "No saved address yet (tap + Add or let Jarvis ask)" },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            savedAddresses.forEach { entry ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(
                                            text = if (entry.isDefault) "${entry.label} (Default)" else entry.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (entry.isDefault) FontWeight.Bold else FontWeight.Normal
                                        )
                                        Text(
                                            text = entry.displayText().ifBlank { "No details" },
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        if (!entry.isDefault) {
                                            TextButton(onClick = {
                                                coroutineScope.launch { dataStore?.setDefaultSavedAddress(entry.id) }
                                            }) { Text("Default", style = MaterialTheme.typography.labelSmall) }
                                        }
                                        TextButton(onClick = {
                                            coroutineScope.launch { dataStore?.deleteSavedAddress(entry.id) }
                                        }) { Text("Remove", style = MaterialTheme.typography.labelSmall) }
                                    }
                                }
                            }
                        }

                        if (priceWatches.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(12.dp))
                            Text("Active Price Watches", style = MaterialTheme.typography.labelLarge)
                            Spacer(modifier = Modifier.height(4.dp))
                            priceWatches.forEach { watch ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text(watch.goal.take(45), style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                        val lastStr = watch.lastBestPriceInr?.let { "Last best: ₹${it.toInt()}" } ?: "No snapshot yet"
                                        Text(lastStr, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Switch(
                                        checked = watch.isActive,
                                        onCheckedChange = { active ->
                                            coroutineScope.launch { memoryRepository?.setPriceWatchActive(watch.id, active) }
                                        }
                                    )
                                    TextButton(onClick = {
                                        coroutineScope.launch { memoryRepository?.deletePriceWatch(watch.id) }
                                    }) { Text("×") }
                                }
                            }
                        }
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
                        text = "Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT}) • App v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_COMMIT_SHA}) • Edition: ${if (BuildConfig.IS_POWER_EDITION) "Power" else "Standard (Google Play Safe)"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(10.dp))

                    if (BuildConfig.IS_POWER_EDITION) {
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
                            Text(
                                text = if (overlayGranted) "Display Over Other Apps: Granted" else "Display Over Other Apps: Disabled",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f).padding(end = 8.dp),
                                color = if (overlayGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                            OutlinedButton(onClick = {
                                try {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                            Uri.parse("package:${context.packageName}")
                                        ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                                    )
                                } catch (_: Exception) {
                                    Toast.makeText(context, "Unable to open Overlay Settings.", Toast.LENGTH_SHORT).show()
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
                                    editionCapabilities.requestShizukuPermission()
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

                        Spacer(modifier = Modifier.height(14.dp))
                        Text(
                            text = "MobileRun Remote Bridge (Optional)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        OutlinedTextField(
                            value = editingMobileRunUrl,
                            onValueChange = {
                                hasEditedMobileRunUrl = true
                                editingMobileRunUrl = it
                                syncMobileRunLive(it, editingMobileRunKey)
                                mobileRunDebounceJob?.cancel()
                                mobileRunDebounceJob = coroutineScope.launch {
                                    delay(400L)
                                    dataStore?.setMobileRunBridgeUrl(it)
                                }
                            },
                            label = { Text("Bridge Endpoint URL (HTTPS or localhost)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false
                            )
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = editingMobileRunKey,
                            onValueChange = {
                                hasEditedMobileRunKey = true
                                editingMobileRunKey = it
                                syncMobileRunLive(editingMobileRunUrl, it)
                                mobileRunDebounceJob?.cancel()
                                mobileRunDebounceJob = coroutineScope.launch {
                                    delay(400L)
                                    dataStore?.setMobileRunApiKey(it)
                                }
                            },
                            label = { Text("Bridge API Key (Encrypted)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Password,
                                autoCorrectEnabled = false
                            ),
                            visualTransformation = if (showMobileRunKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showMobileRunKey = !showMobileRunKey }) {
                                    Icon(
                                        imageVector = if (showMobileRunKey) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = if (showMobileRunKey) "Hide API Key" else "Show API Key"
                                    )
                                }
                            }
                        )
                    }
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

    if (showAddressDialog) {
        AlertDialog(
            onDismissRequest = { showAddressDialog = false },
            title = { Text("Save Address") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = addrLabelInput,
                        onValueChange = { addrLabelInput = it },
                        label = { Text("Label (Home / Office)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = addrPinInput,
                        onValueChange = { addrPinInput = it },
                        label = { Text("Pincode") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = addrCityInput,
                        onValueChange = { addrCityInput = it },
                        label = { Text("City") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = addrLineInput,
                        onValueChange = { addrLineInput = it },
                        label = { Text("Area / Landmark") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = {
                            if (LocationPincodeHelper.hasLocationPermission(context)) {
                                coroutineScope.launch {
                                    when (val res = LocationPincodeHelper.detectCurrentLocation(context)) {
                                        is LocationDetectResult.Success -> {
                                            addrCityInput = res.location.city
                                            addrPinInput = res.location.pincode
                                            addrLineInput = res.location.addressLine
                                            gpsStatusMsg = "Detected: ${res.location.addressLine} (${res.location.pincode})"
                                        }
                                        is LocationDetectResult.Unavailable -> gpsStatusMsg = res.reason
                                        LocationDetectResult.PermissionMissing -> gpsStatusMsg = "Location permission required"
                                    }
                                }
                            } else {
                                val perms = if (BuildConfig.IS_POWER_EDITION) {
                                    arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
                                } else {
                                    arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)
                                }
                                settingsLocationLauncher.launch(perms)
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Detect Current GPS Pincode")
                    }
                    gpsStatusMsg?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val lbl = addrLabelInput.trim().ifBlank { "Home" }
                        coroutineScope.launch {
                            dataStore?.upsertSavedAddress(
                                SavedAddressEntry(
                                    id = lbl.lowercase().replace(" ", "_"),
                                    label = lbl,
                                    city = addrCityInput.trim(),
                                    pincode = addrPinInput.trim(),
                                    addressLine = addrLineInput.trim(),
                                    isDefault = savedAddresses.isEmpty()
                                )
                            )
                        }
                        showAddressDialog = false
                    },
                    enabled = addrPinInput.isNotBlank() || addrCityInput.isNotBlank() || addrLineInput.isNotBlank()
                ) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showAddressDialog = false }) { Text("Cancel") }
            }
        )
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
                        editingWhisperKey = ""
                        editingWhisperUrl = WhisperSttProvider.DEFAULT_ENDPOINT_URL
                        editingWhisperModel = WhisperSttProvider.DEFAULT_MODEL
                        editingMobileRunUrl = ""
                        editingMobileRunKey = ""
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
