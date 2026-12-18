package com.daygle.aicamera.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.daygle.aicamera.data.model.PushSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

// A corrupt file (e.g. a write cut short by a crash or full disk) is reset
// rather than failing every read, which would crash the app on each launch.
private val Context.notificationDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "notifications",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

private const val NTFY_USERNAME_SECRET_KEY = "ntfy_username"
private const val NTFY_PASSWORD_SECRET_KEY = "ntfy_password"
private const val BOUND_NTFY_CREDENTIALS_KEY = "ntfy_bound_credentials"

/**
 * The ntfy subscription the app listens to for detection alerts. The server
 * publishes alerts to `{serverUrl}/{topic}`; the app subscribes to the same
 * topic's stream. Values are typically discovered from the server's push
 * settings but can be overridden here (e.g. when the server redacts the ntfy
 * password for a viewer account, or the topic is auth-protected).
 */
data class NotificationConfig(
    val enabled: Boolean = false,
    val serverUrl: String = "",
    val topic: String = "",
    val username: String = "",
    val password: String = "",
    /**
     * Whether the ntfy server and topic follow the Daygle server's push
     * settings (re-read on every launch). False keeps values entered by hand,
     * e.g. a public ntfy address when the server's is only reachable on its
     * own network. Null until first decided (see [PushSettingsSync]).
     */
    val followServer: Boolean? = null,
    /**
     * The signed-in user's own ntfy topic, set on their Daygle profile. Alerts
     * that name this user as a push recipient go here rather than to [topic],
     * so the app subscribes to both. Always follows the server (see
     * [PushSettingsSync]); blank when the user has none.
     */
    val userTopic: String = "",
) {
    /** Enough to open a subscription. */
    val isSubscribable: Boolean
        get() = enabled && serverUrl.isNotBlank() && topic.isNotBlank()

    /** Keep the ntfy password out of log lines and crash reports. */
    override fun toString(): String =
        "NotificationConfig(enabled=$enabled, serverUrl=$serverUrl, topic=$topic, " +
            "username=$username, password=***, followServer=$followServer, userTopic=$userTopic)"
}

/**
 * Store the endpoint and its credential pair together in one encrypted
 * record. DataStore and the Keystore-backed store are separate: a crash or
 * read between their writes must not attach credentials to another endpoint.
 */
@Serializable
internal data class BoundNtfyCredentials(
    val endpoint: String,
    val username: String,
    val password: String,
) {
    fun forEndpoint(serverUrl: String): BoundNtfyCredentials? =
        takeIf { sameNtfyEndpoint(endpoint, serverUrl) }

    override fun toString(): String = "BoundNtfyCredentials(***)"
}

class NotificationSettingsStore(private val context: Context) {

    private val secrets = SecretStore(context)

    // The Hilt-provided store is a singleton. Serialize readers/writers and
    // migration so a background refresh cannot clobber a concurrent UI save.
    private val writeMutex = Mutex()
    private var legacyCredentialsMigrated = false

    private object Keys {
        val ENABLED = booleanPreferencesKey("push_enabled")
        val SERVER_URL = stringPreferencesKey("ntfy_server_url")
        val TOPIC = stringPreferencesKey("ntfy_topic")
        val FOLLOW_SERVER = booleanPreferencesKey("ntfy_follow_server")
        val USER_TOPIC = stringPreferencesKey("ntfy_user_topic")
        // Retained only to migrate existing installations.
        val USERNAME = stringPreferencesKey("ntfy_username")
        val PASSWORD = stringPreferencesKey("ntfy_password")
    }

    // Secret decryption touches the Keystore, so keep it off the main thread.
    val config: Flow<NotificationConfig> = context.notificationDataStore.data.map { prefs ->
        val endpoint = prefs[Keys.SERVER_URL].orEmpty()
        val credentials = readBoundCredentials()?.forEndpoint(endpoint)
        NotificationConfig(
            enabled = prefs[Keys.ENABLED] ?: false,
            serverUrl = endpoint,
            topic = prefs[Keys.TOPIC].orEmpty(),
            username = credentials?.username.orEmpty(),
            password = credentials?.password.orEmpty(),
            followServer = prefs[Keys.FOLLOW_SERVER],
            userTopic = prefs[Keys.USER_TOPIC].orEmpty(),
        )
    }.flowOn(Dispatchers.IO)

