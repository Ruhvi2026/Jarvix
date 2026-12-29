package com.example.jarvix.device.controller

import android.graphics.Rect
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ExecutionRouterTest {

    private class FakeAdapter(
        private val observation: ScreenObservation,
        private val actionResult: ActionResult,
        private val adapterAvailable: Boolean = true
    ) : DeviceController {
        var actionCallCount = 0

        override fun isAdapterAvailable(): Boolean = adapterAvailable
        override suspend fun getDeviceInfo(): DeviceInfo = DeviceInfo("Fake", "Model", 34)
        override suspend fun observeScreen(): ScreenObservation = observation
        override suspend fun launchTarget(packageName: String): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun tap(target: UiTarget): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun longPress(target: UiTarget): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun inputText(text: String, target: UiTarget): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun scroll(forward: Boolean): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun pressBack(): ActionResult {
            actionCallCount++
            return actionResult
        }
        override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean = true
    }

    @Test
    fun testGetActiveAdapter_returnsNullWhenAllAdaptersUnavailable() {
        val emptyObs = ScreenObservation(emptyList(), 0, 0, 0f, 0)
        val unavailableA = FakeAdapter(emptyObs, ActionResult(ExecutionState.FAILED), adapterAvailable = false)
        val unavailableB = FakeAdapter(emptyObs, ActionResult(ExecutionState.FAILED), adapterAvailable = false)
        val router = ExecutionRouter(
            accessibilityAdapter = unavailableA,
            shizukuAdapter = unavailableB
        )
        assertNull(router.getActiveAdapter())
    }

    @Test
    fun testObserveScreen_rejectsEmptyElementsEvenWithNonZeroDimensions() = runTest {
        val emptyWithSize = ScreenObservation(
            elements = emptyList(),
            screenWidth = 1080,
            screenHeight = 2400,
            density = 2.0f,
            rotation = 0
        )
        val validObs = ScreenObservation(
            elements = listOf(
                UiElement("OK", null, null, "Button", Rect(0, 0, 100, 100), isClickable = true, isEditable = false, isScrollable = false)
            ),
            screenWidth = 1080,
            screenHeight = 2400,
            density = 2.0f,
            rotation = 0
        )
        val first = FakeAdapter(emptyWithSize, ActionResult(ExecutionState.COMPLETED))
        val second = FakeAdapter(validObs, ActionResult(ExecutionState.COMPLETED))

        val router = ExecutionRouter(
            officialApiAdapter = first,
            accessibilityAdapter = second
        )
        val obs = router.observeScreen()
        assertEquals(1, obs.elements.size)
        assertEquals("OK", obs.elements.first().text)
    }

    @Test
    fun testExecuteWithFallback_doesNotDuplicateActionAfterExecutionFailed() = runTest {
        val obs = ScreenObservation(emptyList(), 1080, 2400, 2.0f, 0)
        val first = FakeAdapter(obs, ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED))
        val second = FakeAdapter(obs, ActionResult(ExecutionState.COMPLETED))

        val router = ExecutionRouter(
            officialApiAdapter = first,
            accessibilityAdapter = second
        )
        val result = router.tap(UiTarget(text = "Submit"))
        assertEquals(ExecutionState.FAILED, result.status)
        assertEquals(ErrorCode.EXECUTION_FAILED, result.errorCode)
        assertEquals(1, first.actionCallCount)
        assertEquals(0, second.actionCallCount)
    }

    @Test
    fun testExecuteWithFallback_fallsBackWhenCapabilityUnavailable() = runTest {
        val obs = ScreenObservation(emptyList(), 1080, 2400, 2.0f, 0)
        val first = FakeAdapter(obs, ActionResult(ExecutionState.FAILED, ErrorCode.CAPABILITY_UNAVAILABLE))
        val second = FakeAdapter(obs, ActionResult(ExecutionState.COMPLETED))

        val router = ExecutionRouter(
            officialApiAdapter = first,
            accessibilityAdapter = second
        )
        val result = router.tap(UiTarget(text = "Submit"))
        assertEquals(ExecutionState.COMPLETED, result.status)
        assertEquals(1, first.actionCallCount)
        assertEquals(1, second.actionCallCount)
    }
}
