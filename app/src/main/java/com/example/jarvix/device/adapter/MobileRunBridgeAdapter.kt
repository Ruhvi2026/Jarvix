package com.example.jarvix.device.adapter

import com.example.jarvix.domain.DeviceController
import com.example.jarvix.domain.model.ActionResult
import com.example.jarvix.domain.model.DeviceInfo
import com.example.jarvix.domain.model.ErrorCode
import com.example.jarvix.domain.model.ExecutionState
import com.example.jarvix.domain.model.ScreenObservation
import com.example.jarvix.domain.model.UiTarget
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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

    suspend fun checkHealth(): Boolean = withContext(Dispatchers.IO) {
        if (!isConfigured()) return@withContext false
        try {
            val response = sendHttpRequest("/health", null)
            response.optBoolean("healthy", true)
        } catch (_: Exception) {
            false
        }
    }

    private suspend fun sendHttpRequest(path: String, jsonBody: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        if (!isConfigured()) {
            throw IOException("MobileRun bridge endpoint URL is not configured")
        }
        val cleanBase = endpointUrl.trimEnd('/')
        val url = URL("$cleanBase$path")
        val connection = url.openConnection() as HttpURLConnection
        connection.connectTimeout = 5000
        connection.readTimeout = 5000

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
        } catch (_: Exception) {
            DeviceInfo(
                manufacturer = "Remote",
                model = "MobileRun Endpoint (Unavailable)",
                osVersion = 34
            )
        }
    }

    override suspend fun observeScreen(): ScreenObservation {
        if (!isConfigured()) {
            return ScreenObservation(emptyList(), 0, 0, 0f, 0)
        }
        return try {
            val res = sendHttpRequest("/screen/observe", null)
            val width = res.optInt("screenWidth", 1080)
            val height = res.optInt("screenHeight", 2400)
            val density = res.optDouble("density", 2.0).toFloat()
            val rotation = res.optInt("rotation", 0)
            val pkg = if (res.has("packageName")) res.optString("packageName") else null
            ScreenObservation(emptyList(), width, height, density, rotation, packageName = pkg)
        } catch (_: Exception) {
            ScreenObservation(emptyList(), 0, 0, 0f, 0)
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
        } catch (_: Exception) {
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
        } catch (_: Exception) {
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
        }
    }
}
