package com.sabeer.stagecalm

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.presagetech.smartspectra.CameraSelection
import com.presagetech.smartspectra.ProcessingStatus
import com.presagetech.smartspectra.SmartSpectraConfig
import com.presagetech.smartspectra.SmartSpectraSdk
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

private val StageOrange = Color(0xFFFF9500)
private val Ink = Color(0xFF000000)
private val Muted = Color(0xFF8E8E93)

private enum class ScreenState {
    Ready,
    Checking,
    CalmDown,
    ReadyToPresent,
    PermissionDenied,
    MissingKey,
    WaitingSignal,
    SdkError,
}

private data class UiState(
    val screen: ScreenState = ScreenState.Ready,
    val breathing: Int? = null,
    val heartbeat: Int? = null,
    val validationHint: String? = null,
    val errorMessage: String? = null,
    val running: Boolean = false,
    val starting: Boolean = false,
)

class MainActivity : ComponentActivity() {

    private val sdk by lazy { SmartSpectraSdk.shared }
    private val engine = CalmEngine()
    private var uiState by mutableStateOf(UiState())
    private var lastBreathing: Double? = null
    private var lastHeartbeat: Double? = null
    private var sessionStartedAtMillis: Long = 0L
    private var networkRetries: Int = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Official quickstart configuration. Only the breathing and cardio
        // bundles are requested. The five unavailable metrics named in the
        // Presage metrics docs are never requested; requesting any of them
        // makes start() fail.
        sdk.config.apiKey = BuildConfig.PRESAGE_API_KEY
        sdk.config.imageOutputEnabled = false
        // Privacy: Presage docs say telemetry is on by default and can be
        // disabled in config. HUSH turns it off, saves no video, and
        // stores no signal history. Internet is still used by the SDK to
        // authenticate the API key.
        sdk.config.enableTelemetry = false
        sdk.useCamera(CameraSelection.Front)
        sdk.config.requestedMetrics =
            SmartSpectraConfig.breathingMetrics + SmartSpectraConfig.cardioMetrics

        observeSdk()

