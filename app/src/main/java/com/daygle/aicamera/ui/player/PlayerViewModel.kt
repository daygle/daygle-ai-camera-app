package com.daygle.aicamera.ui.player

import android.content.Context
import android.util.Log
import androidx.annotation.OptIn
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.daygle.aicamera.data.AppPreferencesStore
import com.daygle.aicamera.data.CameraRepository
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.suspendRunCatching
import com.daygle.aicamera.ui.library.FalsePositiveActions
import com.daygle.aicamera.ui.library.RecordingSaveActions
import com.daygle.aicamera.util.FileDownloader
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel
class PlayerViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repository: CameraRepository,
    private val prefs: AppPreferencesStore,
    savedStateHandle: SavedStateHandle
) : ViewModel() {

    private val recordingId: Int = savedStateHandle.get<Int>("recordingId") ?: 0

    /** Clip metadata (detections, AI description and tags, faces); null until loaded or if unavailable. */
    private val _details = MutableStateFlow<Recording?>(null)
    val details: StateFlow<Recording?> = _details.asStateFlow()

    private val _overlayBase = MutableStateFlow<OverlaySource?>(null)

    /** Camera zones the clip's detections fell in; empty until loaded. */
    private val _zoneNames = MutableStateFlow<List<String>>(emptyList())
    val zoneNames: StateFlow<List<String>> = _zoneNames.asStateFlow()

    /** Labels the cameras act on (null until loaded, or for non-admin users: no filter). */
    private val _labelFilter = MutableStateFlow<Set<String>?>(null)

    /** Per-label box colours set on the server (empty until loaded, or on older servers). */
    private val _boxColors = MutableStateFlow<Map<String, Int>>(emptyMap())

    /** What the object overlay draws for this clip; null when it has no boxes. */
    val overlay: StateFlow<OverlaySource?> = combine(_overlayBase, _labelFilter, _boxColors) { base, labels, colors ->
        base?.copy(labelFilter = labels, boxColors = colors)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Whether object boxes are drawn over playback (remembered across clips). */
    val overlayEnabled: StateFlow<Boolean> = prefs.playbackOverlay
        .stateIn(viewModelScope, SharingStarted.Eagerly, true)

    /** Camera id -> display name lookup, populated once cameras are loaded. */
    private val _cameraNames = MutableStateFlow<Map<String, String>>(emptyMap())
    val cameraNames: StateFlow<Map<String, String>> = _cameraNames.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    @OptIn(UnstableApi::class)
    val player: ExoPlayer = createPlayer()

    private val downloader = FileDownloader(context, repository.httpClient())

    init {
        preparePlayer()
        loadDetails()
        loadCameraNames()
        loadLabelFilter()
        loadBoxColors()
    }

    /**
     * Best effort: the overlay box colours set on the server's Objects page,
     * so boxes match the web player. Older servers answer 404 and the
     * overlay keeps its default colours.
     */
    private fun loadBoxColors() {
        viewModelScope.launch {
            repository.overlayBoxColors()
                .onSuccess { _boxColors.value = parseOverlayBoxColors(it) }
                .onFailure { Log.d(TAG, "Overlay box colours unavailable", it) }
        }
    }

    /**
     * Best effort: the settings are admin only, so a viewer skips the request
     * (it would only be refused) and the overlay draws every label.
     */
    private fun loadLabelFilter() {
        viewModelScope.launch {
            if (!repository.isAdmin()) return@launch
            val settings = repository.systemSettings().getOrNull() ?: return@launch
            // Without the groups a rule for "animal" would hide the cat it is
            // for, so the overlay then keeps drawing every label.
            val groups = repository.labelGroups().getOrNull() ?: return@launch
            _labelFilter.value = configuredOverlayLabels(settings, groups)
        }
    }

    /** Best-effort camera name lookup; playback works without it. */
    private fun loadCameraNames() {
        viewModelScope.launch {
            repository.cameras().onSuccess { cameras ->
                _cameraNames.value = cameras.associate { it.id to it.displayName }
            }
        }
    }

    private fun loadDetails() {
        if (recordingId <= 0) return
        viewModelScope.launch {
            // Best effort: playback works without the details panel.
            repository.recording(recordingId).onSuccess { recording ->
                _details.value = recording
                // A long clip's track holds thousands of detections: decode it
                // once, and off the main thread.
                val (overlay, zones) = withContext(Dispatchers.Default) {
                    val track = parseDetectionTrack(recording.track)
                    overlaySource(recording, track) to recordingZoneNames(recording, track)
                }
                _overlayBase.value = overlay
                _zoneNames.value = zones
            }
        }
    }

    /** Mark every event in this clip a false positive (or real). */
    val falsePositives = FalsePositiveActions(viewModelScope, repository)

    fun setFalsePositive(falsePositive: Boolean) {
        if (recordingId <= 0) return
        falsePositives.markRecording(recordingId, falsePositive) { updated ->
            _details.update { current -> updated.copy(isSaved = current?.isSaved ?: updated.isSaved) }
        }
    }

    val recordingSave = RecordingSaveActions(viewModelScope, repository)

    fun toggleSaved() {
        val recording = _details.value ?: return
        recordingSave.toggle(recording) { value ->
            _details.update { it?.copy(isSaved = value) }
        }
    }

    fun setOverlayEnabled(enabled: Boolean) {
        viewModelScope.launch {
            // A failed preference write must not crash playback; the chip
            // already reflects the choice for this clip.
            suspendRunCatching { prefs.setPlaybackOverlay(enabled) }
                .onFailure { Log.w(TAG, "Could not save the overlay preference", it) }
        }
    }

    /** Save the current recording's MP4 to the device's downloads. */
    fun download() {
        if (recordingId <= 0) return
        val url = repository.recordingDownloadUrl(recordingId) ?: return
        viewModelScope.launch {
            downloader.downloadFile(url, "recording-$recordingId.mp4", "video/mp4")
        }
    }

    @OptIn(UnstableApi::class)
    private fun createPlayer(): ExoPlayer {
        // The server converts an H.265 clip to H.264 on its first play (event
        // clips are usually converted in the background beforehand, continuous
        // chunks are not), and answers only once the copy is written. Allow
        // for that instead of the API client's 30 s read timeout.
        val streamClient = repository.httpClient().newBuilder()
            .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()
        val dataSourceFactory = OkHttpDataSource.Factory(streamClient)
        val renderersFactory = DefaultRenderersFactory(context)
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .setEnableDecoderFallback(true)

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
            .build()

        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .apply {
                addListener(object : Player.Listener {
                    override fun onPlayerError(playbackError: PlaybackException) {
                        val message = playbackErrorMessage(playbackError)
                        _error.update { message }
                    }
                })
            }
    }

    private fun preparePlayer() {
        val streamUrl = repository.recordingStreamUrl(recordingId)
        if (streamUrl != null) {
            player.setMediaItem(MediaItem.fromUri(streamUrl))
            player.prepare()
            player.playWhenReady = true
        } else {
            _error.update { "This recording can't be played right now." }
        }
    }

    fun retry() {
        _error.update { null }
        player.stop()
        player.clearMediaItems()
        preparePlayer()
    }

    @OptIn(UnstableApi::class)
    private fun playbackErrorMessage(error: PlaybackException): String {
        when ((error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode) {
            415 -> return "The server could not convert this recording into a playable video."
            404 -> return "This recording's video file is no longer on the server."
        }
        return when (error.errorCode) {
            PlaybackException.ERROR_CODE_DECODING_FAILED ->
                "Video decoding failed. The resolution might be too high for this device."
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ->
                "Network connection failed. Check your server address."
            else -> "Playback error: ${error.localizedMessage}"
        }
    }

    private companion object {
        const val TAG = "PlayerViewModel"

        /** Long enough for the server to finish a first-play H.265 conversion. */
        const val STREAM_READ_TIMEOUT_SECONDS = 180L
    }

    override fun onCleared() {
        player.release()
    }
}
