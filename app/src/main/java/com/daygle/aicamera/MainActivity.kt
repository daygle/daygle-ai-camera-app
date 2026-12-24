package com.daygle.aicamera

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.daygle.aicamera.push.NtfyService
import com.daygle.aicamera.ui.DaygleNavHost
import com.daygle.aicamera.ui.theme.DaygleTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    /** Event id from a tapped push alert, consumed by [DaygleNavHost]. */
    private val _snapshotEventId = MutableStateFlow<Int?>(null)
    val snapshotEventId: StateFlow<Int?> = _snapshotEventId.asStateFlow()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only on a fresh start. After the system kills and restores the app it
        // hands back the original intent, event id included, which would open
        // an alert the user has already seen.
        if (savedInstanceState == null) consumeSnapshotIntent(intent)
        enableEdgeToEdge()
        setContent {
            DaygleTheme {
                DaygleNavHost(
                    snapshotEventId = snapshotEventId,
                    onSnapshotEventConsumed = { _snapshotEventId.value = null },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeSnapshotIntent(intent)
    }

    /** Read the event id carried by a push-alert tap. */
    private fun consumeSnapshotIntent(intent: Intent?) {
        if (intent == null) return
        // Reopened from Recents: the task's original intent again, not a new tap.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        val eventId = intent.getIntExtra(NtfyService.EXTRA_EVENT_ID, -1)
        if (eventId > 0) _snapshotEventId.value = eventId
    }
}
