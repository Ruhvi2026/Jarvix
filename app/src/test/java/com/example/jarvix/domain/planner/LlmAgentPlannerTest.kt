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
}