    private fun readBoundCredentials(): BoundNtfyCredentials? =
        secrets.read(BOUND_NTFY_CREDENTIALS_KEY)?.let { raw ->
            runCatching { Json.decodeFromString(BoundNtfyCredentials.serializer(), raw) }.getOrNull()
        }

    private fun writeBoundCredentials(endpoint: String, username: String, password: String) {
        secrets.write(
            BOUND_NTFY_CREDENTIALS_KEY,
            Json.encodeToString(BoundNtfyCredentials.serializer(), BoundNtfyCredentials(endpoint, username, password)),
        )
    }

    suspend fun current(): NotificationConfig = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            migrateLegacyCredentials()
            config.first()
        }
    }

    /** Apply a server read against the current settings, under the same lock as a UI save. */
    suspend fun followServer(server: PushSettings): Boolean = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            migrateLegacyCredentials()
            val updated = followServerSettings(config.first(), server) ?: return@withLock false
            saveLocked(updated)
            true
        }
    }

    /**
     * Migrate both legacy plaintext and the older split encrypted credentials.
     * Once the bound record exists it is authoritative, even if its endpoint
     * differs from DataStore (e.g. an interrupted save). Never fall back to the
     * old unbound credentials in that case.
     */
    private suspend fun migrateLegacyCredentials() {
        if (legacyCredentialsMigrated) return
        val legacy = context.notificationDataStore.data.first()
        if (secrets.read(BOUND_NTFY_CREDENTIALS_KEY) == null) {
            val username = secrets.read(NTFY_USERNAME_SECRET_KEY) ?: legacy[Keys.USERNAME]
            val password = secrets.read(NTFY_PASSWORD_SECRET_KEY) ?: legacy[Keys.PASSWORD]
            if (username != null || password != null) {
                writeBoundCredentials(legacy[Keys.SERVER_URL].orEmpty(), username.orEmpty(), password.orEmpty())
            }
        }
        removeLegacySecrets()
        if (legacy[Keys.USERNAME] != null || legacy[Keys.PASSWORD] != null) {
            context.notificationDataStore.edit { prefs ->
                prefs.remove(Keys.USERNAME)
                prefs.remove(Keys.PASSWORD)
            }
        }
        legacyCredentialsMigrated = true
    }

    private fun removeLegacySecrets() {
        secrets.remove(NTFY_USERNAME_SECRET_KEY)
        secrets.remove(NTFY_PASSWORD_SECRET_KEY)
    }

    suspend fun save(config: NotificationConfig): Unit = withContext(Dispatchers.IO) {
        writeMutex.withLock { saveLocked(config) }
    }

    private suspend fun saveLocked(config: NotificationConfig) {
        // Publish the encrypted record first. While DataStore still contains
        // the previous endpoint, the new pair will not match and cannot be
        // used. If the process dies between writes, fail closed.
        writeBoundCredentials(config.serverUrl.trim(), config.username.trim(), config.password)
        removeLegacySecrets()
        context.notificationDataStore.edit { prefs ->
            prefs[Keys.ENABLED] = config.enabled
            prefs[Keys.SERVER_URL] = config.serverUrl.trim()
            prefs[Keys.TOPIC] = config.topic.trim()
            config.followServer?.let { prefs[Keys.FOLLOW_SERVER] = it }
            prefs[Keys.USER_TOPIC] = config.userTopic.trim()
            prefs.remove(Keys.USERNAME)
            prefs.remove(Keys.PASSWORD)
        }
        legacyCredentialsMigrated = true
    }

    suspend fun clear(): Unit = withContext(Dispatchers.IO) {
        writeMutex.withLock {
            context.notificationDataStore.edit { it.clear() }
            secrets.remove(BOUND_NTFY_CREDENTIALS_KEY)
            removeLegacySecrets()
        }
    }
}
