package com.example.jarvix.domain.model

import android.graphics.Rect

/**
 * Data class representing a real UI node capture from the device screen.
 */
data class ScreenObservation(
    val elements: List<UiElement>,
    val screenWidth: Int,
    val screenHeight: Int,
    val density: Float,
    val rotation: Int,
    val packageName: String? = null,
    val activityName: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Individual captured UI element node in the screen hierarchy.
 */
data class UiElement(
    val text: String?,
    val contentDescription: String?,
    val viewIdResourceName: String?,
    val className: String?,
    val bounds: Rect,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isVisible: Boolean = true,
    val isEnabled: Boolean = true,
    val isCheckable: Boolean = false,
    val isChecked: Boolean = false,
    val isFocused: Boolean = false,
    val packageName: String? = null
)

/**
 * Criteria for locating a target UI element on screen.
 */
data class UiTarget(
    val text: String? = null,
    val viewIdResourceName: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val bounds: Rect? = null,
    val index: Int = 0
)

/**
 * Device system specifications.
 */
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val osVersion: Int
)
