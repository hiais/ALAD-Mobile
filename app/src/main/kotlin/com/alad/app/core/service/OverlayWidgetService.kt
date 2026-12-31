package com.alad.app.core.service

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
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
import androidx.compose.material.icons.filled.ClosedCaption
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
import com.alad.app.ui.theme.CINEMA_SUBTITLE_CORNER_DP
import com.alad.app.ui.theme.CinemaSubtitleDivider
import com.alad.app.ui.theme.CinemaSubtitleText
import com.alad.app.ui.theme.OverlayCinemaColors
import com.alad.app.ui.theme.cinemaSourceFontSp
import com.alad.app.ui.theme.rememberALADHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

class OverlayWidgetService : LifecycleService() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocaleManager.wrapContext(newBase))
    }

    companion object {
        val isWidgetActive = MutableStateFlow(false)

        /**
         * Decouples floating subtitles from the floating controller capsule:
         * the overlay service stays alive whenever the controller capsule is enabled OR
         * live dubbing is running in a mode that renders floating subtitles.
         */
        internal fun shouldKeepServiceAlive(
            controllerEnabled: Boolean,
            isDubbingRunning: Boolean,
            dubbingMode: String,
            isSubtitleOverlayVisible: Boolean
        ): Boolean = controllerEnabled ||
            (isDubbingRunning &&
                dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY &&
                isSubtitleOverlayVisible)

        internal fun shouldShowController(
            controllerEnabled: Boolean,
            inForeground: Boolean
        ): Boolean = controllerEnabled && !inForeground
    }

    private lateinit var windowManager: WindowManager
    private lateinit var controllerComposeView: ComposeView
    private lateinit var subtitleComposeView: ComposeView

    private var controllerParams: WindowManager.LayoutParams? = null
    private var subtitleParams: WindowManager.LayoutParams? = null
    private var isControllerViewAttached = false
    private var isSubtitleViewAttached = false

    // Subpixel float accumulators so slow dragging never stutters from Int truncation
    private var ctrlAccX = 24f
    private var ctrlAccY = 220f
    private var subAccY = 90f
    private var portraitSubY = 100
    private var landscapeSubY = 28
    private var snapAnimator: ValueAnimator? = null
    private var activeToast: Toast? = null
    private val overlayViewportDp = MutableStateFlow(360 to 780)
    private val controllerEnabledState = MutableStateFlow(false)

    private fun showShortToast(resId: Int) {
        activeToast?.cancel()
        activeToast = Toast.makeText(this, getString(resId), Toast.LENGTH_SHORT).also { it.show() }
    }

    private val savedStateRegistryOwner by lazy { ServiceSavedStateRegistryOwner(this) }
    private val viewModelStoreOwner by lazy { ServiceViewModelStoreOwner() }

    private fun screenMetrics(config: Configuration = resources.configuration): Pair<Int, Int> {
        var w: Int
        var h: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && ::windowManager.isInitialized) {
            val bounds = windowManager.currentWindowMetrics.bounds
            w = bounds.width()
            h = bounds.height()
        } else {
            val dm = resources.displayMetrics
            w = dm.widthPixels
            h = dm.heightPixels
        }
        w = w.coerceAtLeast(320)
        h = h.coerceAtLeast(320)
        if (config.orientation == Configuration.ORIENTATION_LANDSCAPE && w < h) {
            val tmp = w; w = h; h = tmp
        } else if (config.orientation == Configuration.ORIENTATION_PORTRAIT && w > h) {
            val tmp = w; w = h; h = tmp
        }
        return w to h
    }

    private fun screenMetricsDp(config: Configuration = resources.configuration): Pair<Int, Int> {
        val (pxW, pxH) = screenMetrics(config)
        val density = resources.displayMetrics.density.coerceAtLeast(1f)
        return (pxW / density).roundToInt().coerceAtLeast(320) to
            (pxH / density).roundToInt().coerceAtLeast(320)
    }

    private fun isLandscapeOrientation(): Boolean {
        val (w, h) = overlayViewportDp.value
        return w > h
    }

    private fun clampControllerParams(
        p: WindowManager.LayoutParams,
        config: Configuration = resources.configuration
    ) {
        val (sw, sh) = screenMetrics(config)
        val marginX = (sw * 0.82f).toInt().coerceAtLeast(48)
        val marginY = (sh * 0.86f).toInt().coerceAtLeast(80)
        p.x = p.x.coerceIn(0, marginX)
        p.y = p.y.coerceIn(0, marginY)
    }

    private fun clampSubtitleParams(
        p: WindowManager.LayoutParams,
        config: Configuration = resources.configuration
    ) {
        val (_, sh) = screenMetrics(config)
        val maxOffsetY = (sh * 0.72f).toInt().coerceAtLeast(60)
        p.x = 0
        p.y = p.y.coerceIn(16, maxOffsetY)
    }

    private fun animateControllerSnapToEdge(onArrived: () -> Unit) {
        val p = controllerParams ?: return
        if (!isControllerViewAttached) return
        snapAnimator?.cancel()
        val startX = p.x
        if (startX <= 0) {
            p.x = 0
            ctrlAccX = 0f
            onArrived()
            return
        }
        var wasCancelled = false
        snapAnimator = ValueAnimator.ofInt(startX, 0).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (!isControllerViewAttached) {
                    anim.cancel()
                    return@addUpdateListener
                }
                p.x = anim.animatedValue as Int
                ctrlAccX = p.x.toFloat()
                clampControllerParams(p)
                try {
                    windowManager.updateViewLayout(controllerComposeView, p)
                } catch (_: Exception) {
                    anim.cancel()
                }
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    wasCancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!wasCancelled && isControllerViewAttached) {
                        onArrived()
                    }
                }
            })
            start()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        snapAnimator?.cancel()
        overlayViewportDp.value = screenMetricsDp(newConfig)
        if (isControllerViewAttached) {
            controllerParams?.let { p ->
                clampControllerParams(p, newConfig)
                ctrlAccX = p.x.toFloat()
                ctrlAccY = p.y.toFloat()
                try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
            }
        }
        if (isSubtitleViewAttached) {
            subtitleParams?.let { p ->
                p.x = 0
                p.y = if (isLandscapeOrientation()) landscapeSubY else portraitSubY
                clampSubtitleParams(p, newConfig)
                subAccY = p.y.toFloat()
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
        overlayViewportDp.value = screenMetricsDp()

        val layoutFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        // 1. Controller Pill Window Params — starts GONE & untouchable until controllerEnabledFlow confirms ON
        // Explicit Gravity.LEFT so RTL never reverses horizontal drag
        controllerParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            layoutFlag,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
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
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        val prefsRepo = UserPreferencesRepository(applicationContext)

        // Setup Controller ComposeView (Always Cinema Dark decoupled from App Light Mode)
        controllerComposeView = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            visibility = View.GONE
            setContent {
                ALADTheme(darkTheme = true) {
                    FloatingControllerCapsule(
                        controllerEnabledFlow = controllerEnabledState,
                        onDragStart = {
                            snapAnimator?.cancel()
                            controllerParams?.let { p ->
                                ctrlAccX = p.x.toFloat()
                                ctrlAccY = p.y.toFloat()
                            }
                        },
                        onDrag = { dx, dy ->
                            controllerParams?.let { p ->
                                val (sw, sh) = screenMetrics()
                                val maxX = (sw * 0.82f).coerceAtLeast(48f)
                                val maxY = (sh * 0.86f).coerceAtLeast(80f)
                                ctrlAccX = (ctrlAccX + dx).coerceIn(0f, maxX)
                                ctrlAccY = (ctrlAccY + dy).coerceIn(0f, maxY)
                                val newX = ctrlAccX.roundToInt()
                                val newY = ctrlAccY.roundToInt()
                                if (newX != p.x || newY != p.y) {
                                    p.x = newX
                                    p.y = newY
                                    clampControllerParams(p)
                                    try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
                                }
                            }
                        },
                        onDragEnd = {
                            controllerParams?.let { p ->
                                ctrlAccX = p.x.toFloat()
                                ctrlAccY = p.y.toFloat()
                                lifecycleScope.launch {
                                    prefsRepo.updateOverlayControllerPos(p.x, p.y)
                                }
                            }
                        },
                        onSnapToEdge = { onArrived -> animateControllerSnapToEdge(onArrived) },
                        onCancelSnap = { snapAnimator?.cancel() },
                        onClose = {
                            lifecycleScope.launch {
                                try {
                                    controllerEnabledState.value = false
                                    prefsRepo.updateOverlayEnabled(false)
                                } catch (e: Exception) {
                                    android.util.Log.w("OverlayWidgetService", "Failed to persist overlay close", e)
                                    val keepAlive = shouldKeepServiceAlive(
                                        controllerEnabled = false,
                                        isDubbingRunning = DubbingSessionRepository.isDubbingRunning.value,
                                        dubbingMode = DubbingSessionRepository.dubbingMode.value,
                                        isSubtitleOverlayVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value
                                    )
                                    if (!keepAlive) stopSelf()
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
                            val isAudioOnly = DubbingSessionRepository.dubbingMode.value == UserPreferencesRepository.MODE_AUDIO_ONLY
                            val isVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value && !isAudioOnly
                            val isDual = DubbingSessionRepository.showDualSubtitles.value

                            when {
                                !isVisible -> {
                                    // OFF -> DUAL (and switch AUDIO_ONLY back to HYBRID)
                                    DubbingSessionRepository.setShowDualSubtitles(true)
                                    DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                                    if (isAudioOnly) {
                                        DubbingSessionRepository.setDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                    }
                                    lifecycleScope.launch {
                                        try {
                                            prefsRepo.updateShowDualSubtitles(true)
                                            if (isAudioOnly) {
                                                prefsRepo.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.w("OverlayWidgetService", "Failed to enable dual subtitles", e)
                                        }
                                    }
                                    showShortToast(
                                        if (isAudioOnly) R.string.overlay_switched_to_hybrid
                                        else R.string.overlay_subtitle_dual
                                    )
                                }
                                isDual -> {
                                    // DUAL -> SINGLE (translation only)
                                    DubbingSessionRepository.setShowDualSubtitles(false)
                                    lifecycleScope.launch {
                                        try {
                                            prefsRepo.updateShowDualSubtitles(false)
                                        } catch (e: Exception) {
                                            android.util.Log.w("OverlayWidgetService", "Failed to switch to single subtitle", e)
                                        }
                                    }
                                    showShortToast(R.string.overlay_subtitle_single)
                                }
                                else -> {
                                    // SINGLE -> OFF
                                    DubbingSessionRepository.setSubtitleOverlayVisibility(false)
                                    showShortToast(R.string.overlay_subtitle_off)
                                }
                            }
                        },
                        onToggleLock = {
                            DubbingSessionRepository.toggleSubtitleLocked()
                            val locked = DubbingSessionRepository.isSubtitleLocked.value
                            lifecycleScope.launch {
                                try {
                                    prefsRepo.updateSubtitleLocked(locked)
                                } catch (e: Exception) {
                                    android.util.Log.w("OverlayWidgetService", "Failed to persist subtitle lock", e)
                                }
                            }
                            showShortToast(if (locked) R.string.overlay_locked_hint else R.string.overlay_unlocked_hint)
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
                        viewportDpFlow = overlayViewportDp,
                        onDragStart = {
                            subtitleParams?.let { p ->
                                subAccY = p.y.toFloat()
                            }
                        },
                        onDrag = { _, dy ->
                            subtitleParams?.let { p ->
                                val (_, sh) = screenMetrics()
                                val maxOffsetY = (sh * 0.72f).coerceAtLeast(60f)
                                subAccY = (subAccY - dy).coerceIn(16f, maxOffsetY)
                                val newY = subAccY.roundToInt()
                                if (p.x != 0 || newY != p.y) {
                                    p.x = 0
                                    p.y = newY
                                    clampSubtitleParams(p)
                                    try { windowManager.updateViewLayout(subtitleComposeView, p) } catch (_: Exception) {}
                                }
                            }
                        },
                        onDragEnd = {
                            subtitleParams?.let { p ->
                                p.x = 0
                                subAccY = p.y.toFloat()
                                val landscape = isLandscapeOrientation()
                                if (landscape) {
                                    landscapeSubY = p.y
                                } else {
                                    portraitSubY = p.y
                                }
                                lifecycleScope.launch {
                                    if (landscape) {
                                        prefsRepo.updateOverlaySubtitleLandPos(0, p.y)
                                    } else {
                                        prefsRepo.updateOverlaySubtitlePos(0, p.y)
                                    }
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
                    ctrlAccX = p.x.toFloat()
                    ctrlAccY = p.y.toFloat()
                    windowManager.updateViewLayout(controllerComposeView, p)
                }

                portraitSubY = prefsRepo.overlaySubYFlow.first()
                landscapeSubY = prefsRepo.overlaySubLandYFlow.first()
                if (isSubtitleViewAttached) {
                    subtitleParams?.let { p ->
                        p.x = 0
                        p.y = if (isLandscapeOrientation()) landscapeSubY else portraitSubY
                        clampSubtitleParams(p)
                        subAccY = p.y.toFloat()
                        windowManager.updateViewLayout(subtitleComposeView, p)
                    }
                }

                DubbingSessionRepository.setSubtitleLocked(prefsRepo.subtitleLockedFlow.first())
                DubbingSessionRepository.setSubtitleFontSize(prefsRepo.subtitleFontSizeFlow.first())
                DubbingSessionRepository.setSubtitleBgAlpha(prefsRepo.subtitleBgAlphaFlow.first())
                DubbingSessionRepository.setSubtitleWidthDp(prefsRepo.subtitleWidthDpFlow.first())
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to restore overlay preferences", e)
            }
        }

        // Keep session dubbing mode & dual-subtitle preference synced even when dubbing service is idle
        lifecycleScope.launch {
            try {
                prefsRepo.dubbingModeFlow.collect { mode ->
                    DubbingSessionRepository.setDubbingMode(mode)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to observe dubbingModeFlow", e)
            }
        }
        lifecycleScope.launch {
            try {
                prefsRepo.showDualSubtitlesFlow.collect { showDual ->
                    DubbingSessionRepository.setShowDualSubtitles(showDual)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to observe showDualSubtitlesFlow", e)
            }
        }

        // Decoupled controller visibility: show only when user enabled the controller capsule AND app is backgrounded
        lifecycleScope.launch {
            try {
                combine(
                    prefsRepo.overlayEnabledFlow,
                    DubbingSessionRepository.isAppInForeground
                ) { enabled, inForeground ->
                    controllerEnabledState.value = enabled
                    shouldShowController(enabled, inForeground)
                }.collect { showController ->
                    if (!isControllerViewAttached) return@collect
                    if (!showController) {
                        snapAnimator?.cancel()
                        DubbingSessionRepository.setOverlayCapsuleExpanded(false)
                    }
                    controllerParams?.let { params ->
                        if (showController) {
                            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            controllerComposeView.visibility = View.VISIBLE
                        } else {
                            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            controllerComposeView.visibility = View.GONE
                        }
                        try {
                            windowManager.updateViewLayout(controllerComposeView, params)
                        } catch (e: Exception) {
                            android.util.Log.e("OverlayWidgetService", "Error updating controller visibility", e)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to observe controller overlay visibility", e)
            }
        }

        // Auto-stop overlay service once neither the controller capsule nor floating subtitles are needed
        lifecycleScope.launch {
            try {
                combine(
                    prefsRepo.overlayEnabledFlow,
                    DubbingSessionRepository.isDubbingRunning,
                    DubbingSessionRepository.dubbingMode,
                    DubbingSessionRepository.isSubtitleOverlayVisible
                ) { controllerEnabled, isRunning, mode, isSubVisible ->
                    shouldKeepServiceAlive(controllerEnabled, isRunning, mode, isSubVisible)
                }.collect { keepAlive ->
                    if (!keepAlive) {
                        stopSelf()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("OverlayWidgetService", "Failed to observe overlay keep-alive state", e)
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
        activeToast?.cancel()
        activeToast = null
        snapAnimator?.cancel()
        snapAnimator = null
        DubbingSessionRepository.setOverlayCapsuleExpanded(false)
        isWidgetActive.value = false
        if (isControllerViewAttached && ::controllerComposeView.isInitialized) {
            try { windowManager.removeView(controllerComposeView) } catch (_: Exception) {}
            isControllerViewAttached = false
        }
        if (isSubtitleViewAttached && ::subtitleComposeView.isInitialized) {
            try { windowManager.removeView(subtitleComposeView) } catch (_: Exception) {}
            isSubtitleViewAttached = false
        }
        try { viewModelStoreOwner.viewModelStore.clear() } catch (_: Exception) {}
    }
}

@Composable
fun FloatingControllerCapsule(
    controllerEnabledFlow: StateFlow<Boolean>,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onSnapToEdge: (onArrived: () -> Unit) -> Unit,
    onCancelSnap: () -> Unit,
    onClose: () -> Unit,
    onToggleMute: () -> Unit,
    onToggleSubtitle: () -> Unit,
    onToggleLock: () -> Unit,
    onToggle: (Boolean) -> Unit
) {
    val controllerEnabled by controllerEnabledFlow.collectAsState()
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val inForeground by DubbingSessionRepository.isAppInForeground.collectAsState()
    val isControllerVisible = OverlayWidgetService.shouldShowController(controllerEnabled, inForeground)
    val isSubtitleVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val showDualSubtitles by DubbingSessionRepository.showDualSubtitles.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    val isSubtitleLocked by DubbingSessionRepository.isSubtitleLocked.collectAsState()
    val isDubbingMuted by DubbingSessionRepository.isDubbingMuted.collectAsState()
    val isDubbingEffectivelyMuted = isDubbingMuted ||
        dubbingMode == UserPreferencesRepository.MODE_SUBTITLE_ONLY
    val isSubtitleEffectivelyVisible = isSubtitleVisible &&
        dubbingMode != UserPreferencesRepository.MODE_AUDIO_ONLY

    val haptic = rememberALADHaptic()
    var isTucked by remember { mutableStateOf(false) }
    var interactionTick by remember { mutableIntStateOf(0) }

    // Reset edge-tuck when user disables controller so re-enabling opens expanded
    LaunchedEffect(controllerEnabled) {
        if (!controllerEnabled) {
            isTucked = false
        }
    }

    // Tell capture hot-path whether equalizer bars are visibly rendering amplitude
    LaunchedEffect(isRunning, isTucked, isControllerVisible) {
        DubbingSessionRepository.setOverlayCapsuleExpanded(isRunning && !isTucked && isControllerVisible)
    }
    DisposableEffect(Unit) {
        onDispose { DubbingSessionRepository.setOverlayCapsuleExpanded(false) }
    }

    // Auto-tuck to edge after 5.5s idle ONLY while controller capsule is visibly outside the app
    LaunchedEffect(isRunning, isTucked, isControllerVisible, interactionTick) {
        if (isRunning && !isTucked && isControllerVisible) {
            delay(5500L)
            onSnapToEdge { isTucked = true }
        }
    }

    // Suspend hidden overlay UI composition while in foreground or controller disabled
    if (!isControllerVisible) return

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
                    haptic.tick()
                    onCancelSnap()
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
                        haptic.confirm()
                        onToggle(isRunning)
                    }
                )
            }
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = {
                        interactionTick++
                        onDragStart()
                    },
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
        // 1. Play / Stop Button with GPU-only pulsing halo (zero idle spin, zero layout pass)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(42.dp)
        ) {
            if (isRunning) {
                LivePulsingHalo()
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
                        haptic.confirm()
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

        // 2. When running: isolated GPU-only 3-Bar Equalizer + Mute + Subtitle + Click-Through Lock
        if (isRunning) {
            LiveEqualizerBars()

            // Mute AI Voice
            CapsuleActionIcon(
                icon = if (isDubbingEffectivelyMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                contentDescription = stringResource(R.string.mute_dubbing),
                tint = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd else Color.White.copy(alpha = 0.9f),
                bg = if (isDubbingEffectivelyMuted) OverlayCinemaColors.StopRedEnd.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.09f),
                onClick = {
                    interactionTick++
                    haptic.tick()
                    onToggleMute()
                }
            )

            // Subtitle 3-State Cycle: Dual (Cyan) -> Translation Only (Purple) -> Off (Dimmed)
            val subIcon = when {
                !isSubtitleEffectivelyVisible -> Icons.Default.VisibilityOff
                showDualSubtitles -> Icons.Default.Subtitles
                else -> Icons.Default.ClosedCaption
            }
            val subTint = when {
                !isSubtitleEffectivelyVisible -> Color.White.copy(alpha = 0.55f)
                showDualSubtitles -> OverlayCinemaColors.AccentCyan
                else -> OverlayCinemaColors.AccentPurple
            }
            val subBg = when {
                !isSubtitleEffectivelyVisible -> Color.White.copy(alpha = 0.09f)
                showDualSubtitles -> OverlayCinemaColors.AccentCyan.copy(alpha = 0.22f)
                else -> OverlayCinemaColors.AccentPurple.copy(alpha = 0.22f)
            }
            val subDesc = when {
                !isSubtitleEffectivelyVisible -> stringResource(R.string.overlay_subtitle_off)
                showDualSubtitles -> stringResource(R.string.overlay_subtitle_dual)
                else -> stringResource(R.string.overlay_subtitle_single)
            }
            CapsuleActionIcon(
                icon = subIcon,
                contentDescription = subDesc,
                tint = subTint,
                bg = subBg,
                onClick = {
                    interactionTick++
                    haptic.tick()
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
                    haptic.tick()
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
                    haptic.tick()
                    onSnapToEdge { isTucked = true }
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
                    haptic.confirm()
                    onClose()
                }
            )
        }
    }
}

@Composable
private fun LivePulsingHalo() {
    val infiniteTransition = rememberInfiniteTransition(label = "capsule_halo_pulse")
    val pulseScale = infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.24f,
        animationSpec = infiniteRepeatable(
            animation = tween(750, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_scale"
    )
    Box(
        modifier = Modifier
            .size(34.dp)
            .graphicsLayer {
                val s = pulseScale.value
                scaleX = s
                scaleY = s
            }
            .clip(CircleShape)
            .background(OverlayCinemaColors.StopRedEnd.copy(alpha = 0.26f))
    )
}

/**
 * Isolated 3-Bar equalizer using graphicsLayer { scaleY } so 25Hz amplitude updates
 * never trigger WindowManager measure/layout passes or recompose the outer capsule.
 */
@Composable
private fun LiveEqualizerBars() {
    val amplitude by DubbingSessionRepository.audioAmplitude.collectAsState()
    val smoothAmp = animateFloatAsState(
        targetValue = (amplitude * 1.5f).coerceIn(0.2f, 1f),
        animationSpec = tween(70, easing = LinearEasing),
        label = "eq_amp"
    )
    val infiniteTransition = rememberInfiniteTransition(label = "capsule_eq_pulse")
    val pulse = infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "eq_pulse"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        modifier = Modifier
            .height(22.dp)
            .padding(horizontal = 3.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(18.dp)
                .graphicsLayer {
                    scaleY = ((0.32f + 0.56f * smoothAmp.value) * pulse.value).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentCyan)
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(22.dp)
                .graphicsLayer {
                    scaleY = ((0.36f + 0.58f * smoothAmp.value) * (2f - pulse.value)).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentPurple)
        )
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(16.dp)
                .graphicsLayer {
                    scaleY = ((0.30f + 0.54f * smoothAmp.value) * pulse.value).coerceIn(0.25f, 1f)
                }
                .clip(RoundedCornerShape(1.5.dp))
                .background(OverlayCinemaColors.AccentCyan)
        )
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
    viewportDpFlow: StateFlow<Pair<Int, Int>>,
    onDragStart: () -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit
) {
    // Gate composition before subscribing to high-frequency subtitle deltas when the overlay window is GONE
    val isRunning by DubbingSessionRepository.isDubbingRunning.collectAsState()
    val isVisible by DubbingSessionRepository.isSubtitleOverlayVisible.collectAsState()
    val inForeground by DubbingSessionRepository.isAppInForeground.collectAsState()
    val dubbingMode by DubbingSessionRepository.dubbingMode.collectAsState()
    if (!isRunning || !isVisible || inForeground || dubbingMode == UserPreferencesRepository.MODE_AUDIO_ONLY) {
        return
    }
    FloatingCinemaSubtitlesContent(
        viewportDpFlow = viewportDpFlow,
        onDragStart = onDragStart,
        onDrag = onDrag,
        onDragEnd = onDragEnd
    )
}

@Composable
private fun FloatingCinemaSubtitlesContent(
    viewportDpFlow: StateFlow<Pair<Int, Int>>,
    onDragStart: () -> Unit,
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
    val viewportDp by viewportDpFlow.collectAsState()

    val screenWidthDp = viewportDp.first
    val screenHeightDp = viewportDp.second
    val isLandscape = screenWidthDp > screenHeightDp
    val maxScreenWidth = (screenWidthDp * 0.92f).coerceAtLeast(240f)
    val effectiveWidth = if (isLandscape) {
        val widthRatio = ((subtitleWidthDp - 240f) / 180f).coerceIn(0f, 1f)
        val landscapeRatio = 0.74f + widthRatio * 0.14f
        (screenWidthDp * landscapeRatio).coerceIn(460f, 780f).coerceAtMost(maxScreenWidth).dp
    } else {
        subtitleWidthDp.toFloat().coerceAtMost(maxScreenWidth).dp
    }

    val isErrorOrReconnecting = connectionStatus.startsWith("Error:", ignoreCase = true) ||
        connectionStatus.contains("Reconnect", ignoreCase = true)

    val hasSourceText = showDualSubtitles && liveSourceSubtitleText.isNotEmpty()
    val hasTargetText = liveSubtitleText.isNotEmpty()
    val hasAnyText = hasSourceText || hasTargetText
    val shouldRenderCard = hasAnyText || isErrorOrReconnecting || !isLocked

    val effectiveBgAlpha = if (!isLocked) subtitleBgAlpha.coerceAtLeast(0.45f) else subtitleBgAlpha
    val borderMod = when {
        !isLocked -> Modifier.border(
            BorderStroke(1.dp, OverlayCinemaColors.AccentCyan.copy(alpha = 0.65f)),
            shape = RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP)
        )
        subtitleBgAlpha >= 0.15f -> Modifier.border(
            BorderStroke(1.dp, OverlayCinemaColors.SubtitleBorder),
            shape = RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP)
        )
        else -> Modifier
    }

    val dragMod = if (!isLocked) {
        Modifier.pointerInput(isLocked) {
            detectDragGestures(
                onDragStart = { onDragStart() },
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

    AnimatedVisibility(
        visible = shouldRenderCard,
        enter = fadeIn(animationSpec = tween(180)),
        exit = fadeOut(animationSpec = tween(320))
    ) {
        Box(
            modifier = Modifier
                .width(effectiveWidth)
                .clip(RoundedCornerShape(CINEMA_SUBTITLE_CORNER_DP))
                .background(OverlayCinemaColors.SubtitleBgBase.copy(alpha = effectiveBgAlpha))
                .then(borderMod)
                .then(dragMod)
                .padding(horizontal = 14.dp, vertical = 6.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Subtle drag bar shown ONLY when unlocked (zero permanent header clutter!)
                if (!isLocked) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 6.dp)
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
                                color = Color.White.copy(alpha = 0.55f),
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Box(
                            modifier = Modifier
                                .width(26.dp)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.28f))
                        )
                    }
                }

                // Fixed compact cinema slots + bottom-anchored text (0px vertical jitter across line wraps)
                val density = LocalDensity.current
                val sourceFontValue = cinemaSourceFontSp(subtitleFontSize)
                val sourceFontSp = sourceFontValue.sp
                val sourceLineSp = (sourceFontValue * 1.38f).sp
                val targetFontSp = subtitleFontSize.sp
                val targetLineSp = (subtitleFontSize * 1.42f).sp

                val sourceSlotHeight = with(density) {
                    (sourceLineSp * if (isLandscape) 1.15f else 2.05f).toDp()
                }
                val targetSlotHeight = with(density) { (targetLineSp * 2.08f).toDp() }
                val totalContentHeight = if (showDualSubtitles) {
                    sourceSlotHeight + 7.dp + targetSlotHeight
                } else {
                    targetSlotHeight
                }
                val topFadePx = with(density) { 14.dp.toPx() }

                val sourceScroll = rememberScrollState()
                val targetScroll = rememberScrollState()
                val showSourceTopFade by remember { derivedStateOf { sourceScroll.value > 0 } }
                val showTargetTopFade by remember { derivedStateOf { targetScroll.value > 0 } }
                LaunchedEffect(liveSourceSubtitleText, sourceScroll.maxValue) {
                    if (sourceScroll.value != sourceScroll.maxValue) {
                        sourceScroll.animateScrollTo(sourceScroll.maxValue, tween(90))
                    }
                }
                LaunchedEffect(liveSubtitleText, targetScroll.maxValue) {
                    if (targetScroll.value != targetScroll.maxValue) {
                        targetScroll.animateScrollTo(targetScroll.maxValue, tween(90))
                    }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(totalContentHeight),
                    contentAlignment = Alignment.Center
                ) {
                    when {
                        isErrorOrReconnecting -> {
                            Text(
                                text = connectionStatus,
                                color = OverlayCinemaColors.StopRedEnd,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        hasAnyText -> {
                            Column(
                                modifier = Modifier.fillMaxSize(),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                if (showDualSubtitles) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(sourceSlotHeight),
                                        contentAlignment = Alignment.BottomCenter
                                    ) {
                                        if (hasSourceText) {
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .topFadeEdge(enabled = showSourceTopFade, fadePx = topFadePx)
                                                    .verticalScroll(sourceScroll, enabled = false)
                                            ) {
                                                CinemaSubtitleText(
                                                    text = liveSourceSubtitleText,
                                                    color = OverlayCinemaColors.SubtitleSourceText,
                                                    fontSize = sourceFontSp,
                                                    lineHeight = sourceLineSp,
                                                    fontWeight = FontWeight.Normal,
                                                    bgAlpha = subtitleBgAlpha
                                                )
                                            }
                                        }
                                    }

                                    CinemaSubtitleDivider()
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(targetSlotHeight),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    if (hasTargetText) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .topFadeEdge(enabled = showTargetTopFade, fadePx = topFadePx)
                                                .verticalScroll(targetScroll, enabled = false)
                                        ) {
                                            CinemaSubtitleText(
                                                text = liveSubtitleText,
                                                color = OverlayCinemaColors.SubtitlePrimaryText,
                                                fontSize = targetFontSp,
                                                lineHeight = targetLineSp,
                                                fontWeight = FontWeight.SemiBold,
                                                bgAlpha = subtitleBgAlpha
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        else -> {
                            // Only reached while unlocked (!isLocked) so the user can see and drag the box
                            WaitingSubtitleLabel(modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.topFadeEdge(enabled: Boolean, fadePx: Float): Modifier {
    if (!enabled || fadePx <= 0f) return this
    return this
        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        .drawWithCache {
            val edgeHeight = fadePx.coerceAtMost(size.height * 0.45f)
            val fadeBrush = if (edgeHeight > 0f) {
                Brush.verticalGradient(
                    colors = listOf(Color.Transparent, Color.Black),
                    startY = 0f,
                    endY = edgeHeight
                )
            } else {
                null
            }
            val edgeSize = Size(size.width, edgeHeight)
            onDrawWithContent {
                drawContent()
                if (fadeBrush != null) {
                    drawRect(
                        brush = fadeBrush,
                        topLeft = Offset.Zero,
                        size = edgeSize,
                        blendMode = BlendMode.DstIn
                    )
                }
            }
        }
}

/**
 * Isolated pulsing "listening" label so its infinite transition only runs while waiting
 * and never forces 60Hz recompositions while live subtitles are rendering.
 */
@Composable
private fun WaitingSubtitleLabel(modifier: Modifier = Modifier) {
    val infiniteTransition = rememberInfiniteTransition(label = "sub_listening")
    val listeningAlpha = infiniteTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(850, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "listeningAlpha"
    )
    Text(
        text = stringResource(R.string.subtitles_waiting),
        color = OverlayCinemaColors.SubtitleSourceText,
        fontSize = 12.5.sp,
        fontWeight = FontWeight.Medium,
        textAlign = TextAlign.Center,
        modifier = modifier.graphicsLayer { alpha = listeningAlpha.value }
    )
}
