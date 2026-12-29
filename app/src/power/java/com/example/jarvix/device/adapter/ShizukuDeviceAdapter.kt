package com.example.jarvix.device.adapter

import android.graphics.Rect
import android.os.Build
import android.util.Xml
import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiElement
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.xmlpull.v1.XmlPullParser
import rikka.shizuku.Shizuku
import java.io.StringReader
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Adapter providing elevated system execution via Shizuku binder IPC.
 * Hardened against shell injection, stdout/stderr pipe deadlocks, stale temp XML dumps,
 * unredacted password nodes, and listener leaks.
 */
class ShizukuDeviceAdapter : DeviceController,
    Shizuku.OnRequestPermissionResultListener,
    Shizuku.OnBinderReceivedListener,
    Shizuku.OnBinderDeadListener {

    @Volatile
    private var isBinderAlive: Boolean = false

    @Volatile
    private var isPermissionGranted: Boolean = false

    private val permissionCallbacks = CopyOnWriteArrayList<(Int, Int) -> Unit>()
    private val binderStateCallbacks = CopyOnWriteArrayList<(Boolean) -> Unit>()

    init {
        registerLifecycleListeners()
    }

    fun registerLifecycleListeners() {
        try {
            Shizuku.addRequestPermissionResultListener(this)
            Shizuku.addBinderReceivedListener(this)
            Shizuku.addBinderDeadListener(this)
            updateLifecycleState()
        } catch (_: Throwable) {
            isBinderAlive = false
            isPermissionGranted = false
        }
    }

    fun unregisterLifecycleListeners() {
        try {
            Shizuku.removeRequestPermissionResultListener(this)
            Shizuku.removeBinderReceivedListener(this)
            Shizuku.removeBinderDeadListener(this)
        } catch (_: Throwable) {
        }
    }

    private fun updateLifecycleState() {
        try {
            isBinderAlive = Shizuku.pingBinder()
            isPermissionGranted = isBinderAlive &&
                Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            isBinderAlive = false
            isPermissionGranted = false
        }
    }

    override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
        isPermissionGranted = grantResult == android.content.pm.PackageManager.PERMISSION_GRANTED
        permissionCallbacks.forEach { callback ->
            try { callback(requestCode, grantResult) } catch (_: Throwable) {}
        }
    }

    override fun onBinderReceived() {
        isBinderAlive = true
        updateLifecycleState()
        binderStateCallbacks.forEach { callback ->
            try { callback(true) } catch (_: Throwable) {}
        }
    }

    override fun onBinderDead() {
        isBinderAlive = false
        isPermissionGranted = false
        binderStateCallbacks.forEach { callback ->
            try { callback(false) } catch (_: Throwable) {}
        }
    }

    fun addPermissionCallback(callback: (Int, Int) -> Unit) {
        permissionCallbacks.add(callback)
    }

    fun removePermissionCallback(callback: (Int, Int) -> Unit) {
        permissionCallbacks.remove(callback)
    }

    fun addBinderStateCallback(callback: (Boolean) -> Unit) {
        binderStateCallbacks.add(callback)
    }

    fun removeBinderStateCallback(callback: (Boolean) -> Unit) {
        binderStateCallbacks.remove(callback)
    }

    fun isShizukuAvailable(): Boolean {
        return try {
            Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    override fun isAdapterAvailable(): Boolean = isShizukuAvailable()

    fun isShizukuInstalledAndRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission(requestCode: Int = 1001) {
        try {
            if (Shizuku.pingBinder() &&
                Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Throwable) {
        }
    }

    /**
     * Executes a command array directly (no `sh -c` interpolation), reads stdout & stderr
     * concurrently to prevent pipe deadlocks, and enforces a timeout with forced process cleanup.
     */
    private suspend fun execArgs(
        args: Array<String>,
        timeoutMs: Long = SHELL_TIMEOUT_MS
    ): ShellResult = withContext(Dispatchers.IO) {
        if (!isShizukuAvailable()) {
            return@withContext ShellResult(-1, "", "Shizuku unavailable or permission denied")
        }
        var process: Process? = null
        try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            process = method.invoke(null, args, null, null) as Process

            val result = withTimeoutOrNull(timeoutMs) {
                coroutineScope {
                    val stdoutDeferred = async(Dispatchers.IO) {
                        process.inputStream.bufferedReader().use { it.readText() }
                    }
                    val stderrDeferred = async(Dispatchers.IO) {
                        process.errorStream.bufferedReader().use { it.readText() }
                    }
                    val exitCode = process.waitFor()
                    ShellResult(exitCode, stdoutDeferred.await(), stderrDeferred.await())
                }
            }
            result ?: ShellResult(-1, "", "Command timed out after ${timeoutMs}ms")
        } catch (e: Throwable) {
            if (e is CancellationException) throw e
            ShellResult(-1, "", e.message ?: "Execution exception")
        } finally {
            try {
                process?.destroy()
            } catch (_: Throwable) {
            }
        }
    }

    private data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String)

    private suspend fun fetchDisplayMetrics(): DisplayMetricsInfo {
        var width = 1080
        var height = 2400
        var density = 2.0f

        val sizeResult = execArgs(arrayOf("wm", "size"))
        if (sizeResult.exitCode == 0 && sizeResult.stdout.isNotBlank()) {
            val match = Regex("(\\d+)x(\\d+)").find(sizeResult.stdout)
            if (match != null) {
                val (w, h) = match.destructured
                width = w.toIntOrNull() ?: 1080
                height = h.toIntOrNull() ?: 2400
            }
        }

        val densityResult = execArgs(arrayOf("wm", "density"))
        if (densityResult.exitCode == 0 && densityResult.stdout.isNotBlank()) {
            val match = Regex("(\\d+)").find(densityResult.stdout)
            if (match != null) {
                val dpi = match.groupValues[1].toIntOrNull() ?: 320
                density = dpi / 160f
            }
        }

        return DisplayMetricsInfo(width, height, density)
    }

    private data class DisplayMetricsInfo(val width: Int, val height: Int, val density: Float)

    override suspend fun getDeviceInfo(): DeviceInfo {
        if (!isShizukuAvailable()) {
            return DeviceInfo(
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                osVersion = Build.VERSION.SDK_INT
            )
        }
        val result = execArgs(arrayOf("getprop", "ro.product.model"))
        val model = if (result.exitCode == 0 && result.stdout.isNotBlank()) result.stdout.trim() else Build.MODEL
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = model,
            osVersion = Build.VERSION.SDK_INT
        )
    }

    override suspend fun observeScreen(): ScreenObservation {
        if (!isShizukuAvailable()) {
            return ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
        }
        val dumpPath = "/data/local/tmp/jarvix_dump_${UUID.randomUUID()}.xml"
        val metrics = fetchDisplayMetrics()
        return try {
            val dumpRes = execArgs(arrayOf("uiautomator", "dump", dumpPath))
            if (dumpRes.exitCode != 0) {
                return ScreenObservation(emptyList(), metrics.width, metrics.height, metrics.density, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
            }
            val catRes = execArgs(arrayOf("cat", dumpPath))
            val cleanedXml = stripUiAutomatorPrefix(catRes.stdout)
            if (catRes.exitCode == 0 && cleanedXml != null) {
                val elements = parseUiXml(cleanedXml)
                val errorCode = if (elements.isEmpty()) ErrorCode.OBSERVATION_UNAVAILABLE else ErrorCode.NONE
                ScreenObservation(
                    elements = elements,
                    screenWidth = metrics.width,
                    screenHeight = metrics.height,
                    density = metrics.density,
                    rotation = 0,
                    errorCode = errorCode
                )
            } else {
                ScreenObservation(emptyList(), metrics.width, metrics.height, metrics.density, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
            }
        } finally {
            execArgs(arrayOf("rm", "-f", dumpPath), timeoutMs = 3000L)
        }
    }

    private fun parseUiXml(xmlContent: String): List<UiElement> {
        val elements = mutableListOf<UiElement>()
        try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xmlContent))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "node") {
                    val isPassword = parser.getAttributeValue(null, "password") == "true"
                    val rawText = parser.getAttributeValue(null, "text")
                    val text = if (isPassword && !rawText.isNullOrEmpty()) "[REDACTED]" else rawText
                    val contentDesc = parser.getAttributeValue(null, "content-desc")
                    val resId = parser.getAttributeValue(null, "resource-id")
                    val className = parser.getAttributeValue(null, "class")
                    val boundsStr = parser.getAttributeValue(null, "bounds")
                    val clickable = parser.getAttributeValue(null, "clickable") == "true"
                    val scrollable = parser.getAttributeValue(null, "scrollable") == "true"
                    val enabled = parser.getAttributeValue(null, "enabled") != "false"
                    val pkgName = parser.getAttributeValue(null, "package")
                    val rect = parseBounds(boundsStr)

                    elements.add(
                        UiElement(
                            text = if (!text.isNullOrEmpty()) text else null,
                            contentDescription = if (!contentDesc.isNullOrEmpty()) contentDesc else null,
                            viewIdResourceName = if (!resId.isNullOrEmpty()) resId else null,
                            className = if (!className.isNullOrEmpty()) className else null,
                            bounds = rect,
                            isClickable = clickable,
                            isEditable = className?.contains("EditText", ignoreCase = true) == true,
                            isScrollable = scrollable,
                            isEnabled = enabled,
                            packageName = pkgName,
                            role = getRoleFromClassName(className)
                        )
                    )
                }
                eventType = parser.next()
            }
        } catch (_: Exception) {
        }
        return elements
    }

    private fun getRoleFromClassName(className: String?): String? {
        if (className == null) return null
        return when {
            className.contains("Button", ignoreCase = true) -> "button"
            className.contains("EditText", ignoreCase = true) -> "input"
            className.contains("CheckBox", ignoreCase = true) -> "checkbox"
            className.contains("RadioButton", ignoreCase = true) -> "radiobutton"
            className.contains("ImageView", ignoreCase = true) || className.contains("Image", ignoreCase = true) -> "image"
            className.contains("TextView", ignoreCase = true) -> "text"
            else -> className.substringAfterLast('.')
        }
    }

    private fun parseBounds(boundsStr: String?): Rect {
        if (boundsStr.isNullOrEmpty()) return Rect(0, 0, 0, 0)
        val regex = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")
        val match = regex.find(boundsStr) ?: return Rect(0, 0, 0, 0)
        val (left, top, right, bottom) = match.destructured
        return Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val safePkg = validatePackageName(packageName)
            ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)

        val result = execArgs(arrayOf("monkey", "-p", safePkg, "-c", "android.intent.category.LAUNCHER", "1"))
        if (result.exitCode == 0 && !result.stdout.contains("Error", ignoreCase = true)) {
            return ActionResult(ExecutionState.COMPLETED)
        }
        val amResult = execArgs(arrayOf("cmd", "package", "resolve-activity", "--brief", safePkg))
        if (amResult.exitCode == 0 && amResult.stdout.contains("/")) {
            val rawComponent = amResult.stdout.lineSequence().lastOrNull { it.contains("/") }?.trim().orEmpty()
            val safeComponent = sanitizeComponentName(rawComponent)
            if (safeComponent != null) {
                val startRes = execArgs(arrayOf("am", "start", "-n", safeComponent))
                if (startRes.exitCode == 0 && !startRes.stdout.contains("Error:", ignoreCase = true)) {
                    return ActionResult(ExecutionState.COMPLETED)
                }
            }
        }
        return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val (x, y) = resolveTargetCoordinates(target)
            ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
        val result = execArgs(arrayOf("input", "tap", x.toInt().toString(), y.toInt().toString()))
        return if (result.exitCode == 0) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val (x, y) = resolveTargetCoordinates(target)
            ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
        val sx = x.toInt().toString()
        val sy = y.toInt().toString()
        val result = execArgs(arrayOf("input", "swipe", sx, sy, sx, sy, "1000"))
        return if (result.exitCode == 0) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return inputText(text, target, submit = false)
    }

    override suspend fun inputText(text: String, target: UiTarget, submit: Boolean): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val hasTarget = target.bounds != null || target.allCandidateLabels().isNotEmpty() || target.viewIdResourceName != null
        if (hasTarget) {
            val coords = resolveTargetCoordinates(target)
                ?: return ActionResult(ExecutionState.FAILED, ErrorCode.TARGET_NOT_FOUND)
            val tapRes = execArgs(arrayOf("input", "tap", coords.first.toInt().toString(), coords.second.toInt().toString()))
            if (tapRes.exitCode != 0) {
                return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
            }
        }
        val formattedText = formatForAdbInputText(text)
        val result = execArgs(arrayOf("input", "text", formattedText))
        if (result.exitCode != 0) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
        if (submit) {
            execArgs(arrayOf("input", "keyevent", "66")) // KEYCODE_ENTER
        }
        return ActionResult(ExecutionState.COMPLETED)
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val clampedDuration = durationMs.coerceIn(50L, 5000L).toString()
        val result = execArgs(
            arrayOf(
                "input", "swipe",
                startX.toInt().coerceAtLeast(0).toString(),
                startY.toInt().coerceAtLeast(0).toString(),
                endX.toInt().coerceAtLeast(0).toString(),
                endY.toInt().coerceAtLeast(0).toString(),
                clampedDuration
            )
        )
        return if (result.exitCode == 0) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val metrics = fetchDisplayMetrics()
        val startX = metrics.width / 2f
        val (startY, endY) = if (forward) {
            (metrics.height * 0.75f) to (metrics.height * 0.25f)
        } else {
            (metrics.height * 0.25f) to (metrics.height * 0.75f)
        }
        return swipe(startX, startY, startX, endY, 300L)
    }

    override suspend fun pressBack(): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(ExecutionState.FAILED, ErrorCode.PERMISSION_NOT_GRANTED)
        }
        val result = execArgs(arrayOf("input", "keyevent", "4"))
        return if (result.exitCode == 0) {
            ActionResult(ExecutionState.COMPLETED)
        } else {
            ActionResult(ExecutionState.FAILED, ErrorCode.EXECUTION_FAILED)
        }
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        if (!isShizukuAvailable()) return false
        val startTime = System.currentTimeMillis()
        var lastCount = -1
        while (System.currentTimeMillis() - startTime < timeoutMillis) {
            val obs = observeScreen()
            if (obs.elements.isNotEmpty() && obs.elements.size == lastCount) {
                return true
            }
            lastCount = obs.elements.size
            delay(300L)
        }
        return false
    }

    private suspend fun resolveTargetCoordinates(target: UiTarget): Pair<Float, Float>? {
        val bounds = target.bounds
        if (bounds != null && !bounds.isEmpty) {
            return Pair(bounds.exactCenterX(), bounds.exactCenterY())
        }
        val obs = observeScreen()
        val labels = target.allCandidateLabels()
        val matched = obs.elements.firstOrNull { elem ->
            elem.isEnabled && (
                (target.viewIdResourceName != null && elem.viewIdResourceName?.contains(target.viewIdResourceName, ignoreCase = true) == true) ||
                    labels.any { label ->
                        elem.text?.contains(label, ignoreCase = true) == true ||
                            elem.contentDescription?.contains(label, ignoreCase = true) == true
                    }
                )
        }
        return if (matched != null && !matched.bounds.isEmpty) {
            Pair(matched.bounds.exactCenterX(), matched.bounds.exactCenterY())
        } else {
            null
        }
    }

    companion object {
        private const val SHELL_TIMEOUT_MS = 10_000L
        private val VALID_PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z0-9_]+)+$")
        private val VALID_COMPONENT_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_.$]*/[a-zA-Z0-9_.$]+$")

        internal fun validatePackageName(pkg: String): String? {
            val trimmed = pkg.trim()
            return if (VALID_PACKAGE_REGEX.matches(trimmed)) trimmed else null
        }

        /**
         * Allows inner-class '$' activity names while rejecting shell metacharacters.
         */
        internal fun sanitizeComponentName(component: String): String? {
            val trimmed = component.trim()
            return if (VALID_COMPONENT_REGEX.matches(trimmed)) trimmed else null
        }

        /**
         * Formats text safely for `input text` invoked as a direct argv element (no `sh -c`):
         * strips control chars (`\n`, `\r`, `\0`) and encodes spaces as `%s`.
         */
        internal fun formatForAdbInputText(text: String): String {
            return text
                .replace("\r", "")
                .replace("\n", "")
                .replace("\u0000", "")
                .replace(" ", "%s")
        }

        /**
         * Strips any `uiautomator` status line prefix before `<?xml`.
         */
        internal fun stripUiAutomatorPrefix(rawOutput: String): String? {
            val idx = rawOutput.indexOf("<?xml")
            return if (idx >= 0) rawOutput.substring(idx).trim() else null
        }
    }
}
