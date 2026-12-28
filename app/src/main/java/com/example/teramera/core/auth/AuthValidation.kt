package com.example.teramera.core.auth

data class SignInValidation(
    val emailError: String? = null,
    val passwordError: String? = null,
) {
    val isValid: Boolean get() = emailError == null && passwordError == null
}

data class SignUpValidation(
    val nameError: String? = null,
    val emailError: String? = null,
    val passwordError: String? = null,
) {
    val isValid: Boolean get() = nameError == null && emailError == null && passwordError == null
}

/** Client-side checks mirror better-auth's email/password limits before a round trip. */
object AuthValidation {
    const val MIN_PASSWORD_LENGTH = 8
    const val MAX_PASSWORD_LENGTH = 128

    private val EMAIL_RE = Regex(
        "^[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+@[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?" +
            "(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]{0,61}[A-Za-z0-9])?)+$",
    )

    fun validateSignIn(email: String, password: String): SignInValidation = SignInValidation(
        emailError = emailError(email),
        passwordError = passwordError(password),
    )

    fun validateSignUp(name: String, email: String, password: String): SignUpValidation =
        SignUpValidation(
            nameError = nameError(name),
            emailError = emailError(email),
            passwordError = passwordError(password),
        )

    fun nameError(name: String): String? {
        val trimmed = name.trim()
        return when {
            trimmed.isEmpty() -> "Enter your name."
            trimmed.length > 60 -> "Name must be 60 characters or fewer."
            else -> null
        }
    }

    fun emailError(email: String): String? {
        val trimmed = email.trim()
        return when {
            trimmed.isEmpty() -> "Enter your email address."
            trimmed.length > 254 || !EMAIL_RE.matches(trimmed) -> "Enter a valid email address."
            else -> null
        }
    }

    fun passwordError(password: String): String? = when {
        password.isEmpty() -> "Enter your password."
        password.length < MIN_PASSWORD_LENGTH ->
            "Password must be at least $MIN_PASSWORD_LENGTH characters."
        password.length > MAX_PASSWORD_LENGTH ->
            "Password must be $MAX_PASSWORD_LENGTH characters or fewer."
        else -> null
    }
}
