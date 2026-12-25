package com.example.jarvix.domain.research

import android.graphics.Rect
import com.example.jarvix.device.capture.ScreenCaptureCoordinator
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.agent.PauseResolution
import com.example.jarvix.domain.guardrails.HardGuardrailEngine
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import com.example.jarvix.domain.overlay.NoOpOverlayController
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
class ComparisonSubAgentRunnerTest {

    private class FakeMultiAppController(
        private val missingApps: Set<String> = emptySet(),
        private val screensByLaunch: ArrayDeque<ScreenObservation>
    ) : DeviceController {
        val launchedTargets = mutableListOf<String>()
        val openedUrls = mutableListOf<String>()
        private var current: ScreenObservation = screensByLaunch.firstOrNull()
            ?: ScreenObservation(emptyList(), 1080, 2400, 2f, 0)

        private fun nextScreen() {
            if (screensByLaunch.isNotEmpty()) current = screensByLaunch.removeFirst()
        }

        override suspend fun getDeviceInfo() = DeviceInfo("Test", "Phone", 35)
        override suspend fun observeScreen() = current
        override suspend fun launchTarget(packageName: String): ActionResult {
            if (packageName in missingApps) {
                return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
            }
            launchedTargets.add(packageName)
            nextScreen()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun openWebUrl(url: String): ActionResult {
            openedUrls.add(url)
            nextScreen()
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun tap(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun longPress(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun inputText(text: String, target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun scroll(forward: Boolean) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun pressBack() = ActionResult(ExecutionState.COMPLETED)
        override suspend fun waitForStableScreen(timeoutMillis: Long) = true
    }

    private class FakeLlm(private val responses: ArrayDeque<String>) : LlmProvider {
        override fun getProviderId() = "fake"
        override fun getProviderName() = "Fake LLM"
        override suspend fun isAvailable() = true
        override suspend fun generateResponse(prompt: String, options: LlmOptions): String =
            if (responses.isNotEmpty()) responses.removeFirst() else ""
        override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> =
            flowOf(LlmChunk(generateResponse(prompt, options), true))
    }

    private fun itemNode(text: String) = UiElement(
        text = text,
        contentDescription = null,
        viewIdResourceName = "item",
        className = "android.widget.TextView",
        bounds = Rect(10, 10, 200, 80),
        isClickable = true,
        isEditable = false,
        isScrollable = false
    )

    @Test
    fun runPlan_usesWebFallbackWhenAppMissing_andSynthesizesReport() = runTest {
        val plan = ComparisonTaskPlan(
            goal = "Compare Amul Milk",
            domain = TaskDomain.GROCERY_COMPARE,
            cells = listOf(
                ComparisonCell(0, "Blinkit", "com.grofers.customerapp", "https://blinkit.com/s/?q=milk", "milk"),
                ComparisonCell(1, "BigBasket", "com.bigbasket.mobileapp", "https://www.bigbasket.com/ps/?q=milk", "milk")
            ),
            evaluationCriteria = "lowest price"
        )
        val controller = FakeMultiAppController(
            missingApps = setOf("com.bigbasket.mobileapp"),
            screensByLaunch = ArrayDeque(
                listOf(
                    ScreenObservation(listOf(itemNode("Amul Milk 1L ₹56"), itemNode("Buy"), itemNode("Home")), 1080, 2400, 2f, 0, "com.grofers.customerapp"),
                    ScreenObservation(listOf(itemNode("Amul Milk 1L ₹54"), itemNode("Buy"), itemNode("Home")), 1080, 2400, 2f, 0, "com.android.chrome")
                )
            )
        )
        val llm = FakeLlm(
            ArrayDeque(
                listOf(
                    """{"action":"record_finding","title":"Amul Milk","variant":"1 L","price":56,"done_subtask":true}""",
                    """{"action":"record_finding","title":"Amul Milk","variant":"1 L","price":54,"done_subtask":true}""",
                    "BEST_PICK: BigBasket (₹54)\nSPOKEN: BigBasket is cheaper at 54 rupees.\nREPORT:\n| Platform | Price |\n| BigBasket | ₹54 |\n| Blinkit | ₹56 |"
                )
            )
        )
        val runner = ComparisonSubAgentRunner(
            HardGuardrailEngine(),
            ScreenCaptureCoordinator(0L),
            NoOpOverlayController
        )

        val report = runner.runPlan(plan, controller, llm, null, null)

        assertEquals(listOf("com.grofers.customerapp"), controller.launchedTargets)
        assertEquals(listOf("https://www.bigbasket.com/ps/?q=milk"), controller.openedUrls)
        assertEquals("BigBasket (₹54)", report.bestOverallRecommendation)
        assertEquals(2, report.cellResults.count { it.status == CellExecutionStatus.COMPLETED })
    }

    @Test
    fun runPlan_skipCellOnCaptcha_continuesToNextPlatform() = runTest {
        val plan = ComparisonTaskPlan(
            goal = "Compare Butter",
            domain = TaskDomain.GROCERY_COMPARE,
            cells = listOf(
                ComparisonCell(0, "Zepto", "com.zeptoconsumerapp", null, "butter"),
                ComparisonCell(1, "Blinkit", "com.grofers.customerapp", null, "butter")
            ),
            evaluationCriteria = "lowest price"
        )
        val controller = FakeMultiAppController(
            screensByLaunch = ArrayDeque(
                listOf(
                    ScreenObservation(listOf(itemNode("I'm not a robot")), 1080, 2400, 2f, 0, "com.zeptoconsumerapp"),
                    ScreenObservation(listOf(itemNode("Amul Butter 500g ₹280"), itemNode("Search"), itemNode("Home")), 1080, 2400, 2f, 0, "com.grofers.customerapp")
                )
            )
        )
        val llm = FakeLlm(
            ArrayDeque(
                listOf(
                    """{"action":"record_finding","title":"Amul Butter","variant":"500 g","price":280,"done_subtask":true}""",
                    "" // trigger deterministic fallback
                )
            )
        )
        val runner = ComparisonSubAgentRunner(
            HardGuardrailEngine(),
            ScreenCaptureCoordinator(0L),
            NoOpOverlayController
        )
        val paused = mutableListOf<String>()

        val deferred = async {
            runner.runPlan(plan, controller, llm, null, null) { upd ->
                if (upd.stepUpdate?.state == ExecutionState.HANDOVER_USER) {
                    paused.add(upd.platformName)
                }
            }
        }
        advanceUntilIdle()
        assertEquals(listOf("Zepto"), paused)

        runner.resolvePause(PauseResolution.SKIP_CELL)
        val report = deferred.await()

        assertEquals(CellExecutionStatus.SKIPPED, report.cellResults[0].status)
        assertEquals(CellExecutionStatus.COMPLETED, report.cellResults[1].status)
        assertTrue(report.bestOverallRecommendation.contains("Blinkit"))
    }

    @Test
    fun runPlan_prePaymentCheckout_normalizesSubtotalFeesAndDisclaimer() = runTest {
        val plan = ComparisonTaskPlan(
            goal = "Compare Amul Milk & Bread checkout",
            domain = TaskDomain.GROCERY_COMPARE,
            cells = listOf(
                ComparisonCell(0, "Blinkit", "com.grofers.customerapp", null, "Milk, Bread"),
                ComparisonCell(1, "Zepto", "com.zeptoconsumerapp", null, "Milk, Bread")
            ),
            evaluationCriteria = "lowest final pre-payment payable total",
            strategy = ComparisonStrategy.PRE_PAYMENT_CHECKOUT,
            targetItems = listOf("Milk", "Bread")
        )
        val controller = FakeMultiAppController(
            screensByLaunch = ArrayDeque(
                listOf(
                    ScreenObservation(listOf(itemNode("Total ₹135"), itemNode("Handling ₹5"), itemNode("Delivery ₹20")), 1080, 2400, 2f, 0, "com.grofers.customerapp"),
                    ScreenObservation(listOf(itemNode("Total ₹120"), itemNode("Delivery Free"), itemNode("Auto promo")), 1080, 2400, 2f, 0, "com.zeptoconsumerapp")
                )
            )
        )
        val llm = FakeLlm(
            ArrayDeque(
                listOf(
                    """{"action":"record_finding","title":"Milk, Bread","price":135,"subtotal":110,"fees":"Delivery ₹20, Handling ₹5","done_subtask":true}""",
                    """{"action":"record_finding","title":"Milk, Bread","price":120,"subtotal":125,"fees":"Free delivery","done_subtask":true}""",
                    "" // trigger deterministic fallback
                )
            )
        )
        val runner = ComparisonSubAgentRunner(
            HardGuardrailEngine(),
            ScreenCaptureCoordinator(0L),
            NoOpOverlayController
        )

        val report = runner.runPlan(plan, controller, llm, null, null)

        assertEquals(ComparisonReport.DEFAULT_BASE_PRICE_DISCLAIMER, report.basePriceDisclaimer)
        assertEquals(2, report.itemComparisonRows.size)
        val zeptoRow = report.itemComparisonRows.first { it.platform == "Zepto" }
        assertEquals(120.0, zeptoRow.priceInr!!, 0.01)
        assertEquals(125.0, zeptoRow.itemsSubtotalInr!!, 0.01)
        assertTrue(zeptoRow.isLowestForQuery)
        val blinkitFinding = report.cellResults.first { it.cell.platformName == "Blinkit" }.findings.first()
        assertEquals("Delivery ₹20, Handling ₹5", blinkitFinding.feesBreakdown)
    }
}
