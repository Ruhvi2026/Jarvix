package com.example.jarvix.domain.agent

import android.graphics.Rect
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeTreePrunerTest {

    @Test
    fun prune_redactsPasswords_extractsBrowserUrl_andPrunesInvisibleContainers() {
        val obs = ScreenObservation(
            elements = listOf(
                UiElement(
                    text = null,
                    contentDescription = null,
                    viewIdResourceName = "container",
                    className = "android.widget.FrameLayout",
                    bounds = Rect(0, 0, 1080, 2400),
                    isClickable = false,
                    isEditable = false,
                    isScrollable = false,
                    isVisible = true
                ),
                UiElement(
                    text = "https://checkout.razorpay.com/pay",
                    contentDescription = "Search or type web address",
                    viewIdResourceName = "com.android.chrome:id/url_bar",
                    className = "android.widget.EditText",
                    bounds = Rect(100, 100, 900, 200),
                    isClickable = true,
                    isEditable = true,
                    isScrollable = false,
                    isVisible = true
                ),
                UiElement(
                    text = "super-secret-pass",
                    contentDescription = "Password",
                    viewIdResourceName = "com.example:id/pwd",
                    className = "android.widget.EditText",
                    bounds = Rect(100, 300, 900, 400),
                    isClickable = true,
                    isEditable = true,
                    isScrollable = false,
                    isVisible = true,
                    isPassword = true
                ),
                UiElement(
                    text = "Hidden",
                    contentDescription = null,
                    viewIdResourceName = null,
                    className = "android.widget.TextView",
                    bounds = Rect(0, 0, 10, 10),
                    isClickable = true,
                    isEditable = false,
                    isScrollable = false,
                    isVisible = false
                )
            ),
            screenWidth = 1080,
            screenHeight = 2400,
            density = 2.0f,
            rotation = 0,
            packageName = "com.android.chrome",
            activityName = "org.chromium.chrome.browser.ChromeTabbedActivity"
        )

        val pruned = NodeTreePruner.prune(obs)

        assertEquals(2, pruned.nodeMap.size)
        assertEquals("https://checkout.razorpay.com/pay", pruned.browserUrlCandidate)
        assertFalse(pruned.compactJson.contains("super-secret-pass"))
        assertTrue(pruned.compactJson.contains("[REDACTED]"))
        assertFalse(pruned.compactJson.contains("Hidden"))
        assertTrue(pruned.compactJson.contains("\"url\":\"https://checkout.razorpay.com/pay\""))
        assertTrue(pruned.compactJson.contains("\"rid\":\"url_bar\""))
    }
}
