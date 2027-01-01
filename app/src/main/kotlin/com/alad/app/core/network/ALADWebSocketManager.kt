package com.alad.app.core.network

import android.util.Base64
import android.util.Log
import com.alad.app.data.repository.UserPreferencesRepository
import com.alad.app.presentation.main.supportedDialects
import com.alad.app.presentation.main.supportedLanguages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject

class ALADWebSocketManager(private val client: OkHttpClient) {
    @Volatile
    private var activeWebSocket: WebSocket? = null

    var onBinaryMessageReceived: ((ByteArray) -> Unit)? = null
    var onTextMessageReceived: ((String) -> Unit)? = null
    var onSourceTextReceived: ((String) -> Unit)? = null
    var onTurnComplete: (() -> Unit)? = null
    var onInterrupted: (() -> Unit)? = null
    var onStatusChanged: ((String) -> Unit)? = null
    var onFatalError: ((String) -> Unit)? = null
    @Volatile
    var shouldDecodeAudio: Boolean = true

    companion object {
        private const val TAG = "ALADWebSocketManager"
        const val DEFAULT_GEMINI_WS_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val DEFAULT_MODEL = "models/gemini-3.5-live-translate-preview"
        const val GENERIC_LIVE_MODEL = "models/gemini-2.5-flash-native-audio-preview-12-2025"

        private const val MAX_RECONNECT_ATTEMPTS = 8
        private const val INITIAL_RECONNECT_DELAY_MS = 1000L
        // ~6s of queued 25Hz Base64 PCM JSON; avoids OkHttp 16MB hard-close and stale latency spikes on bad networks
        internal const val MAX_PENDING_SEND_BYTES = 256 * 1024L

        internal fun shouldDropAudioForBackpressure(queueSizeBytes: Long): Boolean =
            queueSizeBytes > MAX_PENDING_SEND_BYTES

        /**
         * Normalizes a user-configured WSS proxy URL or falls back to Google's official endpoint.
         */
        internal fun buildWebSocketUrl(customBaseUrl: String, apiKey: String): String {
            val trimmed = customBaseUrl.trim()
            val base = if (trimmed.isEmpty()) {
                DEFAULT_GEMINI_WS_URL
            } else {
                val wsNormalized = when {
                    trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
                    trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
                    trimmed.startsWith("wss://", ignoreCase = true) || trimmed.startsWith("ws://", ignoreCase = true) -> trimmed
                    else -> "wss://$trimmed"
                }.trimEnd('/')
                if (wsNormalized.contains("BidiGenerateContent")) {
                    wsNormalized
                } else {
                    "$wsNormalized/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
                }
            }
            val separator = if (base.contains("?")) "&" else "?"
            return "${base}${separator}key=$apiKey"
        }

        /**
         * Builds the BidiGenerateContentSetup JSON payload, adapting between dedicated
         * translate models (translationConfig) and general Gemini Live audio models (systemInstruction).
         */
        internal fun buildSetupPayload(
            modelName: String,
            sourceLang: String,
            targetLang: String,
            voicePersona: String,
            targetDialect: String,
            customPrompt: String,
            resumptionHandle: String?
        ): JSONObject {
            val normalizedModel = modelName.trim().ifEmpty { DEFAULT_MODEL }.let {
                if (it.startsWith("models/")) it else "models/$it"
            }
            val isTranslateModel = normalizedModel.contains("translate", ignoreCase = true)
            val baseLangCode = targetLang.split("-")[0]
            val targetLangDisplay = supportedLanguages.find { it.first.equals(baseLangCode, ignoreCase = true) }
                ?.second?.replace(Regex("^[^A-Za-z]+"), "")?.trim() ?: targetLang

            val dialectInstruction = supportedDialects[baseLangCode]
                ?.find { it.code.equals(targetDialect, ignoreCase = true) }
                ?.promptInstruction
                ?: if (targetDialect.isNotEmpty()) "Speak and translate in $targetDialect dialect" else ""

            val extraPrompt = customPrompt.trim()

            return JSONObject().apply {
                put("setup", JSONObject().apply {
                    put("model", normalizedModel)
                    put("generationConfig", JSONObject().apply {
                        put("responseModalities", JSONArray().put("AUDIO"))
                        // Omitting speechConfig enables Gemini Live Translate's native instant voice replication
                        val cleanVoice = voicePersona.trim()
                        if (cleanVoice.isNotEmpty() && !cleanVoice.equals(UserPreferencesRepository.VOICE_AUTO, ignoreCase = true)) {
                            put("speechConfig", JSONObject().apply {
                                put("voiceConfig", JSONObject().apply {
                                    put("prebuiltVoiceConfig", JSONObject().apply {
                                        put("voiceName", cleanVoice)
                                    })
                                })
                            })
                        }
                        if (isTranslateModel) {
                            put("translationConfig", JSONObject().apply {
                                put("targetLanguageCode", targetDialect.ifEmpty { baseLangCode })
                                put("echoTargetLanguage", true)
                            })
                        }
                    })

                    val instructionParts = mutableListOf<String>()
                    if (isTranslateModel) {
                        if (dialectInstruction.isNotEmpty()) {
                            instructionParts.add("You are an expert real-time AI live audio dubber. $dialectInstruction. Maintain natural pacing and high clarity.")
                        }
                    } else {
                        val sourceHint = if (sourceLang.isNotBlank() && !sourceLang.equals("auto", ignoreCase = true)) {
                            "from $sourceLang "
                        } else {
                            ""
                        }
                        instructionParts.add(
                            "You are a simultaneous live audio interpreter. Translate the incoming speech ${sourceHint}into $targetLangDisplay ($targetLang) in real time. Output ONLY the translated speech naturally and concisely, with no commentary or explanations."
                        )
                        if (dialectInstruction.isNotEmpty()) {
                            instructionParts.add(dialectInstruction)
                        }
                    }
                    if (extraPrompt.isNotEmpty()) {
                        instructionParts.add(extraPrompt)
                    }

                    if (instructionParts.isNotEmpty()) {
                        put("systemInstruction", JSONObject().apply {
                            put("parts", JSONArray().put(JSONObject().apply {
                                put("text", instructionParts.joinToString(" "))
                            }))
                        })
                    }

                    put("inputAudioTranscription", JSONObject())
                    put("outputAudioTranscription", JSONObject())
                    put("sessionResumption", JSONObject().apply {
                        if (!resumptionHandle.isNullOrBlank()) {
                            put("handle", resumptionHandle)
                        } else {
                            put("handle", JSONObject.NULL)
                        }
                    })
                })
            }
        }
    }

