package com.alad.app.core.service

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.alad.app.R
import com.alad.app.core.audio.shizuku.ShizukuHelper
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.data.repository.DubbingSessionRepository
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.ALADTheme
import com.alad.app.ui.theme.OverlayCinemaColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class OverlayWidgetService : LifecycleService() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    companion object {
        val isWidgetActive = MutableStateFlow(false)
    }

    private lateinit var windowManager: WindowManager
    private lateinit var controllerComposeView: ComposeView
    private lateinit var subtitleComposeView: ComposeView

    private var controllerParams: WindowManager.LayoutParams? = null
    private var subtitleParams: WindowManager.LayoutParams? = null
    private var isControllerViewAttached = false
    private var isSubtitleViewAttached = false

    private val savedStateRegistryOwner by lazy { ServiceSavedStateRegistryOwner(this) }
    private val viewModelStoreOwner by lazy { ServiceViewModelStoreOwner() }

    private fun screenMetrics(): Pair<Int, Int> {
        val dm = resources.displayMetrics
        return dm.widthPixels.coerceAtLeast(320) to dm.heightPixels.coerceAtLeast(320)
    }

    private fun clampControllerParams(p: WindowManager.LayoutParams) {
        val (sw, sh) = screenMetrics()
        val marginX = (sw * 0.82f).toInt().coerceAtLeast(48)
        val marginY = (sh * 0.86f).toInt().coerceAtLeast(80)
        p.x = p.x.coerceIn(0, marginX)
        p.y = p.y.coerceIn(0, marginY)
    }

    private fun clampSubtitleParams(p: WindowManager.LayoutParams) {
        val (sw, sh) = screenMetrics()
        val maxOffsetX = (sw * 0.30f).toInt()
        val maxOffsetY = (sh * 0.72f).toInt().coerceAtLeast(60)
        p.x = p.x.coerceIn(-maxOffsetX, maxOffsetX)
        p.y = p.y.coerceIn(16, maxOffsetY)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (isControllerViewAttached) {
            controllerParams?.let { p ->
                clampControllerParams(p)
                try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
            }
        }
        if (isSubtitleViewAttached) {
            subtitleParams?.let { p ->
                clampSubtitleParams(p)
                try { windowManager.updateViewLayout(subtitleComposeView, p) } catch (_: Exception) {}
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_NOT_STICKY
    }

    override fun onCreate() {
        super.onCreate()
        if (!Settings.canDrawOverlays(this)) {
            android.util.Log.w("OverlayWidgetService", "Overlay permission missing; stopping service")
            isWidgetActive.value = false
            stopSelf()
            return
        }
        isWidgetActive.value = true
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val initiallyInForeground = DubbingSessionRepository.isAppInForeground.value

        // 1. Controller Pill Window Params — explicit Gravity.LEFT so RTL never reverses horizontal drag
        controllerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            if (initiallyInForeground) {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            } else {
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            },
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.LEFT
            x = 24
            y = 220
        }

        // 2. Subtitle Window Params (Bottom-center draggable, touch-through when locked)
        subtitleParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            x = 0
            y = 90
        }

        val prefsRepo = UserPreferencesRepository(applicationContext)

        // Setup Controller ComposeView (Always Cinema Dark decoupled from App Light Mode)
        controllerComposeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            visibility = if (initiallyInForeground) View.GONE else View.VISIBLE
            setContent {
                ALADTheme(darkTheme = true) {
                    FloatingControllerCapsule(
                        onDrag = { dx, dy ->
                            controllerParams?.let { p ->
                                p.x += dx.toInt()
                                p.y += dy.toInt()
                                clampControllerParams(p)
                                try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
                            }
                        },
                        onDragEnd = {
                            controllerParams?.let { p ->
                                lifecycleScope.launch {
                                    prefsRepo.updateOverlayControllerPos(p.x, p.y)
                                }
                            }
                        },
                        onSnapToEdge = {
                            controllerParams?.let { p ->
                                p.x = 0
                                clampControllerParams(p)
                                try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
                            }
                        },
                        onClose = {
                            lifecycleScope.launch {
                                try {
                                    prefsRepo.updateOverlayEnabled(false)
                                } catch (e: Exception) {
                                    android.util.Log.w("OverlayWidgetService", "Failed to persist overlay close", e)
                                } finally {
                                    stopSelf()
                                }
                            }
                        },
                        onToggleMute = {
                            if (DubbingSessionRepository.dubbingMode.value == UserPreferencesRepository.MODE_SUBTITLE_ONLY) {
                                DubbingSessionRepository.setDubbingMuted(false)
                                DubbingSessionRepository.setDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                lifecycleScope.launch {
                                    try {
                                        prefsRepo.updateDubbingMuted(false)
                                        prefsRepo.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                    } catch (e: Exception) {
                                        android.util.Log.w("OverlayWidgetService", "Failed to switch mode to HYBRID on unmute", e)
                                    }
                                }
                                Toast.makeText(
                                    this@OverlayWidgetService,
                                    getString(R.string.overlay_voice_switched_to_hybrid),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                DubbingSessionRepository.toggleDubbingMute()
                                val nowMuted = DubbingSessionRepository.isDubbingMuted.value
                                lifecycleScope.launch {
                                    try {
                                        prefsRepo.updateDubbingMuted(nowMuted)
                                    } catch (e: Exception) {
                                        android.util.Log.w("OverlayWidgetService", "Failed to persist dubbing mute", e)
                                    }
                                }
                            }
                        },
                        onToggleSubtitle = {
                            if (DubbingSessionRepository.dubbingMode.value == UserPreferencesRepository.MODE_AUDIO_ONLY) {
                                DubbingSessionRepository.setDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                                lifecycleScope.launch {
                                    try {
                                        prefsRepo.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                    } catch (e: Exception) {
                                        android.util.Log.w("OverlayWidgetService", "Failed to switch mode to HYBRID", e)
                                    }
                                }
                                Toast.makeText(
                                    this@OverlayWidgetService,
                                    getString(R.string.overlay_switched_to_hybrid),
                                    Toast.LENGTH_SHORT
                                ).show()
                            } else {
                                DubbingSessionRepository.toggleSubtitleOverlayVisibility()
                            }
                        },
                        onToggleLock = {
                            DubbingSessionRepository.toggleSubtitleLocked()
                            val locked = DubbingSessionRepository.isSubtitleLocked.value
                            Toast.makeText(
                                this@OverlayWidgetService,
                                getString(if (locked) R.string.overlay_locked_hint else R.string.overlay_unlocked_hint),
                                Toast.LENGTH_SHORT
                            ).show()
                        },
                        onToggle = { isCurrentlyRunning ->
                            if (isCurrentlyRunning) {
                                val intent = Intent(this@OverlayWidgetService, AudioDubbingForegroundService::class.java).apply {
                                    action = AudioDubbingForegroundService.ACTION_STOP
                                }
                                startService(intent)
                            } else {
                                lifecycleScope.launch {
                                    val apiKey = prefsRepo.apiKeyFlow.first().trim()
                                    if (apiKey.isEmpty()) {
                                        Toast.makeText(
                                            this@OverlayWidgetService,
                                            getString(R.string.api_key_required_toast),
                                            Toast.LENGTH_LONG
                                        ).show()
                                        val settingsIntent = Intent(
                                            this@OverlayWidgetService,
                                            com.alad.app.MainActivity::class.java
                                        ).apply {
                                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                                                Intent.FLAG_ACTIVITY_CLEAR_TOP or
                                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                                            putExtra(com.alad.app.MainActivity.EXTRA_OPEN_SETTINGS, true)
                                        }
                                        startActivity(settingsIntent)
                                        return@launch
                                    }

                                    val captureMode = prefsRepo.captureModeFlow.first()
                                    if (captureMode == UserPreferencesRepository.CAPTURE_MODE_AUTO && ShizukuHelper.hasPermission()) {
                                        val intent = Intent(this@OverlayWidgetService, AudioDubbingForegroundService::class.java).apply {
                                            action = AudioDubbingForegroundService.ACTION_START_SHIZUKU
                                        }
                                        ContextCompat.startForegroundService(this@OverlayWidgetService, intent)
                                    } else {
                                        val intent = Intent(this@OverlayWidgetService, com.alad.app.TransparentCaptureActivity::class.java).apply {
                                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        }
                                        startActivity(intent)
                                    }
                                }
                            }
                        }
                    )
                }
            }
        }
        controllerComposeView.setViewTreeLifecycleOwner(this)
        controllerComposeView.setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
        controllerComposeView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)

        // Setup Subtitle ComposeView (Always Cinema Dark decoupled from App Light Mode)
        subtitleComposeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            visibility = View.GONE
            setContent {
                ALADTheme(darkTheme = true) {
                    FloatingCinemaSubtitles(
                        onDrag = { dx, dy ->
                            subtitleParams?.let { p ->
                                p.x += dx.toInt()
                                p.y -= dy.toInt()
                                clampSubtitleParams(p)
                                try { windowManager.updateViewLayout(subtitleComposeView, p) } catch (_: Exception) {}
                            }
                        },
                        onDragEnd = {
                            subtitleParams?.let { p ->
                                lifecycleScope.launch {
                                    prefsRepo.updateOverlaySubtitlePos(p.x, p.y)
                                }
                            }
                        }
                    )
                }
            }
        }
        subtitleComposeView.setViewTreeLifecycleOwner(this)
        subtitleComposeView.setViewTreeSavedStateRegistryOwner(savedStateRegistryOwner)
        subtitleComposeView.setViewTreeViewModelStoreOwner(viewModelStoreOwner)

        try {
            windowManager.addView(controllerComposeView, controllerParams)
            isControllerViewAttached = true
        } catch (e: Exception) {
            android.util.Log.e("OverlayWidgetService", "Error attaching controller overlay view", e)
            isWidgetActive.value = false
            stopSelf()
            return
        }
        try {
            windowManager.addView(subtitleComposeView, subtitleParams)
            isSubtitleViewAttached = true
        } catch (e: Exception) {
            android.util.Log.e("OverlayWidgetService", "Error initially attaching subtitle view", e)
        }

        // Restore persisted positions (clamped safely to current screen bounds) & live subtitle styling
        lifecycleScope.launch {
            try {
                val ctrlX = prefsRepo.overlayCtrlXFlow.first()
                val ctrlY = prefsRepo.overlayCtrlYFlow.first()
                controllerParams?.let { p ->
                    p.x = ctrlX
                    p.y = ctrlY
                    clampControllerParams(p)
                    windowManager.updateViewLayout(controllerComposeView, p)
                }

                val subX = prefsRepo.overlaySubXFlow.first()
                val subY = prefsRepo.overlaySubYFlow.first()
                if (isSubtitleViewAttached) {
                    subtitleParams?.let { p ->
                        p.x = subX
                        p.y = subY
                        clampSubtitleParams(p)
                        windowManager.updateViewLayout(subtitleComposeView, p)
                    }
                }

                DubbingSessionRepository.setSubtitleFontSize(prefsRepo.subtitleFontSizeFlow.first())
                DubbingSessionRepository.setSubtitleBgAlpha(prefsRepo.subtitleBgAlphaFlow.first())
                DubbingSessionRepository.setSubtitleWidthDp(prefsRepo.subtitleWidthDpFlow.first())
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to restore overlay preferences", e)
            }
        }

        // Keep session dubbing mode synced with persisted preferences even when dubbing service is idle
        lifecycleScope.launch {
            try {
                prefsRepo.dubbingModeFlow.collect { mode ->
                    DubbingSessionRepository.setDubbingMode(mode)
                }
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to observe dubbingModeFlow", e)
            }
        }

        // Auto-hide floating controller when ALAD itself is in foreground
        lifecycleScope.launch {
            DubbingSessionRepository.isAppInForeground.collect { inForeground ->
                controllerParams?.let { params ->
                    if (inForeground) {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        controllerComposeView.visibility = View.GONE
                    } else {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        controllerComposeView.visibility = View.VISIBLE
                    }
                    try {
                        windowManager.updateViewLayout(controllerComposeView, params)
                    } catch (e: Exception) {
                        android.util.Log.e("OverlayWidgetService", "Error updating controller visibility", e)
                    }
                }
            }
        }

        // Dynamically toggle subtitle visibility & click-through lock; hide subtitles in AUDIO_ONLY mode
        lifecycleScope.launch {
            combine(
                DubbingSessionRepository.isDubbingRunning,
                DubbingSessionRepository.isSubtitleOverlayVisible,
                DubbingSessionRepository.isAppInForeground,
                DubbingSessionRepository.isSubtitleLocked,
                DubbingSessionRepository.dubbingMode
            ) { isRunning, isVisible, inForeground, isLocked, mode ->
                val shouldShow = isRunning &&
                    isVisible &&
                    !inForeground &&
                    mode != UserPreferencesRepository.MODE_AUDIO_ONLY
                Pair(shouldShow, isLocked)
            }.collect { (shouldShow, isLocked) ->
                if (!isSubtitleViewAttached) return@collect
                subtitleParams?.let { params ->
                    if (shouldShow) {
                        params.flags = if (isLocked) {
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        } else {
                            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        }
                        subtitleComposeView.visibility = View.VISIBLE
                    } else {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        subtitleComposeView.visibility = View.GONE
                    }
                    try {
                        windowManager.updateViewLayout(subtitleComposeView, params)
                    } catch (e: Exception) {
                        android.util.Log.e("OverlayWidgetService", "Error updating subtitle layout", e)
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        isWidgetActive.value = false
        if (isControllerViewAttached && ::controllerComposeView.isInitialized) {
            try { windowManager.removeView(controllerComposeView) } catch (_: Exception) {}
            isControllerViewAttached = false
        }
        if (isSubtitleViewAttached && ::subtitleComposeView.isInitialized) {
            try { windowManager.removeView(subtitleComposeView) } catch (_: Exception) {}
            isSubtitleViewAttached = false
        }
    }
}

@Composable
fun FloatingControllerCapsule(
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onSnapToEdge: () -> Unit,
    onClose: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitle: () -> Unit,
    onToggleLock: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val isSubtitleVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    val isSubtitleLocked by DubbingSessionRepository.isSubtitleLocked.collectAsState()
    val amplitude by DubbingSessionRepository.audioAmplitude.collectAsState()
    val isDubbingMuted by DubbingSessionRepository.isDubbingMuted.collectAsState()
    val isDubbingEffectivelyMuted = isDubbingMuted ||
        dubbingMode == UserPreferencesRepository.MODE_SUBTITLE_ONLY
    val isSubtitleEffectivelyVisible = isSubtitleVisible &&
        dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY

    val haptic = LocalHapticFeedback.current
    var isTucked by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Auto-tuck to edge after 5s idle while dubbing so video viewing stays distraction-free
    LaunchedEffect(isRunning, isTucked, interactionTick) {
        if (isRunning && !isTucked) {
            delay(5500L)
            isTucked = true
            onSnapToEdge()
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "capsule_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = if (isRunning) 1.25f else 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseScale"
    )

    if (isTucked) {
        // Minimal translucent glowing edge handle (tap to expand smoothly)
        Box(
            modifier = Modifier
                .width(14.dp)
                .height(54.dp)
                .clip(RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp))
                .background(
                    if (isRunning) OverlayCinemaColors.AccentCyan.copy(alpha = 0.72f)
                    else Color(0xAA1E293B)
                )
                .border(
                    BorderStroke(1.dp, Color.White.copy(alpha = 0.35f)),
                    RoundedCornerShape(topEnd = 12.dp, bottomEnd = 12.dp)
                )
                .clickable {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isTucked = false
                    interactionTick++
                },
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .height(20.dp)
                    .clip(CircleShape)
                    .background(Color.White.copy(alpha = 0.85f))
            )
        }
        return
    }

    Row(
        modifier = Modifier
            .wrapContentSize()
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    listOf(OverlayCinemaColors.CapsuleBgTop, OverlayCinemaColors.CapsuleBgBottom)
                )
            )
            .border(
                BorderStroke(
                    1.dp,
                    if (isRunning) OverlayCinemaColors.CapsuleBorderLive else OverlayCinemaColors.CapsuleBorderIdle
                ),
                shape = CircleShape
            )
            .padding(horizontal = 6.dp, vertical = 5.dp)
            .pointerInput(isRunning) {
                detectTapGestures(
                    onDoubleTap = {
                        interactionTick++
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggle(isRunning)
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { interactionTick++ },
                    onDragEnd = { onDragEnd() },
                    onDragCancel = { onDragEnd() }
                ) { change, dragAmount ->
                    change.consume()
                    onDrag(dragAmount.x, dragAmount.y)
                }
            },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        // 1. Play / Stop Button with preserved pulsing halo
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(38.dp)
        ) {
            if (isRunning) {
                Box(
                    modifier = Modifier
                        .size((34 * pulseScale).dp)
                        .clip(CircleShape)
                        .background(OverlayCinemaColors.StopRedEnd.copy(alpha = 0.26f))
                )
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            if (isRunning) {
                                listOf(OverlayCinemaColors.StopRedStart, OverlayCinemaColors.StopRedEnd)
                            } else {
                                listOf(Color(0xFF0284C7), Color(0xFF4F46E5))
                            }
                        )
                    )
                    .clickable {
                        interactionTick++
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onToggle(isRunning)
                    }
            ) {
                if (isRunning) {
                    Box(
                        modifier = Modifier
                            .size(11.dp)
                            .background(Color.White, shape = RoundedCornerShape(2.5.dp))
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.PlayArrow,
                        contentDescription = stringResource(R.string.btn_start),
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        // 2. When running: preserved Real-RMS 3-Bar Equalizer + Mute + Subtitle + Click-Through Lock
        if (isRunning) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.5.dp),
                modifier = Modifier.padding(horizontal = 3.dp)
            ) {
                val ampFactor = (amplitude * 1.5f).coerceIn(0.2f, 1f)
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((6 + 10 * ampFactor * pulseScale).dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(OverlayCinemaColors.AccentCyan)
                )
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((8 + 12 * ampFactor * (2f - pulseScale)).dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(OverlayCinemaColors.AccentPurple)
                )
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height((5 + 8 * ampFactor * pulseScale).dp)
                        .clip(RoundedCornerShape(1.5.dp))
                        .background(OverlayCinemaColors.AccentCyan)
                )
            }

            // Mute AI Voice
            CapsuleActionIcon(
                icon = if (isDubbingEffectivelyMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.mute_dubbing),
                tint = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd else Color.White.copy(alpha = 0.9f),
                bg = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleMute()
                }
            )

            // Subtitle Visibility Toggle
            CapsuleActionIcon(
                icon = if (isSubtitleEffectivelyVisible) Icons.Default.Subtitles else Icons.Default.VisibilityOff,
                contentDescription = stringResource(R.string.live_subtitles),
                tint = if (isSubtitleEffectivelyVisible) OverlayCinemaColors.AccentCyan else Color.White.copy(alpha = 0.55f),
                bg = if (isSubtitleEffectivelyVisible) OverlayCinemaColors.AccentCyan.copy(alpha = 0.20f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleSubtitle()
                }
            )

            // Click-Through Subtitle Lock
            CapsuleActionIcon(
                icon = if (isSubtitleLocked) Icons.Default.Lock else Icons.Default.LockOpen,
                contentDescription = stringResource(R.string.overlay_locked_hint),
                tint = if (isSubtitleLocked) OverlayCinemaColors.AccentCyan else Color.White.copy(alpha = 0.85f),
                bg = if (isSubtitleLocked) OverlayCinemaColors.AccentCyan.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    onToggleLock()
                }
            )

            // Manual Tuck-to-Edge chevron
            CapsuleActionIcon(
                icon = Icons.Default.ChevronLeft,
                contentDescription = stringResource(R.string.hide),
                tint = Color.White.copy(alpha = 0.72f),
                bg = Color.Transparent,
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    isTucked = true
                    onSnapToEdge()
                }
            )
        } else {
            // Only show Close button when idle (prevents accidental stop/close while watching video)
            CapsuleActionIcon(
                icon = Icons.Default.Close,
                contentDescription = stringResource(R.string.close),
                tint = Color.White.copy(alpha = 0.8f),
                bg = Color.White.copy(alpha = 0.09f),
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onClose()
                }
            )
        }
    }
}

