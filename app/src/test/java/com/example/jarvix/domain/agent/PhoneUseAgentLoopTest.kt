package com.example.jarvix.domain.agent

import android.graphics.Rect
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.CapturedScreen
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import com.example.jarvix.domain.overlay.OverlayController
import com.example.jarvix.domain.provider.LlmChunk
import com.example.jarvix.domain.provider.LlmOptions
import com.example.jarvix.domain.provider.LlmProvider
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhoneUseAgentLoopTest {

    private class ScriptedController(
        private val screens: MutableList<ScreenObservation>,
        private val captureResult: ScreenCaptureOutcome = ScreenCaptureOutcome.Success(
            CapturedScreen(byteArrayOf(1, 2, 3), 720, 1280)
        )
    ) : DeviceController {
        val executedActions = mutableListOf<String>()
        var captureCount = 0

        private fun currentScreen(): ScreenObservation =
            screens.firstOrNull() ?: ScreenObservation(emptyList(), 1080, 2400, 2f, 0)

        private fun advanceScreenIfAvailable() {
            if (screens.size > 1) screens.removeAt(0)
        }

        override suspend fun getDeviceInfo() = DeviceInfo("Test", "Phone", 35)
        override suspend fun observeScreen() = currentScreen()
        override suspend fun launchTarget(packageName: String): ActionResult {
            executedActions.add("launch:$packageName")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun tap(target: UiTarget): ActionResult {
            executedActions.add("tap:${target.text ?: target.contentDescription ?: "bounds"}")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun tapNormalized(xNorm: Int, yNorm: Int): ActionResult {
            executedActions.add("tap_xy:$xNorm,$yNorm")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun longPress(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun inputText(text: String, target: UiTarget) = inputText(text, target, false)
        override suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult {
            executedActions.add("type:$text")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun scroll(forward: Boolean): ActionResult {
            executedActions.add("scroll:$forward")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun pressBack(): ActionResult {
            executedActions.add("back")
            advanceScreenIfAvailable()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun captureScreenImage(): ScreenCaptureOutcome {
            captureCount++
            return captureResult
        }
        override suspend fun waitForStableScreen(timeoutMillis: Long) = true
    }

    private class ScriptedLlmProvider(
        private val responses: ArrayDeque<String>
    ) : LlmProvider {
        val seenOptions = mutableListOf<LlmOptions>()
        override fun getProviderId() = "fake_vlm"
        override fun getProviderName() = "Fake VLM"
        override suspend fun isAvailable() = true
        override suspend fun generateResponse(prompt: String, options: LlmOptions): String {
            seenOptions.add(options)
            return if (responses.isNotEmpty()) responses.removeFirst() else """{"action":"done","summary":"done"}"""
        }
        override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> =
            flowOf(LlmChunk(generateResponse(prompt, options), isLast = true))
    }

    private class RecordingOverlay : OverlayController {
        val hints = mutableListOf<GuideOverlayHint>()
        var promptTitles = mutableListOf<String>()
        override fun setOnStopRequested(callback: () -> Unit) = Unit
        override fun showFloatingPill(status: String, mode: AgentOperationMode, isPaused: Boolean) = Unit
        override fun showGuideHint(hint: GuideOverlayHint) { hints.add(hint) }
        override fun showActionPrompt(
            title: String,
            message: String,
            primaryLabel: String,
            secondaryLabel: String,
            onPrimary: () -> Unit,
            onSecondary: () -> Unit
        ) {
            promptTitles.add(title)
        }
        override fun clearActionPromptAndGuide() = Unit
        override fun hideAll() = Unit
    }

    private fun button(text: String, left: Int = 100, top: Int = 200) = UiElement(
        text = text,
        contentDescription = null,
        viewIdResourceName = "btn_${text.lowercase().replace(' ', '_')}",
        className = "android.widget.Button",
        bounds = Rect(left, top, left + 200, top + 100),
        isClickable = true,
        isEditable = false,
        isScrollable = false
    )

    @Test
    fun driveMode_executesMultiStepTapAndCompletes() = runTest {
        val controller = ScriptedController(
            mutableListOf(
                ScreenObservation(listOf(button("Search"), button("Home"), button("Profile")), 1080, 2400, 2f, 0, "com.example.shop"),
                ScreenObservation(listOf(button("Add to Cart"), button("Back"), button("Details")), 1080, 2400, 2f, 0, "com.example.shop")
            )
        )
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"tap_node","node_id":0,"reason":"Open search"}""",
                    """{"action":"done","summary":"Opened search screen"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(
            HardGuardrailEngine(),
            ScreenCaptureCoordinator(minCaptureIntervalMs = 0L),
            RecordingOverlay()
        )

        val result = loop.run(
            goal = "Open search",
            controller = controller,
            llmProvider = llm,
            modelName = "gpt-4o",
            mode = AgentOperationMode.DRIVE,
            appResolver = null
        ) {}

        assertEquals(ExecutionState.COMPLETED, result.finalState)
        assertEquals(listOf("tap:Search"), controller.executedActions)
    }

    @Test
    fun bankingApp_triggersHardPauseWithoutCallingLlm() = runTest {
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Balance")), 1080, 2400, 2f, 0, "com.phonepe.app"))
        )
        val llm = ScriptedLlmProvider(ArrayDeque(listOf("""{"action":"done","summary":"should not run"}""")))
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val updates = mutableListOf<AgentStepUpdate>()

        val job = async {
            loop.run("Check app", controller, llm, null, AgentOperationMode.DRIVE, null) {
                updates.add(it)
            }
        }
        advanceUntilIdle()

        assertTrue(updates.any { it.state == ExecutionState.HARD_PAUSED && it.pauseReason == AgentPauseReason.BANKING_BLOCKED })
        assertTrue(llm.seenOptions.isEmpty())

        loop.resolvePause(PauseResolution.CANCEL)
        val res = job.await()
        assertEquals(ExecutionState.CANCELLED, res.finalState)
    }

    @Test
    fun captchaScreen_handsOverToUserAndResumesAfterContinue() = runTest {
        val controller = ScriptedController(
            mutableListOf(
                ScreenObservation(listOf(button("I'm not a robot")), 1080, 2400, 2f, 0, "com.android.chrome"),
                ScreenObservation(listOf(button("Submit Form"), button("Home"), button("Help")), 1080, 2400, 2f, 0, "com.android.chrome")
            )
        )
        val llm = ScriptedLlmProvider(ArrayDeque(listOf("""{"action":"done","summary":"Form ready"}""")))
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val updates = mutableListOf<AgentStepUpdate>()

        val job = async {
            loop.run("Fill form", controller, llm, null, AgentOperationMode.DRIVE, null) {
                updates.add(it)
            }
        }
        advanceUntilIdle()
        assertTrue(updates.any { it.state == ExecutionState.HANDOVER_USER })

        // Simulate user solved CAPTCHA and screen advanced
        controller.tap(UiTarget(text = "manual"))
        loop.resolvePause(PauseResolution.RESUME)
        val res = job.await()
        assertEquals(ExecutionState.COMPLETED, res.finalState)
    }

    @Test
    fun paymentButton_neverAutoClicksAndTriggersHardPause() = runTest {
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Pay Now"), button("Cancel"), button("Back")), 1080, 2400, 2f, 0, "com.example.shop"))
        )
        val llm = ScriptedLlmProvider(ArrayDeque(listOf("""{"action":"tap_node","node_id":0,"reason":"Pay"}""")))
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val updates = mutableListOf<AgentStepUpdate>()

        val job = async {
            loop.run("Order food", controller, llm, null, AgentOperationMode.DRIVE, null) {
                updates.add(it)
            }
        }
        advanceUntilIdle()

        assertTrue(updates.any { it.state == ExecutionState.HARD_PAUSED && it.pauseReason == AgentPauseReason.PAYMENT_CONFIRM })
        assertTrue(controller.executedActions.isEmpty())

        loop.resolvePause(PauseResolution.CANCEL)
        job.await()
    }

    @Test
    fun guideMode_rendersOverlayHintWithoutExecutingTaps() = runTest {
        val overlay = RecordingOverlay()
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Display"), button("Sound"), button("Network")), 1080, 2400, 2f, 0, "com.android.settings"))
        )
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"tap_node","node_id":0,"reason":"Open Display settings"}""",
                    """{"action":"done","summary":"Guide complete"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), overlay)

        val job = async {
            loop.run("Show display settings", controller, llm, null, AgentOperationMode.GUIDE, null) {}
        }
        advanceUntilIdle()

        assertEquals(1, overlay.hints.size)
        assertEquals("Open Display settings", overlay.hints.first().label)
        assertTrue(controller.executedActions.isEmpty())

        loop.resolvePause(PauseResolution.RESUME)
        val res = job.await()
        assertEquals(ExecutionState.COMPLETED, res.finalState)
        assertTrue(controller.executedActions.isEmpty())
    }

    @Test
    fun sparseTree_triggersScreenshotCaptureAndAttachesLlmImage() = runTest {
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Canvas")), 1080, 2400, 2f, 0, "com.example.canvas"))
        )
        val llm = ScriptedLlmProvider(ArrayDeque(listOf("""{"action":"done","summary":"Inspected canvas"}""")))
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())

        val res = loop.run("Inspect canvas", controller, llm, null, AgentOperationMode.DRIVE, null) {}

        assertEquals(ExecutionState.COMPLETED, res.finalState)
        assertEquals(1, controller.captureCount)
        assertEquals(1, llm.seenOptions.first().images.size)
    }

    @Test
    fun repeatedNoOpMutatingAction_triggersScreenshotFallbackFromStepOne() = runTest {
        val staticScreen = ScreenObservation(
            listOf(button("Tab A"), button("Tab B"), button("Tab C")),
            1080,
            2400,
            2f,
            0,
            "com.example.app"
        )
        val controller = ScriptedController(mutableListOf(staticScreen))
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"tap_node","node_id":0,"reason":"Tap Tab A"}""",
                    """{"action":"tap_node","node_id":0,"reason":"Retry Tab A"}""",
                    """{"action":"done","summary":"Verified with screenshot"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())

        val res = loop.run("Open Tab A", controller, llm, null, AgentOperationMode.DRIVE, null) {}

        assertEquals(ExecutionState.COMPLETED, res.finalState)
        assertEquals(1, controller.captureCount)
        assertTrue(llm.seenOptions[0].images.isEmpty())
        assertTrue(llm.seenOptions[1].images.isEmpty())
        assertEquals(1, llm.seenOptions[2].images.size)
    }

    @Test
    fun unavailableCaptureReason_isIncludedInPlanningLog() = runTest {
        val controller = ScriptedController(
            screens = mutableListOf(ScreenObservation(listOf(button("Canvas")), 1080, 2400, 2f, 0, "com.example.canvas")),
            captureResult = ScreenCaptureOutcome.Blocked(
                ErrorCode.PERMISSION_NOT_GRANTED,
                "Accessibility screenshot access unavailable"
            )
        )
        val llm = ScriptedLlmProvider(ArrayDeque(listOf("""{"action":"done","summary":"Finished"}""")))
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val logs = mutableListOf<String>()

        val res = loop.run("Inspect canvas", controller, llm, null, AgentOperationMode.DRIVE, null) { update ->
            update.logLine?.let(logs::add)
        }

        assertEquals(ExecutionState.COMPLETED, res.finalState)
        assertTrue(logs.any { it.contains("PERMISSION_NOT_GRANTED") })
    }

    @Test
    fun oldCartFound_supportsClearAndKeepSecondaryOption() = runTest {
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Cart"), button("Milk"), button("Checkout")), 1080, 2400, 2f, 0, "com.example.shop"))
        )
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"old_cart_found","summary":"2 old items found in cart"}""",
                    """{"action":"done","summary":"Continued after user decision"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val updates = mutableListOf<AgentStepUpdate>()

        val job = async {
            loop.run("Compare cart", controller, llm, null, AgentOperationMode.DRIVE, null) {
                updates.add(it)
            }
        }
        advanceUntilIdle()
        assertTrue(updates.any { it.pauseReason == AgentPauseReason.EXISTING_CART_DECISION })

        loop.resolvePause(PauseResolution.SECONDARY_OPTION)
        val res = job.await()
        assertEquals(ExecutionState.COMPLETED, res.finalState)
    }

    @Test
    fun loginWall_guestAttemptTwice_triggersLoginRequiredBlocked() = runTest {
        val controller = ScriptedController(
            mutableListOf(ScreenObservation(listOf(button("Sign In"), button("Guest"), button("Home")), 1080, 2400, 2f, 0, "com.example.shop"))
        )
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"login_wall","message":"Login required to checkout"}""",
                    """{"action":"login_wall","message":"Guest mode not allowed"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val updates = mutableListOf<AgentStepUpdate>()

        val job = async {
            loop.run("Compare checkout", controller, llm, null, AgentOperationMode.DRIVE, null) {
                updates.add(it)
            }
        }
        advanceUntilIdle()
        assertTrue(updates.any { it.pauseReason == AgentPauseReason.LOGIN_CHOICE })

        loop.resolvePause(PauseResolution.SECONDARY_OPTION)
        advanceUntilIdle()
        assertTrue(updates.any { it.pauseReason == AgentPauseReason.LOGIN_REQUIRED_BLOCKED })

        loop.resolvePause(PauseResolution.CANCEL)
        val res = job.await()
        assertEquals(ExecutionState.CANCELLED, res.finalState)
    }

    @Test
    fun manualCouponTap_deniedSoftlyWithoutHaltingLoop() = runTest {
        val controller = ScriptedController(
            mutableListOf(
                ScreenObservation(listOf(button("Apply Coupon"), button("Checkout"), button("Home")), 1080, 2400, 2f, 0, "com.example.shop"),
                ScreenObservation(listOf(button("Total ₹250"), button("Back"), button("Home")), 1080, 2400, 2f, 0, "com.example.shop")
            )
        )
        val llm = ScriptedLlmProvider(
            ArrayDeque(
                listOf(
                    """{"action":"tap_node","node_id":0,"reason":"Apply coupon"}""",
                    """{"action":"done","summary":"Recorded base checkout price"}"""
                )
            )
        )
        val loop = PhoneUseAgentLoop(HardGuardrailEngine(), ScreenCaptureCoordinator(0L), RecordingOverlay())
        val logs = mutableListOf<String>()

        val res = loop.run(
            goal = "Check final price",
            controller = controller,
            llmProvider = llm,
            modelName = null,
            mode = AgentOperationMode.DRIVE,
            appResolver = null,
            allowPrePaymentReview = true,
            blockManualCoupons = true
        ) { upd -> upd.logLine?.let(logs::add) }

        assertEquals(ExecutionState.COMPLETED, res.finalState)
        assertTrue(controller.executedActions.isEmpty())
    }
}
