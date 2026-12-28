package com.example.teramera.core.auth

/** Why the app is showing the sign-in screen. */
enum class SignedOutReason {
    /** First launch on this device. */
    Never,

    /** The user explicitly signed out. */
    Manual,

    /** The backend rejected the bearer session token; the user must sign in again. */
    Expired,
}

/**
 * Explicit session state machine.
 *
 * ```
 * Restoring ──> SignedIn ──> SignedOut(Expired)   bearer rejected with 401
 *     │            │
 *     └────────────┴───────> SignedOut(Manual)    explicit sign-out
 *                  └───────> SignedOut(Never)     no saved session
 * ```
 *
 * Persisted facts are the source of truth: [SessionFacts.toState] is the only
 * place they are combined. better-auth now owns the single bearer session
 * token; there is no client refresh-token rotation.
 */
sealed interface SessionState {
    /** DataStore has not emitted yet. */
    data object Restoring : SessionState

    data class SignedOut(val reason: SignedOutReason) : SessionState

    data class SignedIn(val userId: String) : SessionState
}

/** Everything the session state is derived from. */
data class SessionFacts(
    val restoring: Boolean,
    val hasTokens: Boolean,
    val userId: String,
    val signedOutReason: SignedOutReason?,
) {
    fun toState(): SessionState = when {
        restoring -> SessionState.Restoring
        hasTokens -> SessionState.SignedIn(userId)
        else -> SessionState.SignedOut(signedOutReason ?: SignedOutReason.Never)
    }
}
