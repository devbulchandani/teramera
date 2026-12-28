package com.example.teramera.core.network

import com.example.teramera.core.auth.SessionState
import kotlinx.coroutines.flow.Flow

/**
 * Minimal session surface used by the OkHttp authenticator. Kept as an
 * interface so the 401 handling can be unit tested without Android.
 */
interface TokenAccess {
    /** The explicit session state machine, derived from persisted session facts. */
    val session: Flow<SessionState>

    suspend fun current(): AuthTokens?

    /** The user signed out explicitly. */
    suspend fun clear()

    /** The server rejected the bearer token: sign out as [SessionState.SignedOut] Expired. */
    suspend fun reject()
}
