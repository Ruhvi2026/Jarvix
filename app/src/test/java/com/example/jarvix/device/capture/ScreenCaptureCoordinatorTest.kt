package com.example.jarvix.device.capture

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.CapturedScreen
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ScreenCaptureCoordinatorTest {

    private class FakeCaptureController(
        private val outcome: ScreenCaptureOutcome
    ) : DeviceController {
        override suspend fun getDeviceInfo() = DeviceInfo("Test", "Phone", 35)
        override suspend fun observeScreen() = ScreenObservation(emptyList(), 1080, 2400, 2f, 0)
        override suspend fun launchTarget(packageName: String) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun tap(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun longPress(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun inputText(text: String, target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun scroll(forward: Boolean) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun pressBack() = ActionResult(ExecutionState.COMPLETED)
        override suspend fun captureScreenImage() = outcome
        override suspend fun waitForStableScreen(timeoutMillis: Long) = true
    }

    @Test
    fun captureForLlm_encodesBase64AndPropagatesFlagSecureBlock() = runTest {
        val raw = byteArrayOf(10, 20, 30, 40)
        val coordinator = ScreenCaptureCoordinator(minCaptureIntervalMs = 0L)
        val okRes = coordinator.captureForLlm(
            FakeCaptureController(ScreenCaptureOutcome.Success(CapturedScreen(raw, 720, 1280, "image/jpeg"))),
            detail = "low"
        )
        assertTrue(okRes is ScreenCaptureCoordinator.ImageAttachmentResult.Ready)
        val ready = okRes as ScreenCaptureCoordinator.ImageAttachmentResult.Ready
        assertEquals(Base64.getEncoder().encodeToString(raw), ready.image.base64Data)
        assertEquals("image/jpeg", ready.image.mimeType)
        assertEquals("low", ready.image.detail)

        val blockedRes = coordinator.captureForLlm(
            FakeCaptureController(ScreenCaptureOutcome.Blocked(ErrorCode.FLAG_SECURE_BLOCKED, "Secure window"))
        )
        assertTrue(blockedRes is ScreenCaptureCoordinator.ImageAttachmentResult.Unavailable)
        assertEquals(
            ErrorCode.FLAG_SECURE_BLOCKED,
            (blockedRes as ScreenCaptureCoordinator.ImageAttachmentResult.Unavailable).errorCode
        )
    }
}
