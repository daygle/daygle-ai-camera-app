package com.daygle.aicamera.ui

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import coil3.SingletonImageLoader
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.NotificationSettingsStore
import com.daygle.aicamera.data.suspendRunCatching
import com.daygle.aicamera.push.PushController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class StartDestination { LOADING, ONBOARDING, CONNECT, HOME }

@HiltViewModel
class RootViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CameraRepository,
    private val notificationSettings: NotificationSettingsStore,
) : ViewModel() {

    private val _start = MutableStateFlow(StartDestination.LOADING)
    val start: StateFlow<StartDestination> = _start.asStateFlow()

    /** The server's `#rrggbb` colours by label, for the lists. */
    val labelColors: StateFlow<Map<String, String>> = repository.labelColors

    /** Whether a saved connection was restored at launch. */
    private var hasConnection = false

    init {
        viewModelScope.launch {
            // A storage or Keystore failure must not leave the app on the
            // loading spinner forever; fall back to the connect screen.
            hasConnection = suspendRunCatching { repository.restore() }
                .onFailure { Log.w(TAG, "Could not restore the saved connection", it) }
                .getOrDefault(false)
            // If the flag cannot be read, skip onboarding rather than show it
            // on every launch.
            val needsOnboarding = !suspendRunCatching {
                repository.currentSettingsStore().isOnboardingDone()
            }.getOrDefault(true)
            _start.value = when {
                needsOnboarding -> StartDestination.ONBOARDING
                hasConnection -> StartDestination.HOME
                else -> StartDestination.CONNECT
            }
        }
    }

    fun onboardingComplete() {
        viewModelScope.launch {
            // If the flag can't be saved, onboarding shows again next launch;
            // that is no reason to crash now.
            suspendRunCatching { repository.currentSettingsStore().setOnboardingDone() }
                .onFailure { Log.w(TAG, "Could not save onboarding state", it) }
            // The session was already restored (and signed in) during init;
            // restoring again would only repeat the login round-trip.
            _start.value = if (hasConnection) StartDestination.HOME else StartDestination.CONNECT
        }
    }

    /**
     * Sign out: stop the alert listener and forget both the server connection
     * and its ntfy subscription. Clearing the subscription matters - otherwise
     * the boot receiver and keep-alive worker would restart the listener (with
     * the stored ntfy credentials) for a server the user has signed out of.
     * Cached snapshots go too: they are pictures from the user's cameras.
     */
    fun disconnect(onDone: () -> Unit) {
        PushController.stop(context)
        viewModelScope.launch {
            suspendRunCatching { notificationSettings.clear() }
                .onFailure { Log.w(TAG, "Could not clear the alert settings", it) }
            suspendRunCatching { repository.disconnect() }
                .onFailure { Log.w(TAG, "Could not sign out cleanly", it) }
            suspendRunCatching { clearImageCaches() }
                .onFailure { Log.w(TAG, "Could not clear the cached images", it) }
            _start.value = StartDestination.CONNECT
            onDone()
        }
    }

    private suspend fun clearImageCaches() = withContext(Dispatchers.IO) {
        val imageLoader = SingletonImageLoader.get(context)
        imageLoader.memoryCache?.clear()
        imageLoader.diskCache?.clear()
    }

    private companion object {
        const val TAG = "RootViewModel"
    }
}
