package com.daygle.aicamera.ui.notifications

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.CloudflareAccessRequiredException
import com.daygle.aicamera.data.NotificationConfig
import com.daygle.aicamera.data.NotificationSettingsStore
import com.daygle.aicamera.data.RecipientChannel
import com.daygle.aicamera.data.defaultPushRecipients
import com.daygle.aicamera.data.followServerSettings
import com.daygle.aicamera.data.sameNtfyEndpoint
import com.daygle.aicamera.data.model.AppUser
import com.daygle.aicamera.data.onlineStatus
import com.daygle.aicamera.data.recipientOptions
import com.daygle.aicamera.data.serverErrorDetail
import com.daygle.aicamera.data.suspendRunCatching
import com.daygle.aicamera.push.NtfyService
import com.daygle.aicamera.push.PushController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import javax.inject.Inject

data class NotificationsUiState(
    val enabled: Boolean = false,
    val serverUrl: String = "",
    val topic: String = "",
    val username: String = "",
    val password: String = "",
    /** The ntfy server and topic follow the Daygle server's push settings. */
    val followServer: Boolean = true,
    /** The user's own topic from their Daygle profile (read-only here). */
    val userTopic: String = "",
    /** Admins can have the server send a test push through ntfy to chosen users. */
    val canServerTest: Boolean = false,
    /** The users the test push picker offers (the shared recipient picker). */
    val pushTestUsers: List<AppUser> = emptyList(),
    val pushTestSelected: Set<String> = emptySet(),
    val pushTestSending: Boolean = false,
    /** The device has no network; a server test falls back to an on-device one. */
    val offline: Boolean = false,
    val discovering: Boolean = false,
    val message: String? = null,
) {
    val canEnable: Boolean get() = serverUrl.isNotBlank() && topic.isNotBlank()
}

