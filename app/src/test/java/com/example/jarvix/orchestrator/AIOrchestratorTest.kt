package com.example.jarvix.orchestrator

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AIOrchestratorTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private open class FakeDeviceController(
        var shouldFailAction: Boolean = false,
        var simulateScreenChangeOnScrollOrBack: Boolean = true
    ) : DeviceController {

        var lastExecutedAction: UIAction? = null
        var observeScreenCallCount = 0
        private var screenTick = 0

        override suspend fun getDeviceInfo(): DeviceInfo = DeviceInfo("Test", "Model", 33)

        override suspend fun observeScreen(): ScreenObservation {
            observeScreenCallCount++
            val label = if (screenTick == 0) "Settings" else "Settings (Scrolled #$screenTick)"
            return ScreenObservation(
                elements = listOf(
                    UiElement(
                        text = label,
                        contentDescription = "Open Settings",
                        viewIdResourceName = "btn_settings",
                        className = "android.widget.Button",
                        bounds = android.graphics.Rect(0, 0, 100, 100),
                        isClickable = true,
                        isEditable = false,
                        isScrollable = false
                    )
                ),
                screenWidth = 1080,
                screenHeight = 2400,
                density = 2.0f,
                rotation = 0
            )
        }

        private fun makeResult(target: UiTarget? = null): ActionResult {
            if (shouldFailAction) {
                return ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.EXECUTION_FAILED)
            }
            if (target != null && target.text == "NonExistentButton") {
                return ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.TARGET_NOT_FOUND)
            }
            return ActionResult(status = ExecutionState.COMPLETED)
        }

        override suspend fun executeAction(action: UIAction): ActionResult {
            lastExecutedAction = action
            return super.executeAction(action)
        }

        override suspend fun launchTarget(packageName: String): ActionResult = makeResult()
        override suspend fun tap(target: UiTarget): ActionResult = makeResult(target)
        override suspend fun longPress(target: UiTarget): ActionResult = makeResult(target)
        override suspend fun inputText(text: String, target: UiTarget): ActionResult = makeResult(target)
        override suspend fun scroll(forward: Boolean): ActionResult {
            val res = makeResult()
            if (res.status == ExecutionState.COMPLETED && simulateScreenChangeOnScrollOrBack) {
                screenTick++
            }
            return res
        }
        override suspend fun pressBack(): ActionResult {
            val res = makeResult()
            if (res.status == ExecutionState.COMPLETED && simulateScreenChangeOnScrollOrBack) {
                screenTick++
            }
            return res
        }
        override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean = true
    }

    @Test
    fun testSubmitTask_successfulFlow() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("tap Settings")
        testDispatcher.scheduler.advanceUntilIdle()

        println("LOGS: " + orchestrator.state.value.logMessages)

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.COMPLETED, currentState)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("Task completed successfully") })
        assertNotNull(fakeController.lastExecutedAction)
        assertTrue(fakeController.lastExecutedAction is UIAction.Tap)
    }

    @Test
    fun testSubmitTask_actionFailure() = runTest {
        val fakeController = FakeDeviceController(shouldFailAction = true)
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("open com.example.app")
        testDispatcher.scheduler.advanceUntilIdle()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.FAILED, currentState)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("Task execution failed") })
    }

    @Test
    fun testCancelTask() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("scroll down")
        orchestrator.cancelTask()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.CANCELLED, currentState)
    }

    @Test
    fun testSubmitTask_conversationalInput_doesNotTriggerDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("hello how are you")
        testDispatcher.scheduler.advanceUntilIdle()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.COMPLETED, currentState)
        assertEquals(0, fakeController.observeScreenCallCount)
        assertNull(fakeController.lastExecutedAction)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("Intent: Conversation") })
    }

    @Test
    fun testSubmitTask_greetings_neverInvokesDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        val greetings = listOf("hello", "hi", "good morning")
        for (greeting in greetings) {
            fakeController.observeScreenCallCount = 0
            fakeController.lastExecutedAction = null

            orchestrator.submitTask(greeting)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
            assertEquals("observeScreen() should NEVER be called for greeting '$greeting'", 0, fakeController.observeScreenCallCount)
            assertNull("executeAction() should NEVER be called for greeting '$greeting'", fakeController.lastExecutedAction)
            assertTrue(orchestrator.state.value.logMessages.any { it.contains("Intent: Conversation") })
        }
    }

    @Test
    fun testSubmitTask_identityQueries_neverInvokesDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        val identityQueries = listOf("who are you?", "what is your name?", "what can you do?")
        for (query in identityQueries) {
            fakeController.observeScreenCallCount = 0
            fakeController.lastExecutedAction = null

            orchestrator.submitTask(query)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
            assertEquals("observeScreen() should NEVER be called for identity query '$query'", 0, fakeController.observeScreenCallCount)
            assertNull("executeAction() should NEVER be called for identity query '$query'", fakeController.lastExecutedAction)
            assertTrue(orchestrator.state.value.logMessages.any { it.contains("Intent: Conversation") })
        }
    }

    @Test
    fun testSubmitTask_scienceQuestions_neverInvokesDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        val scienceQuestions = listOf(
            "what is gravity?",
            "why is the sky blue?",
            "how far is the moon?",
            "explain photosynthesis"
        )
        for (question in scienceQuestions) {
            fakeController.observeScreenCallCount = 0
            fakeController.lastExecutedAction = null

            orchestrator.submitTask(question)
            testDispatcher.scheduler.advanceUntilIdle()

            assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
            assertEquals("observeScreen() should NEVER be called for science question '$question'", 0, fakeController.observeScreenCallCount)
            assertNull("executeAction() should NEVER be called for science question '$question'", fakeController.lastExecutedAction)
            assertTrue(orchestrator.state.value.logMessages.any { it.contains("Intent: Conversation") })
        }
    }

    @Test
    fun testSubmitTask_deviceTasks_invokesDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(
            deviceController = fakeController,
            autonomyPolicy = com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy()
        )

        val deviceTasks = listOf(
            "open settings",
            "tap Settings",
            "scroll down"
        )
        for (task in deviceTasks) {
            fakeController.observeScreenCallCount = 0
            fakeController.lastExecutedAction = null

            orchestrator.submitTask(task)
            testDispatcher.scheduler.advanceUntilIdle()

            if (orchestrator.state.value.currentState == ExecutionState.WAITING_APPROVAL) {
                orchestrator.approvePendingTask()
                testDispatcher.scheduler.advanceUntilIdle()
            }

            assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
            assertTrue("observeScreen() MUST be called for device task '$task'", fakeController.observeScreenCallCount > 0)
            assertNotNull("executeAction() MUST be called for device task '$task'", fakeController.lastExecutedAction)
        }
    }

    @Test
    fun testSubmitTask_unresolvableTarget_failsExecutionWithTargetNotFound() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("tap NonExistentButton")
        testDispatcher.scheduler.advanceUntilIdle()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.FAILED, currentState)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("TARGET_NOT_FOUND") || it.contains("failed") })
    }

    @Test
    fun testSubmitTask_blankTapTarget_failsExecution() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("tap ")
        testDispatcher.scheduler.advanceUntilIdle()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.FAILED, currentState)
        assertNull(fakeController.lastExecutedAction)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("TARGET_NOT_FOUND") })
    }

    @Test
    fun testSubmitTask_cancellationException_preservesCancelledState() = runTest {
        val suspendingController = object : FakeDeviceController() {
            override suspend fun observeScreen(): ScreenObservation {
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val orchestrator = AIOrchestrator(suspendingController)

        orchestrator.submitTask("open com.example.app")
        testDispatcher.scheduler.runCurrent()

        orchestrator.cancelTask()
        testDispatcher.scheduler.advanceUntilIdle()

        val currentState = orchestrator.state.value.currentState
        assertEquals(ExecutionState.CANCELLED, currentState)
        assertFalse(orchestrator.state.value.logMessages.any { it.contains("Task failed with exception") })
    }

    @Test
    fun testSubmitTask_bengaliVoiceRecognizerQuestion_neverInvokesDeviceController() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("does this voice recognizer support Bengali")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertEquals(0, fakeController.observeScreenCallCount)
        assertNull(fakeController.lastExecutedAction)
    }

    @Test
    fun testSubmitTask_negatedBackAndQuestionAboutBack_neverExecutesPressBack() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("don't go back")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.PARTIAL, orchestrator.state.value.currentState)
        assertEquals(0, fakeController.observeScreenCallCount)
        assertNull(fakeController.lastExecutedAction)

        orchestrator.submitTask("what does back mean?")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertEquals(0, fakeController.observeScreenCallCount)
        assertNull(fakeController.lastExecutedAction)
    }

    @Test
    fun testSubmitTask_ambiguousOpenIt_failsWithoutBlindTap() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("open it")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.FAILED, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)
    }

    @Test
    fun testSubmitTask_capitalizedTapAndBengaliOpenSettings() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("Tap Settings")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertTrue(fakeController.lastExecutedAction is UIAction.Tap)
        assertEquals("Settings", (fakeController.lastExecutedAction as UIAction.Tap).target.text)

        orchestrator.submitTask("সেটিংস খোলো")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.WAITING_APPROVAL, orchestrator.state.value.currentState)
        orchestrator.approvePendingTask()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertTrue(fakeController.lastExecutedAction is UIAction.LaunchTarget)
        assertEquals("com.android.settings", (fakeController.lastExecutedAction as UIAction.LaunchTarget).packageName)
    }

    @Test
    fun testApprovalGate_approveAndRejectPendingTask() = runTest {
        val fakeController = FakeDeviceController()
        val policy = com.example.jarvix.domain.autonomy.DefaultAutonomyPolicy()
        val orchestrator = AIOrchestrator(
            deviceController = fakeController,
            autonomyPolicy = policy
        )

        // Launch Settings is HIGH risk -> requires approval in CONTROLLED mode
        orchestrator.submitTask("open settings")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.WAITING_APPROVAL, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)

        orchestrator.approvePendingTask()
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertTrue(fakeController.lastExecutedAction is UIAction.LaunchTarget)

        // Test reject path
        fakeController.lastExecutedAction = null
        orchestrator.submitTask("open settings")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.WAITING_APPROVAL, orchestrator.state.value.currentState)

        orchestrator.rejectPendingTask()
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.CANCELLED, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)
    }

    @Test
    fun testPostcondition_scrollWithoutScreenChangeFailsVerification() = runTest {
        val fakeController = FakeDeviceController(simulateScreenChangeOnScrollOrBack = false)
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("scroll down")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.FAILED, orchestrator.state.value.currentState)
        assertTrue(orchestrator.state.value.logMessages.any { it.contains("postcondition verification failed") })
    }

    @Test
    fun testSubmitTask_unconfiguredAiProvider_emitsConfiguredError() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("what is quantum computing?")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertTrue(
            orchestrator.state.value.logMessages.any {
                it.contains("No AI Provider configured. Please set up Cloud API or Local LLM in Settings.")
            }
        )
    }

    @Test
    fun testSubmitTask_unconfiguredProviderManager_emitsConfiguredError() = runTest {
        val fakeController = FakeDeviceController()
        val providerManager = com.example.jarvix.domain.provider.DefaultAIProviderManager().apply {
            registerLlmProvider(com.example.jarvix.domain.provider.CloudGatewayLlmProvider(apiKey = null))
            registerLlmProvider(
                com.example.jarvix.domain.provider.MockLlmProvider(
                    id = "local_on_device",
                    name = "Local On-Device LLM Provider",
                    available = false,
                    isLocal = true
                )
            )
        }
        val orchestrator = AIOrchestrator(deviceController = fakeController, aiProviderManager = providerManager)

        orchestrator.submitTask("explain relativity")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.COMPLETED, orchestrator.state.value.currentState)
        assertTrue(
            orchestrator.state.value.logMessages.any {
                it.contains("No AI Provider configured. Please set up Cloud API or Local LLM in Settings.")
            }
        )
    }

    @Test
    fun testSetOperationMode_updatesOrchestratorState() = runTest {
        val orchestrator = AIOrchestrator(FakeDeviceController())
        assertEquals(com.example.jarvix.domain.agent.AgentOperationMode.DRIVE, orchestrator.state.value.operationMode)

        orchestrator.setOperationMode(com.example.jarvix.domain.agent.AgentOperationMode.GUIDE)
        assertEquals(com.example.jarvix.domain.agent.AgentOperationMode.GUIDE, orchestrator.state.value.operationMode)

        orchestrator.setOperationMode(com.example.jarvix.domain.agent.AgentOperationMode.DRY_RUN)
        assertEquals(com.example.jarvix.domain.agent.AgentOperationMode.DRY_RUN, orchestrator.state.value.operationMode)
    }

    @Test
    fun testStandardEdition_gatesScreenshotAndReadScreen() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController).apply {
            setEditionCapabilities(com.example.jarvix.domain.edition.NoOpEditionCapabilities)
        }

        orchestrator.submitTask("take a screenshot")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.FAILED, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)

        orchestrator.submitTask("read my screen")
        testDispatcher.scheduler.advanceUntilIdle()
        assertEquals(ExecutionState.FAILED, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)
    }

    @Test
    fun testPlaceCallFallback_respectsSafetyGateBankingStopAndConfirmation() = runTest {
        val bankingController = object : FakeDeviceController() {
            override suspend fun observeScreen(): ScreenObservation {
                observeScreenCallCount++
                return ScreenObservation(
                    elements = listOf(
                        UiElement(
                            text = "Balance",
                            contentDescription = null,
                            viewIdResourceName = null,
                            className = "android.widget.TextView",
                            bounds = android.graphics.Rect(0, 0, 100, 100),
                            isClickable = false,
                            isEditable = false,
                            isScrollable = false
                        )
                    ),
                    screenWidth = 1080,
                    screenHeight = 2400,
                    density = 2.0f,
                    rotation = 0,
                    packageName = "com.phonepe.app"
                )
            }
        }
        val bankingOrchestrator = AIOrchestrator(bankingController)
        bankingOrchestrator.submitTask("call Mom")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.HARD_PAUSED, bankingOrchestrator.state.value.currentState)
        assertEquals(
            com.example.jarvix.domain.agent.AgentPauseReason.BANKING_BLOCKED,
            bankingOrchestrator.state.value.pauseReason
        )
        assertNull(bankingController.lastExecutedAction)

        val normalController = FakeDeviceController()
        val normalOrchestrator = AIOrchestrator(normalController)
        normalOrchestrator.submitTask("call Mom")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.WAITING_APPROVAL, normalOrchestrator.state.value.currentState)
        assertNull(normalController.lastExecutedAction)
    }
}
