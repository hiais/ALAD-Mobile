package com.alad.app.core.service

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.Toast
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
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

        internal fun shouldKeepServiceAlive(
            controllerEnabled: Boolean,
            isDubbingRunning: Boolean,
            dubbingMode: String,
            isSubtitleOverlayVisible: Boolean
        ): Boolean = OverlayPolicy.shouldKeepServiceAlive(
            controllerEnabled = controllerEnabled,
            isDubbingRunning = isDubbingRunning,
            dubbingMode = dubbingMode,
            isSubtitleOverlayVisible = isSubtitleOverlayVisible
        )

        internal fun shouldShowController(
            controllerEnabled: Boolean,
            inForeground: Boolean
        ): Boolean = OverlayPolicy.shouldShowController(
            controllerEnabled = controllerEnabled,
            inForeground = inForeground
        )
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
    private var isControllerTucked = false
    private var snapAnimator: ValueAnimator? = null
    private var activeToast: Toast? = null
    private val overlayViewportDp = MutableStateFlow(360 to 780)
    private val controllerEnabledState = MutableStateFlow(false)
    private val controllerDockSide = MutableStateFlow(OverlayDockSide.LEFT)

    private fun showShortToast(resId: Int) {
        activeToast?.cancel()
        activeToast = Toast.makeText(this, getString(resId), Toast.LENGTH_SHORT).also { it.show() }
    }

    private val savedStateRegistryOwner by lazy { ServiceSavedStateRegistryOwner(this) }
    private val viewModelStoreOwner by lazy { ServiceViewModelStoreOwner() }

    private fun touchThroughAlpha(): Float {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val im = getSystemService(Context.INPUT_SERVICE) as? InputManager
            return (im?.maximumObscuringOpacityForTouch ?: 0.8f).coerceIn(0.5f, 0.8f)
        }
        return 1.0f
    }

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

    private fun currentControllerWidthPx(): Int =
        if (::controllerComposeView.isInitialized && controllerComposeView.width > 0) {
            controllerComposeView.width
        } else {
            0
        }

    private fun maxControllerX(sw: Int, viewW: Int): Int =
        if (viewW > 0) {
            (sw - viewW).coerceAtLeast(0)
        } else {
            (sw * 0.82f).toInt().coerceAtLeast(48)
        }

    private fun isRightGravity(p: WindowManager.LayoutParams): Boolean =
        (p.gravity and Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT

    private fun normalizeControllerToLeftOrigin(p: WindowManager.LayoutParams) {
        val (sw, _) = screenMetrics()
        val viewW = currentControllerWidthPx()
        val maxX = maxControllerX(sw, viewW)
        if (isRightGravity(p)) {
            val leftX = if (viewW > 0) {
                (sw - viewW - p.x).coerceIn(0, maxX)
            } else {
                maxX
            }
            p.gravity = Gravity.TOP or Gravity.LEFT
            p.x = leftX
        }
        clampControllerParams(p)
        ctrlAccX = p.x.toFloat()
        ctrlAccY = p.y.toFloat()
    }

    private fun clampControllerParams(
        p: WindowManager.LayoutParams,
        config: Configuration = resources.configuration
    ) {
        val (sw, sh) = screenMetrics(config)
        val maxX = maxControllerX(sw, currentControllerWidthPx())
        val maxY = (sh * 0.86f).toInt().coerceAtLeast(80)
        p.x = p.x.coerceIn(0, maxX)
        p.y = p.y.coerceIn(0, maxY)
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

    private fun animateControllerSnapToEdge(
        prefsRepo: UserPreferencesRepository,
        onArrived: (OverlayDockSide) -> Unit
    ) {
        val p = controllerParams ?: return
        if (!isControllerViewAttached) return
        snapAnimator?.cancel()

        val (sw, _) = screenMetrics()
        val viewW = currentControllerWidthPx()

        // Already flush on the right edge (e.g. expanded from right-tucked handle without dragging)
        if (isRightGravity(p) && p.x == 0) {
            controllerDockSide.value = OverlayDockSide.RIGHT
            onArrived(OverlayDockSide.RIGHT)
            return
        }

        normalizeControllerToLeftOrigin(p)
        val targetSide = OverlayPolicy.resolveNearestDockSide(
            currentX = p.x,
            viewWidth = viewW,
            screenWidth = sw
        )
        val targetX = OverlayPolicy.computeSnapTargetX(
            side = targetSide,
            viewWidth = viewW,
            screenWidth = sw
        )
        controllerDockSide.value = targetSide

        fun finalizeDock() {
            p.gravity = Gravity.TOP or if (targetSide == OverlayDockSide.RIGHT) Gravity.RIGHT else Gravity.LEFT
            p.x = 0
            clampControllerParams(p)
            ctrlAccX = targetX.toFloat()
            try {
                windowManager.updateViewLayout(controllerComposeView, p)
            } catch (_: Exception) {}
            lifecycleScope.launch {
                try {
                    prefsRepo.updateOverlayControllerPos(targetX, p.y)
                } catch (_: Exception) {}
            }
            onArrived(targetSide)
        }

        val startX = p.x
        if (startX == targetX) {
            finalizeDock()
            return
        }

        var wasCancelled = false
        snapAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = 180L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (!isControllerViewAttached) {
                    anim.cancel()
                    return@addUpdateListener
                }
                p.gravity = Gravity.TOP or Gravity.LEFT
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
                        finalizeDock()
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
                if (isControllerTucked) {
                    p.gravity = Gravity.TOP or
                        if (controllerDockSide.value == OverlayDockSide.RIGHT) Gravity.RIGHT else Gravity.LEFT
                    p.x = 0
                }
                clampControllerParams(p, newConfig)
                if (!isRightGravity(p)) {
                    ctrlAccX = p.x.toFloat()
                }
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
        val clickThroughAlpha = touchThroughAlpha()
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
            alpha = clickThroughAlpha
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
            alpha = clickThroughAlpha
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
                        dockSideFlow = controllerDockSide,
                        onTuckedChanged = { tucked -> isControllerTucked = tucked },
                        onDragStart = {
                            snapAnimator?.cancel()
                            controllerParams?.let { p ->
                                normalizeControllerToLeftOrigin(p)
                                try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
                            }
                        },
                        onDrag = { dx, dy ->
                            controllerParams?.let { p ->
                                val (sw, sh) = screenMetrics()
                                val viewW = currentControllerWidthPx()
                                val maxX = maxControllerX(sw, viewW).toFloat()
                                val maxY = (sh * 0.86f).coerceAtLeast(80f)
                                ctrlAccX = (ctrlAccX + dx).coerceIn(0f, maxX)
                                ctrlAccY = (ctrlAccY + dy).coerceIn(0f, maxY)
                                val newX = ctrlAccX.roundToInt()
                                val newY = ctrlAccY.roundToInt()
                                if (newX != p.x || newY != p.y || isRightGravity(p)) {
                                    p.gravity = Gravity.TOP or Gravity.LEFT
                                    p.x = newX
                                    p.y = newY
                                    clampControllerParams(p)
                                    controllerDockSide.value = OverlayPolicy.resolveNearestDockSide(
                                        currentX = p.x,
                                        viewWidth = viewW,
                                        screenWidth = sw
                                    )
                                    try { windowManager.updateViewLayout(controllerComposeView, p) } catch (_: Exception) {}
                                }
                            }
                        },
                        onDragEnd = {
                            controllerParams?.let { p ->
                                val (sw, _) = screenMetrics()
                                val viewW = currentControllerWidthPx()
                                ctrlAccX = p.x.toFloat()
                                ctrlAccY = p.y.toFloat()
                                controllerDockSide.value = OverlayPolicy.resolveNearestDockSide(
                                    currentX = p.x,
                                    viewWidth = viewW,
                                    screenWidth = sw
                                )
                                lifecycleScope.launch {
                                    prefsRepo.updateOverlayControllerPos(p.x, p.y)
                                }
                            }
                        },
                        onSnapToEdge = { onArrived -> animateControllerSnapToEdge(prefsRepo, onArrived) },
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
                                showShortToast(R.string.overlay_voice_switched_to_hybrid)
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
                            val result = OverlayPolicy.nextSubtitleCycleState(
                                dubbingMode = DubbingSessionRepository.dubbingMode.value,
                                isSubtitleVisible = DubbingSessionRepository.isSubtitleOverlayVisible.value,
                                showDualSubtitles = DubbingSessionRepository.showDualSubtitles.value
                            )
                            when (result.nextState) {
                                SubtitleDisplayState.DUAL -> {
                                    DubbingSessionRepository.setShowDualSubtitles(true)
                                    DubbingSessionRepository.setSubtitleOverlayVisibility(true)
                                    if (result.switchModeToHybrid) {
                                        DubbingSessionRepository.setDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                    }
                                    lifecycleScope.launch {
                                        try {
                                            prefsRepo.updateShowDualSubtitles(true)
                                            if (result.switchModeToHybrid) {
                                                prefsRepo.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                            }
                                        } catch (e: Exception) {
                                            android.util.Log.w("OverlayWidgetService", "Failed to enable dual subtitles", e)
                                        }
                                    }
                                    showShortToast(
                                        if (result.switchModeToHybrid) R.string.overlay_switched_to_hybrid
                                        else R.string.overlay_subtitle_dual
                                    )
                                }
                                SubtitleDisplayState.SINGLE -> {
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
                                SubtitleDisplayState.OFF -> {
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
                        },
                        onLockSubtitles = {
                            DubbingSessionRepository.setSubtitleLocked(true)
                            lifecycleScope.launch {
                                try {
                                    prefsRepo.updateSubtitleLocked(true)
                                } catch (e: Exception) {
                                    android.util.Log.w("OverlayWidgetService", "Failed to persist subtitle lock", e)
                                }
                            }
                            showShortToast(R.string.overlay_locked_hint)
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
                val (sw, _) = screenMetrics()
                controllerParams?.let { p ->
                    p.gravity = Gravity.TOP or Gravity.LEFT
                    p.x = ctrlX
                    p.y = ctrlY
                    clampControllerParams(p)
                    ctrlAccX = p.x.toFloat()
                    ctrlAccY = p.y.toFloat()
                    controllerDockSide.value = OverlayPolicy.resolveNearestDockSide(
                        currentX = p.x,
                        viewWidth = currentControllerWidthPx(),
                        screenWidth = sw
                    )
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
                            params.alpha = 1.0f
                            controllerComposeView.visibility = View.VISIBLE
                        } else {
                            params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                            params.alpha = touchThroughAlpha()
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
                        params.alpha = if (isLocked) touchThroughAlpha() else 1.0f
                        subtitleComposeView.visibility = View.VISIBLE
                    } else {
                        params.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        params.alpha = touchThroughAlpha()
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
        isControllerTucked = false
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
