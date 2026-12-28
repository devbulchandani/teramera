package com.example.teramera.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthErrorMapperTest {

    @Test
    fun `wrong password has a friendly non-enumerating message`() {
        val failure = AuthFailure(code = "INVALID_EMAIL_OR_PASSWORD", httpStatus = 401)
        assertEquals(
            "Incorrect email or password. Try again.",
            AuthErrorMapper.password(failure),
        )
    }

    @Test
    fun `duplicate email suggests signing in`() {
        val failure = AuthFailure(
            code = "USER_ALREADY_EXISTS_USE_ANOTHER_EMAIL",
            httpStatus = 422,
        )
        assertEquals(
            "An account with this email already exists. Sign in instead.",
            AuthErrorMapper.password(failure, creatingAccount = true),
        )
    }

    @Test
    fun `password policy errors are mapped`() {
        assertEquals(
            "Use a password between 8 and 128 characters.",
            AuthErrorMapper.password(AuthFailure(code = "PASSWORD_TOO_SHORT", httpStatus = 400)),
        )
        assertEquals(
            "Use a password between 8 and 128 characters.",
            AuthErrorMapper.password(AuthFailure(code = "PASSWORD_TOO_LONG", httpStatus = 400)),
        )
    }

    @Test
    fun `network failures are friendly for both methods`() {
        assertEquals(
            "Couldn't reach the server. Check your connection and try again.",
            AuthErrorMapper.password(AuthFailure(network = true)),
        )
        val google = AuthErrorMapper.google(AuthFailure(network = true))
        assertTrue(google.contains("email and password"))
        assertTrue(google.contains("connection"))
    }

    @Test
    fun `rate limit and server errors are mapped`() {
        assertEquals(
            "Too many attempts — wait a moment and try again.",
            AuthErrorMapper.password(AuthFailure(httpStatus = 429)),
        )
        assertEquals(
            "The server had a problem. Try again in a moment.",
            AuthErrorMapper.password(AuthFailure(httpStatus = 503)),
        )
        assertEquals(
            "Too many Google sign-in attempts — wait a moment, or use email and password below.",
            AuthErrorMapper.google(AuthFailure(httpStatus = 429)),
        )
        assertTrue(AuthErrorMapper.google(AuthFailure(httpStatus = 500)).contains("email and password"))
    }

    @Test
    fun `rejected Google token points to the working password form`() {
        val google = AuthErrorMapper.google(AuthFailure(code = "INVALID_TOKEN", httpStatus = 401))
        assertTrue(google.contains("Google sign-in was rejected"))
        assertTrue(google.contains("email and password"))
    }

    @Test
    fun `unknown failures fall back by account mode`() {
        val unknown = AuthFailure(serverMessage = null)
        assertEquals("Couldn't sign in. Try again.", AuthErrorMapper.password(unknown))
        assertEquals(
            "Couldn't create your account. Try again.",
            AuthErrorMapper.password(unknown, creatingAccount = true),
        )
        val google = AuthErrorMapper.google(unknown)
        assertTrue(google.contains("email and password"))
    }
}
