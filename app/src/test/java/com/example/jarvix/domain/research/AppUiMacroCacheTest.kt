package com.example.jarvix.domain.research

import android.graphics.Rect
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUiMacroCacheTest {

    private class FakeSearchController(
        private val elements: List<UiElement>
    ) : DeviceController {
        var tappedSearch = false
        var typedQuery: String? = null

        override suspend fun getDeviceInfo() = DeviceInfo("Test", "Phone", 35)
        override suspend fun observeScreen() = ScreenObservation(elements, 1080, 2400, 2f, 0)
        override suspend fun launchTarget(packageName: String) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun tap(target: UiTarget): ActionResult {
            tappedSearch = true
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun longPress(target: UiTarget) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun inputText(text: String, target: UiTarget) = inputText(text, target, false)
        override suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult {
            typedQuery = text
            return ActionResult(ExecutionState.COMPLETED)
        }
        override suspend fun scroll(forward: Boolean) = ActionResult(ExecutionState.COMPLETED)
        override suspend fun pressBack() = ActionResult(ExecutionState.COMPLETED)
        override suspend fun waitForStableScreen(timeoutMillis: Long) = true
    }

    @Test
    fun encodeAndDecode_roundTripsSearchMacro() {
        val original = SearchMacro(
            packageName = "com.grofers.customerapp",
            searchButtonRid = "search_bar",
            searchButtonText = "Search",
            inputRid = "search_input",
            successCount = 3,
            updatedAtMs = 12345L
        )
        val decoded = AppUiMacroCache.decode(AppUiMacroCache.encode(original))
        assertNotNull(decoded)
        assertEquals("com.grofers.customerapp", decoded!!.packageName)
        assertEquals("search_bar", decoded.searchButtonRid)
        assertEquals("search_input", decoded.inputRid)
        assertEquals(3, decoded.successCount)
    }

    @Test
    fun tryExecuteCachedSearch_succeedsWhenVisible_andFallsBackWhenMissing() = runTest {
        val cache = AppUiMacroCache()
        val macro = SearchMacro("com.grofers.customerapp", searchButtonRid = "search_bar", searchButtonText = "Search")

        val matchingController = FakeSearchController(
            listOf(
                UiElement(
                    text = "Search \"milk\"",
                    contentDescription = null,
                    viewIdResourceName = "com.grofers.customerapp:id/search_bar",
                    className = "android.widget.TextView",
                    bounds = Rect(100, 100, 900, 200),
                    isClickable = true,
                    isEditable = false,
                    isScrollable = false
                )
            )
        )
        assertTrue(cache.tryExecuteCachedSearch(matchingController, macro, "Amul Butter"))
        assertTrue(matchingController.tappedSearch)
        assertEquals("Amul Butter", matchingController.typedQuery)

        val missingController = FakeSearchController(emptyList())
        assertFalse(cache.tryExecuteCachedSearch(missingController, macro, "Amul Butter"))
        assertFalse(missingController.tappedSearch)
    }
}
