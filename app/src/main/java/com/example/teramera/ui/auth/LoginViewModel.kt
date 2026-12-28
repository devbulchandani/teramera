package com.example.teramera.ui.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.teramera.core.auth.AuthErrorMapper
import com.example.teramera.core.auth.AuthRepository
import com.example.teramera.core.auth.AuthValidation
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class LoginUiState(
    val googleLoading: Boolean = false,
    val passwordLoading: Boolean = false,
    val googleError: String? = null,
    val passwordError: String? = null,
    val emailError: String? = null,
    val passwordFieldError: String? = null,
    val nameError: String? = null,
    val offerAddAccount: Boolean = false,
) {
    val busy: Boolean get() = googleLoading || passwordLoading
}

/**
 * Orchestrates both sign-in methods independently: a Google Credential Manager
 * or server failure leaves the email/password form usable, and vice versa.
 */
@HiltViewModel
class LoginViewModel @Inject constructor(
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUiState())
    val state: StateFlow<LoginUiState> = _state

    fun googleLogin(idToken: String, avatarUrl: String?, onLoggedIn: () -> Unit) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    googleLoading = true,
                    googleError = null,
                    offerAddAccount = false,
                )
            }
            authRepository.googleLogin(idToken, avatarUrl).fold(
                onSuccess = {
                    _state.value = LoginUiState()
                    onLoggedIn()
                },
                onFailure = { failure ->
                    _state.update {
                        it.copy(
                            googleLoading = false,
                            googleError = AuthErrorMapper.google(failure),
                        )
                    }
                },
            )
        }
    }

    fun googleError(message: String, offerAddAccount: Boolean = false) =
        _state.update {
            it.copy(
                googleLoading = false,
                googleError = message,
                offerAddAccount = offerAddAccount,
            )
        }

    fun signIn(email: String, password: String, onLoggedIn: () -> Unit) {
        val check = AuthValidation.validateSignIn(email, password)
        if (!check.isValid) {
            _state.update {
                it.copy(
                    emailError = check.emailError,
                    passwordFieldError = check.passwordError,
                    nameError = null,
                    passwordError = null,
                )
            }
            return
        }
        submitPassword(creatingAccount = false, email, password, onLoggedIn)
    }

    fun signUp(name: String, email: String, password: String, onLoggedIn: () -> Unit) {
        val check = AuthValidation.validateSignUp(name, email, password)
        if (!check.isValid) {
            _state.update {
                it.copy(
                    nameError = check.nameError,
                    emailError = check.emailError,
                    passwordFieldError = check.passwordError,
                    passwordError = null,
                )
            }
            return
        }
        submitPassword(creatingAccount = true, email, password, onLoggedIn, name)
    }

    private fun submitPassword(
        creatingAccount: Boolean,
        email: String,
        password: String,
        onLoggedIn: () -> Unit,
        name: String = "",
    ) {
        if (_state.value.busy) return
        viewModelScope.launch {
            _state.update {
                it.copy(
                    passwordLoading = true,
                    passwordError = null,
                    emailError = null,
                    passwordFieldError = null,
                    nameError = null,
                )
            }
            val result = if (creatingAccount) {
                authRepository.signUp(name, email, password)
            } else {
                authRepository.signIn(email, password)
            }
            result.fold(
                onSuccess = {
                    _state.value = LoginUiState()
                    onLoggedIn()
                },
                onFailure = { failure ->
                    _state.update {
                        it.copy(
                            passwordLoading = false,
                            passwordError = AuthErrorMapper.password(
                                failure,
                                creatingAccount = creatingAccount,
                            ),
                        )
                    }
                },
            )
        }
    }

    /** Called when toggling sign-in/sign-up so stale form messages disappear. */
    fun clearPasswordFeedback() = _state.update {
        it.copy(
            passwordError = null,
            emailError = null,
            passwordFieldError = null,
            nameError = null,
        )
    }
}
