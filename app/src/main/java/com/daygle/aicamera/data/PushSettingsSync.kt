package com.daygle.aicamera.data

import com.daygle.aicamera.data.model.PushSettings
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Keeps the app's ntfy subscription in step with the Daygle server's push
 * settings (`GET /api/settings/alert-push`), so the server's dashboard is the
 * one place the ntfy server and topic are set. Runs on every launch; a
 * subscription the user set by hand ([NotificationConfig.followServer] false)
 * keeps its server and topic, but the user's own topic
 * ([NotificationConfig.userTopic]) always follows the server.
 */
class PushSettingsSync(
    private val repository: CameraRepository,
    private val store: NotificationSettingsStore,
) {
    /**
     * Re-read the server's push settings and store any change. Failures
     * (offline, older server) leave the subscription untouched. Returns
     * whether the stored subscription changed.
     */
    suspend fun refresh(): Boolean {
        val server = repository.pushSettings().getOrNull() ?: return false
        return store.followServer(server)
    }
}

/**
 * The subscription to store after reading the server's push [server] settings,
 * or null when nothing changes. The on/off switch stays the device's own
 * choice. A viewer account gets no ntfy password from the server, so a
 * password entered on the device is kept only for the same ntfy endpoint and
 * account. A changed endpoint must not inherit local credentials. The user's own topic is taken from
 * the server even for a hand-entered subscription: it is never entered on the
 * device, and an older server without it clears it.
 *
 * An install from before following existed ([NotificationConfig.followServer]
 * null) follows the server only if its ntfy server and topic are empty or
 * already match; otherwise they were entered by hand and are kept.
 */
internal fun followServerSettings(local: NotificationConfig, server: PushSettings): NotificationConfig? {
    val userTopic = server.userTopic?.trim().orEmpty()
    if (local.followServer == false) return local.copy(userTopic = userTopic).takeIf { it != local }
    val serverUrl = server.serverUrl?.trim().orEmpty()
    val topic = server.topic?.trim().orEmpty()
    // The server has no ntfy push set up yet: nothing to follow.
    if (serverUrl.isEmpty() || topic.isEmpty()) return null
    if (local.followServer == null) {
        val unset = local.serverUrl.isBlank() && local.topic.isBlank()
        val matches = sameNtfyEndpoint(local.serverUrl, serverUrl) && local.topic.trim() == topic
        if (!unset && !matches) return local.copy(followServer = false, userTopic = userTopic)
    }
    val sameEndpoint = sameNtfyEndpoint(local.serverUrl, serverUrl)
    // Null means the password was redacted, not a new password. An explicit
    // empty password, on the other hand, is authoritative and clears it.
    // Never combine a device password with another endpoint or account.
    val serverUsername = server.username?.trim()
    val username = if (server.password == null) {
        serverUsername?.takeIf { it.isNotEmpty() } ?: if (sameEndpoint) local.username else ""
    } else {
        serverUsername.orEmpty()
    }
    val password = server.password ?: if (sameEndpoint && username == local.username.trim()) local.password else ""
    val updated = local.copy(
        followServer = true,
        serverUrl = serverUrl,
        topic = topic,
        username = username,
        password = password,
        userTopic = userTopic,
    )
    return updated.takeIf { it != local }
}

/** Parse exactly as the ntfy stream does: an omitted scheme means HTTPS. */
internal fun ntfyServerUrl(raw: String): HttpUrl? {
    val server = raw.trim()
    if (server.isEmpty()) return null
    val withScheme = if ("://" in server) server else "https://$server"
    return withScheme.toHttpUrlOrNull()
}

/**
 * Compare the actual request endpoint, not a case-insensitive raw URL.
 * Scheme, host, effective port, reverse-proxy path and query all matter.
 * Adding a fixed path segment mirrors the stream builder: equivalent
 * trailing slashes are harmless, while distinct path prefixes stay distinct.
 * Invalid/missing URLs never match (fail closed).
 */
internal fun sameNtfyEndpoint(a: String, b: String): Boolean {
    val first = ntfyServerUrl(a) ?: return false
    val second = ntfyServerUrl(b) ?: return false
    return first.newBuilder().addPathSegment("json").build() ==
        second.newBuilder().addPathSegment("json").build()
}
