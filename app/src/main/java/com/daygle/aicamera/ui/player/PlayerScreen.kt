package com.daygle.aicamera.ui.player

import com.daygle.aicamera.ui.library.FalsePositiveMessages
import com.daygle.aicamera.ui.library.RecordingSaveButton
import com.daygle.aicamera.ui.library.RecordingSaveMessages
import com.daygle.aicamera.ui.components.FalsePositiveButton
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.Player
import androidx.media3.ui.PlayerView
import com.daygle.aicamera.R
import com.daygle.aicamera.data.model.Recording
import com.daygle.aicamera.data.model.aiDescription
import com.daygle.aicamera.data.model.aiTags
import com.daygle.aicamera.data.model.aiVerification
import com.daygle.aicamera.data.model.faceIdentities
import com.daygle.aicamera.data.model.linkedEvents
import com.daygle.aicamera.ui.LocalUse24Hour
import com.daygle.aicamera.ui.components.AiDescriptionText
import com.daygle.aicamera.ui.components.InsightChips
import com.daygle.aicamera.ui.formatDetectionSummary
import com.daygle.aicamera.ui.formatDuration
import com.daygle.aicamera.ui.formatEventLabel
import com.daygle.aicamera.ui.formatTimestamp
import com.daygle.aicamera.ui.ForceLandscape
import com.daygle.aicamera.ui.components.ErrorState
import com.daygle.aicamera.ui.HideSystemBars

private const val MIN_ZOOM = 1f
private const val MAX_ZOOM = 5f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlayerScreen(
    recordingId: Int,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PlayerViewModel = hiltViewModel()
) {
    val error by viewModel.error.collectAsStateWithLifecycle()
    val details by viewModel.details.collectAsStateWithLifecycle()
    val canMark by viewModel.falsePositives.canMark.collectAsStateWithLifecycle()
    val marking by viewModel.falsePositives.busy.collectAsStateWithLifecycle()
    FalsePositiveMessages(viewModel.falsePositives)
    val account by viewModel.recordingSave.account.collectAsStateWithLifecycle()
    val saving by viewModel.recordingSave.busy.collectAsStateWithLifecycle()
    RecordingSaveMessages(viewModel.recordingSave)
    val cameraNames by viewModel.cameraNames.collectAsStateWithLifecycle()
    val overlaySource by viewModel.overlay.collectAsStateWithLifecycle()
    val overlayEnabled by viewModel.overlayEnabled.collectAsStateWithLifecycle()
    val player = viewModel.player
    val overlay: @Composable () -> Unit = {
        overlaySource?.let { if (overlayEnabled) DetectionOverlay(it, player, Modifier.fillMaxSize()) }
    }

    // Stop playback when the app leaves the foreground; otherwise the player
    // keeps streaming audio off-screen and holds WAKE_MODE_NETWORK.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, player) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) player.pause()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var fullscreen by rememberSaveable { mutableStateOf(false) }

    if (fullscreen && error == null) {
        FullscreenPlayer(
            player = player,
            overlay = overlay,
            onExitFullscreen = { fullscreen = false },
        )
        return
    }

    Scaffold(
        modifier = modifier,
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        "Recording #$recordingId",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.Close, contentDescription = "Close")
                    }
                },
                actions = {
                    val recording = details
                    if (account?.isAdmin == true && recording != null) {
                        RecordingSaveButton(recording, enabled = !saving, onClick = viewModel::toggleSaved)
                    }
                    if (error == null) {
                        IconButton(onClick = viewModel::download) {
                            Icon(
                                imageVector = Icons.Filled.Download,
                                contentDescription = "Download",
                            )
                        }
                        IconButton(onClick = { fullscreen = true }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_fullscreen),
                                contentDescription = "Full screen",
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
    ) { padding ->
        val playbackError = error
        if (playbackError != null) {
            ErrorState(
                message = playbackError,
                onRetry = viewModel::retry,
                modifier = Modifier.padding(padding)
            )
        } else {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding),
                color = MaterialTheme.colorScheme.surface
            ) {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .aspectRatio(16f / 9f)
                            .background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        ZoomablePlayerSurface(player = player, overlay = overlay, modifier = Modifier.fillMaxSize())
                    }
                    if (overlaySource != null) {
                        FilterChip(
                            selected = overlayEnabled,
                            onClick = { viewModel.setOverlayEnabled(!overlayEnabled) },
                            label = { Text("Object overlay") },
                            leadingIcon = if (overlayEnabled) {
                                {
                                    Icon(
                                        Icons.Filled.Check,
                                        contentDescription = null,
                                        modifier = Modifier.size(FilterChipDefaults.IconSize),
                                    )
                                }
                            } else {
                                null
                            },
                            modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
                        )
                    }
                    details?.let {
                        ClipTimeline(
                            recording = it,
                            player = player,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 16.dp),
                        )
                        ClipDetails(it, cameraNames, canMark, marking, viewModel::setFalsePositive)
                    }
                }
            }
        }
    }
}

