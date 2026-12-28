package com.daygle.aicamera.data

import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/** Signing in, against a tiny server that answers as Daygle does. */
class LoginTest {

    private val socket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())

    @After
    fun close() = socket.close()

    private fun form(error: String = "") =
        """<h1>Sign In</h1>$error<form><input type="hidden" name="csrf_token" value="tok"></form>"""

    /** Answers `GET /login`, `POST /login` and `GET /api/cameras` with (status, headers, body). */
    private fun login(answers: Map<String, Triple<Int, String, String>>): LoginResult {
        thread(isDaemon = true) {
            try {
                while (true) socket.accept().use { answer(it, answers) }
            } catch (_: IOException) {
                // The test is over and closed the socket.
            }
        }
        val session = SessionManager()
        session.update(Connection(baseUrl = "http://127.0.0.1:${socket.localPort}", username = "sam", password = "pw"))
        return runBlocking { session.login() }
    }

    private fun answer(client: Socket, answers: Map<String, Triple<Int, String, String>>) {
        val input = client.getInputStream().bufferedReader()
        val (method, path) = input.readLine().split(' ')
        val headers = generateSequence { input.readLine()?.takeIf { it.isNotEmpty() } }.toList()
        val length = headers.firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?.substringAfter(':')?.trim()?.toInt() ?: 0
        repeat(length) { input.read() }
        val (status, header, body) = answers.getValue("$method $path")
        client.getOutputStream().write(
            "HTTP/1.1 $status X\r\n${header}Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
        )
    }

    @Test
    fun connectingAgainWhileSignedInSucceeds() {
        // The login page of a live session redirects to the dashboard.
        val result = login(mapOf("GET /login" to Triple(303, "Location: /\r\n", ""), "GET /api/cameras" to Triple(200, "", "{}")))
        assertEquals(LoginResult.Success, result)
    }

    @Test
    fun aServerWithoutAnAdministratorSaysSo() {
        val result = login(mapOf("GET /login" to Triple(303, "Location: /setup\r\n", "")))
        assertTrue((result as LoginResult.Error).message.contains("no administrator yet"))
    }

    @Test
    fun aRefusalOtherThanAWrongPasswordIsShownAsTheServerPutsIt() {
        fun refused(text: String) = login(
            mapOf(
                "GET /login" to Triple(200, "", form()),
                "POST /login" to Triple(200, "", form("""<p class="error" role="alert" tabindex="-1" autofocus>$text</p>""")),
                "GET /api/cameras" to Triple(401, "", "{}"),
            ),
        )
        val throttled = refused("Too many failed login attempts. Try again later.") as LoginResult.Error
        assertEquals("Too many failed login attempts. Try again later.", throttled.message)
        assertEquals(60, throttled.retryAfterSeconds)
    }

    @Test
    fun aWrongPasswordIsInvalidCredentials() {
        val page = form("""<p class="error" role="alert">Invalid username or password.</p>""")
        val result = login(
            mapOf(
                "GET /login" to Triple(200, "", form()),
                "POST /login" to Triple(200, "", page),
                "GET /api/cameras" to Triple(401, "", "{}"),
            ),
        )
        assertEquals(LoginResult.InvalidCredentials, result)
    }

    @Test
    fun loginErrorIsReadFromThePage() {
        assertEquals("Don't \"wait\" & see", SessionManager.extractLoginError("""<p class="error">Don&#x27;t &quot;wait&quot; &amp; see</p>"""))
        assertNull(SessionManager.extractLoginError("""<p class="muted">Enter your credentials.</p><p class="error"></p>"""))
    }
}