    private data class ConnectionParams(
        val apiKey: String,
        val sourceLang: String,
        val targetLang: String,
        val voicePersona: String,
        val dubbingMode: String,
        val targetDialect: String,
        val customWsUrl: String,
        val modelName: String,
        val customPrompt: String
    )

    private val reconnectScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var reconnectJob: Job? = null

    @Volatile private var isSetupComplete = false
    @Volatile private var isIntentionalDisconnect = false
    @Volatile private var resumptionHandle: String? = null
    @Volatile private var lastParams: ConnectionParams? = null
    @Volatile private var reconnectAttempt = 0
    @Volatile private var usedResumptionOnCurrentSocket = false

    private val pendingAudioLock = Any()
    private val pendingAudio = mutableListOf<String>()

    fun connect(
        apiKey: String,
        sourceLang: String,
        targetLang: String,
        voicePersona: String = UserPreferencesRepository.VOICE_AUTO,
        dubbingMode: String = "HYBRID",
        targetDialect: String = "",
        customWsUrl: String = "",
        modelName: String = DEFAULT_MODEL,
        customPrompt: String = ""
    ) {
        if (apiKey.isBlank()) {
            onStatusChanged?.invoke("Error: Missing Gemini API Key")
            return
        }

        reconnectJob?.cancel()
        reconnectJob = null
        isIntentionalDisconnect = false
        reconnectAttempt = 0
        resumptionHandle = null

        val params = ConnectionParams(
            apiKey = apiKey.trim(),
            sourceLang = sourceLang,
            targetLang = targetLang,
            voicePersona = voicePersona,
            dubbingMode = dubbingMode,
            targetDialect = targetDialect,
            customWsUrl = customWsUrl,
            modelName = modelName,
            customPrompt = customPrompt
        )
        lastParams = params
        openSocket(params, handle = null)
    }

