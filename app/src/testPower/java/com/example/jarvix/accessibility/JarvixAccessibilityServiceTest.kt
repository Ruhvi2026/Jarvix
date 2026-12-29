package com.example.jarvix.accessibility

import android.graphics.Rect
import com.example.jarvix.domain.model.UiTarget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JarvixAccessibilityServiceTest {

    private fun rect(left: Int, top: Int, right: Int, bottom: Int): Rect {
        return Rect().apply {
            this.left = left
            this.top = top
            this.right = right
            this.bottom = bottom
        }
    }

    @Test
    fun scoreNodeMatch_prefersExactLabelAndBoundsAmongSharedViewIds() {
        val target = UiTarget(
            text = "Kotlin Coroutines",
            viewIdResourceName = "com.google.android.youtube:id/title",
            bounds = rect(40, 900, 1000, 980)
        )

        val firstSiblingScore = JarvixAccessibilityService.scoreNodeMatch(
            nodeViewId = "com.google.android.youtube:id/title",
            nodeText = "Unrelated Video",
            nodeDesc = null,
            nodeClassName = "android.widget.TextView",
            nodeRole = "text",
            nodeBoundsLeft = 40,
            nodeBoundsTop = 200,
            nodeBoundsRight = 1000,
            nodeBoundsBottom = 280,
            target = target
        )

        val labelOnlyScore = JarvixAccessibilityService.scoreNodeMatch(
            nodeViewId = "com.google.android.youtube:id/title",
            nodeText = "Kotlin Coroutines",
            nodeDesc = null,
            nodeClassName = "android.widget.TextView",
            nodeRole = "text",
            nodeBoundsLeft = 40,
            nodeBoundsTop = 500,
            nodeBoundsRight = 1000,
            nodeBoundsBottom = 580,
            target = target
        )

        val exactMatchScore = JarvixAccessibilityService.scoreNodeMatch(
            nodeViewId = "com.google.android.youtube:id/title",
            nodeText = "Kotlin Coroutines",
            nodeDesc = null,
            nodeClassName = "android.widget.TextView",
            nodeRole = "text",
            nodeBoundsLeft = 40,
            nodeBoundsTop = 900,
            nodeBoundsRight = 1000,
            nodeBoundsBottom = 980,
            target = target
        )

        assertTrue(exactMatchScore > labelOnlyScore)
        assertTrue(labelOnlyScore > firstSiblingScore)
        assertTrue(firstSiblingScore > 0)
    }

    @Test
    fun scoreNodeMatch_fallsBackToViewIdWhenEditableTextCleared() {
        val target = UiTarget(
            text = "Search",
            viewIdResourceName = "search_edit_text"
        )

        val score = JarvixAccessibilityService.scoreNodeMatch(
            nodeViewId = "com.example.app:id/search_edit_text",
            nodeText = "",
            nodeDesc = null,
            nodeClassName = "android.widget.EditText",
            nodeRole = "input",
            nodeBoundsLeft = 0,
            nodeBoundsTop = 0,
            nodeBoundsRight = 100,
            nodeBoundsBottom = 50,
            target = target
        )

        assertEquals(20, score)
    }

    @Test
    fun scoreNodeMatch_rejectsMismatchedLabelWithoutViewId() {
        val target = UiTarget(text = "Submit")

        val score = JarvixAccessibilityService.scoreNodeMatch(
            nodeViewId = "com.example.app:id/cancel_btn",
            nodeText = "Cancel",
            nodeDesc = null,
            nodeClassName = "android.widget.Button",
            nodeRole = "button",
            nodeBoundsLeft = 0,
            nodeBoundsTop = 0,
            nodeBoundsRight = 100,
            nodeBoundsBottom = 50,
            target = target
        )

        assertEquals(0, score)
    }

    @Test
    fun redactIfSensitive_redactsPasswordTextAndContentDescription() {
        assertEquals("[REDACTED]", JarvixAccessibilityService.redactIfSensitive("my-secret-pin", true, 0))
        assertEquals(
            "[REDACTED]",
            JarvixAccessibilityService.redactIfSensitive(
                "Password field",
                false,
                android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
            )
        )
        assertEquals("Search", JarvixAccessibilityService.redactIfSensitive("Search", false, android.text.InputType.TYPE_CLASS_TEXT))
    }
}
