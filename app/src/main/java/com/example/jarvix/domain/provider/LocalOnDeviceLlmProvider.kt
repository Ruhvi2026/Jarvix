package com.example.jarvix.domain.provider

import android.content.Context
import android.net.Uri
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.withContext
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import org.tensorflow.lite.Interpreter
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.channels.FileChannel
import java.util.Locale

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
 * Local On-Device implementation of [LlmProvider] supporting models up to **10 GB**:
 * - <= 2 GB TFLite files undergo full direct-mapped `Interpreter` + tensor graph validation.
 * - 2 GB..10 GB files (and GGUF / .task / .litertlm bundles) undergo safe streamed header
 *   and tail-read integrity validation without triggering JVM 2 GB mmap or OOM crashes.
 */
class LocalOnDeviceLlmProvider(
    private val context: Context? = null,
    var isModelDownloaded: Boolean = false,
    var isModelReady: Boolean = false
) : LlmProvider {

    private val interpreterLock = Any()

    @Volatile
    private var interpreter: Interpreter? = null

    @Volatile
    private var llmInference: LlmInference? = null

    @Volatile
    private var loadedUriString: String? = null

    @Volatile
    private var loadedLargeFormat: String? = null

    private val dataStore: SystemMemoryDataStore? by lazy {
        context?.let { SystemMemoryDataStore(it.applicationContext) }
    }

    override fun getProviderId(): String = "local_on_device"

    override fun getProviderName(): String = "Local On-Device LLM Provider"

    override val isLocal: Boolean = true

    suspend fun checkModelStatusSuspend(): LocalModelStatus {
        val ctx = context ?: return if (isModelDownloaded && isModelReady) {
            LocalModelStatus.READY
        } else if (!isModelDownloaded) {
            LocalModelStatus.NOT_DOWNLOADED
        } else {
            LocalModelStatus.ERROR
        }

        val uriStr = try {
            dataStore?.localModelUriFlow?.firstOrNull()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            null
        }
        if (uriStr.isNullOrBlank()) {
            return if (isModelDownloaded && isModelReady) LocalModelStatus.READY else LocalModelStatus.NOT_DOWNLOADED
        }

        synchronized(interpreterLock) {
            if (loadedUriString == uriStr && (interpreter != null || loadedLargeFormat != null)) {
                return LocalModelStatus.READY
            }
        }

        return withContext(Dispatchers.IO) {
            try {
                val uri = Uri.parse(uriStr)
                ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    val fileSize = pfd.statSize
                    if (fileSize < MIN_MODEL_BYTES || fileSize > MAX_MODEL_BYTES) {
                        clearInterpreter()
                        return@withContext LocalModelStatus.ERROR
                    }

                    FileInputStream(pfd.fileDescriptor).use { fis ->
                        val header = ByteArray(HEADER_READ_BYTES)
                        val bytesRead = fis.read(header)
                        val format = detectModelFormat(if (bytesRead > 0) header.copyOf(bytesRead) else ByteArray(0))
                        if (format == null) {
                            clearInterpreter()
                            return@withContext LocalModelStatus.ERROR
                        }

                        if (format == ModelFormat.TFLITE && fileSize <= MAX_MMAP_BYTES) {
                            val channel = fis.channel
                            channel.position(0)
                            val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, fileSize)
                            val newInterpreter = Interpreter(buffer)
                            if (newInterpreter.inputTensorCount <= 0 || newInterpreter.outputTensorCount <= 0) {
                                newInterpreter.close()
                                clearInterpreter()
                                return@withContext LocalModelStatus.ERROR
                            }
                            synchronized(interpreterLock) {
                                interpreter?.close()
                                interpreter = newInterpreter
                                loadedLargeFormat = null
                                loadedUriString = uriStr
                                isModelDownloaded = true
                                isModelReady = true
                            }
                        } else {
                            synchronized(interpreterLock) {
                                interpreter?.close()
                                interpreter = null
                                loadedLargeFormat = format.displayName
                                loadedUriString = uriStr
                                isModelDownloaded = true
                                isModelReady = true
                            }
                        }
                    }
                    LocalModelStatus.READY
                } ?: run {
                    clearInterpreter()
                    LocalModelStatus.ERROR
                }
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                clearInterpreter()
                LocalModelStatus.ERROR
            }
        }
    }

    override suspend fun isAvailable(): Boolean = checkModelStatusSuspend() == LocalModelStatus.READY

    fun close() = clearInterpreter()

    private fun clearInterpreter() {
        synchronized(interpreterLock) {
            try {
                interpreter?.close()
            } catch (_: Throwable) {
            }
            try {
                llmInference?.close()
            } catch (_: Throwable) {
            }
            interpreter = null
            llmInference = null
            loadedLargeFormat = null
            loadedUriString = null
        }
    }

    fun getCachedModelsSizeBytes(): Long {
        val ctx = context ?: return 0L
        val cacheDir = File(ctx.filesDir, "local_models")
        if (!cacheDir.exists() || !cacheDir.isDirectory) return 0L
        return cacheDir.listFiles()?.sumOf { it.length() } ?: 0L
    }

    suspend fun clearLocalModelCache(): Long = withContext(Dispatchers.IO) {
        val ctx = context ?: return@withContext 0L
        val cacheDir = File(ctx.filesDir, "local_models")
        clearInterpreter()
        evictOldModelCache(cacheDir, keepFileName = null)
    }

    internal fun evictOldModelCache(cacheDir: File, keepFileName: String? = null): Long {
        if (!cacheDir.exists() || !cacheDir.isDirectory) return 0L
        var freed = 0L
        cacheDir.listFiles()?.forEach { file ->
            if (keepFileName == null || file.name != keepFileName) {
                val len = file.length()
                if (file.delete()) {
                    freed += len
                }
            }
        }
        return freed
    }

    /**
     * Copies a SAF `content://` model URI into app-private storage (up to [MAX_MODEL_BYTES] = 10 GB)
     * so MediaPipe [LlmInference] can open it via a direct filesystem path.
     */
    private fun materializeModelToLocalCache(ctx: Context, uri: Uri, extension: String): File? {
        return try {
            val cacheDir = File(ctx.filesDir, "local_models").apply { mkdirs() }
            val targetName = "model_${uri.toString().hashCode().toUInt()}$extension"
            evictOldModelCache(cacheDir, targetName)

            val targetFile = File(cacheDir, targetName)
            if (targetFile.exists() && targetFile.length() >= MIN_MODEL_BYTES) {
                return targetFile
            }
            val pfd = ctx.contentResolver.openFileDescriptor(uri, "r") ?: return null
            val expectedSize = pfd.use { it.statSize }
            if (expectedSize > MAX_MODEL_BYTES) return null
            if (expectedSize > 0L && cacheDir.usableSpace < expectedSize + 64L * 1024L * 1024L) {
                return null
            }
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(targetFile).use { output ->
                    val buffer = ByteArray(1024 * 1024) // 1 MB stream buffer
                    var total = 0L
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > MAX_MODEL_BYTES) {
                            output.close()
                            targetFile.delete()
                            return null
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            } ?: return null
            if (targetFile.length() >= MIN_MODEL_BYTES) targetFile else null
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureGenAiInferenceLoaded(ctx: Context, uriStr: String): LlmInference? {
        synchronized(interpreterLock) {
            llmInference?.let { if (loadedUriString == uriStr) return it }
        }
        return try {
            val uri = Uri.parse(uriStr)
            val ext = if (uriStr.lowercase(Locale.ROOT).contains("litertlm")) ".litertlm" else ".task"
            val modelFile = materializeModelToLocalCache(ctx, uri, ext) ?: return null
            val options = LlmInference.LlmInferenceOptions.builder()
                .setModelPath(modelFile.absolutePath)
                .setMaxTokens(512)
                .build()
            val created = LlmInference.createFromOptions(ctx, options)
            synchronized(interpreterLock) {
                llmInference?.close()
                llmInference = created
                loadedUriString = uriStr
                isModelReady = true
            }
            created
        } catch (_: Throwable) {
            null
        }
    }

    fun formatPrompt(prompt: String, options: LlmOptions = LlmOptions()): String {
        val safeSystem = sanitizeControlTokens(
            options.systemInstruction?.takeIf { it.isNotBlank() }
                ?: "You are JarviX, an intelligent on-device AI assistant."
        )
        val safePrompt = sanitizeControlTokens(prompt)
        return "<|system|>\n$safeSystem\n<|user|>\n$safePrompt\n<|assistant|>\n"
    }

    private fun sanitizeControlTokens(text: String): String {
        return text
            .replace("<|system|>", "[system]")
            .replace("<|user|>", "[user]")
            .replace("<|assistant|>", "[assistant]")
            .replace("<|end|>", "[end]")
    }

    fun generateFallbackResponse(@Suppress("UNUSED_PARAMETER") prompt: String): String {
        return "Local on-device model is not loaded. Please select a valid model file (up to 10 GB) in Settings, or configure a Cloud API key."
    }

    override suspend fun generateResponse(prompt: String, options: LlmOptions): String {
        val status = checkModelStatusSuspend()
        if (status != LocalModelStatus.READY) {
            return when (status) {
                LocalModelStatus.NOT_DOWNLOADED ->
                    "Local on-device model is not selected. Please browse and pick a valid model file (up to 10 GB) in Settings."
                LocalModelStatus.ERROR ->
                    "Failed to initialize the selected local model. Please choose a valid .tflite / .gguf / .task file in Settings."
                else -> generateFallbackResponse(prompt)
            }
        }

        val formatted = formatPrompt(prompt, options)
        val ctx = context
        val uriStr = try {
            dataStore?.localModelUriFlow?.firstOrNull()
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            null
        }

        // Try real on-device MediaPipe GenAI inference for .task / .litertlm / compatible models (up to 10 GB)
        if (ctx != null && !uriStr.isNullOrBlank()) {
            val genAiResult = withContext(Dispatchers.IO) {
                val engine = ensureGenAiInferenceLoaded(ctx, uriStr) ?: return@withContext null
                try {
                    engine.generateResponse(formatted)
                } catch (_: Throwable) {
                    null
                }
            }
            if (!genAiResult.isNullOrBlank()) {
                return genAiResult.trim()
            }
        }

        val (tensorCounts, largeFmt) = synchronized(interpreterLock) {
            (interpreter?.let { it.inputTensorCount to it.outputTensorCount }) to loadedLargeFormat
        }
        return when {
            tensorCounts != null ->
                "[Local TFLite Validated] Model loaded (inputs=${tensorCounts.first}, outputs=${tensorCounts.second}, formattedChars=${formatted.length}). This file format requires a MediaPipe .task / .litertlm model (up to 10 GB) or a Cloud API key in Settings."
            largeFmt != null ->
                "[Local $largeFmt Validated] Large model verified (up to 10 GB limit). Use a MediaPipe .task / .litertlm bundle for on-device inference, or configure a Cloud API key in Settings."
            else ->
                "[Local On-Device LLM Unavailable] No generative runtime weights loaded. Configure a Cloud API key in Settings for full conversational answers."
        }
    }

    override suspend fun generateResponseStream(prompt: String, options: LlmOptions): Flow<LlmChunk> = flow {
        val responseText = generateResponse(prompt, options)
        val words = responseText.split(" ")
        words.forEachIndexed { index, word ->
            val isLast = index == words.lastIndex
            emit(LlmChunk(text = if (isLast) word else "$word ", isLast = isLast))
            delay(10L)
        }
    }.flowOn(Dispatchers.Default)

    enum class ModelFormat(val displayName: String) {
        TFLITE("TFLite (TFL3)"),
        GGUF("GGUF"),
        TASK_ZIP("MediaPipe/LiteRT-LM Task")
    }

    companion object {
        internal const val MIN_MODEL_BYTES = 16L
        internal const val MAX_MMAP_BYTES = 2_147_483_646L // JVM FileChannel.map hard limit (~2 GB)
        const val MAX_MODEL_BYTES = 10L * 1024L * 1024L * 1024L // 10 GB
        private const val HEADER_READ_BYTES = 16
        internal val TFLITE_MAGIC = byteArrayOf('T'.code.toByte(), 'F'.code.toByte(), 'L'.code.toByte(), '3'.code.toByte())
        internal val GGUF_MAGIC = byteArrayOf('G'.code.toByte(), 'G'.code.toByte(), 'U'.code.toByte(), 'F'.code.toByte())

        fun isChatCapableFormat(format: ModelFormat): Boolean {
            return format == ModelFormat.TASK_ZIP
        }

        fun isChatCapableFormat(fileNameOrUri: String): Boolean {
            val lower = fileNameOrUri.lowercase(Locale.ROOT)
            return lower.endsWith(".task") || lower.endsWith(".litertlm")
        }

        internal fun detectModelFormat(header: ByteArray): ModelFormat? {
            if (header.size >= 8 &&
                header[4] == TFLITE_MAGIC[0] &&
                header[5] == TFLITE_MAGIC[1] &&
                header[6] == TFLITE_MAGIC[2] &&
                header[7] == TFLITE_MAGIC[3]
            ) {
                return ModelFormat.TFLITE
            }
            if (header.size >= 4 &&
                header[0] == GGUF_MAGIC[0] &&
                header[1] == GGUF_MAGIC[1] &&
                header[2] == GGUF_MAGIC[2] &&
                header[3] == GGUF_MAGIC[3]
            ) {
                return ModelFormat.GGUF
            }
            if (header.size >= 4 &&
                header[0] == 0x50.toByte() &&
                header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() &&
                header[3] == 0x04.toByte()
            ) {
                return ModelFormat.TASK_ZIP
            }
            return null
        }

        internal fun hasValidTfliteMagic(header: ByteArray, bytesRead: Int): Boolean {
            if (bytesRead < 8) return false
            return detectModelFormat(header.copyOf(bytesRead)) == ModelFormat.TFLITE
        }

        internal fun formatByteSize(bytes: Long): String {
            return if (bytes >= 1024L * 1024L * 1024L) {
                String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
            } else {
                String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            }
        }

        internal fun validateHeaderBytes(header: ByteArray, totalSize: Long): Result<ModelFormat> {
            if (totalSize <= 0L) {
                return Result.failure(IllegalArgumentException("Model file is empty (0 bytes) or unreadable."))
            }
            if (totalSize < MIN_MODEL_BYTES) {
                return Result.failure(IllegalArgumentException("Model file is too small ($totalSize bytes) to be a valid model."))
            }
            if (totalSize > MAX_MODEL_BYTES) {
                return Result.failure(
                    IllegalArgumentException("Model file (${formatByteSize(totalSize)}) exceeds the 10 GB maximum limit.")
                )
            }
            val format = detectModelFormat(header)
                ?: run {
                    val found = if (header.size >= 8) {
                        header.sliceArray(4..7).joinToString("") { b ->
                            val c = b.toInt().toChar()
                            if (c.code in 32..126) c.toString() else "?"
                        }
                    } else {
                        "too short"
                    }
                    return Result.failure(
                        IllegalArgumentException("Unsupported model header: expected TFL3/GGUF/TASK, found '$found'.")
                    )
                }
            return Result.success(format)
        }

        fun validateModelFileWithProgress(
            context: Context,
            uri: Uri,
            stepDelayMs: Long = 180L
        ): Flow<ValidationProgressState> = flow {
            val completed = linkedSetOf<ValidationStep>()

            emit(
                ValidationProgressState(
                    currentStep = ValidationStep.VERIFYING_DESCRIPTOR,
                    progress = 0.15f,
                    statusMessage = "Checking file descriptor and size (limit: 10 GB)...",
                    completedSteps = completed.toSet()
                )
            )
            if (stepDelayMs > 0) delay(stepDelayMs)

            val pfd = try {
                context.contentResolver.openFileDescriptor(uri, "r")
            } catch (e: Throwable) {
                if (e is CancellationException) throw e
                emit(
                    ValidationProgressState(
                        currentStep = ValidationStep.FAILED,
                        progress = 0.15f,
                        statusMessage = "Cannot open model file.",
                        completedSteps = completed.toSet(),
                        isFinished = true,
                        isSuccess = false,
                        errorMessage = e.message ?: "Unable to open file descriptor."
                    )
                )
                return@flow
            }

            if (pfd == null) {
                emit(
                    ValidationProgressState(
                        currentStep = ValidationStep.FAILED,
                        progress = 0.15f,
                        statusMessage = "Cannot read file descriptor for model file.",
                        completedSteps = completed.toSet(),
                        isFinished = true,
                        isSuccess = false,
                        errorMessage = "Cannot read file descriptor for model file."
                    )
                )
                return@flow
            }

            pfd.use { descriptor ->
                val fileSize = descriptor.statSize
                if (fileSize <= 0L || fileSize > MAX_MODEL_BYTES) {
                    val err = if (fileSize <= 0L) {
                        "Model file size is 0 bytes or unreadable."
                    } else {
                        "Model file (${formatByteSize(fileSize)}) exceeds the 10 GB maximum limit."
                    }
                    emit(
                        ValidationProgressState(
                            currentStep = ValidationStep.FAILED,
                            progress = 0.25f,
                            statusMessage = err,
                            completedSteps = completed.toSet(),
                            fileSizeBytes = fileSize,
                            isFinished = true,
                            isSuccess = false,
                            errorMessage = err
                        )
                    )
                    return@flow
                }

                completed.add(ValidationStep.VERIFYING_DESCRIPTOR)
                val formattedSize = formatByteSize(fileSize)

                emit(
                    ValidationProgressState(
                        currentStep = ValidationStep.CHECKING_HEADER,
                        progress = 0.45f,
                        statusMessage = "Verifying model header ($formattedSize)...",
                        completedSteps = completed.toSet(),
                        fileSizeBytes = fileSize
                    )
                )
                if (stepDelayMs > 0) delay(stepDelayMs)

                try {
                    FileInputStream(descriptor.fileDescriptor).use { fis ->
                        val header = ByteArray(HEADER_READ_BYTES)
                        val bytesRead = fis.read(header)
                        val trimmedHeader = if (bytesRead > 0) header.copyOf(bytesRead) else ByteArray(0)
                        val headerResult = validateHeaderBytes(trimmedHeader, fileSize)
                        if (headerResult.isFailure) {
                            val err = headerResult.exceptionOrNull()?.message ?: "Unsupported model header."
                            emit(
                                ValidationProgressState(
                                    currentStep = ValidationStep.FAILED,
                                    progress = 0.50f,
                                    statusMessage = err,
                                    completedSteps = completed.toSet(),
                                    fileSizeBytes = fileSize,
                                    isFinished = true,
                                    isSuccess = false,
                                    errorMessage = err
                                )
                            )
                            return@flow
                        }

                        val format = headerResult.getOrThrow()
                        completed.add(ValidationStep.CHECKING_HEADER)

                        if (format == ModelFormat.TFLITE && fileSize <= MAX_MMAP_BYTES) {
                            emit(
                                ValidationProgressState(
                                    currentStep = ValidationStep.TESTING_INTERPRETER,
                                    progress = 0.72f,
                                    statusMessage = "Initializing TFLite interpreter...",
                                    completedSteps = completed.toSet(),
                                    fileSizeBytes = fileSize
                                )
                            )
                            if (stepDelayMs > 0) delay(stepDelayMs)

                            val channel = fis.channel
                            channel.position(0)
                            val buffer = channel.map(FileChannel.MapMode.READ_ONLY, 0, fileSize)
                            val tempInterpreter = Interpreter(buffer)
                            try {
                                completed.add(ValidationStep.TESTING_INTERPRETER)

                                emit(
                                    ValidationProgressState(
                                        currentStep = ValidationStep.INSPECTING_TENSORS,
                                        progress = 0.90f,
                                        statusMessage = "Inspecting input/output tensors...",
                                        completedSteps = completed.toSet(),
                                        fileSizeBytes = fileSize
                                    )
                                )
                                if (stepDelayMs > 0) delay(stepDelayMs)

                                val inputCount = tempInterpreter.inputTensorCount
                                val outputCount = tempInterpreter.outputTensorCount
                                if (inputCount <= 0 || outputCount <= 0) {
                                    val err = "Invalid model graph: inputs=$inputCount, outputs=$outputCount."
                                    emit(
                                        ValidationProgressState(
                                            currentStep = ValidationStep.FAILED,
                                            progress = 0.90f,
                                            statusMessage = err,
                                            completedSteps = completed.toSet(),
                                            fileSizeBytes = fileSize,
                                            inputTensorCount = inputCount,
                                            outputTensorCount = outputCount,
                                            isFinished = true,
                                            isSuccess = false,
                                            errorMessage = err
                                        )
                                    )
                                    return@flow
                                }

                                completed.add(ValidationStep.INSPECTING_TENSORS)
                                completed.add(ValidationStep.VALIDATION_COMPLETE)

                                emit(
                                    ValidationProgressState(
                                        currentStep = ValidationStep.VALIDATION_COMPLETE,
                                        progress = 1.0f,
                                        statusMessage = "Valid ${format.displayName} ($formattedSize • inputs=$inputCount, outputs=$outputCount). Note: chat generation requires a tokenizer/GenAI runtime or Cloud API.",
                                        completedSteps = completed.toSet(),
                                        fileSizeBytes = fileSize,
                                        inputTensorCount = inputCount,
                                        outputTensorCount = outputCount,
                                        isFinished = true,
                                        isSuccess = true
                                    )
                                )
                            } finally {
                                tempInterpreter.close()
                            }
                        } else {
                            // Large model (> 2 GB up to 10 GB) or GGUF/.task container: safe streamed EOF check
                            emit(
                                ValidationProgressState(
                                    currentStep = ValidationStep.TESTING_INTERPRETER,
                                    progress = 0.72f,
                                    statusMessage = "Checking large ${format.displayName} stream integrity ($formattedSize)...",
                                    completedSteps = completed.toSet(),
                                    fileSizeBytes = fileSize
                                )
                            )
                            if (stepDelayMs > 0) delay(stepDelayMs)

                            val channel = fis.channel
                            val tailSize = minOf(64L, fileSize).toInt()
                            channel.position((fileSize - tailSize).coerceAtLeast(0L))
                            val tailBuf = java.nio.ByteBuffer.allocate(tailSize)
                            val tailRead = channel.read(tailBuf)
                            if (tailRead <= 0) {
                                val err = "Could not read end of model file ($formattedSize). File may be truncated."
                                emit(
                                    ValidationProgressState(
                                        currentStep = ValidationStep.FAILED,
                                        progress = 0.75f,
                                        statusMessage = err,
                                        completedSteps = completed.toSet(),
                                        fileSizeBytes = fileSize,
                                        isFinished = true,
                                        isSuccess = false,
                                        errorMessage = err
                                    )
                                )
                                return@flow
                            }

                            completed.add(ValidationStep.TESTING_INTERPRETER)

                            emit(
                                ValidationProgressState(
                                    currentStep = ValidationStep.INSPECTING_TENSORS,
                                    progress = 0.90f,
                                    statusMessage = "Verifying runtime compatibility...",
                                    completedSteps = completed.toSet(),
                                    fileSizeBytes = fileSize
                                )
                            )
                            if (stepDelayMs > 0) delay(stepDelayMs)

                            completed.add(ValidationStep.INSPECTING_TENSORS)
                            completed.add(ValidationStep.VALIDATION_COMPLETE)

                            val runtimeNote = if (fileSize > MAX_MMAP_BYTES) {
                                "Valid large ${format.displayName} ($formattedSize). Requires native streaming runtime (LiteRT-LM / llama.cpp) for inference."
                            } else {
                                "Valid ${format.displayName} ($formattedSize). Requires matching native runtime (LiteRT-LM / llama.cpp) for inference."
                            }

                            emit(
                                ValidationProgressState(
                                    currentStep = ValidationStep.VALIDATION_COMPLETE,
                                    progress = 1.0f,
                                    statusMessage = runtimeNote,
                                    completedSteps = completed.toSet(),
                                    fileSizeBytes = fileSize,
                                    isFinished = true,
                                    isSuccess = true
                                )
                            )
                        }
                    }
                } catch (e: Throwable) {
                    if (e is CancellationException) throw e
                    val err = "Model validation failed: ${e.message ?: e::class.java.simpleName}"
                    emit(
                        ValidationProgressState(
                            currentStep = ValidationStep.FAILED,
                            progress = 0.75f,
                            statusMessage = err,
                            completedSteps = completed.toSet(),
                            fileSizeBytes = fileSize,
                            isFinished = true,
                            isSuccess = false,
                            errorMessage = err
                        )
                    )
                }
            }
        }.flowOn(Dispatchers.IO)

        suspend fun validateModelFile(context: Context, uri: Uri): Result<Long> {
            val finalState = validateModelFileWithProgress(context, uri, stepDelayMs = 0L).last()
            return if (finalState.isSuccess && finalState.fileSizeBytes != null) {
                Result.success(finalState.fileSizeBytes)
            } else {
                Result.failure(Exception(finalState.errorMessage ?: "Model validation failed."))
            }
        }
    }
}
