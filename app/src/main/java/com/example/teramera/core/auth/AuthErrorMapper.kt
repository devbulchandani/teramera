package com.example.teramera.core.auth

/**
 * Maps better-auth error codes and transport failures to copy shown next to
 * the method the user tried. Google failures always point back to the
 * independent email/password form.
 */
object AuthErrorMapper {
    private const val NETWORK_PASSWORD =
        "Couldn't reach the server. Check your connection and try again."
    private const val NETWORK_GOOGLE =
        "Couldn't reach the server. Check your connection, or use email and password below."

    fun password(failure: Throwable, creatingAccount: Boolean = false): String {
        val auth = failure as? AuthFailure
        if (auth?.network == true) return NETWORK_PASSWORD
        val code = auth?.code?.lowercase()
        val fallback = if (creatingAccount) {
            "Couldn't create your account. Try again."
        } else {
            "Couldn't sign in. Try again."
        }
        return when (code) {
            "invalid_email_or_password" -> "Incorrect email or password. Try again."
            "user_already_exists",
            "user_already_exists_use_another_email",
            -> "An account with this email already exists. Sign in instead."
            "password_too_short",
            "password_too_long",
            "invalid_password",
            -> "Use a password between 8 and 128 characters."
            "invalid_email" -> "Enter a valid email address."
            "failed_to_create_user" -> "Couldn't create your account. Try again."
            "failed_to_create_session" -> "Couldn't start your session. Try again."
            else -> when (auth?.httpStatus) {
                429 -> "Too many attempts — wait a moment and try again."
                in 500..599 -> "The server had a problem. Try again in a moment."
                else -> auth?.serverMessage?.takeIf { it.isNotBlank() } ?: fallback
            }
        }
    }

    fun google(failure: Throwable): String {
        val auth = failure as? AuthFailure
        if (auth?.network == true) return NETWORK_GOOGLE
        val code = auth?.code?.lowercase()
        val rejected = code in setOf(
            "invalid_token",
            "failed_to_get_user_info",
            "oauth_link_error",
            "account_not_linked",
        )
        return when {
            rejected || auth?.httpStatus == 401 || auth?.httpStatus == 403 ->
                "Google sign-in was rejected. You can use email and password below or try Google again."
            auth?.httpStatus == 429 ->
                "Too many Google sign-in attempts — wait a moment, or use email and password below."
            auth?.httpStatus in 500..599 ->
                "Google sign-in is having server trouble. Use email and password below, or try again."
            else ->
                "Google sign-in failed. Use email and password below, or try Google again."
        }
    }
}