        setContent {
            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
                    StageCalmScreen(
                        state = uiState,
                        onPreviewReady = { previewView ->
                            sdk.config.previewSurfaceProvider = previewView.surfaceProvider
                        },
                        onPlayPause = { toggleSession() },
                        onPermissionDenied = {
                            uiState = uiState.copy(screen = ScreenState.PermissionDenied)
                        },
                    )
                }
            }
        }
    }

    override fun onPause() {
        super.onPause()
        if (uiState.running) stopSession()
    }

    private fun observeSdk() {
        sdk.processingStatus.observe(this) { status ->
            val running = status == ProcessingStatus.RUNNING ||
                status == ProcessingStatus.STARTING
            uiState = uiState.copy(
                running = running,
                starting = status == ProcessingStatus.STARTING,
            )
            if (status == ProcessingStatus.ERROR && uiState.screen != ScreenState.MissingKey) {
                uiState = uiState.copy(screen = ScreenState.SdkError)
            }
        }

        sdk.validationStatus.observe(this) { status ->
            // Validation codes are matched by name so a new SDK code degrades
            // to the SDK hint text instead of breaking this screen.
            val code = status?.code?.name
            val hint = when (code) {
                null, "OK" -> null
                "NO_FACE_FOUND" -> "Show your face to the camera"
                "MULTIPLE_FACES_FOUND" -> "Only one person in frame"
                "FACE_NOT_CENTERED" -> "Center your face"
                "TOO_DARK" -> "Move to brighter light"
                "TOO_BRIGHT" -> "Reduce bright light behind you"
                "CHEST_NOT_VISIBLE" -> "Show face and upper chest"
                "FRAME_RATE_TOO_LOW" -> "Add light and hold phone still"
                "EXCESSIVE_MOTION" -> "Hold phone still"
                "FACE_TOO_CLOSE" -> "Move phone a little farther"
                "FACE_TOO_FAR", "FACE_SIZE_OUT_OF_RANGE" -> "Move phone a little closer"
                "FACE_TOO_HIGH" -> "Lower phone a little"
                "FACE_TOO_LOW" -> "Raise phone a little"
                "FACE_NOT_FORWARD" -> "Face the camera"
                "CAMERA_TUNING" -> "Camera is tuning, stay still"
                else -> status?.hint?.takeIf { it.isNotBlank() }
            }
            uiState = uiState.copy(validationHint = hint)
        }

        sdk.error.observe(this) { error ->
            if (error != null && uiState.running) {
                if (isNetworkError(error.message) && networkRetries < MAX_NETWORK_RETRIES) {
                    retryAfterNetworkDrop()
                } else {
                    uiState = uiState.copy(
                        screen = ScreenState.SdkError,
                        errorMessage = plainError(error.message),
                        running = false,
                        starting = false,
                    )
                }
            }
        }

        sdk.metrics.observe(this) { metrics ->
            if (metrics == null || !uiState.running) return@observe

            // Payloads may carry no new rate sample. Keep the last valid
            // value for display, per Presage guidance, and only feed real
            // new samples into the decision engine.
            var newBreathing: Double? = null
            var newHeartbeat: Double? = null

            if (metrics.hasBreathing()) {
                newBreathing = metrics.breathing.rateList
                    .lastOrNull { it.timestamp > 0 }
                    ?.value?.toDouble()
            }
            if (metrics.hasCardio()) {
                newHeartbeat = metrics.cardio.pulseRateList
                    .lastOrNull { it.timestamp > 0 }
                    ?.value?.toDouble()
            }

            if (newBreathing != null) lastBreathing = newBreathing
            if (newHeartbeat != null) lastHeartbeat = newHeartbeat

            if (newBreathing == null && newHeartbeat == null) return@observe

            val decision = engine.onSamples(
                breathingPerMinute = newBreathing ?: lastBreathing,
                heartbeatPerMinute = newHeartbeat ?: lastHeartbeat,
                nowMillis = System.currentTimeMillis(),
            )

            uiState = uiState.copy(
                screen = when (decision.phase) {
                    CalmPhase.Checking -> ScreenState.Checking
                    CalmPhase.CalmDown -> ScreenState.CalmDown
                    CalmPhase.ReadyToPresent -> ScreenState.ReadyToPresent
                },
                breathing = lastBreathing?.roundToInt(),
                heartbeat = lastHeartbeat?.roundToInt(),
            )

            if (decision.phase == CalmPhase.ReadyToPresent) {
                // The system has spoken. Stop the camera so the presenter
                // can walk on stage; keep the ready message on screen.
                stopSession(keepScreen = true)
            }
        }
    }

    private fun toggleSession() {
        // Camera startup takes a few seconds on small phones. A second tap
        // during startup stops processing before it completes, so ignore
        // taps until the SDK is fully running.
        if (uiState.starting) return
        if (uiState.running) {
            stopSession()
            return
        }
        startSession()
    }

    private fun startSession() {
        if (BuildConfig.PRESAGE_API_KEY.isBlank()) {
            uiState = uiState.copy(screen = ScreenState.MissingKey)
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            // The Compose permission launcher owns the system prompt; this
            // guard only protects against a stale granted state.
            uiState = uiState.copy(screen = ScreenState.PermissionDenied)
            return
        }

        engine.reset()
        lastBreathing = null
        lastHeartbeat = null
        networkRetries = 0
        sessionStartedAtMillis = System.currentTimeMillis()
        uiState = UiState(screen = ScreenState.Checking, running = true, starting = true)

        launchSdk()

        // Waiting-signal fallback: if no sample arrives, say what to fix
        // instead of leaving the user staring at dashes.
        lifecycleScope.launch {
            delay(WAITING_SIGNAL_TIMEOUT_MILLIS)
            if (uiState.running &&
                uiState.breathing == null &&
                uiState.heartbeat == null &&
                uiState.screen == ScreenState.Checking
            ) {
                uiState = uiState.copy(screen = ScreenState.WaitingSignal)
            }
        }
    }


    private fun launchSdk() {
        lifecycleScope.launch {
            runCatching { sdk.start() }
                .onFailure { error ->
                    if (!uiState.running) return@onFailure
                    if (isNetworkError(error.message) && networkRetries < MAX_NETWORK_RETRIES) {
                        retryAfterNetworkDrop()
                    } else {
                        uiState = uiState.copy(
                            screen = ScreenState.SdkError,
                            errorMessage = plainError(error.message),
                            running = false,
                            starting = false,
                        )
                    }
                }
        }
    }

    // Weak networks drop the Presage key check mid session. Try again by
    // itself a few times, keeping the numbers already on screen, instead
    // of stopping the whole check.
    private fun retryAfterNetworkDrop() {
        networkRetries += 1
        uiState = uiState.copy(
            screen = ScreenState.Checking,
            running = true,
            starting = true,
            validationHint = "Internet weak, trying again",
        )
        lifecycleScope.launch {
            delay(NETWORK_RETRY_DELAY_MILLIS)
            if (uiState.running) launchSdk()
        }
    }

    private fun stopSession(keepScreen: Boolean = false) {
        lifecycleScope.launch { runCatching { sdk.stop() } }
        engine.reset()
        lastBreathing = null
        lastHeartbeat = null
        uiState = if (keepScreen) {
            uiState.copy(running = false)
        } else {
            UiState()
        }
    }

    companion object {
        private const val WAITING_SIGNAL_TIMEOUT_MILLIS = 60_000L
        private const val MAX_NETWORK_RETRIES = 3
        private const val NETWORK_RETRY_DELAY_MILLIS = 4_000L
    }
}

