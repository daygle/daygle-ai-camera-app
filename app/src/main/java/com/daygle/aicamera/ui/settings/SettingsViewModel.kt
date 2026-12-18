package com.daygle.aicamera.ui.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.daygle.aicamera.data.AppPreferencesStore
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.SettingsStore
import com.daygle.aicamera.data.ThemeMode
import com.daygle.aicamera.data.suspendRunCatching
import com.daygle.aicamera.ui.HomeTab
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val themeMode: String = "system",
    val use24Hour: Boolean = false,
    val refreshIntervalMs: Long = 1000L,
    /** The server this app is currently signed in to, shown in the Account card. */
    val serverLabel: String = "",
    val navItems: List<HomeTab> = HomeTab.entries,
) {
    val themeLabel: String get() = when (themeMode) {
        "dark" -> "Dark Mode"
        "light" -> "Light Mode"
        else -> "System Default"
    }

    val refreshLabel: String get() = when (refreshIntervalMs) {
        500L -> "Fast (500 ms)"
        1000L -> "Balanced (1 s)"
        else -> "Smooth (2 s)"
    }
}

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val prefs: AppPreferencesStore,
    private val settingsStore: SettingsStore,
    private val repository: CameraRepository,
) : ViewModel() {

    private val _state = MutableStateFlow(SettingsUiState())
    val state: StateFlow<SettingsUiState> = _state.asStateFlow()

    /**
     * Whether the signed-in account is an admin. Admin-only items (alert
     * recipients, server stats) stay hidden until the server confirms it.
     */
    val isAdmin: StateFlow<Boolean> = repository.account
        .map { it?.isAdmin == true }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), repository.account.value?.isAdmin == true)

    /** Preferences the user changed before the initial load finished. */
    private val dirtyPrefs = mutableSetOf<String>()

    init {
        // The role can change on the server (an admin edits this account), so
        // re-check whenever Settings opens.
        viewModelScope.launch { repository.refreshAccount() }
        // Follow the saved connection so the server label updates after the
        // address changes on the Server Details screen.
        viewModelScope.launch {
            settingsStore.connection
                .catch { Log.w(TAG, "Could not read the saved connection", it) }
                .collect { connection ->
                    _state.update { it.copy(serverLabel = connection.baseUrl.toServerLabel()) }
                }
        }
        viewModelScope.launch {
            // A storage/Keystore failure must not crash Settings: show the
            // defaults and an empty server label instead. Do not overwrite a
            // preference the user already changed while this load was running.
            suspendRunCatching {
                val savedNav = HomeTab.parse(prefs.currentNavItems())
                val themeMode = prefs.currentThemeMode().key
                val use24Hour = prefs.currentUse24Hour()
                val refreshIntervalMs = prefs.currentRefreshIntervalMs()
                _state.update {
                    it.copy(
                        themeMode = if (PREFS_THEME in dirtyPrefs) it.themeMode else themeMode,
                        use24Hour = if (PREFS_24H in dirtyPrefs) it.use24Hour else use24Hour,
                        refreshIntervalMs = if (PREFS_REFRESH in dirtyPrefs) it.refreshIntervalMs else refreshIntervalMs,
                        navItems = if (PREFS_NAV in dirtyPrefs) it.navItems else savedNav,
                    )
                }
            }.onFailure { Log.w(TAG, "Could not read the saved preferences", it) }
        }
    }

    fun setTheme(mode: String) {
        dirtyPrefs += PREFS_THEME
        _state.update { it.copy(themeMode = mode) }
        savePreference { prefs.setThemeMode(ThemeMode.fromKey(mode)) }
    }

    fun setUse24Hour(value: Boolean) {
        dirtyPrefs += PREFS_24H
        _state.update { it.copy(use24Hour = value) }
        savePreference { prefs.setUse24Hour(value) }
    }

    fun setRefreshInterval(ms: Long) {
        dirtyPrefs += PREFS_REFRESH
        _state.update { it.copy(refreshIntervalMs = ms) }
        savePreference { prefs.setRefreshIntervalMs(ms) }
    }

    fun moveNavItem(index: Int, up: Boolean) {
        val current = _state.value.navItems.toMutableList()
        val target = if (up) index - 1 else index + 1
        if (target in current.indices) {
            val item = current.removeAt(index)
            current.add(target, item)
            updateNavItems(current)
        }
    }

    /** Show or hide a tab. Settings can't be hidden (see [HomeTab.parse]). */
    fun toggleNavItem(tab: HomeTab) {
        if (tab == HomeTab.Settings) return
        val current = _state.value.navItems
        updateNavItems(if (tab in current) current - tab else current + tab)
    }

    private fun updateNavItems(items: List<HomeTab>) {
        dirtyPrefs += PREFS_NAV
        _state.update { it.copy(navItems = items) }
        savePreference { prefs.setNavItems(items.joinToString(",") { it.name }) }
    }

    /**
     * Persist a preference on the view model's scope. A failed write (disk
     * full, I/O error) must not crash Settings: the in-memory state already
     * shows the new value for this session.
     */
    private fun savePreference(block: suspend () -> Unit) {
        viewModelScope.launch {
            suspendRunCatching { block() }
                .onFailure { Log.w(TAG, "Could not save an app preference", it) }
        }
    }

    private companion object {
        const val TAG = "SettingsViewModel"
        const val PREFS_THEME = "theme"
        const val PREFS_24H = "use24h"
        const val PREFS_REFRESH = "refresh"
        const val PREFS_NAV = "nav"
    }
}

/** Reduce a stored base URL to a compact host[:port] label for display. */
private fun String.toServerLabel(): String {
    val trimmed = trim()
    if (trimmed.isEmpty()) return ""
    val withoutScheme = trimmed.substringAfter("://", trimmed)
    return withoutScheme.substringBefore('/').ifBlank { trimmed }
}
