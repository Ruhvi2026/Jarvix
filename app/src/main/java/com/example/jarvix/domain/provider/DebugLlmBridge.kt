package com.example.jarvix.domain.provider

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

enum class LocalModelStatus {
    NOT_DOWNLOADED,
    DOWNLOADING,
    READY,
    ERROR
}

enum class ValidationStep(val title: String) {
    VERIFYING_DESCRIPTOR("Checking file access & size (up to 10 GB)"),
    CHECKING_HEADER("Verifying model header (TFL3 / GGUF / TASK)"),
    TESTING_INTERPRETER("Validating model integrity / interpreter"),
    INSPECTING_TENSORS("Inspecting runtime compatibility"),
    VALIDATION_COMPLETE("Validation complete"),
    FAILED("Validation failed")
}

data class ValidationProgressState(
    val currentStep: ValidationStep,
    val progress: Float,
    val statusMessage: String,
    val completedSteps: Set<ValidationStep> = emptySet(),
    val fileSizeBytes: Long? = null,
    val inputTensorCount: Int? = null,
    val outputTensorCount: Int? = null,
    val isFinished: Boolean = false,
    val isSuccess: Boolean = false,
    val errorMessage: String? = null
)

/**
 * Build-type isolation contract for debug-only local MediaPipe/TFLite models.
 * Real implementation lives in `src/debug`; `src/release` supplies a zero-dependency no-op stub.
 */
interface DebugLlmBridge {
    val isDebugModelSupported: Boolean
    fun createLocalLlmProvider(context: Context?): LlmProvider?
    fun closeLocalLlmProviders(providers: List<LlmProvider>)
    fun getCachedModelsSizeBytes(providers: List<LlmProvider>): Long
    suspend fun clearLocalModelCache(providers: List<LlmProvider>): Long
    fun validateModelFileWithProgress(
        context: Context,
        uri: Uri,
        stepDelayMs: Long = 180L
    ): Flow<ValidationProgressState>
    fun formatByteSize(bytes: Long): String
}

object NoOpDebugLlmBridge : DebugLlmBridge {
    override val isDebugModelSupported: Boolean = false
    override fun createLocalLlmProvider(context: Context?): LlmProvider? = null
    override fun closeLocalLlmProviders(providers: List<LlmProvider>) = Unit
    override fun getCachedModelsSizeBytes(providers: List<LlmProvider>): Long = 0L
    override suspend fun clearLocalModelCache(providers: List<LlmProvider>): Long = 0L
    override fun validateModelFileWithProgress(
        context: Context,
        uri: Uri,
        stepDelayMs: Long
    ): Flow<ValidationProgressState> = emptyFlow()
    override fun formatByteSize(bytes: Long): String = "0.0 MB"
}
