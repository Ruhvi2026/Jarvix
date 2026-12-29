package com.example.jarvix.device.adapter

import android.graphics.Rect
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
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * MobileRunBridgeAdapter connects to external host/companion agent bridge endpoints
 * using standard HTTP/WebSocket requests (MIT-safe clean client boundary avoiding AGPL dependencies).
 * Provides graceful fallbacks when endpoint is not configured or network requests fail.
 */
class MobileRunBridgeAdapter(
    var endpointUrl: String = "",
    var apiKey: String = ""
) : DeviceController {

    fun isConfigured(): Boolean = endpointUrl.isNotBlank()

    override fun isAdapterAvailable(): Boolean = isConfigured()

    suspend fun checkHealth(): Boolean = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext false
        try {
            val response = sendHttpRequest("/health", null)
            response.optBoolean("healthy", false)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
    }

    private fun isAllowedEndpoint(rawUrl: String): Boolean {
        return try {
            val parsed = URL(rawUrl)
            val host = parsed.host.lowercase()
            val scheme = parsed.protocol.lowercase()
            val isLoopback = host == "localhost" || host == "127.0.0.1" || host == "10.0.2.2"
            scheme == "https" || (scheme == "http" && isLoopback)
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun sendHttpRequest(path: String, jsonBody: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            throw IOException("MobileRun bridge endpoint URL is not configured")
        }
        val cleanBase = endpointUrl.trimEnd('/')
        if (!isAllowedEndpoint(cleanBase)) {
            throw IOException("MobileRun endpoint must use HTTPS (or HTTP loopback for local testing)")
        }
        val url = URL("$cleanBase$path")
        val connection = (url.openConnection() as? HttpURLConnection)
            ?: throw IOException("Unsupported endpoint protocol")
        try {
            connection.connectTimeout = 5000
            connection.readTimeout = 5000
            connection.instanceFollowRedirects = false

            if (apiKey.isNotBlank()) {
                connection.setRequestProperty("Authorization", "Bearer $apiKey")
            }
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Accept", "application/json")

            if (jsonBody != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.outputStream.use { os ->
                    os.write(jsonBody.toString().toByteArray(Charsets.UTF_8))
                }
            } else {
                connection.requestMethod = "GET"
            }

            val responseCode = connection.responseCode
            if (responseCode in 200..299) {
                val responseStr = connection.inputStream.bufferedReader().use { it.readText() }
                if (responseStr.isNotBlank()) JSONObject(responseStr) else JSONObject()
            } else {
                val errorStr = connection.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
                throw IOException("HTTP $responseCode: $errorStr")
            }
        } finally {
            connection.disconnect()
        }
    }

    override suspend fun getDeviceInfo(): DeviceInfo {
        if (!isConfigured()) {
            return DeviceInfo(
                manufacturer = "Remote",
                model = "MobileRun Endpoint (Not Configured)",
                osVersion = 34
            )
        }
        return try {
            val res = sendHttpRequest("/device/info", null)
            DeviceInfo(
                manufacturer = res.optString("manufacturer", "Remote"),
                model = res.optString("model", "MobileRun Endpoint"),
                osVersion = res.optInt("osVersion", 34)
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            DeviceInfo(
                manufacturer = "Remote",
                model = "MobileRun Endpoint (Unavailable)",
                osVersion = 34
            )
        }
    }

    override suspend fun observeScreen(): ScreenObservation {
        if (!isConfigured()) {
            return ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
        }
        return try {
            val res = sendHttpRequest("/screen/observe", null)
            val width = res.optInt("screenWidth", 1080)
            val height = res.optInt("screenHeight", 2400)
            val density = res.optDouble("density", 2.0).toFloat()
            val rotation = res.optInt("rotation", 0)
            val pkg = if (res.has("packageName") && !res.isNull("packageName")) res.optString("packageName") else null
            val act = if (res.has("activityName") && !res.isNull("activityName")) res.optString("activityName") else null

            val rawElementsArray = res.optJSONArray("elements") ?: res.optJSONArray("nodes")
            val elements = parseUiElements(rawElementsArray)

            val errorCodeStr = res.optString("errorCode", "")
            val errorCode = if (errorCodeStr.isNotBlank()) {
                try { ErrorCode.valueOf(errorCodeStr) } catch (_: Exception) { ErrorCode.NONE }
            } else if (elements.isEmpty() && !res.has("elements") && !res.has("nodes")) {
                ErrorCode.OBSERVATION_UNAVAILABLE
            } else {
                ErrorCode.NONE
            }

            ScreenObservation(
                elements = elements,
                screenWidth = width,
                screenHeight = height,
                density = density,
                rotation = rotation,
                packageName = pkg,
                activityName = act,
                errorCode = errorCode
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ScreenObservation(emptyList(), 0, 0, 0f, 0, errorCode = ErrorCode.OBSERVATION_UNAVAILABLE)
        }
    }

    private fun parseUiElements(jsonArray: JSONArray?): List<UiElement> {
        if (jsonArray == null) return emptyList()
        val list = mutableListOf<UiElement>()
        for (i in 0 until jsonArray.length()) {
            val obj = jsonArray.optJSONObject(i) ?: continue
            val text = optNullableString(obj, "text")
            val contentDescription = optNullableString(obj, "contentDescription")
            val viewIdResourceName = optNullableString(obj, "viewIdResourceName")
            val className = optNullableString(obj, "className")
            val isClickable = obj.optBoolean("isClickable", false)
            val isEditable = obj.optBoolean("isEditable", false)
            val isScrollable = obj.optBoolean("isScrollable", false)
            val isVisible = obj.optBoolean("isVisible", true)
            val isEnabled = obj.optBoolean("isEnabled", true)
            val isCheckable = obj.optBoolean("isCheckable", false)
            val isChecked = obj.optBoolean("isChecked", false)
            val isFocused = obj.optBoolean("isFocused", false)
            val packageName = optNullableString(obj, "packageName")
            val role = optNullableString(obj, "role")

            val bounds = parseBounds(obj.opt("bounds"))

            list.add(
                UiElement(
                    text = text,
                    contentDescription = contentDescription,
                    viewIdResourceName = viewIdResourceName,
                    className = className,
                    bounds = bounds,
                    isClickable = isClickable,
                    isEditable = isEditable,
                    isScrollable = isScrollable,
                    isVisible = isVisible,
                    isEnabled = isEnabled,
                    isCheckable = isCheckable,
                    isChecked = isChecked,
                    isFocused = isFocused,
                    packageName = packageName,
                    role = role
                )
            )
        }
        return list
    }

    private fun optNullableString(obj: JSONObject, key: String): String? {
        if (!obj.has(key) || obj.isNull(key)) return null
        val str = obj.optString(key)
        return str.ifEmpty { null }
    }

    private fun parseBounds(boundsObj: Any?): Rect {
        if (boundsObj == null) return Rect(0, 0, 0, 0)
        return when (boundsObj) {
            is JSONObject -> {
                val left = boundsObj.optInt("left", boundsObj.optInt("x", 0))
                val top = boundsObj.optInt("top", boundsObj.optInt("y", 0))
                val right = boundsObj.optInt("right", left + boundsObj.optInt("width", 0))
                val bottom = boundsObj.optInt("bottom", top + boundsObj.optInt("height", 0))
                Rect(left, top, right, bottom)
            }
            is JSONArray -> {
                if (boundsObj.length() >= 4) {
                    Rect(
                        boundsObj.optInt(0, 0),
                        boundsObj.optInt(1, 0),
                        boundsObj.optInt(2, 0),
                        boundsObj.optInt(3, 0)
                    )
                } else Rect(0, 0, 0, 0)
            }
            is String -> {
                val regex = Regex("\\[(\\d+),(\\d+)\\]\\[(\\d+),(\\d+)\\]")
                val match = regex.find(boundsObj)
                if (match != null) {
                    val (left, top, right, bottom) = match.destructured
                    Rect(left.toInt(), top.toInt(), right.toInt(), bottom.toInt())
                } else {
                    val parts = boundsObj.split(",").mapNotNull { it.trim().toIntOrNull() }
                    if (parts.size >= 4) {
                        Rect(parts[0], parts[1], parts[2], parts[3])
                    } else Rect(0, 0, 0, 0)
                }
            }
            else -> Rect(0, 0, 0, 0)
        }
    }

    override suspend fun launchTarget(packageName: String): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "LAUNCH_TARGET")
            put("packageName", packageName)
        })
    }

    override suspend fun tap(target: UiTarget): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "TAP")
            put("target", targetToJson(target))
        })
    }

    override suspend fun longPress(target: UiTarget): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "LONG_PRESS")
            put("target", targetToJson(target))
        })
    }

    override suspend fun inputText(text: String, target: UiTarget): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "INPUT_TEXT")
            put("text", text)
            put("target", targetToJson(target))
        })
    }

    override suspend fun swipe(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long
    ): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "SWIPE")
            put("startX", startX)
            put("startY", startY)
            put("endX", endX)
            put("endY", endY)
            put("durationMs", durationMs)
        })
    }

    override suspend fun scroll(forward: Boolean): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "SCROLL")
            put("forward", forward)
        })
    }

    override suspend fun pressBack(): ActionResult {
        return sendAction(JSONObject().apply {
            put("actionType", "PRESS_BACK")
        })
    }

    override suspend fun waitForStableScreen(timeoutMillis: Long): Boolean {
        if (!isConfigured()) return false
        return try {
            val res = sendHttpRequest("/screen/wait_stable", JSONObject().apply { put("timeoutMillis", timeoutMillis) })
            res.optBoolean("stable", true)
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            false
        }
    }

    private suspend fun sendAction(payload: JSONObject): ActionResult {
        if (!isConfigured()) {
            return ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.CAPABILITY_UNAVAILABLE
            )
        }
        return try {
            val res = sendHttpRequest("/action", payload)
            val statusStr = res.optString("status", "COMPLETED")
            val status = try { ExecutionState.valueOf(statusStr) } catch (_: Exception) { ExecutionState.COMPLETED }
            val errorCodeStr = res.optString("errorCode", "")
            val errorCode = if (errorCodeStr.isNotBlank()) {
                try { ErrorCode.valueOf(errorCodeStr) } catch (_: Exception) { ErrorCode.EXECUTION_FAILED }
            } else ErrorCode.NONE
            ActionResult(
                status = status,
                errorCode = errorCode
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            ActionResult(
                status = ExecutionState.FAILED,
                errorCode = ErrorCode.CAPABILITY_UNAVAILABLE
            )
        }
    }

    private fun targetToJson(target: UiTarget): JSONObject {
        return JSONObject().apply {
            put("text", target.text)
            put("viewIdResourceName", target.viewIdResourceName)
            put("contentDescription", target.contentDescription)
            put("className", target.className)
            put("role", target.role)
            target.bounds?.let { b ->
                put("bounds", JSONObject().apply {
                    put("left", b.left)
                    put("top", b.top)
                    put("right", b.right)
                    put("bottom", b.bottom)
                })
            }
        }
    }
}
