package com.example.teramera.core.network

import com.example.teramera.core.auth.SessionState
import com.example.teramera.core.auth.SignedOutReason
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class TokenAuthenticatorTest {

    private class FakeTokenAccess(initial: AuthTokens?) : TokenAccess {
        @Volatile var tokens: AuthTokens? = initial
        val clears = AtomicInteger()
        val rejects = AtomicInteger()
        private val state = MutableStateFlow<SessionState>(
            initial?.let { SessionState.SignedIn(it.userId) }
                ?: SessionState.SignedOut(SignedOutReason.Never),
        )
        override val session: Flow<SessionState> = state
        val currentSession: SessionState get() = state.value

        override suspend fun current(): AuthTokens? = tokens

        override suspend fun clear() {
            tokens = null
            state.value = SessionState.SignedOut(SignedOutReason.Manual)
            clears.incrementAndGet()
        }

        override suspend fun reject() {
            tokens = null
            state.value = SessionState.SignedOut(SignedOutReason.Expired)
            rejects.incrementAndGet()
        }
    }

    /** Minimal in-process HTTP server so 401s reach OkHttp's authenticator. */
    private class TestServer(private val handler: (path: String, auth: String?) -> Pair<Int, String>) {
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val requests = AtomicInteger()
        val baseUrl = "http://127.0.0.1:${server.address.port}/"

        init {
            server.createContext("/") { exchange ->
                requests.incrementAndGet()
                val (code, body) = handler(
                    exchange.requestURI.path,
                    exchange.requestHeaders.getFirst("Authorization"),
                )
                val bytes = body.toByteArray()
                exchange.sendResponseHeaders(code, bytes.size.toLong())
                exchange.responseBody.use { it.write(bytes) }
            }
            server.executor = Executors.newCachedThreadPool()
            server.start()
        }

        fun stop() = server.stop(0)
    }

    @Test
    fun `401 clears the session once and never retries or refreshes`() {
        val store = FakeTokenAccess(AuthTokens("session-token", "user-a"))
        val server = TestServer { _, _ -> 401 to "{\"message\":\"unauthorized\"}" }
        try {
            val authenticator = TokenAuthenticator(store)
            val main = OkHttpClient.Builder().authenticator(authenticator).build()

            main.newCall(
                Request.Builder()
                    .url(server.baseUrl + "groups")
                    .header("Authorization", "Bearer session-token")
                    .build(),
            ).execute().use { assertEquals(401, it.code) }

            // No refresh request and no retry: exactly the one original request.
            assertEquals(1, server.requests.get())
            assertEquals(1, store.rejects.get())
            assertEquals(0, store.clears.get())
            assertEquals(SessionState.SignedOut(SignedOutReason.Expired), store.currentSession)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a second 401 after the session was cleared does not reject again`() {
        val store = FakeTokenAccess(AuthTokens("session-token", "user-a"))
        val server = TestServer { _, _ -> 401 to "{}" }
        try {
            val main = OkHttpClient.Builder().authenticator(TokenAuthenticator(store)).build()
            repeat(2) {
                main.newCall(
                    Request.Builder()
                        .url(server.baseUrl + "groups")
                        .header("Authorization", "Bearer session-token")
                        .build(),
                ).execute().close()
            }
            assertEquals(1, store.rejects.get())
            assertEquals(2, server.requests.get())
        } finally {
            server.stop()
        }
    }

    @Test
    fun `401 from an auth endpoint leaves the session alone`() {
        val store = FakeTokenAccess(AuthTokens("session-token", "user-a"))
        val server = TestServer { _, _ -> 401 to "{\"code\":\"INVALID_EMAIL_OR_PASSWORD\"}" }
        try {
            val main = OkHttpClient.Builder().authenticator(TokenAuthenticator(store)).build()
            main.newCall(
                Request.Builder()
                    .url(server.baseUrl + "api/auth/sign-in/email")
                    .header("Authorization", "Bearer session-token")
                    .build(),
            ).execute().close()

            assertEquals(0, store.rejects.get())
            assertEquals(SessionState.SignedIn("user-a"), store.currentSession)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `401 for a request without a bearer header leaves the session alone`() {
        val store = FakeTokenAccess(AuthTokens("session-token", "user-a"))
        val server = TestServer { _, _ -> 401 to "{}" }
        try {
            val main = OkHttpClient.Builder().authenticator(TokenAuthenticator(store)).build()
            main.newCall(Request.Builder().url(server.baseUrl + "groups").build())
                .execute().close()

            assertEquals(0, store.rejects.get())
            assertEquals(SessionState.SignedIn("user-a"), store.currentSession)
        } finally {
            server.stop()
        }
    }

    @Test
    fun `a stale request cannot clear a newer session`() {
        val store = FakeTokenAccess(AuthTokens("new-session-token", "user-a"))
        val server = TestServer { _, _ -> 401 to "{}" }
        try {
            val main = OkHttpClient.Builder().authenticator(TokenAuthenticator(store)).build()
            main.newCall(
                Request.Builder()
                    .url(server.baseUrl + "groups")
                    .header("Authorization", "Bearer old-session-token")
                    .build(),
            ).execute().close()

            assertEquals(0, store.rejects.get())
            assertEquals("new-session-token", store.tokens?.accessToken)
            assertEquals(SessionState.SignedIn("user-a"), store.currentSession)
        } finally {
            server.stop()
        }
    }
}
