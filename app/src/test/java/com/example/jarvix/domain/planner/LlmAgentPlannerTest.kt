package com.example.jarvix.domain.planner

import com.example.jarvix.domain.model.UIAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LlmAgentPlannerTest {

    @Test
    fun parseToolJson_takeScreenshot_returnsTakeScreenshotStep() {
        val step = LlmAgentPlanner.parseToolJsonToPlanStep("""{"tool":"take_screenshot"}""")
        assertNotNull(step)
        assertTrue(step!!.action is UIAction.TakeScreenshot)
    }

    @Test
    fun parseToolJson_placeCallWithSim_returnsPlaceCallStep() {
        val step = LlmAgentPlanner.parseToolJsonToPlanStep(
            """{"tool":"place_call","contact":"Shreya","sim":"jio"}"""
        )
        assertNotNull(step)
        val action = step!!.action as UIAction.PlaceCall
        assertEquals("Shreya", action.contactOrNumber)
        assertEquals("jio", action.simHint)
    }

    @Test
    fun parseToolJson_searchInAppAndWebSearch_routeProperly() {
        val appStep = LlmAgentPlanner.parseToolJsonToPlanStep(
            """```json
               {"tool":"search_in_app","app":"chatgpt","query":"black holes"}
               ```"""
        )
        val appAction = appStep!!.action as UIAction.SearchInApp
        assertEquals("chatgpt", appAction.appNameOrPackage)
        assertEquals("black holes", appAction.query)

        val webStep = LlmAgentPlanner.parseToolJsonToPlanStep(
            """{"tool":"web_search","query":"first prime minister of India"}"""
        )
        assertEquals("first prime minister of India", (webStep!!.action as UIAction.InAppWebSearch).query)
    }

    @Test
    fun parseToolJson_chatAndMalformedJson_returnNull() {
        assertNull(LlmAgentPlanner.parseToolJsonToPlanStep("""{"tool":"chat"}"""))
        assertNull(LlmAgentPlanner.parseToolJsonToPlanStep("not json at all"))
        assertNull(LlmAgentPlanner.parseToolJsonToPlanStep("""{"tool":"place_call","contact":""}"""))
    }

    @Test
    fun parseToolJsonToPlanSteps_supportsMultiStepJsonArray() {
        val raw = """
            {"steps":[
              {"tool":"open_app","app":"blink it"},
              {"tool":"search_in_app","app":"blinkit","query":"apples"}
            ]}
        """.trimIndent()
        val steps = LlmAgentPlanner.parseToolJsonToPlanSteps(raw)
        assertNotNull(steps)
        assertEquals(2, steps!!.size)
        assertEquals("blinkit", (steps[0].action as UIAction.LaunchTarget).packageName)
        val search = steps[1].action as UIAction.SearchInApp
        assertEquals("blinkit", search.appNameOrPackage)
        assertEquals("apples", search.query)
    }

    @Test
    fun parseUiStepJson_supportsTapNodeTapXyHandoverAndDone() {
        val node = com.example.jarvix.domain.model.UiElement(
            text = "Checkout",
            contentDescription = null,
            viewIdResourceName = "btn_checkout",
            className = "android.widget.Button",
            bounds = android.graphics.Rect(10, 20, 110, 80),
            isClickable = true,
            isEditable = false,
            isScrollable = false
        )
        val nodeMap = mapOf(3 to node)

        val tapNode = LlmAgentPlanner.parseUiStepJson(
            """{"action":"tap_node","node_id":3,"reason":"Tap checkout"}""",
            nodeMap
        ) as UiStepDecision.ExecuteAction
        assertTrue(tapNode.action is UIAction.Tap)
        assertEquals("Checkout", (tapNode.action as UIAction.Tap).target.text)

        val tapXy = LlmAgentPlanner.parseUiStepJson(
            """{"action":"tap_xy","x":500,"y":750,"reason":"Tap canvas"}""",
            nodeMap
        ) as UiStepDecision.ExecuteAction
        val xy = tapXy.action as UIAction.TapNormalized
        assertEquals(500, xy.xNorm)
        assertEquals(750, xy.yNorm)

        val handover = LlmAgentPlanner.parseUiStepJson(
            """{"action":"handover_user","type":"captcha","message":"Solve CAPTCHA"}""",
            nodeMap
        ) as UiStepDecision.ExecuteAction
        assertEquals("captcha", (handover.action as UIAction.HandoverUser).reasonType)

        val done = LlmAgentPlanner.parseUiStepJson(
            """{"action":"done","summary":"All finished"}""",
            nodeMap
        ) as UiStepDecision.Done
        assertEquals("All finished", done.summary)
    }

    @Test
    fun routeWithLlm_uiAgent_returnsStartUiAgent() = kotlinx.coroutines.test.runTest {
        val provider = object : com.example.jarvix.domain.provider.LlmProvider {
            override fun getProviderId() = "test"
            override fun getProviderName() = "Test"
            override suspend fun isAvailable() = true
            override suspend fun generateResponse(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ): String = """{"tool":"ui_agent","goal":"Order biryani on Zomato up to cart"}"""

            override suspend fun generateResponseStream(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ) = kotlinx.coroutines.flow.flowOf(
                com.example.jarvix.domain.provider.LlmChunk(generateResponse(prompt, options), true)
            )
        }

        val decision = LlmAgentPlanner.routeWithLlm("Zomato khule biryani cart e add koro", provider)
        assertTrue(decision is LlmRouteDecision.StartUiAgent)
        assertEquals("Order biryani on Zomato up to cart", (decision as LlmRouteDecision.StartUiAgent).goal)
    }

    @Test
    fun parseToolJson_playMedia_supportsDefaultAndExplicitApp() {
        val defaultStep = LlmAgentPlanner.parseToolJsonToPlanStep(
            """{"tool":"play_media","query":"Kesariya"}"""
        )
        assertNotNull(defaultStep)
        val defaultAction = defaultStep!!.action as UIAction.PlayMedia
        assertEquals("Kesariya", defaultAction.query)
        assertNull(defaultAction.appNameOrPackage)

        val explicitStep = LlmAgentPlanner.parseToolJsonToPlanStep(
            """{"tool":"play_media","query":"Tum Hi Ho","app":"youtube music"}"""
        )
        assertNotNull(explicitStep)
        val explicitAction = explicitStep!!.action as UIAction.PlayMedia
        assertEquals("Tum Hi Ho", explicitAction.query)
        assertEquals("youtube music", explicitAction.appNameOrPackage)
    }

    @Test
    fun routeWithLlm_andParseUiStepJson_supportComparisonSubAgent() = kotlinx.coroutines.test.runTest {
        val provider = object : com.example.jarvix.domain.provider.LlmProvider {
            override fun getProviderId() = "test"
            override fun getProviderName() = "Test"
            override suspend fun isAvailable() = true
            override suspend fun generateResponse(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ): String = """{"tool":"research_compare_agent","goal":"Compare 3 groceries across Blinkit, BigBasket and Zepto"}"""

            override suspend fun generateResponseStream(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ) = kotlinx.coroutines.flow.flowOf(
                com.example.jarvix.domain.provider.LlmChunk(generateResponse(prompt, options), true)
            )
        }

        val decision = LlmAgentPlanner.routeWithLlm("Compare prices", provider)
        assertTrue(decision is LlmRouteDecision.StartResearchCompareAgent)
        assertEquals(
            "Compare 3 groceries across Blinkit, BigBasket and Zepto",
            (decision as LlmRouteDecision.StartResearchCompareAgent).goal
        )

        val finding = LlmAgentPlanner.parseUiStepJson(
            """{"action":"record_finding","title":"IndiGo 6E-204","variant":"06:15-08:40 Non-stop","price":"4,520","done_subtask":true}""",
            emptyMap()
        ) as UiStepDecision.ExecuteAction
        val rf = finding.action as UIAction.RecordFinding
        assertEquals("IndiGo 6E-204", rf.title)
        assertEquals("06:15-08:40 Non-stop", rf.variantOrTiming)
        assertEquals(4520.0, rf.priceInr!!, 0.01)
        assertTrue(rf.doneSubtask)
    }

    @Test
    fun routeWithLlm_standardEdition_gatesPowerToolsAndFallsBackToWebSearch() = kotlinx.coroutines.test.runTest {
        val compareProvider = object : com.example.jarvix.domain.provider.LlmProvider {
            override fun getProviderId() = "test"
            override fun getProviderName() = "Test"
            override suspend fun isAvailable() = true
            override suspend fun generateResponse(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ): String = """{"tool":"research_compare_agent","goal":"Compare milk prices on Blinkit and Zepto"}"""

            override suspend fun generateResponseStream(
                prompt: String,
                options: com.example.jarvix.domain.provider.LlmOptions
            ) = kotlinx.coroutines.flow.flowOf(
                com.example.jarvix.domain.provider.LlmChunk(generateResponse(prompt, options), true)
            )
        }

        val decision = LlmAgentPlanner.routeWithLlm(
            userTask = "Compare milk prices on Blinkit and Zepto",
            llmProvider = compareProvider,
            supportsPhoneAutomation = false
        )
        assertTrue(decision is LlmRouteDecision.ExecutePlan)
        val steps = (decision as LlmRouteDecision.ExecutePlan).plan.steps
        assertEquals(1, steps.size)
        assertTrue(steps[0].action is UIAction.InAppWebSearch)
    }
}
