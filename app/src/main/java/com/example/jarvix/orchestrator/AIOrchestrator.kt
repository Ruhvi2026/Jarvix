package com.example.jarvix.orchestrator

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.jarvix.device.adapter.AccessibilityDeviceAdapter
import com.example.jarvix.device.adapter.ShizukuDeviceAdapter
import com.example.jarvix.device.controller.ExecutionRouter
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UIAction
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class OrchestratorState(
    val currentState: ExecutionState = ExecutionState.CREATED,
    val currentTask: String = "",
    val logMessages: List<String> = emptyList(),
    val activeAdapterName: String = "None"
)

class AIOrchestrator(
    private var deviceController: DeviceController? = null
) : ViewModel() {

    private val _state = MutableStateFlow(OrchestratorState())
    val state: StateFlow<OrchestratorState> = _state.asStateFlow()

    private var activeJob: Job? = null

    fun setDeviceController(controller: DeviceController) {
        this.deviceController = controller
    }

    private fun getController(): DeviceController {
        return deviceController ?: ExecutionRouter(
            accessibilityAdapter = AccessibilityDeviceAdapter(),
            shizukuAdapter = ShizukuDeviceAdapter()
        )
    }

    fun submitTask(task: String) {
        val activeStates = listOf(
            ExecutionState.PLANNING,
            ExecutionState.UNDERSTANDING,
            ExecutionState.RUNNING,
            ExecutionState.VERIFYING,
            ExecutionState.RECOVERING
        )
        if (_state.value.currentState in activeStates) {
            _state.value = _state.value.copy(
                logMessages = _state.value.logMessages + "A task is already running. Please wait or cancel current task."
            )
            return
        }

        activeJob = viewModelScope.launch {
            try {
                // 1. PLANNING phase
                _state.value = OrchestratorState(
                    currentState = ExecutionState.PLANNING,
                    currentTask = task,
                    logMessages = listOf("Received task: $task", "Step 1: Planning execution strategy...")
                )

                val controller = getController()
                val adapterName = (controller as? ExecutionRouter)?.getActiveAdapter()?.javaClass?.simpleName
                    ?: controller.javaClass.simpleName
                _state.value = _state.value.copy(activeAdapterName = adapterName)

                // 2. UNDERSTANDING / OBSERVE phase
                _state.value = _state.value.copy(
                    currentState = ExecutionState.UNDERSTANDING,
                    logMessages = _state.value.logMessages + "Step 2: Observing screen state via ExecutionRouter ($adapterName)..."
                )

                val screenObs: ScreenObservation = controller.observeScreen()
                val elementCount = screenObs.elements.size
                _state.value = _state.value.copy(
                    logMessages = _state.value.logMessages + "Captured screen observation: $elementCount UI elements detected."
                )

                // Determine action based on task intent
                val actionToExecute: UIAction? = determineActionFromTask(task, screenObs)
                if (actionToExecute == null) {
                    _state.value = _state.value.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = _state.value.logMessages + listOf(
                            "No supported device-action intent was detected.",
                            "No device action was executed. Conversational AI is not configured in this build yet."
                        )
                    )
                    return@launch
                }

                // 3. EXECUTE / RUNNING phase
                _state.value = _state.value.copy(
                    currentState = ExecutionState.RUNNING,
                    logMessages = _state.value.logMessages + "Step 3: Executing action -> ${formatAction(actionToExecute)}"
                )

                val actionResult: ActionResult = controller.executeAction(actionToExecute)
                _state.value = _state.value.copy(
                    logMessages = _state.value.logMessages + "Action result status: ${actionResult.status}, errorCode: ${actionResult.errorCode}"
                )

                if (actionResult.status == ExecutionState.FAILED) {
                    _state.value = _state.value.copy(
                        currentState = ExecutionState.FAILED,
                        logMessages = _state.value.logMessages + "Task execution failed at step 3 with error ${actionResult.errorCode}."
                    )
                    return@launch
                }

                // 4. VERIFYING phase
                _state.value = _state.value.copy(
                    currentState = ExecutionState.VERIFYING,
                    logMessages = _state.value.logMessages + "Step 4: Verifying execution state & screen stability..."
                )

                val postObservation = controller.observeScreen()
                val isStable = controller.waitForStableScreen(2000L)

                _state.value = _state.value.copy(
                    logMessages = _state.value.logMessages + "Post-observation: ${postObservation.elements.size} elements. Screen stable: $isStable."
                )

                // Final state transition
                _state.value = _state.value.copy(
                    currentState = ExecutionState.COMPLETED,
                    logMessages = _state.value.logMessages + "Task completed successfully."
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(
                    currentState = ExecutionState.FAILED,
                    logMessages = _state.value.logMessages + "Task failed with exception: ${e.message}"
                )
            }
        }
    }

    fun cancelTask() {
        if (activeJob?.isActive == true) {
            activeJob?.cancel()
            _state.value = _state.value.copy(
                currentState = ExecutionState.CANCELLED,
                logMessages = _state.value.logMessages + "Task was cancelled by user."
            )
        }
    }

    private fun formatAction(action: UIAction): String {
        return when (action) {
            is UIAction.Tap -> "Tap(target=${action.target.text ?: action.target.viewIdResourceName ?: "target"})"
            is UIAction.LongPress -> "LongPress(target=${action.target.text ?: action.target.viewIdResourceName ?: "target"})"
            is UIAction.InputText -> "InputText(text=${action.text})"
            is UIAction.Swipe -> "Swipe(start=(${action.startX},${action.startY}), end=(${action.endX},${action.endY}))"
            is UIAction.Scroll -> "Scroll(forward=${action.forward})"
            is UIAction.PressBack -> "PressBack"
            is UIAction.LaunchTarget -> "LaunchTarget(package=${action.packageName})"
        }
    }

    private fun determineActionFromTask(task: String, screenObs: ScreenObservation): UIAction? {
        val lowerTask = task.lowercase()
        return when {
            lowerTask.startsWith("open ") || lowerTask.startsWith("launch ") -> {
                val pkg = task.substringAfter(" ").trim()
                UIAction.LaunchTarget(pkg)
            }
            lowerTask == "back" ||
                    lowerTask == "go back" || lowerTask.startsWith("go back ") ||
                    lowerTask == "press back" || lowerTask.startsWith("press back ") -> UIAction.PressBack
            lowerTask.startsWith("scroll ") || lowerTask == "scroll" -> UIAction.Scroll(forward = true)
            lowerTask.startsWith("tap ") || lowerTask.startsWith("click ") -> {
                val targetName = task.trim().replaceFirst(Regex("(?i)^(tap|click)\\s+"), "")
                val element = screenObs.elements.find {
                    it.text?.contains(targetName, ignoreCase = true) == true ||
                    it.contentDescription?.contains(targetName, ignoreCase = true) == true ||
                    it.viewIdResourceName?.contains(targetName, ignoreCase = true) == true
                }
                val uiTarget = UiTarget(
                    text = element?.text ?: targetName
                )
                UIAction.Tap(uiTarget)
            }
            lowerTask.startsWith("type ") || lowerTask.startsWith("input ") -> {
                val textToInput = task.trim().replaceFirst(Regex("(?i)^(type|input)\\s+"), "")
                val target = screenObs.elements.find { it.isEditable }?.let {
                    UiTarget(viewIdResourceName = it.viewIdResourceName)
                } ?: UiTarget()
                UIAction.InputText(textToInput, target)
            }
            else -> null
        }
    }
}
