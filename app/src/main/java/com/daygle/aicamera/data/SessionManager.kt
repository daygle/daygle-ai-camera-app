package com.daygle.aicamera.data

import android.util.Log
import com.daygle.aicamera.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.JavaNetCookieJar
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import okio.BufferedSink
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.io.IOException
import java.net.CookieManager
import java.net.CookiePolicy
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * The origin a browser would send for this address: scheme, host and any
 * non-default port. Never the path, which a server behind a reverse-proxy
 * prefix (`https://host/daygle/`) has in its base URL.
 */
internal fun HttpUrl.origin(): String = newBuilder()
    .username("").password("")
    .encodedPath("/").query(null).fragment(null)
    .build().toString().trimEnd('/')

/**
 * This request, but not sent again by OkHttp when the connection drops: the
 * server may still be working on the first one, and would do it all over.
 */
internal fun Request.notRepeated(): Request {
    val original = body ?: return this
    val once = object : RequestBody() {
        override fun contentType() = original.contentType()
        override fun contentLength() = original.contentLength()
        override fun isOneShot() = true
        override fun writeTo(sink: BufferedSink) = original.writeTo(sink)
    }
    return newBuilder().method(method, once).build()
}

/**
 * Thrown when Cloudflare Access intercepts a request because the service token
 * is missing or invalid. Extends [IOException] so OkHttp/Retrofit surface it as
 * an ordinary network failure.
 */
class CloudflareAccessRequiredException : IOException("Cloudflare Access rejected the request")

/**
 * Owns the connection to a single Daygle AI Camera server: base URL,
 * credentials, the shared cookie jar, and the authenticated OkHttp/Retrofit
 * stack.
 */
class SessionManager {

    /**
     * The configured server and its credentials, published together so a
     * request can never pair one server's address with another server's login:
     * readers see either the whole previous or the whole new connection.
     */
    private data class SessionState(
        val baseUrl: HttpUrl? = null,
        val connection: Connection = Connection(),
    )

    @Volatile
    private var sessionState = SessionState()

    private val baseUrl: HttpUrl? get() = sessionState.baseUrl

    private val connection: Connection get() = sessionState.connection

    private val cookieManager = CookieManager(null, CookiePolicy.ACCEPT_ALL)
    private val cookieJar = JavaNetCookieJar(cookieManager)
    private val loginLock = Any()

    private val sessionGeneration = AtomicLong()

    /** Request/response logging is a debugging aid; skip the overhead in release builds. */
    private val logging = HttpLoggingInterceptor().apply {
        level = HttpLoggingInterceptor.Level.BASIC
        redactHeader("Cookie")
        redactHeader("Set-Cookie")
        redactHeader("CF-Access-Client-Id")
        redactHeader("CF-Access-Client-Secret")
    }

    private val serverHeadersInterceptor = ServerHeadersInterceptor(::connectionFor)

    /** Bare client used only for the login handshake. */
    private val authClient: OkHttpClient = baseClientBuilder().build()

