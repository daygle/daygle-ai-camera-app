package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.PushSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PushSettingsSyncTest {

    private val server = PushSettings(
        enabled = true,
        serverUrl = "https://ntfy.example.com",
        topic = "daygle-alerts",
        username = "alerts",
        password = null, // redacted for a viewer account
    )

    @Test
    fun followingInstallTakesTheServersNewTopic() {
        val local = NotificationConfig(
            enabled = true, serverUrl = "https://ntfy.example.com", topic = "old-topic",
            username = "alerts", password = "secret", followServer = true,
        )
        val updated = followServerSettings(local, server)!!
        assertEquals("daygle-alerts", updated.topic)
        // The server redacts the password for viewers: the device's one stays.
        assertEquals("secret", updated.password)
        assertEquals(true, updated.enabled)
    }

    @Test
    fun changedEndpointNeverInheritsViewerCredentials() {
        val local = NotificationConfig(
            enabled = true, serverUrl = "https://ntfy.example.com", topic = "old-topic",
            username = "private-user", password = "secret", followServer = true,
        )
        // A host, scheme, port, path or query change is a new credential scope.
        for (endpoint in listOf(
            "https://other.example.com", "http://ntfy.example.com",
            "https://ntfy.example.com:8443", "https://ntfy.example.com/other",
            "https://ntfy.example.com?proxy=other",
        )) {
            val updated = followServerSettings(local, server.copy(serverUrl = endpoint, username = null))!!
            assertEquals(endpoint, updated.serverUrl)
            assertEquals("", updated.username)
            assertEquals("", updated.password)
            assertTrue(updated.followServer == true)
            assertTrue(updated.enabled)
        }
    }

    @Test
    fun changingEndpointCanTakeOnlyFreshServerCredentials() {
        val local = NotificationConfig(
            serverUrl = "https://old.example.com", topic = "old", username = "private",
            password = "old-secret", followServer = true,
        )
        val redacted = followServerSettings(local, server)!!
        assertEquals("alerts", redacted.username)
        assertEquals("", redacted.password)

        val supplied = followServerSettings(local, server.copy(password = " new-secret "))!!
        assertEquals("alerts", supplied.username)
        assertEquals(" new-secret ", supplied.password)
    }

    @Test
    fun usernameChangeOrExplicitEmptyPasswordClearsOldPasswordOnSameEndpoint() {
        val local = NotificationConfig(
            serverUrl = "https://ntfy.example.com", topic = "daygle-alerts", username = "alerts",
            password = "local-secret", followServer = true,
        )
        val newUser = followServerSettings(local, server.copy(username = "another-user"))!!
        assertEquals("another-user", newUser.username)
        assertEquals("", newUser.password)
        val cleared = followServerSettings(local, server.copy(password = ""))!!
        assertEquals("", cleared.password)
        val anonymous = followServerSettings(local, server.copy(username = "", password = ""))!!
        assertEquals("", anonymous.username)
        assertEquals("", anonymous.password)
    }

    @Test
    fun equivalentEndpointKeepsViewerCredentialsButProxyPathIsCaseSensitive() {
        val local = NotificationConfig(
            serverUrl = "HTTPS://NTFY.EXAMPLE.COM:443/ntfy/", topic = "old",
            username = "alerts", password = "secret", followServer = true,
        )
        assertTrue(sameNtfyEndpoint(local.serverUrl, "ntfy.example.com/ntfy"))
        val same = followServerSettings(local, server.copy(serverUrl = "https://ntfy.example.com/ntfy"))!!
        assertEquals("secret", same.password)
        val caseChanged = followServerSettings(local, server.copy(serverUrl = "https://ntfy.example.com/NTFY"))!!
        assertEquals("", caseChanged.password)
        assertFalse(sameNtfyEndpoint("invalid://example.com", "invalid://example.com"))
        assertFalse(sameNtfyEndpoint("", ""))
    }

    @Test
    fun encryptedCredentialBindingRejectsMismatchedStoredEndpoint() {
        val credentials = BoundNtfyCredentials("https://ntfy.example.com/ntfy/", "alerts", "secret")
        assertEquals(credentials, credentials.forEndpoint("NTFY.EXAMPLE.COM/ntfy"))
        assertNull(credentials.forEndpoint("https://other.example.com/ntfy"))
        assertNull(credentials.forEndpoint("https://ntfy.example.com/NTFY"))
        assertNull(credentials.forEndpoint("http://ntfy.example.com/ntfy"))
        assertNull(credentials.forEndpoint(""))
    }

    @Test
    fun unsetLegacyEndpointCannotDonateCredentialsToNewServer() {
        val local = NotificationConfig(username = "private", password = "old-secret")
        val updated = followServerSettings(local, server.copy(username = null))!!
        assertEquals("", updated.username)
        assertEquals("", updated.password)
    }

    @Test
    fun nothingToSaveWhenAlreadyInStep() {
        val local = NotificationConfig(
            enabled = true, serverUrl = "https://ntfy.example.com", topic = "daygle-alerts",
            username = "alerts", password = "secret", followServer = true,
        )
        assertNull(followServerSettings(local, server))
    }

    @Test
    fun manualSubscriptionIsLeftAlone() {
        val local = NotificationConfig(serverUrl = "https://public.example.com", topic = "mine", followServer = false)
        assertNull(followServerSettings(local, server))
    }

    @Test
    fun existingInstallWithHandEnteredValuesStopsFollowing() {
        val local = NotificationConfig(enabled = true, serverUrl = "https://public.example.com", topic = "daygle-alerts")
        val updated = followServerSettings(local, server)!!
        assertEquals(false, updated.followServer)
        assertEquals("https://public.example.com", updated.serverUrl)
    }

    @Test
    fun existingInstallMatchingTheServerStartsFollowing() {
        val local = NotificationConfig(enabled = true, serverUrl = "https://ntfy.example.com/", topic = "daygle-alerts")
        assertEquals(true, followServerSettings(local, server)!!.followServer)
    }

    @Test
    fun freshInstallFollowsTheServer() {
        val updated = followServerSettings(NotificationConfig(), server)!!
        assertEquals(true, updated.followServer)
        assertEquals("https://ntfy.example.com", updated.serverUrl)
        assertEquals("alerts", updated.username)
        // Following never switches alerts on by itself.
        assertEquals(false, updated.enabled)
    }

    @Test
    fun serverWithoutPushSetUpChangesNothing() {
        val local = NotificationConfig(serverUrl = "https://ntfy.example.com", topic = "t", followServer = true)
        assertNull(followServerSettings(local, PushSettings(serverUrl = "", topic = null)))
    }

    @Test
    fun followingInstallTakesTheUsersOwnTopic() {
        val local = NotificationConfig(
            enabled = true, serverUrl = "https://ntfy.example.com", topic = "daygle-alerts",
            username = "alerts", password = "secret", followServer = true,
        )
        val updated = followServerSettings(local, server.copy(userTopic = " alice-phone "))!!
        assertEquals("alice-phone", updated.userTopic)
        assertEquals("daygle-alerts", updated.topic)
    }

    @Test
    fun manualSubscriptionStillFollowsTheUsersOwnTopic() {
        val local = NotificationConfig(serverUrl = "https://public.example.com", topic = "mine", followServer = false)
        val updated = followServerSettings(local, server.copy(userTopic = "alice-phone"))!!
        assertEquals("alice-phone", updated.userTopic)
        assertEquals("https://public.example.com", updated.serverUrl)
        assertEquals("mine", updated.topic)
        // An older server without a user topic clears it.
        assertEquals("", followServerSettings(updated, server)!!.userTopic)
    }
}
