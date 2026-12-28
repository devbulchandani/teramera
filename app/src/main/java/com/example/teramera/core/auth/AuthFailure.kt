package com.example.teramera.core.auth

/**
 * An auth failure with the server's machine-readable code preserved.
 * [network] distinguishes an unreachable server from a rejected credential.
 */
class AuthFailure(
    val code: String? = null,
    val serverMessage: String? = null,
    val httpStatus: Int? = null,
    val network: Boolean = false,
) : Exception(serverMessage ?: code ?: if (network) "Network error" else "Authentication failed")
