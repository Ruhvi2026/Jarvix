package com.example.jarvix.domain.model

/**
 * Data hierarchy representing real UI actions that can be executed on the device.
 */
sealed interface UIAction {
    val target: UiTarget? get() = null

    /**
     * Tap action targeting a specific UI element or coordinates.
     */
    data class Tap(
        override val target: UiTarget,
        val x: Float? = null,
        val y: Float? = null
    ) : UIAction

    /**
     * Long press action targeting a UI element or coordinates.
     */
    data class LongPress(
        override val target: UiTarget,
        val x: Float? = null,
        val y: Float? = null,
        val durationMs: Long = 1000L
    ) : UIAction

    /**
     * Input text action into an editable UI element.
     */
    data class InputText(
        val text: String,
        override val target: UiTarget
    ) : UIAction

    /**
     * Touch swipe action from (startX, startY) to (endX, endY).
     */
    data class Swipe(
        val startX: Float,
        val startY: Float,
        val endX: Float,
        val endY: Float,
        val durationMs: Long = 300L
    ) : UIAction

    /**
     * Scroll action (forward or backward) on a scrollable container.
     */
    data class Scroll(
        val forward: Boolean,
        override val target: UiTarget? = null
    ) : UIAction

    /**
     * Global back button press action.
     */
    data object PressBack : UIAction

    /**
     * Launch target app by package name.
     */
    data class LaunchTarget(
        val packageName: String
    ) : UIAction
}
