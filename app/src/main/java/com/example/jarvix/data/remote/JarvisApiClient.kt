package com.example.jarvix.data.remote

import android.os.Build
import com.example.jarvix.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID

/**
 * HTTP client for the owner-managed Jarvis Cloudflare Worker API Gateway
 * and Supabase Auth REST endpoints. Holds ZERO provider API keys.
 */
class JarvisApiClient(
    private val sessionStore: AuthSessionStore,
    private val apiBaseUrl: String = BuildConfig.JARVIS_API_BASE_URL,
    private val supabaseUrl: String = BuildConfig.SUPABASE_URL,
    private val supabasePublishableKey: String = BuildConfig.SUPABASE_PUBLISHABLE_KEY,
    private val timeoutMs: Int = 20_000
) {

    // --- Supabase Auth Flows (Email/Password + Google Credential Manager ID Token) ---

    suspend fun signInWithEmail(email: String, password: String): Result<AuthSession> =
        postSupabaseAuth(
            path = "/auth/v1/token?grant_type=password",
            body = JSONObject().put("email", email.trim()).put("password", password)
        )

    suspend fun signUpWithEmail(email: String, password: String): Result<AuthSession> =
        postSupabaseAuth(
            path = "/auth/v1/signup",
            body = JSONObject().put("email", email.trim()).put("password", password)
        )

    suspend fun signInWithGoogleIdToken(idToken: String): Result<AuthSession> =
        postSupabaseAuth(
            path = "/auth/v1/token?grant_type=id_token",
            body = JSONObject().put("provider", "google").put("id_token", idToken)
        )

    suspend fun sendPasswordReset(email: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (supabaseUrl.isBlank() || supabasePublishableKey.isBlank()) {
            return@withContext Result.failure(JarvisApiError.ServerError("CONFIG_MISSING", "Supabase config not set."))
        }
        var conn: HttpURLConnection? = null
        try {
            conn = openJsonConnection("${supabaseUrl.trimEnd('/')}/auth/v1/recover", "POST", supabasePublishableKey, null)
            writeJson(conn, JSONObject().put("email", email.trim()))
            if (conn.responseCode in 200..299) Result.success(Unit)
            else Result.failure(JarvisApiError.ServerError("AUTH_ERROR", "Password reset request failed (HTTP ${conn.responseCode})."))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(JarvisApiError.NetworkUnavailable(e.message ?: "Network error."))
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun refreshSessionIfNeeded(): AuthSession? {
        val current = sessionStore.getSession() ?: return null
        if (!current.isExpired()) return current
        if (current.refreshToken.isBlank() || supabaseUrl.isBlank()) return null

        val refreshed = postSupabaseAuth(
            path = "/auth/v1/token?grant_type=refresh_token",
            body = JSONObject().put("refresh_token", current.refreshToken)
        )
        return refreshed.getOrNull() ?: run {
            sessionStore.clearSession()
            null
        }
    }

    suspend fun signOut() {
        sessionStore.clearSession()
    }

    private suspend fun postSupabaseAuth(path: String, body: JSONObject): Result<AuthSession> =
        withContext(Dispatchers.IO) {
            if (supabaseUrl.isBlank() || supabasePublishableKey.isBlank()) {
                return@withContext Result.failure(JarvisApiError.ServerError("CONFIG_MISSING", "Supabase URL/Key not configured."))
            }
            var conn: HttpURLConnection? = null
            try {
                conn = openJsonConnection("${supabaseUrl.trimEnd('/')}$path", "POST", supabasePublishableKey, null)
                writeJson(conn, body)
                val code = conn.responseCode
                val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
                if (code !in 200..299) {
                    val msg = try {
                        JSONObject(text).optString("msg")
                            .ifBlank { JSONObject(text).optString("error_description") }
                            .ifBlank { "Authentication failed (HTTP $code)." }
                    } catch (_: Exception) {
                        "Authentication failed (HTTP $code)."
                    }
                    return@withContext Result.failure(JarvisApiError.Unauthorized(msg))
                }
                val json = JSONObject(text)
                val access = json.optString("access_token")
                val refresh = json.optString("refresh_token")
                val expiresIn = json.optLong("expires_in", 3600L)
                val userObj = json.optJSONObject("user")
                val uid = userObj?.optString("id").orEmpty()
                val email = userObj?.optString("email")?.takeIf { it.isNotBlank() }
                if (access.isBlank() || uid.isBlank()) {
                    return@withContext Result.failure(JarvisApiError.Unauthorized("Check your email to confirm your account, then sign in."))
                }
                val session = AuthSession(
                    accessToken = access,
                    refreshToken = refresh,
                    userId = uid,
                    email = email,
                    expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + expiresIn
                )
                sessionStore.saveSession(session)
                Result.success(session)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(JarvisApiError.NetworkUnavailable(e.message ?: "Network error."))
            } finally {
                conn?.disconnect()
            }
        }

    // --- Jarvis Cloudflare Worker Endpoints ---

    suspend fun fetchAccount(): Result<JarvisAccountInfo> = withContext(Dispatchers.IO) {
        val session = refreshSessionIfNeeded() ?: return@withContext Result.failure(JarvisApiError.Unauthorized())
        var conn: HttpURLConnection? = null
        try {
            conn = openJsonConnection("${apiBaseUrl.trimEnd('/')}/v1/me", "GET", null, session.accessToken)
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            if (code !in 200..299) return@withContext Result.failure(mapHttpError(code, text))
            val user = JSONObject(text).getJSONObject("user")
            val caps = user.optJSONObject("capabilities")
            Result.success(
                JarvisAccountInfo(
                    userId = user.optString("id"),
                    email = user.optString("email").takeIf { it.isNotBlank() && it != "null" },
                    plan = user.optString("plan", "free"),
                    edition = user.optString("edition", "standard"),
                    powerAgentEnabled = caps?.optBoolean("agent_step", false) == true
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(JarvisApiError.NetworkUnavailable(e.message ?: "Network error."))
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun fetchUsage(): Result<JarvisUsageInfo> = withContext(Dispatchers.IO) {
        val session = refreshSessionIfNeeded() ?: return@withContext Result.failure(JarvisApiError.Unauthorized())
        var conn: HttpURLConnection? = null
        try {
            conn = openJsonConnection("${apiBaseUrl.trimEnd('/')}/v1/usage", "GET", null, session.accessToken)
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            if (code !in 200..299) return@withContext Result.failure(mapHttpError(code, text))
            val json = JSONObject(text)
            Result.success(
                JarvisUsageInfo(
                    plan = json.optString("plan", "free"),
                    dailyRequestLimit = json.optInt("daily_request_limit", 100),
                    resetAtIso = json.optString("reset_at", "")
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(JarvisApiError.NetworkUnavailable(e.message ?: "Network error."))
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun registerDevice(): Result<Unit> = withContext(Dispatchers.IO) {
        val session = refreshSessionIfNeeded() ?: return@withContext Result.failure(JarvisApiError.Unauthorized())
        val deviceId = sessionStore.getOrCreateDeviceId()
        var conn: HttpURLConnection? = null
        try {
            conn = openJsonConnection("${apiBaseUrl.trimEnd('/')}/v1/devices/register", "POST", null, session.accessToken)
            writeJson(
                conn,
                JSONObject()
                    .put("device_id", deviceId)
                    .put("app_version", BuildConfig.VERSION_NAME)
                    .put("edition", if (BuildConfig.IS_POWER_EDITION) "power" else "standard")
                    .put("android_version", Build.VERSION.RELEASE ?: Build.VERSION.SDK_INT.toString())
            )
            if (conn.responseCode in 200..299) Result.success(Unit)
            else Result.failure(mapHttpError(conn.responseCode, readStream(conn.errorStream)))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(JarvisApiError.NetworkUnavailable(e.message ?: "Network error."))
        } finally {
            conn?.disconnect()
        }
    }

    suspend fun generateAi(
        prompt: String,
        feature: String = "chat",
        systemInstruction: String? = null,
        maxOutputTokens: Int = 512,
        temperature: Float = 0.2f,
        images: JSONArray = JSONArray(),
        requestId: String = UUID.randomUUID().toString()
    ): String = withContext(Dispatchers.IO) {
        val session = refreshSessionIfNeeded() ?: throw JarvisApiError.Unauthorized()
        var conn: HttpURLConnection? = null
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                try { conn?.disconnect() } catch (_: Exception) {}
            }
        }
        try {
            conn = openJsonConnection("${apiBaseUrl.trimEnd('/')}/v1/ai/generate", "POST", null, session.accessToken)
            conn.setRequestProperty("X-Request-Id", requestId)
            val payload = JSONObject()
                .put("request_id", requestId)
                .put("feature", feature)
                .put(
                    "input",
                    JSONObject()
                        .put("text", prompt)
                        .put("temperature", temperature.toDouble())
                        .put("images", images)
                        .apply {
                            if (!systemInstruction.isNullOrBlank()) put("system_instruction", systemInstruction)
                        }
                )
                .put("limits", JSONObject().put("max_output_tokens", maxOutputTokens))
            writeJson(conn, payload)
            val code = conn.responseCode
            val text = readStream(if (code in 200..299) conn.inputStream else conn.errorStream)
            if (code !in 200..299) throw mapHttpError(code, text)
            JSONObject(text).optString("text", "")
        } finally {
            cancelHandle.dispose()
            conn?.disconnect()
        }
    }

    private fun openJsonConnection(
        targetUrl: String,
        method: String,
        apiKeyHeader: String?,
        bearerToken: String?
    ): HttpURLConnection {
        return (URL(targetUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            instanceFollowRedirects = false
            setRequestProperty("Accept", "application/json")
            if (method == "POST") {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
            if (!apiKeyHeader.isNullOrBlank()) setRequestProperty("apikey", apiKeyHeader)
            if (!bearerToken.isNullOrBlank()) setRequestProperty("Authorization", "Bearer $bearerToken")
        }
    }

    private fun writeJson(conn: HttpURLConnection, body: JSONObject) {
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use {
            it.write(body.toString())
            it.flush()
        }
    }

    private fun readStream(stream: java.io.InputStream?): String {
        if (stream == null) return ""
        return BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
    }

    private fun mapHttpError(statusCode: Int, rawBody: String): JarvisApiError {
        val parsedCode = try { JSONObject(rawBody).optString("error_code") } catch (_: Exception) { "" }
        val parsedMsg = try { JSONObject(rawBody).optString("message") } catch (_: Exception) { "" }
        return when {
            statusCode == 401 -> JarvisApiError.Unauthorized(parsedMsg.ifBlank { "Session expired. Please sign in again." })
            parsedCode == "AI_DISABLED" || statusCode == 503 -> JarvisApiError.AiDisabled(parsedMsg.ifBlank { "Jarvis AI is temporarily paused." })
            parsedCode == "GLOBAL_BUDGET_EXHAUSTED" -> JarvisApiError.GlobalBudgetExhausted(parsedMsg.ifBlank { "Service quota temporarily exhausted." })
            parsedCode == "QUOTA_EXCEEDED" || statusCode == 429 -> JarvisApiError.QuotaExceeded(parsedMsg.ifBlank { "Daily usage limit reached." })
            else -> JarvisApiError.ServerError(parsedCode.ifBlank { "HTTP_$statusCode" }, parsedMsg.ifBlank { "Service error (HTTP $statusCode)." })
        }
    }
}