@HiltViewModel
class NotificationsViewModel @Inject constructor(
    application: Application,
    private val repository: CameraRepository,
    private val store: NotificationSettingsStore
) : AndroidViewModel(application) {

    private val _state = MutableStateFlow(NotificationsUiState())
    val state: StateFlow<NotificationsUiState> = _state.asStateFlow()

    /** Whether the admin's test recipients have been read from the server. */
    private var targetsLoaded = false
    private var targetsJob: Job? = null
    /** Fields the user changed before the saved settings finished loading. */
    private val touchedFields = mutableSetOf<Field>()
    /** True when the saved config could not be read; saving would overwrite it with blanks. */
    private var loadFailed = false
    private val initialLoadJob: Job

    private enum class Field {
        ENABLED, SERVER_URL, TOPIC, USERNAME, PASSWORD, FOLLOW_SERVER, USER_TOPIC
    }

    init {
        initialLoadJob = viewModelScope.launch {
            if (!loadSaved()) {
                _state.update { s -> s.copy(message = "Couldn't read the saved alert settings.") }
            }
        }
        watchConnectivity()
    }

    /**
     * Read the saved settings into every field the user has not changed yet.
     * Returns false (and sets [loadFailed]) when they could not be read.
     */
    private suspend fun loadSaved(): Boolean {
        val config = suspendRunCatching { store.current() }.getOrElse {
            loadFailed = true
            Log.w(TAG, "Could not read the alert settings", it)
            return false
        }
        loadFailed = false
        val touched = touchedFields.toSet()
        _state.update { s ->
            s.copy(
                enabled = if (Field.ENABLED in touched) s.enabled else config.enabled,
                serverUrl = if (Field.SERVER_URL in touched) s.serverUrl else config.serverUrl,
                topic = if (Field.TOPIC in touched) s.topic else config.topic,
                username = if (Field.USERNAME in touched) s.username else config.username,
                password = if (Field.PASSWORD in touched) s.password else config.password,
                followServer = if (Field.FOLLOW_SERVER in touched) s.followServer else config.followServer != false,
                userTopic = if (Field.USER_TOPIC in touched) s.userTopic else config.userTopic,
            )
        }
        return true
    }

    /**
     * Follow the network so the server test can say it is offline up front.
     * The first state also loads the admin's test recipients; if that failed
     * offline, they are loaded again once a connection comes back.
     */
    private fun watchConnectivity() {
        viewModelScope.launch {
            getApplication<Application>().onlineStatus().collect { online ->
                _state.update { it.copy(offline = !online) }
                if (!targetsLoaded) loadPushTestTargets()
            }
        }
    }

    /** For an admin, the users a server-sent test push can go to. */
    private fun loadPushTestTargets() {
        if (targetsJob?.isActive == true) return
        targetsJob = viewModelScope.launch {
            val result = repository.pushTestTargets()
            if (result.isFailure) {
                // Offline (or the server is down): if this account is already
                // known to be an admin, still show the server test so it can
                // fall back to an on-device test; recipients load later.
                if (repository.account.value?.isAdmin == true) {
                    _state.update { it.copy(canServerTest = true) }
                }
                return@launch
            }
            targetsLoaded = true
            // A successful null means the account isn't an admin.
            val targets = result.getOrNull() ?: return@launch
            _state.update {
                it.copy(
                    canServerTest = true,
                    pushTestUsers = targets.users,
                    pushTestSelected = defaultPushRecipients(targets.users, targets.meId),
                )
            }
        }
    }

    fun onPushTestRecipient(value: String, checked: Boolean) = _state.update {
        it.copy(pushTestSelected = if (checked) it.pushTestSelected + value else it.pushTestSelected - value)
    }

    /**
     * Have the server push a test notification through ntfy to the ticked
     * users' own topics, or the shared topic with nobody ticked. Unlike the
     * on-device test this checks the whole path, server to this phone.
     */
    fun sendServerTest() {
        val s = _state.value
        if (s.pushTestSending) return
        if (s.offline) {
            _state.update { it.copy(message = sendOnDeviceInstead()) }
            return
        }
        _state.update { it.copy(pushTestSending = true, message = null) }
        viewModelScope.launch {
            // Keep the picker's order, not the order the boxes were ticked.
            val recipients = recipientOptions(s.pushTestSelected.toList(), s.pushTestUsers, RecipientChannel.PUSH)
                .map { it.value }
                .filter { it in s.pushTestSelected }
            val result = repository.sendPushTest(recipients)
            val message = result.fold(
                onSuccess = { topics -> "Test notification sent to ${topics.joinToString(", ")}." },
                onFailure = { error ->
                    if (error.isUnreachable()) {
                        sendOnDeviceInstead()
                    } else {
                        serverErrorDetail(error) ?: "Couldn't send the test notification."
                    }
                },
            )
            _state.update { it.copy(pushTestSending = false, message = message) }
        }
    }

    /**
     * The server can't be reached, so post the test on this device instead
     * and say plainly that only this phone's side was checked.
     */
    private fun sendOnDeviceInstead(): String {
        val posted = NtfyService.postTestNotification(getApplication())
        val offline = _state.value.offline
        val reason = if (offline) "You're offline" else "The server couldn't be reached"
        val retry = if (offline) "once you're connected" else "when it's reachable"
        return if (posted) {
            "$reason, so the test was shown on this device instead. That checks notifications appear here, not delivery from the server; send it through the server again $retry."
        } else {
            "$reason, and notifications are turned off on this device. Enable them, then try again."
        }
    }

    /**
     * Switch between following the server's push settings and entering them
     * by hand. Turning it on reads them from the server straight away; either
     * way the choice is kept by the next save.
     */
    fun setFollowServer(follow: Boolean) {
        touchedFields += Field.FOLLOW_SERVER
        _state.update { it.copy(followServer = follow, message = null) }
        if (follow) autofillFromServer()
    }

    fun onServerUrl(value: String) {
        touchedFields += Field.SERVER_URL
        val previous = _state.value.serverUrl
        val changedEndpoint = previous != value && !sameNtfyEndpoint(previous, value)
        if (changedEndpoint) {
            // Also prevents the initial async load from attaching credentials
            // for the previous endpoint to the newly edited URL.
            touchedFields += Field.USERNAME
            touchedFields += Field.PASSWORD
        }
        _state.update {
            it.copy(
                serverUrl = value,
                username = if (changedEndpoint) "" else it.username,
                password = if (changedEndpoint) "" else it.password,
                message = null,
            )
        }
    }

    fun onTopic(value: String) {
        touchedFields += Field.TOPIC
        _state.update { it.copy(topic = value, message = null) }
    }

    fun onUsername(value: String) {
        touchedFields += Field.USERNAME
        _state.update { it.copy(username = value, message = null) }
    }

    fun onPassword(value: String) {
        touchedFields += Field.PASSWORD
        _state.update { it.copy(password = value, message = null) }
    }

    /** Pull the ntfy server/topic (and credentials, if the account is admin) from the server. */
    private fun autofillFromServer() {
        _state.update { it.copy(discovering = true, message = null) }
        viewModelScope.launch {
            initialLoadJob.join()
            repository.pushSettings()
                .onSuccess { push ->
                    val configured = !push.serverUrl.isNullOrBlank() && !push.topic.isNullOrBlank()
                    if (configured) {
                        // Even a cleared credential is authoritative: do not
                        // let a saved-settings retry restore the previous one.
                        touchedFields += setOf(Field.SERVER_URL, Field.TOPIC, Field.USERNAME, Field.PASSWORD)
                    }
                    touchedFields += Field.USER_TOPIC
                    _state.update { current ->
                        val local = NotificationConfig(
                            enabled = current.enabled,
                            serverUrl = current.serverUrl,
                            topic = current.topic,
                            username = current.username,
                            password = current.password,
                            followServer = true,
                            userTopic = current.userTopic,
                        )
                        val updated = followServerSettings(local, push) ?: local
                        val clearedCredentials = local.password.isNotEmpty() && updated.password.isEmpty()
                        current.copy(
                            discovering = false,
                            serverUrl = updated.serverUrl,
                            topic = updated.topic,
                            username = updated.username,
                            password = updated.password,
                            userTopic = push.userTopic?.trim().orEmpty(),
                            message = when {
                                !configured ->
                                    "The server has no ntfy push configured yet. Set it up in the server's Settings first."
                                clearedCredentials ->
                                    "Filled in from the server. Previous credentials were cleared; enter credentials for this subscription if needed."
                                !push.enabled -> "Filled in from the server. Note: push is disabled server-side."
                                else -> "Filled in from the server."
                            },
                        )
                    }
                }
                .onFailure {
                    _state.update {
                        it.copy(discovering = false, message = "Couldn't read push settings from the server.")
                    }
                }
        }
    }

    /** Persist the config and start/stop the listener. [enabled] reflects the switch. */
    fun commit(enabled: Boolean, onSaved: (Boolean) -> Unit) {
        touchedFields += Field.ENABLED
        persist(enabled, onSaved)
    }

    /** Save the current settings without changing whether alerts are enabled. */
    fun save(onSaved: (Boolean) -> Unit) {
        persist(null, onSaved)
    }

    private fun persist(requestedEnabled: Boolean?, onSaved: (Boolean) -> Unit) {
        val enabledBefore = _state.value.enabled
        if (requestedEnabled != null) {
            _state.update { it.copy(enabled = requestedEnabled && it.canEnable) }
        }
        viewModelScope.launch {
            // Wait for the saved settings so untouched fields are not saved as blanks.
            initialLoadJob.join()
            // A failed read is retried; if it still fails, save only when the
            // user has entered settings themselves (e.g. re-entering them after
            // the stored copy became unreadable), never a blank form.
            if (loadFailed && !loadSaved() && touchedFields.none { it != Field.ENABLED }) {
                _state.update {
                    it.copy(enabled = enabledBefore, message = "Couldn't read the saved alert settings. Try again.")
                }
                return@launch
            }
            val s = _state.value
            val previousEnabled = if (requestedEnabled != null) enabledBefore else s.enabled
            val config = NotificationConfig(
                enabled = (requestedEnabled ?: s.enabled) && s.canEnable,
                serverUrl = s.serverUrl,
                topic = s.topic,
                username = s.username,
                password = s.password,
                followServer = s.followServer,
                userTopic = s.userTopic,
            )
            _state.update { it.copy(enabled = config.enabled) }
            suspendRunCatching {
                store.save(config)
                PushController.sync(getApplication<Application>(), resync = true)
            }.onSuccess {
                onSaved(config.enabled)
            }.onFailure {
                Log.w(TAG, "Could not save the alert settings", it)
                _state.update { s -> s.copy(enabled = previousEnabled, message = "Couldn't save the alert settings. Try again.") }
            }
        }
    }

    private companion object {
        const val TAG = "NotificationsViewModel"
    }
}

/** A network failure reaching the server (not a server or sign-in refusal). */
private fun Throwable.isUnreachable(): Boolean =
    this is IOException && this !is CloudflareAccessRequiredException
