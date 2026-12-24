package com.daygle.aicamera.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

class InterceptorsTest {

    private val request = Request.Builder().url("https://cam.example.com/api/cameras").build()

    /** Runs [request] through [interceptor], answering with [code]; returns what reached the "network". */
    private fun send(interceptor: Interceptor, code: () -> Int = { 200 }): Pair<Request, Int> {
        lateinit var sent: Request
        val client = OkHttpClient.Builder()
            .addInterceptor(interceptor)
            .addInterceptor { chain ->
                sent = chain.request()
                Response.Builder()
                    .request(sent).protocol(Protocol.HTTP_1_1)
                    .code(code()).message("").body("".toResponseBody())
                    .build()
            }
            .build()
        return client.newCall(request).execute().use { sent to it.code }
    }

    @Test
    fun secretsAreAttachedOnlyForTheConnectionsOwnServer() {
        val connection = Connection(
            cfAccessClientId = "id", cfAccessClientSecret = "secret\n",
            customHeaderName = "X-Key", customHeaderValue = "value",
        )
        val own = send(ServerHeadersInterceptor { connection }).first
        assertEquals("id", own.header("CF-Access-Client-Id"))
        assertEquals("secret", own.header("CF-Access-Client-Secret"))
        assertEquals("value", own.header("X-Key"))

        val other = send(ServerHeadersInterceptor { null }).first
        assertEquals(0, other.headers.size)
    }

    @Test
    fun connectionForMatchesTheServersHostOnly() {
        val session = SessionManager()
        val url = "https://cam.example.com/api/cameras".toHttpUrl()
        assertNull(session.connectionFor(url))

        val connection = Connection(baseUrl = "https://CAM.example.com", username = "sam")
        session.update(connection)
        assertEquals(connection, session.connectionFor(url))
        assertNull(session.connectionFor("https://ntfy.sh/topic/json".toHttpUrl()))
    }

    @Test
    fun headersOkHttpRejectsAreSkippedInsteadOfThrowing() {
        val badToken = Connection(cfAccessClientId = "id", cfAccessClientSecret = "sécret")
        assertNull(request.withCloudflareAccess(badToken).header("CF-Access-Client-Id"))

        val badName = Connection(customHeaderName = "X Key", customHeaderValue = "value")
        assertEquals(0, request.withCustomHeader(badName).headers.size)
    }

    private inner class Auth(var loginResult: LoginResult, var status: Int = 401) {
        val generation = AtomicLong()
        var logins = 0
        var now = 0L
        val interceptor = AuthInterceptor(
            sessionGeneration = generation,
            loginLock = Any(),
            isConfigured = { true },
            performLogin = {
                logins++
                if (loginResult is LoginResult.Success) {
                    generation.incrementAndGet()
                    status = 200
                }
                loginResult
            },
            isCloudflareAccessRejection = { false },
            nanoTime = { now },
        )

        fun send(): Int = send(interceptor) { status }.second
        fun advance(seconds: Long) { now += TimeUnit.SECONDS.toNanos(seconds) }
    }

    @Test
    fun anExpiredSessionIsRenewedAndTheRequestRetried() {
        val auth = Auth(LoginResult.Success)
        assertEquals(200, auth.send())
        assertEquals(1, auth.logins)
    }

    @Test
    fun rejectedCredentialsAreNotRetriedOnEveryRequest() {
        val auth = Auth(LoginResult.InvalidCredentials)
        repeat(20) { assertEquals(401, auth.send()) }
        assertEquals(1, auth.logins)

        auth.advance(seconds = 61)
        auth.send()
        assertEquals(2, auth.logins)
    }

    @Test
    fun aNewSessionEndsTheWait() {
        val auth = Auth(LoginResult.InvalidCredentials)
        auth.send()
        auth.generation.incrementAndGet() // the user changed the connection
        auth.loginResult = LoginResult.Success
        assertEquals(200, auth.send())
    }

    @Test
    fun aFailedLoginIsRetriedSoonButHonoursRetryAfter() {
        val offline = Auth(LoginResult.Error("offline"))
        offline.send()
        offline.advance(seconds = 6)
        offline.send()
        assertEquals(2, offline.logins)

        val limited = Auth(LoginResult.Error("slow down", retryAfterSeconds = 120))
        limited.send()
        limited.advance(seconds = 100)
        limited.send()
        assertEquals(1, limited.logins)
        limited.advance(seconds = 30)
        limited.send()
        assertEquals(2, limited.logins)
    }
}