@Composable
private fun StageCalmScreen(
    state: UiState,
    onPreviewReady: (PreviewView) -> Unit,
    onPlayPause: () -> Unit,
    onPermissionDenied: () -> Unit,
) {
    val context = LocalContext.current
    var permissionGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        permissionGranted = granted
        if (granted) onPlayPause() else onPermissionDenied()
    }

    val copy = screenCopy(state)

    Column(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            // Full screen self camera, like a live stream. The preview is
            // always visible while the camera is on; nothing is hidden.
            AndroidView(
                factory = { ctx ->
                    PreviewView(ctx).apply {
                        scaleType = PreviewView.ScaleType.FILL_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                        setBackgroundColor(android.graphics.Color.BLACK)
                        onPreviewReady(this)
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            // Functional scrims so white text stays readable over any face
            // or room. No decoration.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(170.dp)
                    .align(Alignment.TopCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.62f), Color.Transparent),
                        ),
                    ),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(240.dp)
                    .align(Alignment.BottomCenter)
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                        ),
                    ),
            )

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .padding(horizontal = 22.dp, vertical = 18.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "HUSH",
                        color = Color.White,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    LivePill(label = copy.liveLabel)
                }

                Spacer(modifier = Modifier.height(22.dp))
                Text(
                    text = copy.title,
                    color = Color.White,
                    fontSize = 29.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = copy.subtitle,
                    color = Color.White.copy(alpha = 0.84f),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                )

                Spacer(modifier = Modifier.weight(1f))

                // Breath indicator: smaller and lower, face stays clear.
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    BreathCircle(state = state.screen)
                }

                Spacer(modifier = Modifier.height(18.dp))
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    StatusPill(
                        status = if (state.running) state.validationHint ?: copy.status else copy.status,
                        next = if (state.running && state.validationHint != null) "Fix this" else copy.next,
                    )
                }
            }
        }

        BottomBar(
            breathing = state.breathing,
            heartbeat = state.heartbeat,
            running = state.running,
            playLabel = copy.playLabel,
            onPlayPause = {
                if (state.running || permissionGranted) {
                    onPlayPause()
                } else {
                    permissionLauncher.launch(Manifest.permission.CAMERA)
                }
            },
        )
    }

    DisposableEffect(Unit) {
        onDispose { }
    }
}

