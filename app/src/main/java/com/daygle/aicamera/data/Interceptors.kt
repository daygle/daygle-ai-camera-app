package com.daygle.aicamera.data

import android.util.Log
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "Interceptors"

/**
 * Token pasted from a terminal or password manager often carries a trailing
 * newline. OkHttp rejects CR/LF in header values with an IllegalArgumentException
 * thrown before the request is sent, which would break every request.
 */
internal fun String.asHeaderValue(): String = replace("\r", "").replace("\n", "").trim()

/**
 * This request with [headers] set, or unchanged when OkHttp rejects one of
 * them (e.g. a non-ASCII character in a pasted token). A mistyped setting must
 * not fail every request, and an IllegalArgumentException thrown inside an
 * asynchronous call would crash the app. The exception is not logged: its
 * message quotes the header's value, which is a secret.
 */
private fun Request.withHeadersIfValid(vararg headers: Pair<String, String>): Request = try {
    newBuilder().apply { headers.forEach { (name, value) -> header(name, value) } }.build()
} catch (_: IllegalArgumentException) {
    Log.w(TAG, "Ignoring invalid header: ${headers.joinToString { it.first }}")
    this
}

/** This request with [connection]'s Cloudflare Access service token, when one is configured. */
internal fun Request.withCloudflareAccess(connection: Connection): Request {
    val clientId = connection.cfAccessClientId.asHeaderValue()
    val clientSecret = connection.cfAccessClientSecret.asHeaderValue()
    if (clientId.isEmpty() || clientSecret.isEmpty()) return this
    return withHeadersIfValid("CF-Access-Client-Id" to clientId, "CF-Access-Client-Secret" to clientSecret)
}

/** This request with [connection]'s custom header, when one is configured. */
internal fun Request.withCustomHeader(connection: Connection): Request {
    val name = connection.customHeaderName.trim()
    val value = connection.customHeaderValue.asHeaderValue()
    if (name.isEmpty() || value.isEmpty()) return this
    return withHeadersIfValid(name to value)
}

/**
 * Attaches the configured Cloudflare Access token and custom header to every
 * request. [connectionFor] returns the connection only for a URL on its own
 * server, so a request still in flight while the user switches servers can't
 * carry the new server's secrets to the old one.
 */
internal class ServerHeadersInterceptor(
    private val connectionFor: (HttpUrl) -> Connection?,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val connection = connectionFor(request.url) ?: return chain.proceed(request)
        return chain.proceed(request.withCloudflareAccess(connection).withCustomHeader(connection))
    }
}

/**
 * Transparently re-authenticates 401 API responses if possible.
 *
 * After a failed sign-in further 401s are passed through for a while instead
 * of signing in again. The dashboard alone polls every camera up to twice a
 * second, so with an out-of-date password each poll would otherwise be another
 * login attempt, enough to trip the server's rate limit or lock the account.
 * A new session (the user signs in or changes the connection) ends the wait.
 */
internal class AuthInterceptor(
    private val sessionGeneration: AtomicLong,
    private val loginLock: Any,
    private val isConfigured: () -> Boolean,
    private val performLogin: () -> LoginResult,
    private val isCloudflareAccessRejection: (Response) -> Boolean,
    private val nanoTime: () -> Long = System::nanoTime,
) : Interceptor {

    /** When and for which session a sign-in last failed. Guarded by [loginLock]. */
    private var lastFailure: FailedLogin? = null

    private class FailedLogin(val generation: Long, val atNanos: Long, val waitSeconds: Long)

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        // Requests already re-sent after a re-login are never retried again;
        // without this a server that keeps returning 401 (stale credentials,
        // clock skew) would trap the app in an unbounded login/retry loop.
        val alreadyRetried = request.header(RETRY_HEADER) != null
        val generationAtRequest = sessionGeneration.get()
        val response = chain.proceed(request)

        if (isCloudflareAccessRejection(response)) {
            Log.w("AuthInterceptor", "Cloudflare Access intercepted ${request.url.encodedPath}")
            response.close()
            throw CloudflareAccessRequiredException()
        }

        val isApiCall = request.url.pathSegments.contains("api")
        if (!alreadyRetried && response.code == 401 && isApiCall && isConfigured()) {
            val result = synchronized(loginLock) {
                when {
                    sessionGeneration.get() != generationAtRequest -> LoginResult.Success
                    isWaitingAfterFailure() -> return response
                    else -> {
                        Log.w("AuthInterceptor", "401 on ${request.url.encodedPath}; attempting re-login")
                        performLogin().also(::recordFailure)
                    }
                }
            }
            if (result is LoginResult.Success) {
                response.close()
                Log.i("AuthInterceptor", "Re-login succeeded; retrying ${request.url.encodedPath}")
                return chain.proceed(request.newBuilder().header(RETRY_HEADER, "1").build())
            }
            Log.w("AuthInterceptor", "Re-login failed: $result")
        }
        return response
    }

    private fun isWaitingAfterFailure(): Boolean {
        val failure = lastFailure ?: return false
        return failure.generation == sessionGeneration.get() &&
            nanoTime() - failure.atNanos < TimeUnit.SECONDS.toNanos(failure.waitSeconds)
    }

    private fun recordFailure(result: LoginResult) {
        val waitSeconds = when (result) {
            LoginResult.Success -> null
            LoginResult.InvalidCredentials -> REJECTED_WAIT_SECONDS
            is LoginResult.Error -> result.retryAfterSeconds?.toLong()?.coerceIn(ERROR_WAIT_SECONDS, MAX_WAIT_SECONDS)
                ?: ERROR_WAIT_SECONDS
            LoginResult.NotConfigured -> null
        }
        lastFailure = waitSeconds?.let { FailedLogin(sessionGeneration.get(), nanoTime(), it) }
    }

    private companion object {
        /** Marks a request that has already been retried after a re-login. */
        const val RETRY_HEADER = "X-Daygle-Auth-Retry"

        /** Wrong credentials stay wrong until the user changes them. */
        const val REJECTED_WAIT_SECONDS = 60L

        /** The server couldn't be asked (offline, restarting): try again soon. */
        const val ERROR_WAIT_SECONDS = 5L

        /** Longest a server's `Retry-After` is honoured. */
        const val MAX_WAIT_SECONDS = 600L
    }
}
