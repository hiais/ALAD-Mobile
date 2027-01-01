package com.alad.app.presentation.main

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.*
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.HelpOutline
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.alad.app.R
import com.alad.app.core.service.OverlayWidgetService
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.sin

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    viewModel: MainViewModel,
    onNavigateToSettings: () -> Unit,
    onConnectClicked: () -> Unit,
    onDisconnectClicked: () -> Unit
) {
    val isConnected by viewModel.isConnected.collectAsState()
    val statusMessage by viewModel.statusMessage.collectAsState()
    val activeBackend by viewModel.activeCaptureBackend.collectAsState()
    val selectedVoice by viewModel.voicePersona.collectAsState()
    val selectedMode by viewModel.dubbingMode.collectAsState()
    val targetLang by viewModel.targetLang.collectAsState()
    val targetDialect by viewModel.targetDialect.collectAsState()
    val overlayEnabled by viewModel.overlayEnabled.collectAsState()

    val colors = ALADThemeTokens.colors
    val context = LocalContext.current
    val haptic = rememberALADHaptic()
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    var canDrawOverlay by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var notificationsEnabled by remember {
        mutableStateOf(NotificationManagerCompat.from(context).areNotificationsEnabled())
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                canDrawOverlay = Settings.canDrawOverlays(context)
                notificationsEnabled = NotificationManagerCompat.from(context).areNotificationsEnabled()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        coroutineScope.launch {
            var granted = Settings.canDrawOverlays(context)
            if (!granted) {
                // Handle OEM AppOps propagation delay (ColorOS / HyperOS / One UI)
                delay(350)
                granted = Settings.canDrawOverlays(context)
            }
            canDrawOverlay = granted
            if (granted) {
                viewModel.setOverlayEnabledAndAwait(true)
                context.startService(Intent(context, OverlayWidgetService::class.java))
                Toast.makeText(
                    context,
                    context.getString(R.string.overlay_enabled_toast),
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    var showHelpDialog by remember { mutableStateOf(false) }
    var showLanguageSheet by remember { mutableStateOf(false) }
    var showVoiceSheet by remember { mutableStateOf(false) }

    // Solid high-contrast 3-step Quick Start Dialog (zero background text bleed-through)
    if (showHelpDialog) {
        Dialog(onDismissRequest = { showHelpDialog = false }) {
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                isSolidSurface = true
            ) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.help_title),
                            style = MaterialTheme.typography.titleMedium.copy(
                                fontSize = 17.sp,
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary
                            )
                        )
                        IconButton(
                            onClick = { showHelpDialog = false },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.close),
                                tint = colors.textSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }

                    QuickGuideStepRow(
                        stepNum = "1",
                        title = stringResource(R.string.help_step_1_title),
                        desc = stringResource(R.string.help_step_1_desc),
                        accent = colors.statusLive
                    )
                    QuickGuideStepRow(
                        stepNum = "2",
                        title = stringResource(R.string.help_step_2_title),
                        desc = stringResource(R.string.help_step_2_desc),
                        accent = colors.mixerDubbing
                    )
                    QuickGuideStepRow(
                        stepNum = "3",
                        title = stringResource(R.string.help_step_3_title),
                        desc = stringResource(R.string.help_step_3_desc),
                        accent = colors.mixerOriginal
                    )

                    Spacer(modifier = Modifier.height(4.dp))

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                Brush.horizontalGradient(
                                    listOf(colors.ctaStart, colors.ctaMid, colors.ctaEnd)
                                )
                            )
                            .clickable(role = Role.Button) { showHelpDialog = false },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = stringResource(R.string.close),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                }
            }
        }
    }

    // Language & Dialect Searchable ModalBottomSheet
    if (showLanguageSheet) {
        LanguagePickerBottomSheet(
            selectedLangCode = targetLang,
            selectedDialectCode = targetDialect,
            onSelectLanguage = { code ->
                viewModel.updateTargetLang(code)
                haptic.tick()
            },
            onSelectDialect = { dialectCode ->
                viewModel.updateTargetDialect(dialectCode)
                haptic.tick()
            },
            onDismiss = { showLanguageSheet = false }
        )
    }

    // AI Voice Persona BottomSheet
    if (showVoiceSheet) {
        VoicePersonaBottomSheet(
            selectedVoice = selectedVoice,
            onSelectVoice = { voice ->
                viewModel.updateVoicePersona(voice)
                haptic.tick()
                showVoiceSheet = false
            },
            onDismiss = { showVoiceSheet = false }
        )
    }

    val isErrorStatus = statusMessage.startsWith("Error:", ignoreCase = true)
    val compactStatusLabel = when {
        isErrorStatus -> stringResource(R.string.status_error_short)
        isConnected -> stringResource(R.string.status_live_short)
        else -> stringResource(R.string.status_idle_short)
    }

    Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.weight(1f)
                    ) {
                        ALADVectorLogo(size = 36.dp)
                        Text(
                            text = stringResource(R.string.app_name),
                            fontWeight = FontWeight.ExtraBold,
                            color = colors.textPrimary,
                            fontSize = 18.sp,
                            letterSpacing = 0.6.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                        CompactStatusPill(
                            isConnected = isConnected,
                            isError = isErrorStatus,
                            label = compactStatusLabel
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Filled.HelpOutline,
                            contentDescription = stringResource(R.string.help_title),
                            onClick = { showHelpDialog = true },
                            tint = colors.mixerDubbing,
                            size = 42.dp
                        )
                        GlassIconButton(
                            icon = Icons.Default.Settings,
                            contentDescription = stringResource(R.string.settings),
                            onClick = onNavigateToSettings,
                            tint = colors.textPrimary,
                            size = 42.dp
                        )
                    }
                }
            },
            bottomBar = {
                // Sticky Primary CTA — permanently anchored in thumb reach, never pushed off-screen
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    contentAlignment = Alignment.Center
                ) {
                    StartStopDubbingButton(
                        isConnected = isConnected,
                        onClick = {
                            if (isConnected) {
                                onDisconnectClicked()
                            } else {
                                onConnectClicked()
                            }
                        },
                        modifier = Modifier.widthIn(max = 560.dp)
                    )
                }
            }
        ) { paddingValues ->
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 580.dp)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 18.dp, vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Contextual error banner (only shown on actual error)
                    if (isErrorStatus) {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            borderAccent = colors.statusError,
                            onClick = onNavigateToSettings
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = statusMessage,
                                    color = colors.statusError,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.settings),
                                    tint = colors.statusError,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Contextual notification banner (only shown when OS notification permission is off)
                    if (!notificationsEnabled) {
                        GlassCard(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(16.dp),
                            borderAccent = colors.statusWarn,
                            onClick = {
                                haptic.tick()
                                val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                                    putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                                }
                                try {
                                    context.startActivity(intent)
                                } catch (_: Exception) {
                                    context.startActivity(
                                        Intent(
                                            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:${context.packageName}")
                                        )
                                    )
                                }
                            }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.NotificationsOff,
                                        contentDescription = null,
                                        tint = colors.statusWarn,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Text(
                                        text = stringResource(R.string.notif_permission_disabled_banner),
                                        color = colors.statusWarn,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Icon(
                                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                    contentDescription = stringResource(R.string.settings),
                                    tint = colors.statusWarn,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }

                    // Top Morphing Slot: Idle = 3 Compact Scene Presets | Live = Compact Waveform + Subtitles
                    AnimatedContent(
                        targetState = isConnected,
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(180)) },
                        label = "top_hero_slot"
                    ) { live ->
                        if (!live) {
                            ScenePresetRow(
                                selectedMode = selectedMode,
                                onSelectVideo = {
                                    haptic.tick()
                                    viewModel.updateDubbingMode(UserPreferencesRepository.MODE_HYBRID)
                                    viewModel.setDubbingMuted(false)
                                    if (viewModel.dubbingVolume.value < 0.15f) viewModel.setDubbingVolume(0.85f)
                                    viewModel.setOriginalMuted(false)
                                    viewModel.setOriginalVolumeRatio(0.25f)
                                },
                                onSelectPodcast = {
                                    haptic.tick()
                                    viewModel.updateDubbingMode(UserPreferencesRepository.MODE_AUDIO_ONLY)
                                    viewModel.setDubbingMuted(false)
                                    if (viewModel.dubbingVolume.value < 0.15f) viewModel.setDubbingVolume(0.90f)
                                    viewModel.setOriginalMuted(false)
                                    viewModel.setOriginalVolumeRatio(0.15f)
                                },
                                onSelectStudy = {
                                    haptic.tick()
                                    viewModel.updateDubbingMode(UserPreferencesRepository.MODE_SUBTITLE_ONLY)
                                    viewModel.setOriginalMuted(false)
                                    viewModel.setOriginalVolumeRatio(0.75f)
                                }
                            )
                        } else {
                            // Isolated Live Hero Card so 25Hz amplitude & subtitle deltas never recompose MainScreen
                            LiveHeroCard(
                                viewModel = viewModel,
                                activeBackend = activeBackend,
                                selectedVoice = selectedVoice,
                                selectedMode = selectedMode
                            )
                        }
                    }

                    // Card 1: Unified Core Setup Bento (Language + Mode 3-Segment + Voice & Overlay Dual Chips)
                    val displayLang = supportedLanguagesByCode[targetLang] ?: targetLang
                    val availableDialects = supportedDialects[targetLang.split("-")[0]] ?: emptyList()
                    val selectedDialectObj = availableDialects.find { it.code.equals(targetDialect, ignoreCase = true) }
                    val langDisplayLine = if (selectedDialectObj != null) {
                        selectedDialectObj.displayName
                    } else {
                        "$displayLang · ${stringResource(R.string.standard_dialect)}"
                    }

                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Row 1: Language & Dialect Picker Row
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { showLanguageSheet = true }
                                    .padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.target_dubbing_language),
                                        color = colors.textMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Medium
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = langDisplayLine,
                                        color = colors.textPrimary,
                                        fontSize = 15.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.subtleFill)
                                            .padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Text(
                                            text = (selectedDialectObj?.code ?: targetLang).uppercase(),
                                            color = colors.mixerDubbing,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                                        contentDescription = stringResource(R.string.select_language),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            // Row 2: 3-Segment Dubbing Mode Switcher (RTL-safe spring sliding capsule)
                            Box(modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp)) {
                                val modes = listOf(
                                    UserPreferencesRepository.MODE_HYBRID to stringResource(R.string.mode_hybrid),
                                    UserPreferencesRepository.MODE_AUDIO_ONLY to stringResource(R.string.mode_audio_only),
                                    UserPreferencesRepository.MODE_SUBTITLE_ONLY to stringResource(R.string.mode_subtitle_only)
                                )
                                SpringSegmentedControl(
                                    items = modes,
                                    selectedKey = selectedMode,
                                    onSelect = { modeKey ->
                                        haptic.tick()
                                        viewModel.updateDubbingMode(modeKey)
                                    }
                                )
                            }

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            // Row 3: Dual Quick Chips (AI Voice + Floating Overlay Toggle)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                // Voice Persona Quick Chip
                                val voiceChipInteraction = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .tactilePressScale(voiceChipInteraction, pressedScale = 0.96f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(colors.subtleFill)
                                        .border(BorderStroke(1.dp, colors.glassBorder), RoundedCornerShape(12.dp))
                                        .clickable(
                                            interactionSource = voiceChipInteraction,
                                            indication = null,
                                            role = Role.Button
                                        ) {
                                            haptic.tick()
                                            showVoiceSheet = true
                                        }
                                        .padding(horizontal = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(7.dp)
                                                .clip(CircleShape)
                                                .background(colors.mixerOriginal)
                                        )
                                        Text(
                                            text = localizedVoiceShortName(selectedVoice),
                                            color = colors.textPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Icon(
                                        imageVector = Icons.Default.UnfoldMore,
                                        contentDescription = stringResource(R.string.voice_persona),
                                        tint = colors.textMuted,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }

                                // Floating Controller Quick Toggle Chip (decoupled from floating subtitles)
                                val isControllerOn = canDrawOverlay && overlayEnabled
                                val overlayChipInteraction = remember { MutableInteractionSource() }
                                Row(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(40.dp)
                                        .tactilePressScale(overlayChipInteraction, pressedScale = 0.96f)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(
                                            if (isControllerOn) colors.statusLiveBg else colors.subtleFill
                                        )
                                        .border(
                                            BorderStroke(
                                                1.dp,
                                                if (isControllerOn) colors.statusLive.copy(alpha = 0.45f) else colors.glassBorder
                                            ),
                                            RoundedCornerShape(12.dp)
                                        )
                                        .clickable(
                                            interactionSource = overlayChipInteraction,
                                            indication = null,
                                            role = Role.Switch
                                        ) {
                                            haptic.tick()
                                            if (!Settings.canDrawOverlays(context)) {
                                                val intent = Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:${context.packageName}")
                                                )
                                                overlayPermissionLauncher.launch(intent)
                                            } else {
                                                val intent = Intent(context, OverlayWidgetService::class.java)
                                                if (isControllerOn) {
                                                    // Only disables the floating controller capsule; floating subtitles
                                                    // stay alive while dubbing in HYBRID or SUBTITLE_ONLY mode.
                                                    viewModel.updateOverlayEnabled(false)
                                                } else {
                                                    coroutineScope.launch {
                                                        viewModel.setOverlayEnabledAndAwait(true)
                                                        context.startService(intent)
                                                    }
                                                    Toast.makeText(
                                                        context,
                                                        context.getString(R.string.overlay_enabled_toast),
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                        .padding(horizontal = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = stringResource(R.string.floating_widget),
                                        color = colors.textPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Text(
                                        text = when {
                                            !canDrawOverlay -> stringResource(R.string.authorize_shizuku)
                                            isControllerOn -> stringResource(R.string.overlay_on)
                                            else -> stringResource(R.string.overlay_off)
                                        },
                                        color = if (isControllerOn) colors.statusLive else colors.textMuted,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }
                        }
                    }

                    // Card 2: Isolated Dual Audio Mixer Bento Card (slider drags never recompose MainScreen)
                    AudioMixerCard(viewModel = viewModel)
                }
            }
        }
}

@Composable
private fun AudioMixerCard(viewModel: MainViewModel) {
    val colors = ALADThemeTokens.colors
    val context = LocalContext.current
    val haptic = rememberALADHaptic()
    val dubbingVol by viewModel.dubbingVolume.collectAsState()
    val isDubbingMuted by viewModel.isDubbingMuted.collectAsState()
    val originalVol by viewModel.originalVolumeRatio.collectAsState()
    val isOriginalMuted by viewModel.isOriginalMuted.collectAsState()
    val activeBackend by viewModel.activeCaptureBackend.collectAsState()
    var zeroWarnShown by remember { mutableStateOf(false) }
    val warnOnZeroOriginal = activeBackend.equals("MediaProjection", ignoreCase = true)

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Tune,
                        contentDescription = null,
                        tint = colors.mixerDubbing,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.audio_mixer),
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Honest roadmap badge for upcoming transcript history
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(colors.subtleFill)
                        .clickable {
                            Toast.makeText(
                                context,
                                context.getString(R.string.labs_transcript_desc),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = stringResource(R.string.transcript_coming_soon),
                        color = colors.textMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }

            // Track 1: AI Dubbed Voice
            AudioMixerTrackRow(
                label = stringResource(R.string.dubbed_voice_volume),
                volume = dubbingVol,
                isMuted = isDubbingMuted,
                activeColor = colors.mixerDubbing,
                muteContentDescription = stringResource(R.string.mute_dubbing),
                onToggleMute = {
                    haptic.tick()
                    viewModel.toggleDubbingMute()
                },
                onVolumeChange = { v ->
                    if (isDubbingMuted && v > 0f) viewModel.setDubbingMuted(false)
                    viewModel.setDubbingVolume(v)
                }
            )

            // Track 2: Original Media Audio
            AudioMixerTrackRow(
                label = stringResource(R.string.original_media_volume),
                volume = originalVol,
                isMuted = isOriginalMuted,
                activeColor = colors.mixerOriginal,
                muteContentDescription = stringResource(R.string.mute_original),
                onToggleMute = {
                    haptic.tick()
                    val willMute = !isOriginalMuted
                    viewModel.toggleOriginalMute()
                    if (willMute && warnOnZeroOriginal && !zeroWarnShown) {
                        zeroWarnShown = true
                        Toast.makeText(
                            context,
                            context.getString(R.string.original_zero_hint),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                },
                onVolumeChange = { v ->
                    if (isOriginalMuted && v > 0f) viewModel.setOriginalMuted(false)
                    viewModel.setOriginalVolumeRatio(v)
                    if (v <= 0.01f && warnOnZeroOriginal && !zeroWarnShown) {
                        zeroWarnShown = true
                        Toast.makeText(
                            context,
                            context.getString(R.string.original_zero_hint),
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            )
        }
    }
}

@Composable
private fun LiveHeroCard(
    viewModel: MainViewModel,
    activeBackend: String,
    selectedVoice: String,
    selectedMode: String
) {
    val colors = ALADThemeTokens.colors
    val liveSubtitleText by viewModel.liveSubtitleText.collectAsState()
    val liveSourceSubtitleText by viewModel.liveSourceSubtitleText.collectAsState()
    val showDualSubtitles by viewModel.showDualSubtitles.collectAsState()
    val displayBackend = when {
        activeBackend.equals("MediaProjection", ignoreCase = true) -> "MediaProj"
        else -> activeBackend
    }
    val headerLabel = if (displayBackend.isNotBlank()) {
        "${stringResource(R.string.live_subtitles)} · $displayBackend"
    } else {
        stringResource(R.string.live_subtitles)
    }

    GlassCard(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        borderAccent = colors.mixerDubbing
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(colors.statusLive)
                    )
                    Text(
                        text = headerLabel,
                        color = colors.mixerDubbing,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    text = "${localizedVoiceShortName(selectedVoice)} · ${localizedModeShortName(selectedMode)}",
                    color = colors.textMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 185.dp)
                )
            }

            // Isolated Real-RMS Bell-Curve Glowing Waveform (reads amplitude in Draw phase)
            AnimatedWaveform(
                amplitudeFlow = viewModel.audioAmplitude,
                modifier = Modifier.height(42.dp)
            )

            if (liveSubtitleText.isNotEmpty() || (showDualSubtitles && liveSourceSubtitleText.isNotEmpty())) {
                if (showDualSubtitles && liveSourceSubtitleText.isNotEmpty()) {
                    Text(
                        text = liveSourceSubtitleText,
                        color = colors.textSecondary,
                        fontSize = 11.5.sp,
                        lineHeight = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (liveSubtitleText.isNotEmpty()) {
                    Text(
                        text = liveSubtitleText,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.subtitles_waiting),
                    color = colors.textMuted,
                    fontSize = 12.sp,
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
private fun ScenePresetRow(
    selectedMode: String,
    onSelectVideo: () -> Unit,
    onSelectPodcast: () -> Unit,
    onSelectStudy: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    val activeKey = when (selectedMode) {
        UserPreferencesRepository.MODE_SUBTITLE_ONLY -> "study"
        UserPreferencesRepository.MODE_AUDIO_ONLY -> "podcast"
        else -> "video"
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        val items = listOf(
            Triple("video", "🎬 ${stringResource(R.string.preset_video)}", onSelectVideo),
            Triple("podcast", "🎧 ${stringResource(R.string.preset_podcast)}", onSelectPodcast),
            Triple("study", "📖 ${stringResource(R.string.preset_study)}", onSelectStudy)
        )
        items.forEach { (key, label, onClick) ->
            val selected = activeKey == key
            val interactionSource = remember { MutableInteractionSource() }
            GlassCard(
                modifier = Modifier
                    .weight(1f)
                    .height(42.dp)
                    .tactilePressScale(interactionSource, pressedScale = 0.96f),
                shape = RoundedCornerShape(14.dp),
                borderAccent = if (selected) colors.mixerDubbing else null
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = interactionSource,
                            indication = null,
                            role = Role.Button,
                            onClick = onClick
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.textPrimary else colors.textSecondary,
                        fontSize = 12.5.sp,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun AudioMixerTrackRow(
    label: String,
    volume: Float,
    isMuted: Boolean,
    activeColor: Color,
    muteContentDescription: String,
    onToggleMute: () -> Unit,
    onVolumeChange: (Float) -> Unit
) {
    val colors = ALADThemeTokens.colors
    val trackColor = if (isMuted) colors.mixerMutedTrack else activeColor

    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = label,
                color = colors.textSecondary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isMuted) stringResource(R.string.muted_label) else "${(volume * 100).toInt()}%",
                    color = if (isMuted) colors.statusError else activeColor,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
                )
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(
                            if (isMuted) colors.statusError.copy(alpha = 0.16f) else colors.subtleFill
                        )
                        .clickable(role = Role.Button, onClick = onToggleMute),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isMuted) Icons.AutoMirrored.Filled.VolumeOff else Icons.AutoMirrored.Filled.VolumeUp,
                        contentDescription = muteContentDescription,
                        tint = if (isMuted) colors.statusError else colors.textSecondary,
                        modifier = Modifier.size(17.dp)
                    )
                }
            }
        }
        Slider(
            value = volume,
            onValueChange = onVolumeChange,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(
                thumbColor = trackColor,
                activeTrackColor = trackColor,
                inactiveTrackColor = colors.mixerMutedTrack.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(32.dp)
        )
    }
}

@Composable
private fun QuickGuideStepRow(
    stepNum: String,
    title: String,
    desc: String,
    accent: Color
) {
    val colors = ALADThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.subtleFill)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(accent.copy(alpha = 0.18f)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stepNum,
                color = accent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold
            )
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = desc,
                color = colors.textSecondary,
                fontSize = 11.5.sp,
                lineHeight = 16.sp
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LanguagePickerBottomSheet(
    selectedLangCode: String,
    selectedDialectCode: String,
    onSelectLanguage: (String) -> Unit,
    onSelectDialect: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var searchQuery by remember { mutableStateOf("") }

    val availableDialects = supportedDialects[selectedLangCode.split("-")[0]] ?: emptyList()

    val filteredLanguages = remember(searchQuery) {
        val q = searchQuery.trim()
        if (q.isEmpty()) {
            supportedLanguages
        } else {
            supportedLanguages.filter { (code, name) ->
                val aliases = languageSearchAliases[code].orEmpty()
                name.contains(q, ignoreCase = true) ||
                    code.contains(q, ignoreCase = true) ||
                    aliases.contains(q, ignoreCase = true)
            }
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(0.82f)
                .navigationBarsPadding()
                .padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.target_dubbing_language),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.done),
                        color = colors.mixerDubbing,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // Search input (supports English, ISO code, and native scripts like 中文 / فارسی / 日本語)
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = {
                    Text(
                        text = stringResource(R.string.search_language_hint),
                        color = colors.textMuted,
                        fontSize = 13.sp
                    )
                },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = colors.textMuted,
                        modifier = Modifier.size(18.dp)
                    )
                },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.clear_text),
                                tint = colors.textMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.subtleFill,
                    unfocusedContainerColor = colors.subtleFill,
                    focusedBorderColor = colors.mixerDubbing,
                    unfocusedBorderColor = colors.glassBorder,
                    focusedTextColor = colors.textPrimary,
                    unfocusedTextColor = colors.textPrimary
                ),
                modifier = Modifier.fillMaxWidth()
            )

            // Quick popular language chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                quickLanguageCodes.forEach { code ->
                    val label = supportedLanguagesByCode[code] ?: code
                    val isSelected = selectedLangCode == code
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(if (isSelected) colors.mixerDubbing.copy(alpha = 0.18f) else colors.subtleFill)
                            .border(
                                BorderStroke(
                                    1.dp,
                                    if (isSelected) colors.mixerDubbing else colors.glassBorder
                                ),
                                CircleShape
                            )
                            .clickable(role = Role.RadioButton) { onSelectLanguage(code) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) colors.mixerDubbing else colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                    }
                }
            }

            // Contextual Dialect chips when selected language has dialects
            if (availableDialects.isNotEmpty() && searchQuery.isEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(R.string.target_dialect),
                        color = colors.textMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        val stdSelected = selectedDialectCode.isEmpty()
                        DialectChip(
                            label = stringResource(R.string.standard_dialect),
                            selected = stdSelected,
                            onClick = { onSelectDialect("") }
                        )
                        availableDialects.forEach { dialect ->
                            DialectChip(
                                label = dialect.displayName,
                                selected = selectedDialectCode.equals(dialect.code, ignoreCase = true),
                                onClick = { onSelectDialect(dialect.code) }
                            )
                        }
                    }
                }
            }

            // LazyColumn for smooth 107-language browsing
            if (filteredLanguages.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = stringResource(R.string.no_results_found),
                        color = colors.textMuted,
                        fontSize = 13.sp
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    contentPadding = PaddingValues(bottom = 16.dp)
                ) {
                    items(filteredLanguages, key = { it.first }) { (code, name) ->
                        val isSelected = selectedLangCode == code
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(
                                    if (isSelected) colors.mixerDubbing.copy(alpha = 0.14f) else colors.subtleFill
                                )
                                .then(
                                    if (isSelected) {
                                        Modifier.border(
                                            BorderStroke(1.dp, colors.mixerDubbing.copy(alpha = 0.55f)),
                                            RoundedCornerShape(14.dp)
                                        )
                                    } else {
                                        Modifier
                                    }
                                )
                                .clickable(role = Role.RadioButton) {
                                    onSelectLanguage(code)
                                    if (supportedDialects[code].isNullOrEmpty()) {
                                        onDismiss()
                                    }
                                }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = name,
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                            )
                            Text(
                                text = code.uppercase(),
                                color = if (isSelected) colors.mixerDubbing else colors.textMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DialectChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (selected) colors.mixerOriginal.copy(alpha = 0.18f) else colors.subtleFill)
            .border(
                BorderStroke(1.dp, if (selected) colors.mixerOriginal else colors.glassBorder),
                RoundedCornerShape(10.dp)
            )
            .clickable(role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = if (selected) colors.mixerOriginal else colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VoicePersonaBottomSheet(
    selectedVoice: String,
    onSelectVoice: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = stringResource(R.string.voice_persona),
                color = colors.textPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = stringResource(R.string.voice_persona_desc),
                color = colors.textSecondary,
                fontSize = 12.sp
            )
            Spacer(modifier = Modifier.height(4.dp))

            UserPreferencesRepository.AVAILABLE_VOICES.forEach { voice ->
                val isSelected = voice == selectedVoice
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) colors.mixerOriginal.copy(alpha = 0.16f) else colors.subtleFill
                        )
                        .border(
                            BorderStroke(
                                1.dp,
                                if (isSelected) colors.mixerOriginal else colors.glassBorder
                            ),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(role = Role.RadioButton) { onSelectVoice(voice) }
                        .padding(horizontal = 14.dp, vertical = 13.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = localizedVoiceShortName(voice),
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = colors.mixerOriginal,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun localizedVoiceShortName(voice: String): String = when (voice) {
    UserPreferencesRepository.VOICE_AUTO -> stringResource(R.string.voice_auto)
    "Puck" -> stringResource(R.string.voice_puck)
    "Charon" -> stringResource(R.string.voice_charon)
    "Aoede" -> stringResource(R.string.voice_aoede)
    "Fenrir" -> stringResource(R.string.voice_fenrir)
    "Kore" -> stringResource(R.string.voice_kore)
    else -> voice
}

@Composable
private fun localizedModeShortName(mode: String): String = when (mode) {
    UserPreferencesRepository.MODE_AUDIO_ONLY -> stringResource(R.string.mode_audio_only)
    UserPreferencesRepository.MODE_SUBTITLE_ONLY -> stringResource(R.string.mode_subtitle_only)
    else -> stringResource(R.string.mode_hybrid)
}

/**
 * Preserved signature ALAD real-RMS bell-curve dual-sine glowing waveform
 * with zero per-frame allocations: Path objects are reused, Brushes are cached
 * via drawWithCache, and phase/amplitude states are read inside onDrawBehind.
 */
@Composable
fun AnimatedWaveform(
    amplitudeFlow: StateFlow<Float>,
    modifier: Modifier = Modifier
) {
    val colors = ALADThemeTokens.colors
    val amplitude by amplitudeFlow.collectAsState()
    val animatedAmplitude = animateFloatAsState(
        targetValue = amplitude.coerceIn(0.05f, 1f),
        animationSpec = tween(70, easing = LinearEasing),
        label = "amplitude"
    )

    val infiniteTransition = rememberInfiniteTransition(label = "waveform")
    val phase = infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = 2f * Math.PI.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val wavePath = remember { Path() }
    val fillPath = remember { Path() }

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .drawWithCache {
                val width = size.width
                val height = size.height
                val centerY = height * 0.50f
                val stepCount = 30
                val stepX = width / stepCount
                val fillBrush = Brush.verticalGradient(
                    colors = listOf(
                        colors.mixerDubbing.copy(alpha = if (colors.isDark) 0.30f else 0.22f),
                        colors.ctaMid.copy(alpha = 0.08f),
                        Color.Transparent
                    ),
                    startY = centerY - height * 0.4f,
                    endY = height
                )
                val strokeBrush = Brush.horizontalGradient(
                    colors = listOf(colors.mixerDubbing, colors.ctaMid, colors.mixerOriginal)
                )
                val strokeStyle = Stroke(width = 2.8.dp.toPx(), cap = StrokeCap.Round)

                onDrawBehind {
                    val currentPhase = phase.value
                    val currentAmp = animatedAmplitude.value
                    val maxDisplacement = height * 0.40f * (0.18f + currentAmp * 1.75f)
                    val maxDelta = height * 0.44f

                    wavePath.reset()
                    fillPath.reset()
                    fillPath.moveTo(0f, height)

                    for (i in 0..stepCount) {
                        val x = i * stepX
                        val normalizedX = i.toFloat() / stepCount
                        val window = (sin(normalizedX * Math.PI).toFloat()).coerceIn(0.12f, 1f)
                        val wave1 = sin(currentPhase + (normalizedX * 4.2f * Math.PI.toFloat())) * 0.65f
                        val wave2 = sin((currentPhase * 1.4f) + (normalizedX * 6.5f * Math.PI.toFloat())) * 0.35f
                        val combinedWave = (wave1 + wave2) * window
                        val y = centerY - (combinedWave * maxDisplacement).coerceIn(-maxDelta, maxDelta)

                        if (i == 0) {
                            wavePath.moveTo(x, y)
                        } else {
                            wavePath.lineTo(x, y)
                        }
                        fillPath.lineTo(x, y)
                    }

                    fillPath.lineTo(width, height)
                    fillPath.close()

                    drawPath(path = fillPath, brush = fillBrush)
                    drawPath(path = wavePath, brush = strokeBrush, style = strokeStyle)
                }
            }
    )
}

/**
 * Preserved signature ALAD Start/Stop pill CTA:
 * - Full pill RoundedCornerShape(32.dp)
 * - Spring press animation (0.97f) + native CONFIRM haptic feedback
 * - Smooth animated color transition between Start & Stop states
 * - Diagonal specular border + top 1dp specular highlight sheen
 */
@Composable
fun StartStopDubbingButton(
    isConnected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = ALADThemeTokens.colors
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val haptic = rememberALADHaptic()

    val scale by animateFloatAsState(
        targetValue = if (isPressed) 0.97f else 1.0f,
        animationSpec = spring(stiffness = Spring.StiffnessMedium),
        label = "cta_scale"
    )

    val startColor by animateColorAsState(
        targetValue = if (isConnected) colors.ctaStopStart else colors.ctaStart,
        animationSpec = tween(240),
        label = "cta_start_color"
    )
    val midColor by animateColorAsState(
        targetValue = if (isConnected) colors.ctaStopEnd else colors.ctaMid,
        animationSpec = tween(240),
        label = "cta_mid_color"
    )
    val endColor by animateColorAsState(
        targetValue = if (isConnected) colors.ctaStopEnd else colors.ctaEnd,
        animationSpec = tween(240),
        label = "cta_end_color"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(58.dp)
            .scale(scale)
            .clip(RoundedCornerShape(32.dp))
            .background(Brush.horizontalGradient(listOf(startColor, midColor, endColor)))
            .border(
                BorderStroke(
                    1.2.dp,
                    Brush.linearGradient(
                        listOf(
                            Color.White.copy(alpha = 0.58f),
                            Color.White.copy(alpha = 0.14f)
                        )
                    )
                ),
                shape = RoundedCornerShape(32.dp)
            )
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = {
                    haptic.confirm()
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        // Signature specular top highlight sheen inside pill
        Box(
            modifier = Modifier
                .fillMaxWidth(0.88f)
                .height(1.dp)
                .align(Alignment.TopCenter)
                .padding(top = 1.dp)
                .background(
                    Brush.horizontalGradient(
                        listOf(
                            Color.Transparent,
                            Color.White.copy(alpha = 0.60f),
                            Color.Transparent
                        )
                    )
                )
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (isConnected) Icons.Default.Stop else Icons.Default.PlayArrow,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(22.dp)
            )
            Text(
                text = if (isConnected) stringResource(R.string.btn_stop) else stringResource(R.string.btn_start),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.3.sp
            )
        }
    }
}