    private fun openSocket(params: ConnectionParams, handle: String?) {
        val oldSocket = activeWebSocket
        activeWebSocket = null
        oldSocket?.close(1000, "Reconnecting")

        val finalUrl = buildWebSocketUrl(params.customWsUrl, params.apiKey)
        val request = Request.Builder()
            .url(finalUrl)
            .header("x-goog-api-key", params.apiKey)
            .build()

        isSetupComplete = false
        usedResumptionOnCurrentSocket = !handle.isNullOrBlank()

        activeWebSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                if (webSocket !== activeWebSocket) return
                Log.d(TAG, "WebSocket opened (resume=${usedResumptionOnCurrentSocket})")
                onStatusChanged?.invoke("Connected")
                val payload = buildSetupPayload(
                    modelName = params.modelName,
                    sourceLang = params.sourceLang,
                    targetLang = params.targetLang,
                    voicePersona = params.voicePersona,
                    targetDialect = params.targetDialect,
                    customPrompt = params.customPrompt,
                    resumptionHandle = handle
                )
                val hasSpeechConfig = payload.optJSONObject("setup")
                    ?.optJSONObject("generationConfig")
                    ?.has("speechConfig") == true
                Log.d(
                    TAG,
                    "Sending setup for model=${params.modelName}, target=${params.targetLang}, voice=${params.voicePersona}, speechConfig=$hasSpeechConfig"
                )
                webSocket.send(payload.toString())
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (webSocket !== activeWebSocket) return
                handleServerMessage(text)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                if (webSocket !== activeWebSocket) return
                handleServerMessage(bytes.utf8())
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                if (webSocket !== activeWebSocket) return
                activeWebSocket = null
                isSetupComplete = false
                Log.w(TAG, "WebSocket closing: code=$code reason=$reason")
                if (isIntentionalDisconnect) {
                    onStatusChanged?.invoke("Disconnected")
                    return
                }
                if (isFatalCloseCode(code, reason)) {
                    val err = "Error: ${reason.ifBlank { "Closed ($code)" }}"
                    onStatusChanged?.invoke(err)
                    onFatalError?.invoke(err)
                } else {
                    scheduleReconnect("Closed ($code)")
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (webSocket !== activeWebSocket) return
                activeWebSocket = null
                isSetupComplete = false
                val httpCode = response?.code
                Log.e(TAG, "WebSocket failure (http=$httpCode): ${t.message}")
                if (isIntentionalDisconnect) return

                if (httpCode != null && httpCode in 400..499 && httpCode != 429) {
                    val err = "Error: HTTP $httpCode ${response.message}"
                    onStatusChanged?.invoke(err)
                    onFatalError?.invoke(err)
                    return
                }
                scheduleReconnect(t.message ?: "Network error")
            }
        })
    }

    private fun handleServerMessage(text: String) {
        try {
            val json = JSONObject(text)

            // 1. Session resumption handle update
            val resumption = json.optJSONObject("sessionResumptionUpdate")
                ?: json.optJSONObject("session_resumption_update")
            if (resumption != null) {
                val newHandle = resumption.optString("newHandle", "")
                    .ifEmpty { resumption.optString("new_handle", "") }
                if (newHandle.isNotEmpty()) {
                    resumptionHandle = newHandle
                }
            }

            // 2. Server goAway notice (proactive reconnect before forced drop)
            if (json.has("goAway") || json.has("go_away")) {
                Log.i(TAG, "Received goAway from Gemini, proactively reconnecting...")
                scheduleReconnect("Session rotating")
                return
            }

            if (json.has("serverContent") || json.has("server_content")) {
                val serverContent = json.optJSONObject("serverContent")
                    ?: json.optJSONObject("server_content")
                if (serverContent != null) {
                    val interrupted = serverContent.optBoolean("interrupted", false)
                    if (interrupted) {
                        onInterrupted?.invoke()
                    }

                    val outputTranscription = serverContent.optJSONObject("outputTranscription")
                        ?: serverContent.optJSONObject("output_transcription")
                    if (outputTranscription != null) {
                        val translatedText = outputTranscription.optString("text", "")
                        if (translatedText.isNotEmpty()) {
                            onTextMessageReceived?.invoke(translatedText)
                        }
                    }

                    val inputTranscription = serverContent.optJSONObject("inputTranscription")
                        ?: serverContent.optJSONObject("input_transcription")
                    if (inputTranscription != null) {
                        val sourceText = inputTranscription.optString("text", "")
                        if (sourceText.isNotEmpty()) {
                            onSourceTextReceived?.invoke(sourceText)
                        }
                    }

                    val modelTurn = serverContent.optJSONObject("modelTurn")
                        ?: serverContent.optJSONObject("model_turn")
                    val parts = modelTurn?.optJSONArray("parts")
                    if (parts != null) {
                        for (i in 0 until parts.length()) {
                            val part = parts.getJSONObject(i)

                            if (part.has("text")) {
                                val textDelta = part.optString("text", "")
                                if (textDelta.isNotEmpty()) {
                                    onTextMessageReceived?.invoke(textDelta)
                                }
                            }

                            if (shouldDecodeAudio) {
                                val inlineData = part.optJSONObject("inlineData")
                                    ?: part.optJSONObject("inline_data")
                                if (inlineData != null) {
                                    val base64Data = inlineData.optString("data", "")
                                    if (base64Data.isNotEmpty()) {
                                        val audioBytes = Base64.decode(base64Data, Base64.DEFAULT)
                                        onBinaryMessageReceived?.invoke(audioBytes)
                                    }
                                }
                            }
                        }
                    }

                    val turnComplete = serverContent.optBoolean("turnComplete", false)
                        || serverContent.optBoolean("turn_complete", false)
                    if (turnComplete) {
                        onTurnComplete?.invoke()
                    }
                }
            } else if (json.has("setupComplete") || json.has("setup_complete")) {
                isSetupComplete = true
                reconnectAttempt = 0
                Log.d(TAG, "Gemini Setup Complete")
                onStatusChanged?.invoke("Gemini Ready")

                val buffered = synchronized(pendingAudioLock) {
                    val copy = pendingAudio.toList()
                    pendingAudio.clear()
                    copy
                }
                buffered.forEach { sendAudioNow(it) }
            } else if (json.has("error")) {
                val errMessage = json.optJSONObject("error")?.optString("message", "Unknown API error")
                    ?: "Unknown API error"
                Log.e(TAG, "API Error: $errMessage")
                val errWs = activeWebSocket
                activeWebSocket = null
                isSetupComplete = false
                errWs?.close(1000, "API error")
                val err = "Error: $errMessage"
                onStatusChanged?.invoke(err)
                onFatalError?.invoke(err)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error parsing server message", e)
        }
    }

    private fun isFatalCloseCode(code: Int, reason: String): Boolean {
        val lower = reason.lowercase()
        if (lower.contains("api key") || lower.contains("invalid") || lower.contains("permission")
            || lower.contains("not found") || lower.contains("unknown name") || lower.contains("quota")
        ) {
            return true
        }
        // 1008 policy violation / auth error (except when trying a stale resumption handle)
        if (code == 1008 && !usedResumptionOnCurrentSocket) {
            return true
        }
        return false
    }

    private fun scheduleReconnect(reason: String) {
        val params = lastParams ?: return
        if (isIntentionalDisconnect) return

        // If a resumed session failed before setupComplete, immediately fall back to a fresh session
        if (usedResumptionOnCurrentSocket && !isSetupComplete) {
            Log.w(TAG, "Resumption failed ($reason), falling back to fresh session")
            resumptionHandle = null
            usedResumptionOnCurrentSocket = false
        }

        if (reconnectAttempt >= MAX_RECONNECT_ATTEMPTS) {
            val err = "Error: Reconnect failed ($reason)"
            onStatusChanged?.invoke(err)
            onFatalError?.invoke(err)
            return
        }

        reconnectAttempt++
        val delayMs = INITIAL_RECONNECT_DELAY_MS * (1L shl (reconnectAttempt - 1).coerceAtMost(3))
        onStatusChanged?.invoke("Reconnecting ($reconnectAttempt/$MAX_RECONNECT_ATTEMPTS)...")

        reconnectJob?.cancel()
        reconnectJob = reconnectScope.launch {
            delay(delayMs)
            if (!isIntentionalDisconnect) {
                openSocket(params, resumptionHandle)
            }
        }
    }

    /**
     * Called when Android ConnectivityManager reports a recovered or switched default network
     * (e.g., Wi-Fi <-> 5G handoff or leaving an elevator).
     * - When [networkSwitched] is true, proactively rotates a potentially half-open socket onto
     *   the new network interface using [resumptionHandle] without waiting 15s for ping timeout.
     * - Otherwise skips any remaining backoff delay and reconnects immediately if currently down.
     */
    fun onNetworkAvailable(networkSwitched: Boolean = false) {
        val params = lastParams ?: return
        if (isIntentionalDisconnect) return
        if (!networkSwitched) {
            if (isSetupComplete && activeWebSocket != null) return
            val waitingForBackoff = reconnectJob?.isActive == true
            if (!waitingForBackoff && activeWebSocket != null) return
        }

        Log.i(TAG, "Network recovered (switched=$networkSwitched); triggering immediate WebSocket reconnect")
        reconnectJob?.cancel()
        reconnectJob = null
        reconnectAttempt = 0
        onStatusChanged?.invoke("Reconnecting...")
        reconnectJob = reconnectScope.launch {
            if (!isIntentionalDisconnect) {
                openSocket(params, resumptionHandle)
            }
        }
    }

    fun sendAudioData(pcmData: ByteArray) {
        val ws = activeWebSocket ?: return
        if (!isSetupComplete) {
            val base64Audio = Base64.encodeToString(pcmData, Base64.NO_WRAP)
            synchronized(pendingAudioLock) {
                pendingAudio.add(base64Audio)
                if (pendingAudio.size > 8) pendingAudio.removeAt(0)
            }
            return
        }
        if (shouldDropAudioForBackpressure(ws.queueSize())) return
        val base64Audio = Base64.encodeToString(pcmData, Base64.NO_WRAP)
        sendAudioNow(base64Audio, ws)
    }

    private fun sendAudioNow(base64Audio: String, ws: WebSocket? = activeWebSocket) {
        val socket = ws ?: return
        if (shouldDropAudioForBackpressure(socket.queueSize())) return
        // Fixed JSON template avoids allocating 3 JSONObject instances every 40ms (25Hz); Base64 NO_WRAP is JSON-safe
        socket.send("""{"realtimeInput":{"audio":{"mimeType":"audio/pcm;rate=16000","data":"$base64Audio"}}}""")
    }

    fun disconnect(notifyStatus: Boolean = true) {
        isIntentionalDisconnect = true
        isSetupComplete = false
        reconnectJob?.cancel()
        reconnectJob = null
        resumptionHandle = null
        synchronized(pendingAudioLock) {
            pendingAudio.clear()
        }
        val oldSocket = activeWebSocket
        activeWebSocket = null
        oldSocket?.close(1000, "User requested stop")
        if (notifyStatus) {
            onStatusChanged?.invoke("Disconnected")
        }
    }

    /**
     * Permanently tears down the WebSocket manager on session end, cancelling the reconnect
     * coroutine scope and releasing all callbacks so no Service/player references leak.
     */
    fun destroy() {
        disconnect(notifyStatus = false)
        onBinaryMessageReceived = null
        onTextMessageReceived = null
        onSourceTextReceived = null
        onTurnComplete = null
        onInterrupted = null
        onStatusChanged = null
        onFatalError = null
        reconnectScope.cancel()
    }
}
