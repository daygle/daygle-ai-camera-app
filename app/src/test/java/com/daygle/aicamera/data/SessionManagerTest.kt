package com.daygle.aicamera.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SessionManagerTest {

    @Test
    fun extractCsrfToken_readsQuotedAndUnquotedValues() {
        assertEquals(
            "abc123",
            SessionManager.extractCsrfToken("""<form><input type="hidden" name="csrf_token" value="abc123"></form>"""),
        )
        assertEquals(
            "xyz",
            SessionManager.extractCsrfToken("""<INPUT value='xyz' name='csrf_token'/>"""),
        )
        assertEquals("tok", SessionManager.extractCsrfToken("<input name=csrf_token value=tok>"))
    }

    @Test
    fun extractCsrfToken_ignoresOtherInputsAndEmptyValues() {
        assertNull(SessionManager.extractCsrfToken("""<input name="username" value="admin">"""))
        assertNull(SessionManager.extractCsrfToken("""<input name="csrf_token" value="">"""))
        assertNull(SessionManager.extractCsrfToken(""))
    }

    @Test
    fun normalizeBaseUrl_defaultsToHttpsAndAddsTrailingSlash() {
        assertEquals("https://cam.example.com/", SessionManager.normalizeBaseUrl("cam.example.com").toString())
        assertEquals("http://10.0.0.2:8080/", SessionManager.normalizeBaseUrl(" http://10.0.0.2:8080 ").toString())
        assertEquals("https://example.com/daygle/", SessionManager.normalizeBaseUrl("https://example.com/daygle").toString())
    }

    @Test
    fun normalizeBaseUrl_dropsQueryFragmentAndUserInfo() {
        assertEquals(
            "https://example.com/daygle/",
            SessionManager.normalizeBaseUrl("https://sam:pw@example.com/daygle?next=/events#top").toString(),
        )
    }

    @Test
    fun origin_leavesOutThePathAndDefaultPort() {
        fun origin(url: String) = SessionManager.normalizeBaseUrl(url)!!.origin()
        assertEquals("https://example.com", origin("https://example.com:443/daygle"))
        assertEquals("http://10.0.0.2:8080", origin("http://10.0.0.2:8080"))
        assertEquals("https://[::1]:8443", origin("https://[::1]:8443/daygle/"))
    }

    @Test
    fun normalizeBaseUrl_rejectsBlankAndInvalidInput() {
        assertNull(SessionManager.normalizeBaseUrl("   "))
        assertNull(SessionManager.normalizeBaseUrl("https://"))
    }

    @Test
    fun withFrameWidth_roundsUpToAStepAndKeepsOtherParameters() {
        val url = "https://cam.example.com/api/live/snapshot?camera_id=camera-1&t=42"
        assertEquals(
            "https://cam.example.com/api/live/snapshot?camera_id=camera-1&t=42&width=1280",
            SessionManager.withFrameWidth(url, 1080),
        )
        assertEquals(
            "https://cam.example.com/api/live/snapshot?camera_id=camera-1&t=42&width=320",
            SessionManager.withFrameWidth(url, 1),
        )
        assertEquals(
            "https://cam.example.com/api/live/snapshot?camera_id=camera-1&t=42&width=3840",
            SessionManager.withFrameWidth(url, 10_000),
        )
    }

    @Test
    fun withFrameWidth_leavesTheUrlAloneWithoutAWidth() {
        val url = "https://cam.example.com/api/live/snapshot?camera_id=camera-1&t=42"
        assertEquals(url, SessionManager.withFrameWidth(url, 0))
        assertEquals("not a url", SessionManager.withFrameWidth("not a url", 640))
    }
}
