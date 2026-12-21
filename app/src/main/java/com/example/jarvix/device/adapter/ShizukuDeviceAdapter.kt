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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import rikka.shizuku.Shizuku
import java.io.StringReader

/**
 * Adapter providing elevated system execution via Shizuku binder IPC / ADB shell commands.
 * Degrades gracefully when Shizuku is not installed, not running, or permission is not granted.
 */
class ShizukuDeviceAdapter : DeviceController {

    fun isShizukuAvailable(): Boolean {
        return try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }
    }

    fun isShizukuInstalledAndRunning(): Boolean {
        return try {
            Shizuku.pingBinder()
        } catch (_: Throwable) {
            false
        }
    }

    fun requestShizukuPermission(requestCode: Int = 1001) {
        try {
            if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                Shizuku.requestPermission(requestCode)
            }
        } catch (_: Throwable) {}
    }

    private suspend fun execShell(command: String): ShellResult = withContext(Dispatchers.IO) {
        if (!isShizukuAvailable()) {
            return@withContext ShellResult(-1, "", "Shizuku unavailable or permission denied")
        }
        try {
            val method = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            method.isAccessible = true
            val process = method.invoke(null, arrayOf("sh", "-c", command), null, null) as Process
            val stdout = process.inputStream.bufferedReader().use { it.readText() }
            val stderr = process.errorStream.bufferedReader().use { it.readText() }
            val exitCode = process.waitFor()
            ShellResult(exitCode, stdout, stderr)
        } catch (e: Throwable) {
            ShellResult(-1, "", e.message ?: "Execution exception")
        }
    }

    private data class ShellResult(val exitCode: Int, val stdout: String, val stderr: String)

    override suspend fun getDeviceInfo(): DeviceInfo {
        if (!isShizukuAvailable()) {
            return DeviceInfo(
                manufacturer = Build.MANUFACTURER,
                model = Build.MODEL,
                osVersion = Build.VERSION.SDK_INT
            )
        }
        val result = execShell("getprop ro.product.model")
        val model = if (result.exitCode == 0 && result.stdout.isNotBlank()) result.stdout.trim() else Build.MODEL
        return DeviceInfo(
            manufacturer = Build.MANUFACTURER,
            model = model,
            osVersion = Build.VERSION.SDK_INT
        )
    }

    override suspend fun observeScreen(): ScreenObservation {
        if (!isShizukuAvailable()) {
            return ScreenObservation(emptyList(), 0, 0, 0f, 0)
        }
        val dumpResult = execShell("uiautomator dump /sdcard/window_dump.xml && cat /sdcard/window_dump.xml")
        if (dumpResult.exitCode == 0 && dumpResult.stdout.contains("xml")) {
            val elements = parseUiXml(dumpResult.stdout)
            return ScreenObservation(
                elements = elements,
                screenWidth = 1080,
                screenHeight = 2400,
                density = 2.0f,
                rotation = 0
            )
        }
        return ScreenObservation(emptyList(), 0, 0, 0f, 0)
    }

    private fun parseUiXml(xmlContent: String): List<UiElement> {
        val elements = mutableListOf<UiElement>()
        try {
            val parser = Xml.newPullParser()
            parser.setInput(StringReader(xmlContent))
            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "node") {
                    val text = parser.getAttributeValue(null, "text")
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
                            packageName = pkgName
                        )
                    )
                }
                eventType = parser.next()
            }
        } catch (_: Exception) {}
        return elements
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
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val result = execShell("monkey -p $packageName -c android.intent.category.LAUNCHER 1")
        if (result.exitCode == 0) {
            return ActionResult(status = ExecutionState.COMPLETED)
        }
        val amResult = execShell("cmd package resolve-activity --brief $packageName | tail -n 1")
        if (amResult.exitCode == 0 && amResult.stdout.contains("/")) {
            val component = amResult.stdout.trim()
            val startRes = execShell("am start -n $component")
            if (startRes.exitCode == 0) {
                return ActionResult(status = ExecutionState.COMPLETED)
            }
        }
        return ActionResult(
            status = ExecutionState.FAILED,
            errorCode = ErrorCode.EXECUTION_FAILED
        )
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val (x, y) = resolveTargetCoordinates(target) ?: return ActionResult(
            status = ExecutionState.FAILED,
            errorCode = ErrorCode.TARGET_NOT_FOUND
        )
        val result = execShell("input tap ${x.toInt()} ${y.toInt()}")
        return if (result.exitCode == 0) {
            ActionResult(status = ExecutionState.COMPLETED)
        } else {
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.EXECUTION_FAILED
            )
        }
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val (x, y) = resolveTargetCoordinates(target) ?: return ActionResult(
            status = ExecutionState.FAILED,
            errorCode = ErrorCode.TARGET_NOT_FOUND
        )
        val result = execShell("input swipe ${x.toInt()} ${y.toInt()} ${x.toInt()} ${y.toInt()} 1000")
        return if (result.exitCode == 0) {
            ActionResult(status = ExecutionState.COMPLETED)
        } else {
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.EXECUTION_FAILED
            )
        }
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val coords = resolveTargetCoordinates(target)
        if (coords != null) {
            execShell("input tap ${coords.first.toInt()} ${coords.second.toInt()}")
        }
        val escapedText = text.replace(" ", "%s").replace("&", "\\&").replace("\"", "\\\"").replace("'", "\\'")
        val result = execShell("input text \"$escapedText\"")
        return if (result.exitCode == 0) {
            ActionResult(status = ExecutionState.COMPLETED)
        } else {
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.EXECUTION_FAILED
            )
        }
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val result = execShell("input swipe ${startX.toInt()} ${startY.toInt()} ${endX.toInt()} ${endY.toInt()} $durationMs")
        return if (result.exitCode == 0) {
            ActionResult(status = ExecutionState.COMPLETED)
        } else {
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.EXECUTION_FAILED
            )
        }
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val (startX, startY, endX, endY) = if (forward) {
            listOf(500f, 1500f, 500f, 500f)
        } else {
            listOf(500f, 500f, 500f, 1500f)
        }
        return swipe(startX, startY, endX, endY, 300L)
    }

    override suspend fun pressBack(): ActionResult {
        if (!isShizukuAvailable()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.PERMISSION_NOT_GRANTED
            )
        }
        val result = execShell("input keyevent 4")
        return if (result.exitCode == 0) {
            ActionResult(status = ExecutionState.COMPLETED)
        } else {
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.EXECUTION_FAILED
            )
        }
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        return isShizukuAvailable()
    }

    private fun resolveTargetCoordinates(target: UiTarget): Pair<Float, Float>? {
        val bounds = target.bounds
        if (bounds != null && !bounds.isEmpty) {
            return Pair(bounds.exactCenterX(), bounds.exactCenterY())
        }
        return null
    }
}
