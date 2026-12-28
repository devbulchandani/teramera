package com.example.teramera.core.network

import kotlinx.coroutines.runBlocking
import okhttp3.Authenticator
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Singleton

/**
 * better-auth owns the single bearer session token. There is no refresh-token
 * rotation any more: a 401 from an app API means the session is no longer
 * valid, so persist SignedOut(Expired) and let the UI return to LoginScreen.
 *
 * Never handles `/api/auth` endpoints (wrong-password/invalid-token responses there
 * must not wipe an existing session) and never retries the request.
 */
@Singleton
class TokenAuthenticator @Inject constructor(
    private val tokenStore: TokenAccess,
) : Authenticator {

    override fun authenticate(route: Route?, response: Response): Request? {
        if (response.request.url.encodedPath.startsWith("/api/auth/")) return null
        if (responseCount(response) > 1) return null
        val header = response.request.header("Authorization") ?: return null
        if (!header.startsWith("Bearer ")) return null
        val requestToken = header.removePrefix("Bearer ")

        val current = runBlocking { tokenStore.current() } ?: return null
        // If another request already replaced the session, leave the new one alone.
        if (requestToken != current.accessToken) return null
        runBlocking { tokenStore.reject() }
        return null
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }
}
