package com.example.jarvix.ui.auth

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import com.example.jarvix.BuildConfig
import com.example.jarvix.data.datastore.SystemMemoryDataStore
import com.example.jarvix.data.remote.JarvisApiClient
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.launch

/**
 * Unified Jarvis Account screen supporting:
 * - Email + Password Sign In / Sign Up / Password Reset
 * - Google Sign-In via Android Credential Manager
 * - Prominent Cloud Privacy Consent gate (enforced before cloud AI traffic)
 */
@Composable
fun AuthScreen(
    apiClient: JarvisApiClient,
    dataStore: SystemMemoryDataStore,
    onAuthenticated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var isSignUpMode by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var consentChecked by remember { mutableStateOf(false) }
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var isError by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = if (isSignUpMode) "Create your Jarvis account" else "Sign in to Jarvis",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "No API keys needed — Jarvis manages AI access and usage limits securely on the server.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(20.dp))

        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(10.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text("Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(modifier = Modifier.height(12.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceVariant,
            shape = MaterialTheme.shapes.small,
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = consentChecked,
                    onCheckedChange = { consentChecked = it }
                )
                Text(
                    text = "I understand my chat requests (and, only in Power mode when explicitly requested, non-sensitive screen context) are processed by Jarvis cloud AI. Banking, UPI, OTP, and password screens are blocked.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        Button(
            onClick = {
                if (!consentChecked) {
                    isError = true
                    statusMessage = "Please accept the privacy notice to continue."
                    return@Button
                }
                isBusy = true
                statusMessage = null
                scope.launch {
                    val result = if (isSignUpMode) {
                        apiClient.signUpWithEmail(email, password)
                    } else {
                        apiClient.signInWithEmail(email, password)
                    }
                    isBusy = false
                    result.fold(
                        onSuccess = {
                            dataStore.setCloudConsentGranted(true)
                            apiClient.registerDevice()
                            onAuthenticated()
                        },
                        onFailure = { err ->
                            isError = true
                            statusMessage = err.message ?: "Authentication failed."
                        }
                    )
                }
            },
            enabled = !isBusy && email.isNotBlank() && password.length >= 6,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(if (isBusy) "Please wait..." else if (isSignUpMode) "Sign Up" else "Sign In")
        }

        Spacer(modifier = Modifier.height(10.dp))

        OutlinedButton(
            onClick = {
                if (!consentChecked) {
                    isError = true
                    statusMessage = "Please accept the privacy notice to continue."
                    return@OutlinedButton
                }
                isBusy = true
                statusMessage = null
                scope.launch {
                    try {
                        val googleIdOption = GetGoogleIdOption.Builder()
                            .setFilterByAuthorizedAccounts(false)
                            .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                            .build()
                        val request = GetCredentialRequest.Builder()
                            .addCredentialOption(googleIdOption)
                            .build()
                        val credential = CredentialManager.create(context).getCredential(context, request).credential
                        val googleIdToken = GoogleIdTokenCredential.createFrom(credential.data).idToken
                        val res = apiClient.signInWithGoogleIdToken(googleIdToken)
                        isBusy = false
                        res.fold(
                            onSuccess = {
                                dataStore.setCloudConsentGranted(true)
                                apiClient.registerDevice()
                                onAuthenticated()
                            },
                            onFailure = { err ->
                                isError = true
                                statusMessage = err.message ?: "Google sign-in failed."
                            }
                        )
                    } catch (e: Exception) {
                        isBusy = false
                        isError = true
                        statusMessage = e.message ?: "Google sign-in cancelled or unavailable."
                    }
                }
            },
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Continue with Google")
        }

        Spacer(modifier = Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            TextButton(onClick = { isSignUpMode = !isSignUpMode }) {
                Text(if (isSignUpMode) "Have an account? Sign In" else "New to Jarvis? Sign Up")
            }
            TextButton(
                onClick = {
                    if (email.isBlank()) {
                        isError = true
                        statusMessage = "Enter your email first to reset password."
                    } else {
                        scope.launch {
                            val res = apiClient.sendPasswordReset(email)
                            isError = res.isFailure
                            statusMessage = if (res.isSuccess) "Password reset email sent." else res.exceptionOrNull()?.message
                        }
                    }
                }
            ) {
                Text("Forgot password?")
            }
        }

        statusMessage?.let { msg ->
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            )
        }
    }
}
