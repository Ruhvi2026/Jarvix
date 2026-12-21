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

    private class FakeDeviceController(
        var shouldFailAction: Boolean = false
    ) : DeviceController {

        var lastExecutedAction: UIAction? = null
        var observeScreenCallCount = 0

        override suspend fun getDeviceInfo(): DeviceInfo = DeviceInfo("Test", "Model", 33)

        override suspend fun observeScreen(): ScreenObservation {
            observeScreenCallCount++
            return ScreenObservation(
                elements = listOf(
                    UiElement(
                        text = "Settings",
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

        private fun makeResult(): ActionResult {
            return if (shouldFailAction) {
                ActionResult(status = ExecutionState.FAILED, errorCode = ErrorCode.EXECUTION_FAILED)
            } else {
                ActionResult(status = ExecutionState.COMPLETED)
            }
        }

        override suspend fun executeAction(action: UIAction): ActionResult {
            lastExecutedAction = action
            return super.executeAction(action)
        }

        override suspend fun launchTarget(packageName: String): ActionResult = makeResult()
        override suspend fun tap(target: UiTarget): ActionResult = makeResult()
        override suspend fun longPress(target: UiTarget): ActionResult = makeResult()
        override suspend fun inputText(text: String, target: UiTarget): ActionResult = makeResult()
        override suspend fun scroll(forward: Boolean): ActionResult = makeResult()
        override suspend fun pressBack(): ActionResult = makeResult()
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
    fun testNaturalLanguageQuestionDoesNotTriggerDeviceAction() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        orchestrator.submitTask("does this voice recognizer support Bengali")
        testDispatcher.scheduler.advanceUntilIdle()

        assertEquals(ExecutionState.FAILED, orchestrator.state.value.currentState)
        assertNull(fakeController.lastExecutedAction)
        assertTrue(orchestrator.state.value.logMessages.any {
            it.contains("No device action was executed")
        })
    }

    @Test
    fun testBengaliAndOrdinaryTextDoNotTriggerFallbackActions() = runTest {
        val fakeController = FakeDeviceController()
        val orchestrator = AIOrchestrator(fakeController)

        val unsupportedInputs = listOf(
            "Hello Jarvix",
            "বাংলায় আমাকে সাহায্য করো",
            "what does back mean?"
        )

        for (input in unsupportedInputs) {
            orchestrator.submitTask(input)
            testDispatcher.scheduler.advanceUntilIdle()
            assertNull("Unexpected device action for input: $input", fakeController.lastExecutedAction)
            assertTrue(orchestrator.state.value.logMessages.any {
                it.contains("No device action was executed")
            })
        }
    }

}
