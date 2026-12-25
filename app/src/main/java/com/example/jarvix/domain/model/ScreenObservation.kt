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
    val timestamp: Long = System.currentTimeMillis(),
    val errorCode: ErrorCode = ErrorCode.NONE
) {
    /**
     * Computes a compact deterministic fingerprint representing layout geometry, package,
     * rotation, and visible element labels to detect screen changes between observe & act.
     */
    fun computeFingerprint(): String {
        val sb = StringBuilder()
        sb.append(packageName.orEmpty()).append('|')
            .append(activityName.orEmpty()).append('|')
            .append(screenWidth).append('x').append(screenHeight).append('|')
            .append(rotation).append('|')
            .append(elements.size).append('|')
        elements.take(40).forEach { elem ->
            sb.append(elem.text.orEmpty()).append(',')
                .append(elem.contentDescription.orEmpty()).append(',')
                .append(elem.viewIdResourceName.orEmpty()).append(',')
                .append(elem.isChecked).append(';')
        }
        return sb.toString().hashCode().toString(16)
    }
}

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
    val packageName: String? = null,
    val role: String? = null,
    val isPassword: Boolean = false
)

/**
 * Criteria for locating a target UI element on screen.
 * [alternativeLabels] allows multi-OEM matching (e.g. "Shutter", "Take photo", "Capture").
 */
data class UiTarget(
    val text: String? = null,
    val viewIdResourceName: String? = null,
    val contentDescription: String? = null,
    val className: String? = null,
    val bounds: Rect? = null,
    val role: String? = null,
    val index: Int = 0,
    val alternativeLabels: List<String> = emptyList()
) {
    fun allCandidateLabels(): List<String> {
        return buildList {
            text?.takeIf { it.isNotBlank() }?.let { add(it) }
            contentDescription?.takeIf { it.isNotBlank() }?.let { add(it) }
            alternativeLabels.filter { it.isNotBlank() }.forEach { add(it) }
        }.distinct()
    }
}

/**
 * Device system specifications.
 */
data class DeviceInfo(
    val manufacturer: String,
    val model: String,
    val osVersion: Int
)

/**
 * In-memory compressed screen frame returned by OS screen capture (never persisted to disk).
 */
data class CapturedScreen(
    val bytes: ByteArray,
    val width: Int,
    val height: Int,
    val mimeType: String = "image/jpeg"
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CapturedScreen) return false
        return width == other.width &&
            height == other.height &&
            mimeType == other.mimeType &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = bytes.contentHashCode()
        result = 31 * result + width
        result = 31 * result + height
        result = 31 * result + mimeType.hashCode()
        return result
    }
}

sealed interface ScreenCaptureOutcome {
    data class Success(val screen: CapturedScreen) : ScreenCaptureOutcome
    data class Blocked(val errorCode: ErrorCode, val reason: String) : ScreenCaptureOutcome
}
