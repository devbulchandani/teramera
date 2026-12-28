package com.example.teramera.core.network

import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.POST

data class BetterAuthUserDto(
    val id: String,
    val email: String? = null,
    val name: String? = null,
    val image: String? = null,
)

/** Response shape confirmed against better-auth 1.7.32 over local wrangler dev. */
data class BetterAuthSessionDto(
    val token: String? = null,
    val user: BetterAuthUserDto,
    val redirect: Boolean? = null,
)

data class SignUpEmailRequestDto(
    val name: String,
    val email: String,
    val password: String,
)

data class SignInEmailRequestDto(
    val email: String,
    val password: String,
)

data class GoogleIdTokenDto(val token: String)

data class SocialSignInRequestDto(
    val provider: String = "google",
    val idToken: GoogleIdTokenDto,
)

interface AuthApi {
    @POST("api/auth/sign-up/email")
    suspend fun signUp(@Body body: SignUpEmailRequestDto): Response<BetterAuthSessionDto>

    @POST("api/auth/sign-in/email")
    suspend fun signIn(@Body body: SignInEmailRequestDto): Response<BetterAuthSessionDto>

    /**
     * Native Google Sign-In: sending an ID token makes better-auth sign in
     * directly (redirect=false) instead of returning an OAuth redirect URL.
     */
    @POST("api/auth/sign-in/social")
    suspend fun signInWithGoogle(@Body body: SocialSignInRequestDto): Response<BetterAuthSessionDto>

    /**
     * The auth client has no bearer interceptor, so the caller's one session
     * token is attached explicitly. No request body is required.
     */
    @POST("api/auth/sign-out")
    suspend fun signOut(@Header("Authorization") authorization: String)
}