/**
 * What happened in the clip: when and where, what was detected, and what the
 * server's AI model made of it (description, tags, faces, alert verdict).
 */
@Composable
private fun ClipDetails(
    recording: Recording,
    cameraNames: Map<String, String>,
    canMarkFalsePositive: Boolean = false,
    marking: Boolean = false,
    onSetFalsePositive: (Boolean) -> Unit = {},
) {
    val use24Hour = LocalUse24Hour.current
    val linked = remember(recording) { recording.linkedEvents() }
    val description = remember(recording) { recording.aiDescription() }
    val aiTags = remember(recording) { recording.aiTags() }
    val faces = remember(recording) { recording.faceIdentities() }
    val verdict = remember(recording) { linked.firstNotNullOfOrNull { it.aiVerification() } }
    val detections = remember(recording) {
        (recording.detections + linked.flatMap { it.detections })
            .filter { it.label.isNotBlank() }
            .groupBy { it.label.lowercase() }
            .map { (_, grouped) ->
                // Keep the most confident entry, carrying over the motion share
                // when only another copy recorded it.
                val best = grouped.maxBy { it.confidence }
                best.copy(motionFraction = best.motionFraction ?: grouped.mapNotNull { it.motionFraction }.maxOrNull())
            }
            .sortedByDescending { it.confidence }
    }
    val alerted = remember(recording) { linked.any { it.alerted } }
    val zones = remember(recording) { recordingZoneNames(recording) }
    val cameraName = recording.cameraId?.let { cameraNames[it] }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            formatEventLabel(recording.topLabel ?: "Recording"),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Text(
            listOfNotNull(
                formatTimestamp(recording.startedAt, use24Hour),
                cameraName ?: recording.cameraId ?: recording.source,
                zones.takeIf { it.isNotEmpty() }?.let { "Zone: ${it.joinToString(", ")}" },
                recording.durationSeconds.takeIf { it > 0 }?.let { formatDuration(it) },
                if (alerted) "Alert sent" else null,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (detections.isNotEmpty()) {
            Text(
                formatDetectionSummary(detections),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        InsightChips(
            aiTags = aiTags,
            faces = faces,
            verification = verdict,
            falsePositive = recording.falsePositive,
            shownDetections = detections,
        )
        // Signed-in users, and only a clip with events: marking applies to them.
        if (canMarkFalsePositive && linked.isNotEmpty()) {
            FalsePositiveButton(
                marked = recording.falsePositive != null,
                busy = marking,
                onSet = onSetFalsePositive,
            )
        }
        if (description?.text != null) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "AI Description",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                    AiDescriptionText(description.text, expandable = false)
                }
            }
        }
    }
}

@Composable
private fun FullscreenPlayer(
    player: Player,
    overlay: @Composable () -> Unit,
    onExitFullscreen: () -> Unit,
) {
    // Rotate to landscape for a wide, immersive playback view.
    ForceLandscape()

    HideSystemBars()

    BackHandler(onBack = onExitFullscreen)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black),
        contentAlignment = Alignment.Center,
    ) {
        ZoomablePlayerSurface(player = player, overlay = overlay, modifier = Modifier.fillMaxSize())

        FilledTonalIconButton(
            onClick = onExitFullscreen,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .safeDrawingPadding()
                .padding(16.dp)
                .size(48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_fullscreen_exit),
                contentDescription = "Exit full screen",
                modifier = Modifier.size(24.dp),
            )
        }
    }
}

@Composable
private fun ZoomablePlayerSurface(
    player: Player,
    modifier: Modifier = Modifier,
    overlay: @Composable () -> Unit = {},
) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    Box(
        modifier = modifier
            .onSizeChanged { containerSize = it }
            .pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val newScale = (scale * zoom).coerceIn(MIN_ZOOM, MAX_ZOOM)
                    offset = if (newScale > MIN_ZOOM) {
                        // Keep the magnified video within the container bounds.
                        val maxX = (containerSize.width * (newScale - 1f)) / 2f
                        val maxY = (containerSize.height * (newScale - 1f)) / 2f
                        Offset(
                            (offset.x + pan.x).coerceIn(-maxX, maxX),
                            (offset.y + pan.y).coerceIn(-maxY, maxY),
                        )
                    } else {
                        Offset.Zero
                    }
                    scale = newScale
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        // The overlay shares the video's transform so boxes stay on their
        // objects while zoomed and panned.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationX = offset.x
                    translationY = offset.y
                },
        ) {
            AndroidView(
                factory = { ctx ->
                    (LayoutInflater.from(ctx)
                        .inflate(R.layout.view_zoomable_player, FrameLayout(ctx), false) as PlayerView).apply {
                        this.player = player
                    }
                },
                update = { it.player = player },
                onRelease = { it.player = null },
                modifier = Modifier.fillMaxSize(),
            )
            overlay()
        }
    }
}
