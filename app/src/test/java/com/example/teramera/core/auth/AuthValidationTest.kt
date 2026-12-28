package com.example.teramera.core.auth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthValidationTest {

    @Test
    fun `valid sign-in credentials pass`() {
        val result = AuthValidation.validateSignIn("  dev@example.com ", "password123")
        assertTrue(result.isValid)
        assertNull(result.emailError)
        assertNull(result.passwordError)
    }

    @Test
    fun `sign-in rejects an empty or malformed email`() {
        assertEquals(
            "Enter your email address.",
            AuthValidation.validateSignIn("   ", "password123").emailError,
        )
        assertEquals(
            "Enter a valid email address.",
            AuthValidation.validateSignIn("not-an-email", "password123").emailError,
        )
    }

    @Test
    fun `sign-in rejects a short password`() {
        val result = AuthValidation.validateSignIn("dev@example.com", "1234567")
        assertFalse(result.isValid)
        assertEquals("Password must be at least 8 characters.", result.passwordError)
    }

    @Test
    fun `sign-up requires a non-blank name`() {
        val result = AuthValidation.validateSignUp("  ", "dev@example.com", "password123")
        assertFalse(result.isValid)
        assertEquals("Enter your name.", result.nameError)
        assertNull(result.emailError)
        assertNull(result.passwordError)
    }

    @Test
    fun `sign-up trims name and accepts eight-character password minimum`() {
        val result = AuthValidation.validateSignUp(" Dev ", "dev@example.com", "12345678")
        assertTrue(result.isValid)
        assertTrue(AuthValidation.validateSignUp("Dev", "dev@example.com", "1234567").passwordError != null)
    }

    @Test
    fun `password upper bound matches better-auth default`() {
        assertNull(AuthValidation.passwordError("a".repeat(128)))
        assertEquals(
            "Password must be 128 characters or fewer.",
            AuthValidation.passwordError("a".repeat(129)),
        )
    }

    @Test
    fun `name over 60 characters is rejected`() {
        assertEquals(
            "Name must be 60 characters or fewer.",
            AuthValidation.nameError("a".repeat(61)),
        )
    }
}