private data class ScreenCopy(
    val title: String,
    val subtitle: String,
    val status: String,
    val next: String,
    val liveLabel: String,
    val playLabel: String,
)

private fun screenCopy(state: UiState): ScreenCopy = when (state.screen) {
    ScreenState.Ready -> ScreenCopy(
        title = "Before you present.",
        subtitle = "Camera watches breathing and heartbeat. This app does not save video.",
        status = "Ready",
        next = "Tap play",
        liveLabel = "Camera",
        playLabel = "Start",
    )
    ScreenState.Checking -> ScreenCopy(
        title = "Checking your heartbeat.",
        subtitle = "Stay still. Breathe normally. Good light helps.",
        status = "Checking heartbeat",
        next = "Stay still",
        liveLabel = "Live",
        playLabel = "Stop",
    )
    ScreenState.CalmDown -> ScreenCopy(
        title = "Calm down.",
        subtitle = "Heartbeat is fast. Follow the circle until the system says ready.",
        status = "Heartbeat fast",
        next = "Calm down",
        liveLabel = "Live",
        playLabel = "Stop",
    )
    ScreenState.ReadyToPresent -> ScreenCopy(
        title = "You can start your presentation.",
        subtitle = "Heartbeat is okay. Breathing is calm.",
        status = "Heartbeat okay",
        next = "Start now",
        liveLabel = "Done",
        playLabel = "Again",
    )
    ScreenState.PermissionDenied -> ScreenCopy(
        title = "Camera permission needed.",
        subtitle = "HUSH needs the front camera to check breathing and heartbeat. Tap play and allow camera.",
        status = "Camera blocked",
        next = "Allow camera",
        liveLabel = "Camera",
        playLabel = "Start",
    )
    ScreenState.MissingKey -> ScreenCopy(
        title = "Add your Presage key.",
        subtitle = "This build has no API key. Add PRESAGE_API_KEY in local.properties, then build again. See README.",
        status = "Setup needed",
        next = "Add key",
        liveLabel = "Setup",
        playLabel = "Start",
    )
    ScreenState.WaitingSignal -> ScreenCopy(
        title = "No signal yet.",
        subtitle = "Face the camera in good light. Show face and upper chest, hold phone still.",
        status = "Waiting for signal",
        next = "Fix light and framing",
        liveLabel = "Live",
        playLabel = "Stop",
    )
    ScreenState.SdkError -> ScreenCopy(
        title = "Something stopped.",
        subtitle = state.errorMessage?.takeIf { it.isNotBlank() }
            ?: "Check light, framing and internet, then tap play again.",
        status = "Stopped",
        next = "Tap play again",
        liveLabel = "Camera",
        playLabel = "Start",
    )
}

