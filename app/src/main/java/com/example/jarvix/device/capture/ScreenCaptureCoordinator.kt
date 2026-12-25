package com.example.jarvix.device.capture

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ScreenCaptureOutcome
import com.example.jarvix.domain.provider.LlmImage
import kotlinx.coroutines.delay
import java.util.Base64

/**
 * Coordinates cooldown-safe in-memory screen captures (respecting Android's
 * AccessibilityService.takeScreenshot rate limits) and converts captured JPEG bytes
 * into multimodal [LlmImage] attachments without persisting screenshots to disk.
 */
class ScreenCaptureCoordinator(
    private val minCaptureIntervalMs: Long = DEFAULT_COOLDOWN_MS,
    private val nowMs: () -> Long = { System.currentTimeMillis() }
) {
    @Volatile
    private var lastCaptureMs: Long = 0L

    sealed interface ImageAttachmentResult {
        data class Ready(val image: LlmImage, val width: Int, val height: Int) : ImageAttachmentResult
        data class Unavailable(val errorCode: ErrorCode, val reason: String) : ImageAttachmentResult
    }

    suspend fun captureForLlm(
        controller: DeviceController,
        detail: String = "low"
    ): ImageAttachmentResult {
        val elapsed = nowMs() - lastCaptureMs
        if (lastCaptureMs > 0L && elapsed in 0 until minCaptureIntervalMs) {
            delay(minCaptureIntervalMs - elapsed)
        }
        lastCaptureMs = nowMs()

        return when (val outcome = controller.captureScreenImage()) {
            is ScreenCaptureOutcome.Success -> {
                val b64 = Base64.getEncoder().encodeToString(outcome.screen.bytes)
                ImageAttachmentResult.Ready(
                    image = LlmImage(
                        base64Data = b64,
                        mimeType = outcome.screen.mimeType,
                        detail = detail
                    ),
                    width = outcome.screen.width,
                    height = outcome.screen.height
                )
            }
            is ScreenCaptureOutcome.Blocked -> {
                ImageAttachmentResult.Unavailable(outcome.errorCode, outcome.reason)
            }
        }
    }

    companion object {
        const val DEFAULT_COOLDOWN_MS = 1200L
    }
}