@Composable
private fun CapsuleActionIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    tint: Color,
    bg: Color,
    onClick: () -> Unit
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .clip(CircleShape)
            .background(bg)
            .clickable(onClick = onClick)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint,
            modifier = Modifier.size(16.dp)
        )
    }
}

@Composable
fun FloatingCinemaSubtitles(
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    val liveSubtitleText by DubbingSessionRepository.liveSubtitleText.collectAsState()
    val liveSourceSubtitleText by DubbingSessionRepository.liveSourceSubtitleText.collectAsState()
    val showDualSubtitles by DubbingSessionRepository.showDualSubtitles.collectAsState()
    val connectionStatus by DubbingSessionRepository.connectionStatus.collectAsState()
    val isLocked by DubbingSessionRepository.isSubtitleLocked.collectAsState()
    val subtitleFontSize by DubbingSessionRepository.subtitleFontSize.collectAsState()
    val subtitleBgAlpha by DubbingSessionRepository.subtitleBgAlpha.collectAsState()
    val subtitleWidthDp by DubbingSessionRepository.subtitleWidthDp.collectAsState()

    val config = LocalConfiguration.current
    val maxScreenWidth = (config.screenWidthDp * 0.90f).coerceAtLeast(240f)
    val effectiveWidth = subtitleWidthDp.toFloat().coerceAtMost(maxScreenWidth).dp

    val infiniteTransition = rememberInfiniteTransition(label = "sub_listening")
    val listeningAlpha by infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "listeningAlpha"
    )

    val isErrorOrReconnecting = connectionStatus.startsWith("Error:", ignoreCase = true) ||
        connectionStatus.contains("Reconnect", ignoreCase = true)

    val shadowBlur = if (subtitleBgAlpha < 0.25f) 8f else 3f
    val borderMod = if (subtitleBgAlpha >= 0.15f) {
        Modifier.border(
            BorderStroke(1.dp, OverlayCinemaColors.SubtitleBorder),
            shape = RoundedCornerShape(18.dp)
        )
    } else {
        Modifier
    }

    val dragMod = if (!isLocked) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = { onDragEnd() },
                onDragCancel = { onDragEnd() }
            ) { change, dragAmount ->
                change.consume()
                onDrag(dragAmount.x, dragAmount.y)
            }
        }
    } else {
        Modifier
    }

    Box(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .width(effectiveWidth)
            .clip(RoundedCornerShape(18.dp))
            .background(OverlayCinemaColors.SubtitleBgBase.copy(alpha = subtitleBgAlpha))
            .then(borderMod)
            .then(dragMod)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Column {
            // Subtle drag bar shown ONLY when unlocked (zero permanent header clutter!)
            if (!isLocked) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 5.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(6.dp)
                                .clip(CircleShape)
                                .background(
                                    if (isErrorOrReconnecting) OverlayCinemaColors.StopRedEnd
                                    else OverlayCinemaColors.LiveGreen
                                )
                        )
                        Text(
                            text = stringResource(R.string.overlay_drag_tip),
                            color = Color.White.copy(alpha = 0.45f),
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(26.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.25f))
                    )
                }
            }

            // Proportional CJK-friendly line height + smooth tail-scroll (never truncates newest speech!)
            val density = LocalDensity.current
            val sourceFontSp = (subtitleFontSize - 2.5f).coerceAtLeast(10f).sp
            val sourceLineSp = ((subtitleFontSize - 2.5f).coerceAtLeast(10f) * 1.40f).sp
            val targetFontSp = subtitleFontSize.sp
            val targetLineSp = (subtitleFontSize * 1.45f).sp

            val sourceSlotHeight = with(density) { (sourceLineSp * 2.15f).toDp() }
            val targetSlotHeight = with(density) { (targetLineSp * 3.15f).toDp() }
            val totalContentHeight = if (showDualSubtitles) {
                sourceSlotHeight + 4.dp + targetSlotHeight
            } else {
                targetSlotHeight
            }

            val sourceScroll = rememberScrollState()
            val targetScroll = rememberScrollState()
            LaunchedEffect(liveSourceSubtitleText) { sourceScroll.scrollTo(sourceScroll.maxValue) }
            LaunchedEffect(liveSubtitleText) { targetScroll.scrollTo(targetScroll.maxValue) }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(totalContentHeight)
            ) {
                when {
                    isErrorOrReconnecting -> {
                        Text(
                            text = connectionStatus,
                            color = OverlayCinemaColors.StopRedEnd,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.CenterStart)
                        )
                    }
                    liveSubtitleText.isNotEmpty() || (showDualSubtitles && liveSourceSubtitleText.isNotEmpty()) -> {
                        Column(modifier = Modifier.fillMaxSize()) {
                            if (showDualSubtitles) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(sourceSlotHeight)
                                        .verticalScroll(sourceScroll)
                                ) {
                                    if (liveSourceSubtitleText.isNotEmpty()) {
                                        Text(
                                            text = liveSourceSubtitleText,
                                            color = OverlayCinemaColors.SubtitleSourceText,
                                            fontSize = sourceFontSp,
                                            lineHeight = sourceLineSp,
                                            fontWeight = FontWeight.Normal,
                                            style = TextStyle(
                                                shadow = Shadow(
                                                    color = Color.Black.copy(alpha = 0.85f),
                                                    offset = Offset(1f, 1f),
                                                    blurRadius = shadowBlur
                                                )
                                            ),
                                            modifier = Modifier.fillMaxWidth()
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                            }

                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(targetSlotHeight)
                                    .verticalScroll(targetScroll)
                            ) {
                                if (liveSubtitleText.isNotEmpty()) {
                                    Text(
                                        text = liveSubtitleText,
                                        color = OverlayCinemaColors.SubtitlePrimaryText,
                                        fontSize = targetFontSp,
                                        lineHeight = targetLineSp,
                                        fontWeight = FontWeight.SemiBold,
                                        style = TextStyle(
                                            shadow = Shadow(
                                                color = Color.Black.copy(alpha = 0.92f),
                                                offset = Offset(1f, 1f),
                                                blurRadius = shadowBlur
                                            )
                                        ),
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Text(
                            text = stringResource(R.string.subtitles_waiting),
                            color = OverlayCinemaColors.SubtitleSourceText.copy(alpha = listeningAlpha),
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.CenterStart)
                        )
                    }
                }
            }
        }
    }
}