@Composable
private fun LivePill(label: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.34f))
            .border(1.dp, Color.White.copy(alpha = 0.2f), RoundedCornerShape(50))
            .padding(horizontal = 11.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(
            modifier = Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(StageOrange),
        )
        Text(text = label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun BreathCircle(state: ScreenState) {
    val breathing = state == ScreenState.Checking ||
        state == ScreenState.CalmDown ||
        state == ScreenState.WaitingSignal

    var breatheIn by remember { mutableStateOf(true) }
    LaunchedEffect(breathing) {
        if (!breathing) return@LaunchedEffect
        while (true) {
            delay(4_000L)
            breatheIn = !breatheIn
        }
    }

    val transition = rememberInfiniteTransition(label = "breath")
    val animatedScale by transition.animateFloat(
        initialValue = 0.84f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4_000),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "breathScale",
    )
    val scale = if (breathing) animatedScale else 1f

    val ready = state == ScreenState.ReadyToPresent
    Box(
        modifier = Modifier
            .size(118.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(
                if (ready) StageOrange else Color.Black.copy(alpha = 0.22f),
            )
            .border(
                width = 2.dp,
                color = if (breathing || ready) StageOrange else Color.White.copy(alpha = 0.55f),
                shape = CircleShape,
            )
            .semantics {
                contentDescription = when {
                    ready -> "Ready. You can start your presentation."
                    breathing -> if (breatheIn) "Breathe in" else "Breathe out"
                    else -> "Ready. Tap play."
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (ready) {
                Box(
                    modifier = Modifier
                        .size(28.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "✓",
                        color = StageOrange,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
                Spacer(modifier = Modifier.height(5.dp))
            }
            Text(
                text = when {
                    ready -> "Start now"
                    breathing -> if (breatheIn) "Breathe in" else "Breathe out"
                    else -> "Ready"
                },
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
            Text(
                text = when {
                    ready -> "System says ready"
                    breathing -> "Slow and soft"
                    else -> "Tap play"
                },
                color = Color.White.copy(alpha = 0.78f),
                fontSize = 12.sp,
            )
        }
    }
}

@Composable
private fun StatusPill(status: String, next: String) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color.Black.copy(alpha = 0.36f))
            .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(50))
            .padding(horizontal = 13.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(StageOrange),
        )
        Text(text = status, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text(text = next, color = Color.White.copy(alpha = 0.72f), fontSize = 14.sp)
    }
}

@Composable
private fun BottomBar(
    breathing: Int?,
    heartbeat: Int?,
    running: Boolean,
    playLabel: String,
    onPlayPause: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Color.White)
            .padding(horizontal = 22.dp, vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Metric(
            label = "Breathing",
            unit = "breaths",
            value = breathing,
            modifier = Modifier.weight(1f),
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .size(68.dp)
                    .clip(CircleShape)
                    .background(StageOrange)
                    .clickable { onPlayPause() }
                    .semantics {
                        contentDescription = if (running) "Stop camera" else "Start camera"
                    },
                contentAlignment = Alignment.Center,
            ) {
                // Apple style solid play and pause symbols, drawn as simple
                // shapes so no icon font or cartoon asset is needed.
                if (running) {
                    Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        Box(
                            modifier = Modifier
                                .size(width = 7.dp, height = 24.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White),
                        )
                        Box(
                            modifier = Modifier
                                .size(width = 7.dp, height = 24.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color.White),
                        )
                    }
                } else {
                    Text(
                        text = "▶",
                        color = Color.White,
                        fontSize = 25.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = playLabel,
                color = Muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Metric(
            label = "Heartbeat",
            unit = "beats",
            value = heartbeat,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun Metric(label: String, unit: String, value: Int?, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = label.uppercase(),
            color = Muted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value?.toString() ?: "--",
                color = Ink,
                fontSize = 24.sp,
                fontWeight = FontWeight.Light,
            )
            Text(
                text = " $unit",
                color = Muted,
                fontSize = 12.sp,
                modifier = Modifier.padding(bottom = 3.dp),
            )
        }
        Text(
            text = "in one minute",
            color = Muted,
            fontSize = 10.sp,
        )
    }
}

private fun isNetworkError(message: String?): Boolean {
    val text = message.orEmpty().lowercase()
    return "network" in text || "internet" in text || "connection" in text
}

private fun plainError(message: String?): String {
    val text = message.orEmpty().lowercase()
    return when {
        isNetworkError(message) ->
            "Internet is weak. Keep data on, then tap Start again."
        "auth" in text || "401" in text || "403" in text || "subscription" in text ->
            "Key check failed. Keep internet on, then tap Start again."
        else -> "Check light, framing and internet, then tap Start again."
    }
}
