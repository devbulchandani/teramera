package com.example.teramera.core.auth

import com.example.teramera.core.network.AuthApi
import com.example.teramera.core.network.AuthTokens
import com.example.teramera.core.network.BetterAuthSessionDto
import com.example.teramera.core.network.GoogleIdTokenDto
import com.example.teramera.core.network.LedgerApi
import com.example.teramera.core.network.SignInEmailRequestDto
import com.example.teramera.core.network.SignUpEmailRequestDto
import com.example.teramera.core.network.SocialSignInRequestDto
import com.example.teramera.core.network.TokenStore
import com.example.teramera.core.network.userMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import org.json.JSONObject
import retrofit2.Response
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val authApi: AuthApi,
    private val ledgerApi: LedgerApi,
    private val tokenStore: TokenStore,
    private val spendStore: com.example.teramera.core.stats.SpendStore,
    private val dao: com.example.teramera.data.local.TerameraDao,
) {

    /** The explicit session state machine; screens render this, not booleans. */
    val session: Flow<SessionState> = tokenStore.session

    /**
     * Native Google ID token -> better-auth `/sign-in/social`.
     * better-auth returns a session token directly (no OAuth redirect) and
     * links to an existing account with the same verified email.
     */
    suspend fun googleLogin(idToken: String, avatarUrl: String? = null): Result<Unit> =
        authenticate(avatarUrl = avatarUrl) {
            authApi.signInWithGoogle(
                SocialSignInRequestDto(idToken = GoogleIdTokenDto(idToken)),
            )
        }

    suspend fun signIn(email: String, password: String): Result<Unit> =
        authenticate {
            authApi.signIn(SignInEmailRequestDto(email.trim(), password))
        }

    suspend fun signUp(name: String, email: String, password: String): Result<Unit> =
        authenticate {
            authApi.signUp(SignUpEmailRequestDto(name.trim(), email.trim(), password))
        }

    private suspend fun authenticate(
        avatarUrl: String? = null,
        request: suspend () -> Response<BetterAuthSessionDto>,
    ): Result<Unit> {
        return try {
            val response = request()
            if (!response.isSuccessful) return Result.failure(response.toAuthFailure())
            val body = response.body()
                ?: throw AuthFailure(serverMessage = "The server returned an empty response.")
            // Header is the signed bearer token set by better-auth's bearer plugin;
            // the JSON `token` is the raw session token and is confirmed to work too.
            val token = response.headers()["set-auth-token"]?.takeIf { it.isNotBlank() }
                ?: body.token?.takeIf { it.isNotBlank() }
                ?: throw AuthFailure(serverMessage = "The server did not return a session.")
            val userId = body.user.id.takeIf { it.isNotBlank() }
                ?: throw AuthFailure(serverMessage = "The server did not return a user.")

            // Signing in as someone else must not surface the previous account's
            // cached balances/groups/activity while the first sync is in flight.
            dao.clearAccountData()
            spendStore.clear()
            tokenStore.save(
                AuthTokens(accessToken = token, userId = userId),
                avatarUrl = body.user.image?.takeIf { it.isNotBlank() } ?: avatarUrl,
                clearAvatar = true,
            )
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e.toAuthFailure())
        }
    }

    private fun Throwable.toAuthFailure(): Throwable = when (this) {
        is AuthFailure -> this
        is IOException -> AuthFailure(network = true)
        else -> AuthFailure(serverMessage = message?.takeIf { it.isNotBlank() })
    }

    private fun Response<*>.toAuthFailure(): AuthFailure {
        val raw = runCatching { errorBody()?.string() }.getOrNull()
        var code: String? = null
        var message: String? = null
        if (!raw.isNullOrBlank()) {
            runCatching {
                JSONObject(raw).let { body ->
                    code = body.optString("code").takeIf { it.isNotBlank() }
                    message = body.optString("message").takeIf { it.isNotBlank() }
                }
            }
        }
        return AuthFailure(code = code, serverMessage = message, httpStatus = code())
    }

    suspend fun logout() {
        // Best effort: revoke the better-auth session server-side, then wipe local caches.
        tokenStore.current()?.let { tokens ->
            runCatching { authApi.signOut("Bearer ${tokens.accessToken}") }
        }
        tokenStore.clear()
        spendStore.clear()
        dao.clearAccountData()
    }

    /**
     * Deletes the account on the server, then wipes every local trace.
     *
     * The server anonymises the profile and deletes better-auth sessions,
     * linked accounts and the user row (see DELETE /me); clearing the token
     * store flips [session] to SignedOut. A failure leaves everything untouched.
     */
    suspend fun deleteAccount(): Result<Unit> = try {
        ledgerApi.deleteMe()
        tokenStore.clear()
        spendStore.clear()
        dao.clearAccountData()
        Result.success(Unit)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(Exception(e.userMessage("Couldn't delete your account. Try again.")))
    }
}
