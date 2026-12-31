package com.alad.app.presentation.settings

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alad.app.R
import com.alad.app.core.audio.shizuku.ShizukuHelper
import com.alad.app.core.locale.AppLocaleManager
import com.alad.app.core.network.ALADWebSocketManager
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.ui.theme.*
import rikka.shizuku.Shizuku

private enum class ActiveSettingsSheet {
    NONE, LANGUAGE, CONNECTION, PROMPT, CAPTURE, SUBTITLE_STYLE, LABS
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onBack: () -> Unit
) {
    val themeMode by viewModel.themeMode.collectAsState()
    val apiKey by viewModel.userApiKey.collectAsState()
    val customWsUrl by viewModel.customWsUrl.collectAsState()
    val modelName by viewModel.modelName.collectAsState()
    val customPrompt by viewModel.customPrompt.collectAsState()
    val captureMode by viewModel.captureMode.collectAsState()
    val showDualSubtitles by viewModel.showDualSubtitles.collectAsState()
    val subtitleFontSize by viewModel.subtitleFontSize.collectAsState()
    val subtitleBgAlpha by viewModel.subtitleBgAlpha.collectAsState()
    val subtitleWidthDp by viewModel.subtitleWidthDp.collectAsState()
    val testState by viewModel.connectionTestState.collectAsState()

    val colors = ALADThemeTokens.colors
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val haptic = LocalHapticFeedback.current

    var activeSheet by remember { mutableStateOf(ActiveSettingsSheet.NONE) }
    var selectedLanguageTag by remember(configuration) {
        mutableStateOf(AppLocaleManager.getSelectedTag(context))
    }
    var shizukuStatus by remember { mutableStateOf(ShizukuHelper.statusLabel()) }
    var shizukuHasPermission by remember { mutableStateOf(ShizukuHelper.hasPermission()) }

    // Async Shizuku permission listener so UI refreshes immediately after user grants permission
    DisposableEffect(Unit) {
        val listener = Shizuku.OnRequestPermissionResultListener { requestCode, _ ->
            if (requestCode == ShizukuHelper.PERMISSION_REQUEST_CODE) {
                shizukuStatus = ShizukuHelper.statusLabel()
                shizukuHasPermission = ShizukuHelper.hasPermission()
            }
        }
        try {
            Shizuku.addRequestPermissionResultListener(listener)
        } catch (_: Throwable) {}
        onDispose {
            try {
                Shizuku.removeRequestPermissionResultListener(listener)
            } catch (_: Throwable) {}
        }
    }

    val modelSummary = when (modelName) {
        ALADWebSocketManager.DEFAULT_MODEL -> "Gemini 3.5 Live Translate"
        ALADWebSocketManager.GENERIC_LIVE_MODEL -> "Gemini 2.5 Flash Live"
        else -> modelName.removePrefix("models/")
    }

    val connectionBadgeText = when (val st = testState) {
        is ConnectionTestState.Success -> stringResource(R.string.connection_ok_ms, st.latencyMs)
        is ConnectionTestState.Testing -> stringResource(R.string.testing_connection)
        is ConnectionTestState.Error -> stringResource(R.string.status_error_short)
        ConnectionTestState.Idle -> if (apiKey.isBlank()) {
            stringResource(R.string.connection_not_set)
        } else {
            stringResource(R.string.connection_configured)
        }
    }
    val connectionBadgeColor = when (testState) {
        is ConnectionTestState.Success -> colors.statusLive
        is ConnectionTestState.Error -> colors.statusError
        is ConnectionTestState.Testing -> colors.statusWarn
        ConnectionTestState.Idle -> if (apiKey.isBlank()) colors.statusWarn else colors.statusLive
    }

    // Active ModalBottomSheets
    when (activeSheet) {
        ActiveSettingsSheet.LANGUAGE -> {
            AppLanguageSheet(
                selectedTag = selectedLanguageTag,
                onSelectLanguage = { tag ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    activeSheet = ActiveSettingsSheet.NONE
                    if (AppLocaleManager.setAppLanguage(context, tag)) {
                        selectedLanguageTag = tag
                    }
                },
                onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
            )
        }
        ActiveSettingsSheet.CONNECTION -> {
            ConnectionAndModelSheet(
                initialApiKey = apiKey,
                initialModel = modelName,
                initialWsUrl = customWsUrl,
                testState = testState,
                onApplyAndTest = { k, m, w -> viewModel.applyConnectionAndTest(k, m, w) },
                onGetApiKey = {
                    val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/app/apikey"))
                    context.startActivity(intent)
                },
                onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
            )
        }
        ActiveSettingsSheet.PROMPT -> {
            PromptGlossarySheet(
                initialPrompt = customPrompt,
                onSave = { prompt ->
                    viewModel.saveCustomPrompt(prompt)
                    Toast.makeText(context, context.getString(R.string.settings_saved), Toast.LENGTH_SHORT).show()
                    activeSheet = ActiveSettingsSheet.NONE
                },
                onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
            )
        }
        ActiveSettingsSheet.CAPTURE -> {
            CaptureBackendSheet(
                captureMode = captureMode,
                shizukuStatus = shizukuStatus,
                shizukuHasPermission = shizukuHasPermission,
                onSelectMode = { mode ->
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    viewModel.updateCaptureMode(mode)
                },
                onAuthorizeShizuku = {
                    ShizukuHelper.requestPermission()
                    shizukuStatus = ShizukuHelper.statusLabel()
                    shizukuHasPermission = ShizukuHelper.hasPermission()
                },
                onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
            )
        }
        ActiveSettingsSheet.SUBTITLE_STYLE -> {
            SubtitleStyleSheet(
                showDualSubtitles = showDualSubtitles,
                fontSize = subtitleFontSize,
                bgAlpha = subtitleBgAlpha,
                widthDp = subtitleWidthDp,
                onToggleDual = viewModel::updateShowDualSubtitles,
                onFontSizeChange = viewModel::updateSubtitleFontSize,
                onBgAlphaChange = viewModel::updateSubtitleBgAlpha,
                onWidthChange = viewModel::updateSubtitleWidthDp,
                onDismiss = { activeSheet = ActiveSettingsSheet.NONE }
            )
        }
        ActiveSettingsSheet.LABS -> {
            FlagshipLabsSheet(onDismiss = { activeSheet = ActiveSettingsSheet.NONE })
        }
        ActiveSettingsSheet.NONE -> Unit
    }

    AmbientBackground {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 18.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        GlassIconButton(
                            icon = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.close),
                            onClick = onBack,
                            tint = colors.textPrimary,
                            size = 42.dp
                        )
                        Column {
                            Text(
                                text = stringResource(R.string.settings),
                                fontWeight = FontWeight.Bold,
                                color = colors.textPrimary,
                                fontSize = 19.sp
                            )
                            Text(
                                text = stringResource(R.string.settings_subtitle),
                                color = colors.textMuted,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }
        ) { paddingValues ->
            val scrollState = rememberScrollState()
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(paddingValues)
                    .navigationBarsPadding(),
                contentAlignment = Alignment.TopCenter
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .widthIn(max = 580.dp)
                        .verticalScroll(scrollState)
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Card 1: General — Appearance Mode & App Language
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = stringResource(R.string.appearance_mode),
                                        color = colors.textPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = stringResource(R.string.appearance_overlay_note),
                                        color = colors.textMuted,
                                        fontSize = 11.sp
                                    )
                                }

                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(13.dp))
                                        .background(colors.subtleFill)
                                        .padding(3.dp),
                                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                                ) {
                                    val options = listOf(
                                        UserPreferencesRepository.THEME_SYSTEM to stringResource(R.string.theme_system),
                                        UserPreferencesRepository.THEME_LIGHT to stringResource(R.string.theme_light),
                                        UserPreferencesRepository.THEME_DARK to stringResource(R.string.theme_dark)
                                    )
                                    options.forEach { (key, label) ->
                                        val selected = themeMode == key
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(10.dp))
                                                .background(if (selected) colors.sheetSurface else Color.Transparent)
                                                .then(
                                                    if (selected) {
                                                        Modifier.border(
                                                            BorderStroke(1.dp, colors.glassBorder),
                                                            RoundedCornerShape(10.dp)
                                                        )
                                                    } else {
                                                        Modifier
                                                    }
                                                )
                                                .clickable(role = Role.RadioButton) {
                                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                    viewModel.updateThemeMode(key)
                                                }
                                                .padding(vertical = 8.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = label,
                                                color = if (selected) colors.textPrimary else colors.textSecondary,
                                                fontSize = 12.5.sp,
                                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            val currentLangLabel = AppLocaleManager.nativeNameForTag(selectedLanguageTag)
                                ?: stringResource(R.string.language_system)
                            SettingsActionRow(
                                title = stringResource(R.string.app_language),
                                subtitle = stringResource(R.string.app_language_desc),
                                badgeText = currentLangLabel,
                                badgeColor = colors.textSecondary,
                                onClick = { activeSheet = ActiveSettingsSheet.LANGUAGE }
                            )
                        }
                    }

                    // Card 2: AI Connection, Translation Prompt, and Audio Capture (cleanly separated rows)
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            // Row 1: Gemini Connection & Model Dropdown
                            SettingsActionRow(
                                title = stringResource(R.string.conn_and_model_title),
                                subtitle = modelSummary,
                                badgeText = connectionBadgeText,
                                badgeColor = connectionBadgeColor,
                                onClick = { activeSheet = ActiveSettingsSheet.CONNECTION }
                            )

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            // Row 2: Translation Prompt / Glossary (cleanly separated from capture)
                            SettingsActionRow(
                                title = stringResource(R.string.prompt_glossary_title),
                                subtitle = customPrompt.ifBlank { stringResource(R.string.prompt_glossary_empty) },
                                onClick = { activeSheet = ActiveSettingsSheet.PROMPT }
                            )

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            // Row 3: Audio Capture Backend (cleanly separated from glossary)
                            SettingsActionRow(
                                title = stringResource(R.string.capture_backend_title),
                                subtitle = shizukuStatus,
                                badgeText = if (captureMode == UserPreferencesRepository.CAPTURE_MODE_AUTO) "Shizuku" else "MediaProj",
                                badgeColor = if (shizukuHasPermission) colors.mixerDubbing else colors.textMuted,
                                onClick = {
                                    shizukuStatus = ShizukuHelper.statusLabel()
                                    shizukuHasPermission = ShizukuHelper.hasPermission()
                                    activeSheet = ActiveSettingsSheet.CAPTURE
                                }
                            )
                        }
                    }

                    // Card 3: Floating Subtitle Style (WYSIWYG) & Flagship Labs (Experimental / Coming Soon)
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(22.dp)
                    ) {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            SettingsActionRow(
                                title = stringResource(R.string.subtitle_style_title),
                                subtitle = stringResource(R.string.subtitle_style_desc),
                                badgeText = "${subtitleFontSize.toInt()}sp · ${(subtitleBgAlpha * 100).toInt()}%",
                                badgeColor = colors.textSecondary,
                                onClick = { activeSheet = ActiveSettingsSheet.SUBTITLE_STYLE }
                            )

                            HorizontalDivider(color = colors.divider, thickness = 1.dp)

                            SettingsActionRow(
                                title = stringResource(R.string.labs_title),
                                subtitle = stringResource(R.string.labs_desc),
                                badgeText = "${stringResource(R.string.badge_experimental)} / ${stringResource(R.string.badge_coming_soon)}",
                                badgeColor = colors.statusWarn,
                                onClick = { activeSheet = ActiveSettingsSheet.LABS }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsActionRow(
    title: String,
    subtitle: String,
    badgeText: String? = null,
    badgeColor: Color = ALADThemeTokens.colors.textSecondary,
    onClick: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                color = colors.textMuted,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(10.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (badgeText != null) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(badgeColor.copy(alpha = 0.14f))
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = badgeText,
                        color = badgeColor,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = colors.textMuted,
                modifier = Modifier.size(18.dp)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ConnectionAndModelSheet(
    initialApiKey: String,
    initialModel: String,
    initialWsUrl: String,
    testState: ConnectionTestState,
    onApplyAndTest: (String, String, String) -> Unit,
    onGetApiKey: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var draftKey by remember { mutableStateOf(initialApiKey) }
    var draftWsUrl by remember { mutableStateOf(initialWsUrl) }
    var keyVisible by remember { mutableStateOf(false) }

    val isPresetDefault = initialModel == ALADWebSocketManager.DEFAULT_MODEL
    val isPresetFlash = initialModel == ALADWebSocketManager.GENERIC_LIVE_MODEL
    var selectedPresetKey by remember {
        mutableStateOf(
            when {
                isPresetDefault -> ALADWebSocketManager.DEFAULT_MODEL
                isPresetFlash -> ALADWebSocketManager.GENERIC_LIVE_MODEL
                else -> "CUSTOM"
            }
        )
    }
    var customModelDraft by remember {
        mutableStateOf(if (!isPresetDefault && !isPresetFlash) initialModel else "")
    }
    var modelMenuExpanded by remember { mutableStateOf(false) }

    val modelOptions = listOf(
        ALADWebSocketManager.DEFAULT_MODEL to stringResource(R.string.model_preset_translate),
        ALADWebSocketManager.GENERIC_LIVE_MODEL to stringResource(R.string.model_preset_flash),
        "CUSTOM" to stringResource(R.string.model_preset_custom)
    )
    val selectedModelLabel = modelOptions.find { it.first == selectedPresetKey }?.second ?: selectedPresetKey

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
                .padding(horizontal = 18.dp, vertical = 6.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.conn_and_model_title),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onGetApiKey) {
                    Text(
                        text = stringResource(R.string.get_api_key),
                        color = colors.mixerDubbing,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            // API Key Input
            OutlinedTextField(
                value = draftKey,
                onValueChange = { draftKey = it },
                label = { Text(stringResource(R.string.gemini_api_key)) },
                singleLine = true,
                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { keyVisible = !keyVisible }) {
                        Icon(
                            imageVector = if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = stringResource(if (keyVisible) R.string.hide else R.string.show),
                            tint = colors.textSecondary
                        )
                    }
                },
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

            // Model Dropdown Selector (presets first, custom input revealed only when Custom is chosen)
            ExposedDropdownMenuBox(
                expanded = modelMenuExpanded,
                onExpandedChange = { modelMenuExpanded = it }
            ) {
                OutlinedTextField(
                    value = selectedModelLabel,
                    onValueChange = {},
                    readOnly = true,
                    singleLine = true,
                    label = { Text(stringResource(R.string.model_name_label)) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = modelMenuExpanded) },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = colors.subtleFill,
                        unfocusedContainerColor = colors.subtleFill,
                        focusedBorderColor = colors.mixerDubbing,
                        unfocusedBorderColor = colors.glassBorder,
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor()
                )

                ExposedDropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false },
                    modifier = Modifier.background(colors.sheetSurface)
                ) {
                    modelOptions.forEach { (key, label) ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = label,
                                    color = if (key == selectedPresetKey) colors.mixerDubbing else colors.textPrimary,
                                    fontWeight = if (key == selectedPresetKey) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            onClick = {
                                selectedPresetKey = key
                                modelMenuExpanded = false
                            }
                        )
                    }
                }
            }

            if (selectedPresetKey == "CUSTOM") {
                OutlinedTextField(
                    value = customModelDraft,
                    onValueChange = { customModelDraft = it },
                    label = { Text(stringResource(R.string.custom_model_input_label)) },
                    placeholder = { Text("models/gemini-...", color = colors.textMuted) },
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
            }

            // Custom WSS Proxy URL
            OutlinedTextField(
                value = draftWsUrl,
                onValueChange = { draftWsUrl = it },
                label = { Text(stringResource(R.string.custom_ws_url_label)) },
                placeholder = { Text("wss://your-proxy.example.com", color = colors.textMuted) },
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

            // Live Handshake Feedback Banner
            when (testState) {
                is ConnectionTestState.Success -> {
                    Text(
                        text = "✓ ${stringResource(R.string.connection_ok_ms, testState.latencyMs)}",
                        color = colors.statusLive,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                is ConnectionTestState.Error -> {
                    Text(
                        text = testState.message,
                        color = colors.statusError,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
                else -> Unit
            }

            val resolvedModel = if (selectedPresetKey == "CUSTOM") {
                customModelDraft.trim().ifEmpty { ALADWebSocketManager.DEFAULT_MODEL }
            } else {
                selectedPresetKey
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.horizontalGradient(listOf(colors.ctaStart, colors.ctaMid, colors.ctaEnd))
                    )
                    .clickable(enabled = testState !is ConnectionTestState.Testing, role = Role.Button) {
                        onApplyAndTest(draftKey, resolvedModel, draftWsUrl)
                    },
                contentAlignment = Alignment.Center
            ) {
                if (testState is ConnectionTestState.Testing) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.testing_connection),
                            color = Color.White,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                } else {
                    Text(
                        text = stringResource(R.string.apply_and_test_connection),
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 14.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PromptGlossarySheet(
    initialPrompt: String,
    onSave: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    var draftPrompt by remember { mutableStateOf(initialPrompt) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.prompt_glossary_title),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = { onSave(draftPrompt) }) {
                    Text(
                        text = stringResource(R.string.done),
                        color = colors.mixerDubbing,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            OutlinedTextField(
                value = draftPrompt,
                onValueChange = { draftPrompt = it },
                label = { Text(stringResource(R.string.custom_prompt_label)) },
                placeholder = { Text(stringResource(R.string.custom_prompt_hint), color = colors.textMuted) },
                minLines = 3,
                maxLines = 5,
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

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = stringResource(R.string.prompt_templates_label),
                    color = colors.textMuted,
                    fontSize = 11.sp
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.statusWarnBg)
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                ) {
                    Text(
                        text = stringResource(R.string.badge_experimental),
                        color = colors.statusWarn,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val templates = listOf(
                    "AI / Tech" to "Keep English AI, software engineering, and product terms untranslated.",
                    "Anime" to "Translate in natural conversational style while preserving anime honorifics and tone.",
                    stringResource(R.string.clear_text) to ""
                )
                templates.forEach { (label, content) ->
                    Box(
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(colors.subtleFill)
                            .border(BorderStroke(1.dp, colors.glassBorder), CircleShape)
                            .clickable { draftPrompt = content }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    ) {
                        Text(
                            text = label,
                            color = colors.textPrimary,
                            fontSize = 12.sp
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CaptureBackendSheet(
    captureMode: String,
    shizukuStatus: String,
    shizukuHasPermission: Boolean,
    onSelectMode: (String) -> Unit,
    onAuthorizeShizuku: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = ALADThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = stringResource(R.string.capture_backend_title),
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = shizukuStatus,
                        color = if (shizukuHasPermission) colors.statusLive else colors.textMuted,
                        fontSize = 12.sp
                    )
                }
                if (ShizukuHelper.isAvailable() && !shizukuHasPermission) {
                    TextButton(onClick = onAuthorizeShizuku) {
                        Text(
                            text = stringResource(R.string.authorize_shizuku),
                            color = colors.mixerDubbing,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            val options = listOf(
                UserPreferencesRepository.CAPTURE_MODE_AUTO to stringResource(R.string.capture_mode_auto),
                UserPreferencesRepository.CAPTURE_MODE_MEDIA_PROJECTION to stringResource(R.string.capture_mode_media_projection)
            )
            options.forEach { (modeKey, modeLabel) ->
                val isSelected = captureMode == modeKey
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (isSelected) colors.mixerDubbing.copy(alpha = 0.14f) else colors.subtleFill
                        )
                        .border(
                            BorderStroke(1.dp, if (isSelected) colors.mixerDubbing else colors.glassBorder),
                            RoundedCornerShape(14.dp)
                        )
                        .clickable(role = Role.RadioButton) { onSelectMode(modeKey) }
                        .padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = modeLabel,
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.weight(1f)
                    )
                    if (isSelected) {
                        Icon(
                            imageVector = Icons.Default.CheckCircle,
                            contentDescription = null,
                            tint = colors.mixerDubbing,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SubtitleStyleSheet(
    showDualSubtitles: Boolean,
    fontSize: Float,
    bgAlpha: Float,
    widthDp: Int,
    onToggleDual: (Boolean) -> Unit,
    onFontSizeChange: (Float) -> Unit,
    onBgAlphaChange: (Float) -> Unit,
    onWidthChange: (Int) -> Unit,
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
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.subtitle_style_title),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.done),
                        color = colors.mixerDubbing,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            // WYSIWYG Split Bright / Dark Simulated Video Backdrop
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .border(BorderStroke(1.dp, colors.glassBorder), RoundedCornerShape(16.dp)),
                contentAlignment = Alignment.Center
            ) {
                Row(modifier = Modifier.fillMaxSize()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Brush.verticalGradient(listOf(Color(0xFFCBD5E1), Color(0xFF94A3B8))))
                            .padding(8.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.preview_bright_scene),
                            color = Color(0xFF1E293B).copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .background(Brush.verticalGradient(listOf(Color(0xFF1E293B), Color(0xFF0B0E14))))
                            .padding(8.dp),
                        contentAlignment = Alignment.TopEnd
                    ) {
                        Text(
                            text = stringResource(R.string.preview_dark_scene),
                            color = Color(0xFFE2E8F0).copy(alpha = 0.7f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }

                // Live Preview Subtitle Card (Always Cinema Dark tokens)
                val widthFraction = ((widthDp - 240f) / 180f).coerceIn(0f, 1f) * 0.32f + 0.62f
                val shadowBlur = if (bgAlpha < 0.25f) 8f else 3f
                Box(
                    modifier = Modifier
                        .fillMaxWidth(widthFraction)
                        .clip(RoundedCornerShape(14.dp))
                        .background(OverlayCinemaColors.SubtitleBgBase.copy(alpha = bgAlpha))
                        .then(
                            if (bgAlpha >= 0.15f) {
                                Modifier.border(
                                    BorderStroke(1.dp, OverlayCinemaColors.SubtitleBorder),
                                    RoundedCornerShape(14.dp)
                                )
                            } else {
                                Modifier
                            }
                        )
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (showDualSubtitles) {
                            Text(
                                text = "Real-time AI dubbing preview",
                                color = OverlayCinemaColors.SubtitleSourceText,
                                fontSize = (fontSize - 3f).coerceAtLeast(10f).sp,
                                textAlign = TextAlign.Center,
                                style = TextStyle(
                                    shadow = Shadow(
                                        color = Color.Black.copy(alpha = 0.9f),
                                        offset = Offset(1f, 1f),
                                        blurRadius = shadowBlur
                                    )
                                )
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                        }
                        Text(
                            text = stringResource(R.string.subtitles_preview),
                            color = OverlayCinemaColors.SubtitlePrimaryText,
                            fontSize = fontSize.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                            style = TextStyle(
                                shadow = Shadow(
                                    color = Color.Black.copy(alpha = 0.95f),
                                    offset = Offset(1f, 1f),
                                    blurRadius = shadowBlur
                                )
                            )
                        )
                    }
                }
            }

            // Dual Subtitles Toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dual_subtitles),
                        color = colors.textPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.dual_subtitles_desc),
                        color = colors.textMuted,
                        fontSize = 11.5.sp
                    )
                }
                Switch(
                    checked = showDualSubtitles,
                    onCheckedChange = onToggleDual,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = colors.mixerDubbing
                    )
                )
            }

            // Font Size Slider
            StyleSliderRow(
                label = stringResource(R.string.subtitle_font_size),
                valueText = "${fontSize.toInt()}sp",
                value = fontSize,
                range = 12f..24f,
                onChange = onFontSizeChange
            )

            // Background Opacity Slider (0% - 95%, supporting pure borderless cinema outline)
            StyleSliderRow(
                label = stringResource(R.string.subtitle_bg_opacity),
                valueText = "${(bgAlpha * 100).toInt()}%",
                value = bgAlpha,
                range = 0f..0.95f,
                onChange = onBgAlphaChange
            )

            // Box Width Slider
            StyleSliderRow(
                label = stringResource(R.string.subtitle_box_width),
                valueText = "${widthDp}dp",
                value = widthDp.toFloat(),
                range = 240f..420f,
                onChange = { onWidthChange(it.toInt()) }
            )

            Spacer(modifier = Modifier.height(8.dp))
        }
    }
}

@Composable
private fun StyleSliderRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit
) {
    val colors = ALADThemeTokens.colors
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, color = colors.textSecondary, fontSize = 12.5.sp)
            Text(
                text = valueText,
                color = colors.mixerDubbing,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
            )
        }
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = colors.mixerDubbing,
                activeTrackColor = colors.mixerDubbing,
                inactiveTrackColor = colors.mixerMutedTrack.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(30.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FlagshipLabsSheet(onDismiss: () -> Unit) {
    val colors = ALADThemeTokens.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = colors.sheetSurface,
        scrimColor = colors.scrim,
        shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.labs_title),
                    color = colors.textPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                TextButton(onClick = onDismiss) {
                    Text(
                        text = stringResource(R.string.close),
                        color = colors.mixerDubbing,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }

            LabsRoadmapItem(
                title = stringResource(R.string.labs_vad_title),
                desc = stringResource(R.string.labs_vad_desc),
                badge = stringResource(R.string.badge_experimental)
            )
            LabsRoadmapItem(
                title = stringResource(R.string.labs_podcast_title),
                desc = stringResource(R.string.labs_podcast_desc),
                badge = stringResource(R.string.badge_experimental)
            )
            LabsRoadmapItem(
                title = stringResource(R.string.labs_transcript_title),
                desc = stringResource(R.string.labs_transcript_desc),
                badge = stringResource(R.string.badge_coming_soon)
            )

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun LabsRoadmapItem(
    title: String,
    desc: String,
    badge: String
) {
    val colors = ALADThemeTokens.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(colors.subtleFill)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = title,
                color = colors.textPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.statusWarnBg)
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(
                    text = badge,
                    color = colors.statusWarn,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Text(
            text = desc,
            color = colors.textMuted,
            fontSize = 12.sp,
            lineHeight = 17.sp
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppLanguageSheet(
    selectedTag: String,
    onSelectLanguage: (String) -> Unit,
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
                .padding(horizontal = 18.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Language,
                    contentDescription = null,
                    tint = colors.mixerDubbing,
                    modifier = Modifier.size(20.dp)
                )
                Column {
                    Text(
                        text = stringResource(R.string.app_language),
                        color = colors.textPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = stringResource(R.string.app_language_sheet_desc),
                        color = colors.textMuted,
                        fontSize = 12.sp
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                val options = buildList {
                    add(AppLocaleManager.TAG_SYSTEM to stringResource(R.string.language_system))
                    AppLocaleManager.supportedAppLanguages.forEach { option ->
                        add(option.tag to option.nativeName)
                    }
                }

                options.forEach { (tag, label) ->
                    val isSelected = selectedTag == tag
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                if (isSelected) colors.mixerDubbing.copy(alpha = 0.14f) else colors.subtleFill
                            )
                            .border(
                                BorderStroke(1.dp, if (isSelected) colors.mixerDubbing else colors.glassBorder),
                                RoundedCornerShape(14.dp)
                            )
                            .clickable(role = Role.RadioButton) { onSelectLanguage(tag) }
                            .padding(horizontal = 14.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = label,
                            color = colors.textPrimary,
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = colors.mixerDubbing,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}