    /**
     * The authenticated client, shared by Retrofit, Coil (snapshots) and
     * Media3 (recording playback).
     */
    val httpClient: OkHttpClient = baseClientBuilder()
        .addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            val minutes = SLOW_ANSWERS.entries.firstOrNull { path.endsWith(it.key) }?.value
            if (minutes == null) {
                chain.proceed(chain.request())
            } else {
                chain.withReadTimeout(minutes, TimeUnit.MINUTES).proceed(chain.request().notRepeated())
            }
        }
        .addInterceptor(
            AuthInterceptor(
                sessionGeneration = sessionGeneration,
                loginLock = loginLock,
                isConfigured = { connection.isConfigured },
                performLogin = ::performLogin,
                isCloudflareAccessRejection = ::isCloudflareAccessRejection
            )
        )
        .build()

    private fun baseClientBuilder(): OkHttpClient.Builder = OkHttpClient.Builder()
        .cookieJar(cookieJar)
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .addInterceptor(serverHeadersInterceptor)
        .apply {
            if (BuildConfig.DEBUG) addInterceptor(logging)
        }

    @Volatile
    var api: DaygleApi = buildApi(null)
        private set

    val currentBaseUrl: String? get() = baseUrl?.toString()?.trimEnd('/')

    /** The server's origin, for the `Origin` header its CSRF check needs on writes. */
    val currentOrigin: String? get() = baseUrl?.origin()

    /**
     * The configured connection if [url] is on its server's host, else null.
     * Also null for plain HTTP when the server is on HTTPS: its secrets must
     * not travel unencrypted. Reads one [SessionState], so the secrets
     * returned always belong to the host that was checked.
     */
    internal fun connectionFor(url: HttpUrl): Connection? {
        val state = sessionState
        val base = state.baseUrl ?: return null
        return state.connection.takeIf { base.host == url.host && (url.isHttps || !base.isHttps) }
    }

    fun update(connection: Connection) {
        val normalized = normalizeBaseUrl(connection.baseUrl)
        val previous = sessionState
        val changed = normalized != previous.baseUrl || connection != previous.connection

        val customHeaderName = connection.customHeaderName.trim()
        if (customHeaderName.isNotEmpty()) logging.redactHeader(customHeaderName)

        // The address and its credentials are published together (see [SessionState]).
        sessionState = SessionState(normalized, connection)

        if (changed) {
            cookieManager.cookieStore.removeAll()
            sessionGeneration.incrementAndGet()
            api = buildApi(normalized)
        }
    }

    /**
     * Retrofit needs a base URL even before a server is configured; requests
     * then go to a placeholder that never answers. A parsed [HttpUrl] always
     * ends in a valid base (see [normalizeBaseUrl]), so building cannot fail.
     */
    private fun buildApi(url: HttpUrl?): DaygleApi =
        Retrofit.Builder()
            .baseUrl(url ?: UNCONFIGURED_BASE_URL)
            .client(httpClient)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(DaygleApi::class.java)

    // The live snapshot is the camera's latest frame, full size unless a
    // `width` is asked for (see withFrameWidth); a recording is served as-is
    // (with HTTP Range support for seeking).
    fun snapshotUrl(cameraId: String?, cacheBuster: Long): String? {
        val base = baseUrl ?: return null
        return base.newBuilder()
            .addPathSegments("api/live/snapshot")
            .apply {
                if (!cameraId.isNullOrBlank()) addQueryParameter("camera_id", cameraId)
            }
            .addQueryParameter("t", cacheBuster.toString())
            .build()
            .toString()
    }

    fun recordingStreamUrl(recordingId: Int): String? {
        val base = baseUrl ?: return null
        return base.newBuilder()
            .addPathSegments("api/recordings/$recordingId/stream")
            .build()
            .toString()
    }

    /** The recording as a file download (`Content-Disposition: attachment`). */
    fun recordingDownloadUrl(recordingId: Int): String? {
        val base = baseUrl ?: return null
        return base.newBuilder()
            .addPathSegments("api/recordings/$recordingId/download")
            .build()
            .toString()
    }

    /**
     * The event's annotated snapshot. [thumbnail] requests the server's small
     * (416px) capture-time thumbnail, for list rows; servers without that
     * option ignore the parameter and return the full image.
     */
    fun eventSnapshotUrl(eventId: Int, thumbnail: Boolean = false): String? {
        val base = baseUrl ?: return null
        return base.newBuilder()
            .addPathSegments("api/events/$eventId/snapshot")
            .apply { if (thumbnail) addQueryParameter("thumb", "true") }
            .build()
            .toString()
    }

    suspend fun login(): LoginResult = withContext(Dispatchers.IO) {
        synchronized(loginLock) { performLogin() }
    }

    /**
     * Revoke the current session on the server (`POST /logout`). The server
     * checks the session's CSRF token, which `GET /api/auth/me` returns.
     * Best effort: failures are logged and ignored so signing out still works
     * offline. Uses the bare auth client so a 401 never triggers a re-login.
     */
    suspend fun logout(): Unit = withContext(Dispatchers.IO) {
        val base = baseUrl ?: return@withContext
        val client = authClient.newBuilder().callTimeout(5, TimeUnit.SECONDS).build()
        try {
            val meUrl = base.newBuilder().addPathSegments("api/auth/me").build()
            val csrfToken = client.newCall(Request.Builder().url(meUrl).get().build()).execute().use { me ->
                // No live session (never signed in, or already expired): nothing to revoke.
                if (!me.isSuccessful) return@withContext
                json.parseToJsonElement(me.body.string())
                    .jsonObject["csrf_token"]?.jsonPrimitive?.contentOrNull
            }
            val logoutRequest = Request.Builder()
                .url(base.newBuilder().addPathSegment("logout").build())
                .header("Origin", base.origin())
                .apply { if (!csrfToken.isNullOrEmpty()) header(CSRF_HEADER, csrfToken) }
                .post(FormBody.Builder().build())
                .build()
            client.newCall(logoutRequest).execute().use { response ->
                if (!response.isSuccessful) Log.w(TAG, "Server logout returned ${response.code}")
            }
        } catch (e: Exception) {
            Log.w(TAG, "Server logout failed", e)
        }
    }

    /**
     * Whether Cloudflare Access answered instead of the server: it redirects
     * to its own sign-in page. Redirects are not followed, so only the
     * `Location` header can name it, never the URL that was asked for.
     */
    internal fun isCloudflareAccessRejection(response: Response): Boolean {
        val location = response.header("Location").orEmpty().lowercase()
        if (location.contains("cloudflareaccess") || location.contains("cf-access")) return true
        return response.header("Cf-Access-Error") != null
    }

    /** Sign in to the current connection. Callers hold [loginLock]. */
    private fun performLogin(): LoginResult {
        // One snapshot, so the credentials always belong to the address used.
        val state = sessionState
        val result = signIn(state)
        if (sessionState != state) {
            // The user switched servers or signed out meanwhile. [update] had
            // already cleared the cookies, so what is there now belongs to the
            // old session, which the next sign-in would mistake for its own.
            cookieManager.cookieStore.removeAll()
            return LoginResult.Error(CONNECTION_CHANGED_MESSAGE)
        }
        return result
    }

    private fun signIn(state: SessionState): LoginResult {
        val base = state.baseUrl ?: return LoginResult.NotConfigured
        val conn = state.connection
        if (!conn.isConfigured) return LoginResult.NotConfigured
        val loginUrl = base.newBuilder().addPathSegment("login").build()

        return try {
            val token = authClient.newCall(Request.Builder().url(loginUrl).get().build())
                .execute().use { pageResponse ->
                    if (isCloudflareAccessRejection(pageResponse)) {
                        return LoginResult.Error(CLOUDFLARE_ACCESS_MESSAGE)
                    }
                    if (pageResponse.code == 303) {
                        // A new server sends every page to its setup form.
                        if (pageResponse.header("Location").orEmpty().substringBefore('?').endsWith("/setup")) {
                            return LoginResult.Error(SETUP_REQUIRED_MESSAGE)
                        }
                        // The session is still valid (connecting again to the
                        // same server), so there is no form to fill in.
                        return verifySession(base)
                    }
                    if (!pageResponse.isSuccessful) {
                        return LoginResult.Error(mapHttpError(pageResponse.code, "/login"))
                    }
                    val pageHtml = pageResponse.body.string()
                    extractCsrfToken(pageHtml)
                        ?: return LoginResult.Error(
                            "Could not read the login security token from the server."
                        )
                }

            val form = FormBody.Builder()
                .add("username", conn.username)
                .add("password", conn.password)
                .add("csrf_token", token)
                .build()

            val postRequest = Request.Builder()
                .url(loginUrl)
                .header("Origin", base.origin())
                .post(form)
                .build()

            val refusal = authClient.newCall(postRequest).execute().use { response ->
                if (isCloudflareAccessRejection(response)) {
                    return LoginResult.Error(CLOUDFLARE_ACCESS_MESSAGE)
                }
                if (response.code == 429) {
                    val retryAfter = response.header("Retry-After")?.toIntOrNull()?.takeIf { it > 0 }
                    return LoginResult.Error(
                        rateLimitedMessage(retryAfter),
                        retryAfterSeconds = retryAfter ?: DEFAULT_RATE_LIMIT_SECONDS,
                    )
                }
                if (response.code in 500..599) {
                    return LoginResult.Error(mapHttpError(response.code, "/login"))
                }
                // A refused sign-in is the login page again, with the reason on it.
                if (response.isSuccessful) extractLoginError(response.body.string()) else null
            }

            val result = verifySession(base)
            if (result == LoginResult.InvalidCredentials && refusal != null && refusal != WRONG_CREDENTIALS_TEXT) {
                LoginResult.Error(refusal, retryAfterSeconds = DEFAULT_RATE_LIMIT_SECONDS)
            } else {
                result
            }
        } catch (e: Exception) {
            Log.w(TAG, "Login failed", e)
            LoginResult.Error("${e.toUserFriendlyMessage()} (${e::class.java.simpleName})")
        }
    }

    /** Whether the session cookie works, by asking for the cameras. */
    private fun verifySession(base: HttpUrl): LoginResult {
        val verifyUrl = base.newBuilder().addPathSegments("api/cameras").build()
        return authClient.newCall(Request.Builder().url(verifyUrl).get().build()).execute().use { verify ->
            when {
                verify.isSuccessful -> {
                    sessionGeneration.incrementAndGet()
                    LoginResult.Success
                }
                isCloudflareAccessRejection(verify) -> LoginResult.Error(CLOUDFLARE_ACCESS_MESSAGE)
                verify.code == 401 -> LoginResult.InvalidCredentials
                else -> LoginResult.Error(mapHttpError(verify.code, "/api/cameras"))
            }
        }
    }

    private fun rateLimitedMessage(retryAfterSeconds: Int?): String =
        if (retryAfterSeconds != null) {
            "Too many login attempts. Wait $retryAfterSeconds seconds and try again."
        } else {
            "Too many login attempts. Wait a moment and try again."
        }

    private fun mapHttpError(code: Int, path: String): String = when (code) {
        in 520..527, 530 ->
            "Cloudflare couldn't reach your server (edge error $code). Check that the tunnel is running."
        in 500..599 -> "Server error ($code) on $path. Check the server logs."
        404 -> "Endpoint not found (404) on $path. Check the server address."
        403 -> "Access forbidden (403). Check your account permissions."
        401 -> "Authentication failed. Check your username and password."
        else -> "Unexpected server response: $code on $path."
    }

    companion object {
        private const val TAG = "SessionManager"
        private const val CSRF_HEADER = "X-CSRF-Token"

        /** Wait after a 429 that doesn't say how long. */
        private const val DEFAULT_RATE_LIMIT_SECONDS = 60
        private val UNCONFIGURED_BASE_URL = "http://localhost/".toHttpUrl()
        const val CLOUDFLARE_ACCESS_MESSAGE =
            "This server is protected by Cloudflare Access. Add your service token in settings to sign in."

        private const val CONNECTION_CHANGED_MESSAGE =
            "The connection was changed while signing in. Please try again."

        private const val SETUP_REQUIRED_MESSAGE =
            "This server has no administrator yet. Open it in a web browser to finish setting it up."

        /** The server's plain "wrong password" text, which the app words itself. */
        private const val WRONG_CREDENTIALS_TEXT = "Invalid username or password."

        val json: Json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
            explicitNulls = false
        }

        /** Requests the server only answers once the work is done, and how many minutes to give it. */
        private val SLOW_ANSWERS = mapOf(
            // The vision model is asked about every object in the picture.
            "/ai-verification/test" to 5,
            "/ai/download-model" to 20,
            "/ai/update-model" to 20,
        )

        private val CSRF_INPUT = Regex(
            """<input\b[^>]*\bname\s*=\s*(?:"csrf_token"|'csrf_token'|csrf_token)[^>]*>""",
            RegexOption.IGNORE_CASE
        )
        private val VALUE_ATTR = Regex(
            """\bvalue\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s>]*))"""
        )

        private val LOGIN_ERROR = Regex(
            """<p\b[^>]*\bclass\s*=\s*["']error["'][^>]*>([^<]*)</p>""",
            RegexOption.IGNORE_CASE
        )

        /** Why the server refused a sign-in, as shown on its login page; null when it says nothing. */
        fun extractLoginError(html: String): String? =
            LOGIN_ERROR.find(html)?.groupValues?.get(1)
                ?.replace("&lt;", "<")?.replace("&gt;", ">")
                ?.replace("&quot;", "\"")?.replace("&#x27;", "'")?.replace("&amp;", "&")
                ?.trim()?.ifEmpty { null }

        /** Frame widths are rounded up to this step: tiles of similar size share one server-side downscale. */
        const val FRAME_WIDTH_STEP = 320
        private const val MAX_FRAME_WIDTH = 3840

        /**
         * [snapshotUrl] asking the server for a frame at most [widthPx] wide
         * (rounded up to [FRAME_WIDTH_STEP]), so a small tile downloads a
         * fraction of a full-size frame. Unchanged for a non-positive width
         * or an unparseable URL. Servers without `width` support ignore it.
         */
        fun withFrameWidth(snapshotUrl: String, widthPx: Int): String {
            if (widthPx <= 0) return snapshotUrl
            val url = snapshotUrl.toHttpUrlOrNull() ?: return snapshotUrl
            val steps = (widthPx + FRAME_WIDTH_STEP - 1) / FRAME_WIDTH_STEP
            val width = (steps * FRAME_WIDTH_STEP).coerceAtMost(MAX_FRAME_WIDTH)
            return url.newBuilder().setQueryParameter("width", width.toString()).build().toString()
        }

        fun extractCsrfToken(html: String): String? {
            val inputTag = CSRF_INPUT.find(html)?.value ?: return null
            val match = VALUE_ATTR.find(inputTag) ?: return null
            val (doubleQuoted, singleQuoted, unquoted) = match.destructured
            return doubleQuoted.ifEmpty { singleQuoted }.ifEmpty { unquoted }.ifEmpty { null }
        }

        /**
         * The server address as a base URL ending in `/`, https unless `http://`
         * is typed. A query, fragment or `user:pass@` pasted along with it is
         * dropped: it would otherwise end up in every request built from it.
         */
        fun normalizeBaseUrl(raw: String): HttpUrl? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return null
            val hasScheme = trimmed.startsWith("http://", ignoreCase = true) ||
                trimmed.startsWith("https://", ignoreCase = true)
            val withScheme = if (hasScheme) trimmed else "https://$trimmed"
            val url = withScheme.toHttpUrlOrNull() ?: return null
            return url.newBuilder()
                .username("").password("")
                .query(null).fragment(null)
                .apply { if (url.pathSegments.last().isNotEmpty()) addPathSegment("") }
                .build()
        }
    }
}

sealed interface LoginResult {
    data object Success : LoginResult
    data object InvalidCredentials : LoginResult
    data object NotConfigured : LoginResult

    /** [retryAfterSeconds] is set when the server asked to wait before another attempt. */
    data class Error(val message: String, val retryAfterSeconds: Int? = null) : LoginResult
}
