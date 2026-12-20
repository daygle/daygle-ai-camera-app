package com.daygle.aicamera.ui.library

import android.widget.Toast
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.ui.friendlyMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class RecordingSaveActions(
    private val scope: CoroutineScope,
    private val repository: CameraRepository,
) {
    val account = repository.account

    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message = _message.asStateFlow()

    fun consumeMessage() {
        _message.value = null
    }

    fun toggle(recording: Recording, onUpdated: (Boolean) -> Unit = {}) {
        val saved = recording.isSaved ?: return
        if (account.value?.isAdmin != true || _busy.value || (!saved && !recording.mediaReady)) return
        _busy.value = true
        scope.launch {
            try {
                repository.setRecordingSaved(recording.id, !saved)
                    .onSuccess { isSaved ->
                        onUpdated(isSaved)
                        _message.value = if (isSaved) "Saved to Saved Videos." else "Recording unsaved."
                    }
                    .onFailure { _message.value = "Couldn't update recording: ${it.friendlyMessage()}" }
            } finally {
                _busy.value = false
            }
        }
    }
}

@Composable
fun RecordingSaveButton(recording: Recording, enabled: Boolean, onClick: () -> Unit) {
    val saved = recording.isSaved ?: return
    if (!saved && !recording.mediaReady) return
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            imageVector = if (saved) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
            contentDescription = if (saved) "Unsave recording" else "Save recording",
        )
    }
}

@Composable
fun RecordingSaveMessages(actions: RecordingSaveActions) {
    val message by actions.message.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(message) {
        message?.let {
            Toast.makeText(context, it, Toast.LENGTH_SHORT).show()
            actions.consumeMessage()
        }
    }
}
