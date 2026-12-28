package com.example.teramera.ui.auth

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.teramera.BuildConfig
import com.example.teramera.core.auth.SignedOutReason
import com.example.teramera.core.network.userMessage
import com.example.teramera.ui.components.Baanto
import com.example.teramera.ui.components.BaantoState
import com.example.teramera.ui.theme.TerameraTheme
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.launch

/** Error text sits on the ink login canvas, so it stays light in both themes. */
private val LoginError = Color(0xFFFFB4A8)

/**
 * Two independent ways in:
 *  - Continue with Google via Credential Manager (existing native path), with
 *    its ID token forwarded to better-auth on the Worker;
 *  - email + password, which works on any device with or without Play Services.
 */
@Composable
fun LoginScreen(
    onLoggedIn: () -> Unit,
    signedOutReason: SignedOutReason? = null,
    viewModel: LoginViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()

    val cream = MaterialTheme.colorScheme.inverseOnSurface
    val secondary = MaterialTheme.colorScheme.secondary
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current

    var createAccount by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }

    val addGoogleAccount: () -> Unit = {
        val addAccount = Intent(Settings.ACTION_ADD_ACCOUNT).apply {
            putExtra(Settings.EXTRA_ACCOUNT_TYPES, arrayOf("com.google"))
        }
        runCatching { context.startActivity(addAccount) }
            .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_SETTINGS)) } }
        Unit
    }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = cream,
        unfocusedTextColor = cream,
        disabledTextColor = cream.copy(alpha = 0.5f),
        cursorColor = secondary,
        focusedBorderColor = secondary,
        unfocusedBorderColor = cream.copy(alpha = 0.35f),
        disabledBorderColor = cream.copy(alpha = 0.15f),
        focusedLabelColor = secondary,
        unfocusedLabelColor = cream.copy(alpha = 0.72f),
        disabledLabelColor = cream.copy(alpha = 0.4f),
        focusedSupportingTextColor = cream.copy(alpha = 0.7f),
        unfocusedSupportingTextColor = cream.copy(alpha = 0.6f),
        errorBorderColor = LoginError,
        errorLabelColor = LoginError,
        errorSupportingTextColor = LoginError,
    )

    val submitPassword: () -> Unit = {
        focusManager.clearFocus()
        if (createAccount) {
            viewModel.signUp(name, email, password, onLoggedIn)
        } else {
            viewModel.signIn(email, password, onLoggedIn)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.inverseSurface)
            .systemBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .imePadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Baanto(
                state = BaantoState.Idle,
                size = 96.dp,
                animate = true,
            )
            Row(modifier = Modifier.padding(top = 8.dp)) {
                Text("tere", style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.primary)
                Text("mera", style = MaterialTheme.typography.displayLarge, color = MaterialTheme.colorScheme.secondary)
            }
            Text(
                "Money between friends, split fairly and settled simply.",
                style = MaterialTheme.typography.bodyLarge,
                color = cream.copy(alpha = 0.8f),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .padding(top = 8.dp, bottom = 22.dp)
                    .fillMaxWidth(),
            )

            if (signedOutReason == SignedOutReason.Expired) {
                ErrorBanner(
                    message = "Your session expired. Sign in again to continue.",
                    offerAddAccount = false,
                    onAddAccount = addGoogleAccount,
                )
            }

            Button(
                onClick = {
                    if (BuildConfig.GOOGLE_WEB_CLIENT_ID.isBlank()) {
                        viewModel.googleError(
                            "Google sign-in isn't configured. Use email and password below.",
                        )
                        return@Button
                    }
                    scope.launch {
                        try {
                            val manager = CredentialManager.create(context)
                            val option = GetGoogleIdOption.Builder()
                                .setServerClientId(BuildConfig.GOOGLE_WEB_CLIENT_ID)
                                .setFilterByAuthorizedAccounts(false)
                                .build()
                            val result = manager.getCredential(
                                context,
                                GetCredentialRequest.Builder().addCredentialOption(option).build(),
                            )
                            // CredentialManager usually wraps the token in a CustomCredential —
                            // unwrap via createFrom() instead of a direct cast.
                            val credential = result.credential
                            val google = when {
                                credential is GoogleIdTokenCredential -> credential
                                credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL ->
                                    GoogleIdTokenCredential.createFrom(credential.data)
                                else -> throw IllegalStateException("Unexpected credential type: ${credential.type}")
                            }
                            viewModel.googleLogin(
                                idToken = google.idToken,
                                avatarUrl = google.profilePictureUri?.toString(),
                                onLoggedIn = onLoggedIn,
                            )
                        } catch (_: GetCredentialCancellationException) {
                            // account picker dismissed — nothing to do
                        } catch (e: GetCredentialException) {
                            when {
                                e.type.endsWith("NO_CREDENTIAL") -> viewModel.googleError(
                                    "No Google account on this device. Use email and password below, or add a Google account.",
                                    offerAddAccount = true,
                                )
                                e.type.contains("NO_PROVIDER") || e.type.contains("PROVIDER_CONFIGURATION") ->
                                    viewModel.googleError(
                                        "Google Play services is missing or out of date. Use email and password below, or update it and try again.",
                                        offerAddAccount = true,
                                    )
                                else -> viewModel.googleError(
                                    "Google sign-in failed. Use email and password below, or try again.",
                                )
                            }
                        } catch (e: Exception) {
                            viewModel.googleError(
                                "Google sign-in failed: ${e.userMessage("try again, or use email and password below.")}",
                            )
                        }
                    }
                },
                enabled = !state.busy,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
            ) {
                Text(
                    if (state.googleLoading) "Signing in…" else "Continue with Google",
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            ErrorBanner(
                message = state.googleError,
                offerAddAccount = state.offerAddAccount,
                onAddAccount = addGoogleAccount,
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                HorizontalDivider(
                    modifier = Modifier.weight(1f),
                    color = cream.copy(alpha = 0.2f),
                )
                Text(
                    "or use email",
                    style = MaterialTheme.typography.labelMedium,
                    color = cream.copy(alpha = 0.65f),
                    modifier = Modifier.padding(horizontal = 12.dp),
                )
                HorizontalDivider(
                    modifier = Modifier.weight(1f),
                    color = cream.copy(alpha = 0.2f),
                )
            }

            if (createAccount) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Name") },
                    singleLine = true,
                    enabled = !state.busy,
                    isError = state.nameError != null,
                    supportingText = state.nameError?.let { error -> { Text(error) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    colors = fieldColors,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
            }

            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text("Email") },
                singleLine = true,
                enabled = !state.busy,
                isError = state.emailError != null,
                supportingText = state.emailError?.let { error -> { Text(error) } },
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Email,
                    imeAction = ImeAction.Next,
                ),
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Password") },
                singleLine = true,
                enabled = !state.busy,
                isError = state.passwordFieldError != null,
                supportingText = {
                    Text(state.passwordFieldError ?: "At least 8 characters")
                },
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(onDone = { submitPassword() }),
                colors = fieldColors,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            ErrorBanner(
                message = state.passwordError,
                offerAddAccount = false,
                onAddAccount = addGoogleAccount,
            )

            Spacer(Modifier.height(14.dp))
            Button(
                onClick = submitPassword,
                enabled = !state.busy,
                shape = CircleShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp),
            ) {
                Text(
                    when {
                        createAccount && state.passwordLoading -> "Creating account…"
                        state.passwordLoading -> "Signing in…"
                        createAccount -> "Create account"
                        else -> "Sign in"
                    },
                    style = MaterialTheme.typography.labelLarge,
                )
            }

            TextButton(
                onClick = {
                    createAccount = !createAccount
                    viewModel.clearPasswordFeedback()
                },
                enabled = !state.busy,
            ) {
                Text(
                    if (createAccount) "Already have an account? Sign in" else "Create account",
                    style = MaterialTheme.typography.labelLarge,
                    color = cream,
                )
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String?,
    offerAddAccount: Boolean,
    onAddAccount: () -> Unit,
) {
    message?.let {
        Surface(
            shape = MaterialTheme.shapes.medium,
            color = MaterialTheme.colorScheme.errorContainer,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 12.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
                if (offerAddAccount) {
                    TextButton(onClick = onAddAccount, contentPadding = PaddingValues(0.dp)) {
                        Text("Add Google account", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 840)
@Composable
private fun LoginScreenPreview() {
    TerameraTheme {
        LoginScreen(onLoggedIn = {})
    }
}
