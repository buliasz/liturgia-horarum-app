// SPDX-FileCopyrightText: 2019-2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.buliasz.liturgiahorarum

import io.github.buliasz.liturgiahorarum.shared.SharedText
import androidx.compose.ui.res.stringResource
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Popup
import org.json.JSONArray
import org.json.JSONException
import java.util.Locale
import kotlin.math.roundToInt
import io.github.buliasz.liturgiahorarum.shared.SharedSettings
import io.github.buliasz.liturgiahorarum.shared.prayerTextExtractionScript
import io.github.buliasz.liturgiahorarum.ui.LiturgiaHorarumTheme
import com.russhwolf.settings.SharedPreferencesSettings

class ActivityTextContent : ComponentActivity() {
    private data class SpeechChunk(val text: String, val lineIndex: Int)

    private var speechEngine: TextToSpeech? = null
    private var speechEngineInitialized = false
    private var speechReady = mutableStateOf(false)
    private var voiceAvailable = mutableStateOf(false)
    private var isSpeaking = mutableStateOf(false)
    private var isSpeechPreparing = mutableStateOf(false)
    private var isSpeechPaused = mutableStateOf(false)
    private var speechErrorMessage = mutableStateOf<String?>(null)
    private var speechChunks: List<SpeechChunk> = emptyList()
    private var nextSpeechChunk = 0
    private var speechRate = 1f
    /** Language of the texts, for the text-to-speech voice. */
    private var contentLocale: Locale = Locale.forLanguageTag("pl")
    /** Voice chosen in the settings for that language; null for the default one. */
    private var readerVoice: String? = null
    private var speechRequestToken = 0
    private var activeWebView: WebView? = null

    @OptIn(ExperimentalMaterial3Api::class)
    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val settings = SharedSettings(SharedPreferencesSettings(getSharedPreferences("settings", Context.MODE_PRIVATE)))
        settings.isSystemNightMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

        SharedText.uiLanguage = getString(R.string.ui_language)
        contentLocale = Locale.forLanguageTag(intent.getStringExtra("ContentLanguage") ?: "pl")
        readerVoice = settings.getReaderVoice(contentLocale.language)
        val title = intent.getStringExtra("OfficeTitle") ?: getString(R.string.office_text_default_title)
        val html = intent.getStringExtra("LiturgyText") ?: ""
        initializeSpeechEngine()

        setContent {
            var textZoom by remember { mutableIntStateOf(settings.textZoom) }
            var webViewRef by remember { androidx.compose.runtime.mutableStateOf<WebView?>(null) }
            var selectedSpeechRate by remember { mutableFloatStateOf(1f) }
            var speechControlsExpanded by remember { mutableStateOf(false) }
            val speechPopupOffset = with(LocalDensity.current) { 48.dp.roundToPx() }
            val speaking by isSpeaking
            val preparing by isSpeechPreparing
            val paused by isSpeechPaused
            val canStop = speaking || preparing || paused
            val ready by speechReady
            val hasVoice by voiceAvailable

            LiturgiaHorarumTheme(
                appTheme = settings.appTheme,
                appFont = settings.appFont
            ) {
                Scaffold(
                    topBar = {
                        TopAppBar(
                            title = {
                                Text(
                                    text = title,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = FontWeight.Bold
                                    )
                                )
                            },
                            navigationIcon = {
                                IconButton(onClick = { finish() }) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                        contentDescription = stringResource(R.string.button_return_label),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            },
                            actions = {
                                val canZoomOut = textZoom > settings.minTextZoom
                                val canZoomIn = textZoom < settings.maxTextZoom
                                IconButton(
                                    onClick = {
                                        if (canZoomOut) {
                                            val newZoom = settings.zoomOut()
                                            textZoom = newZoom
                                            webViewRef?.settings?.textZoom = newZoom
                                        }
                                    },
                                    enabled = canZoomOut
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ZoomOut,
                                        contentDescription = stringResource(R.string.zoom_out_text),
                                        tint = if (canZoomOut) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                                IconButton(
                                    onClick = {
                                        if (canZoomIn) {
                                            val newZoom = settings.zoomIn()
                                            textZoom = newZoom
                                            webViewRef?.settings?.textZoom = newZoom
                                        }
                                    },
                                    enabled = canZoomIn
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.ZoomIn,
                                        contentDescription = stringResource(R.string.zoom_in_text),
                                        tint = if (canZoomIn) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
                                    )
                                }
                                androidx.compose.foundation.layout.Box {
                                    IconButton(onClick = { speechControlsExpanded = !speechControlsExpanded }) {
                                        Icon(
                                            imageVector = Icons.Default.RecordVoiceOver,
                                            contentDescription = getString(R.string.read_prayer),
                                            tint = MaterialTheme.colorScheme.onSurface
                                        )
                                    }
                                    if (speechControlsExpanded) {
                                        Popup(
                                            alignment = androidx.compose.ui.Alignment.TopEnd,
                                            offset = IntOffset(0, speechPopupOffset),
                                            onDismissRequest = { speechControlsExpanded = false }
                                        ) {
                                            Surface(
                                                shape = MaterialTheme.shapes.medium,
                                                tonalElevation = 6.dp,
                                                shadowElevation = 8.dp
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                                    verticalArrangement = Arrangement.Center
                                                ) {
                                                    Row(
                                                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.Center
                                                    ) {
                                                        IconButton(
                                                            onClick = {
                                                                selectedSpeechRate = (((selectedSpeechRate - 0.1f).coerceAtLeast(0.6f) * 10).roundToInt() / 10f)
                                                                speechRate = selectedSpeechRate
                                                                speechEngine?.setSpeechRate(selectedSpeechRate)
                                                            },
                                                            modifier = Modifier.size(40.dp)
                                                        ) {
                                                            Icon(Icons.Default.Remove, contentDescription = stringResource(R.string.speech_slower))
                                                        }
                                                        Text("${String.format(Locale.getDefault(), "%.1f", selectedSpeechRate)}×")
                                                        IconButton(
                                                            onClick = {
                                                                selectedSpeechRate = (((selectedSpeechRate + 0.1f).coerceAtMost(1.6f) * 10).roundToInt() / 10f)
                                                                speechRate = selectedSpeechRate
                                                                speechEngine?.setSpeechRate(selectedSpeechRate)
                                                            },
                                                            modifier = Modifier.size(40.dp)
                                                        ) {
                                                            Icon(Icons.Default.Add, contentDescription = stringResource(R.string.speech_faster))
                                                        }
                                                    }
                                                    Row(
                                                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.Center
                                                    ) {
                                                    IconButton(
                                                        onClick = {
                                                            when {
                                                                speaking -> pauseSpeech()
                                                                preparing -> {
                                                                    speechRequestToken++
                                                                    isSpeechPreparing.value = false
                                                                }
                                                                paused -> resumeSpeech(selectedSpeechRate)
                                                                !ready -> showSpeechError(
                                                                    getString(R.string.speech_initialization_failed)
                                                                )
                                                                !hasVoice -> showSpeechError(
                                                                    getString(R.string.voice_unavailable, contentLocale.getDisplayLanguage(Locale.getDefault()))
                                                                )
                                                                else -> {
                                                                    val officeWebView = webViewRef
                                                                    if (officeWebView == null) {
                                                                        showSpeechError(getString(R.string.prayer_text_unavailable))
                                                                        return@IconButton
                                                                    }
                                                                    val request = ++speechRequestToken
                                                                    isSpeechPreparing.value = true
                                                                    officeWebView.evaluateJavascript(prayerTextExtractionScript) { result ->
                                                                        if (request != speechRequestToken || isFinishing || isDestroyed) return@evaluateJavascript
                                                                        isSpeechPreparing.value = false
                                                                        val prayerChunks = try {
                                                                            val lines = JSONArray(
                                                                                JSONArray("[$result]").getString(0)
                                                                            )
                                                                            buildList<SpeechChunk> {
                                                                                for (lineIndex in 0 until lines.length()) {
                                                                                    val line = lines.getJSONObject(lineIndex)
                                                                                    val text = line.getString("text")
                                                                                    val domLineIndex = line.getInt("line")
                                                                                    text.split(Regex("(?<=[.!?])\\s+"))
                                                                                        .filter(String::isNotBlank)
                                                                                        .forEach { sentence ->
                                                                                            add(SpeechChunk(sentence, domLineIndex))
                                                                                        }
                                                                                }
                                                                            }
                                                                        } catch (exception: JSONException) {
                                                                            isSpeaking.value = false
                                                                            showSpeechError(getString(R.string.prayer_text_unavailable))
                                                                            return@evaluateJavascript
                                                                        }
                                                                        if (prayerChunks.isEmpty()) {
                                                                            isSpeaking.value = false
                                                                            showSpeechError(getString(R.string.prayer_text_unavailable))
                                                                            return@evaluateJavascript
                                                                        }
                                                                        speechChunks = prayerChunks
                                                                        nextSpeechChunk = 0
                                                                        resumeSpeech(selectedSpeechRate)
                                                                    }
                                                                }
                                                            }
                                                        },
                                                        modifier = Modifier.size(48.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = if (speaking || preparing) Icons.Default.Pause else Icons.Default.PlayArrow,
                                                            contentDescription = stringResource(if (speaking || preparing) R.string.speech_pause else R.string.speech_play)
                                                        )
                                                    }
                                                    IconButton(
                                                        onClick = { stopSpeech() },
                                                        enabled = canStop,
                                                        modifier = Modifier.size(48.dp)
                                                    ) {
                                                        Icon(
                                                            imageVector = Icons.Default.Stop,
                                                            contentDescription = stringResource(R.string.speech_stop)
                                                        )
                                                    }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            },
                            colors = TopAppBarDefaults.topAppBarColors(
                                containerColor = MaterialTheme.colorScheme.background
                            )
                        )
                    },
                    containerColor = MaterialTheme.colorScheme.background
                ) { paddingValues ->
                    AndroidView(
                        factory = { ctx ->
                            WebView(ctx).apply {
                                webViewClient = WebViewClient()
                                this.settings.javaScriptEnabled = true
                                addJavascriptInterface(WebAppInterface(this@ActivityTextContent, settings), "Android")
                                this.settings.textZoom = textZoom
                                when (settings.appFont) {
                                    1 -> this.settings.standardFontFamily = "serif"
                                    2 -> this.settings.standardFontFamily = "sans-serif"
                                    3 -> this.settings.standardFontFamily = "casual"
                                    4 -> this.settings.standardFontFamily = "monospace"
                                    else -> this.settings.standardFontFamily = "sans-serif"
                                }
                                setBackgroundColor(Color.TRANSPARENT)
                                loadDataWithBaseURL(null, html, "text/html", "UTF-8", null)
                                webViewRef = this
                                activeWebView = this
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(paddingValues)
                    )
                }

                speechErrorMessage.value?.let { message ->
                    val settingsNeeded = message != getString(R.string.prayer_text_unavailable)
                    AlertDialog(
                        onDismissRequest = { speechErrorMessage.value = null },
                        title = {
                            Text(
                                stringResource(if (settingsNeeded) R.string.speech_cannot_start else R.string.speech_text_not_found_title)
                            )
                        },
                        text = {
                            Text(
                                if (settingsNeeded) {
                                    stringResource(R.string.speech_settings_hint, message, contentLocale.getDisplayLanguage(Locale.getDefault()))
                                } else {
                                    stringResource(R.string.speech_retry_hint, message)
                                }
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                speechErrorMessage.value = null
                                if (settingsNeeded) openSpeechSettings()
                            }) {
                                Text(stringResource(if (settingsNeeded) R.string.speech_settings else R.string.ok))
                            }
                        },
                        dismissButton = if (settingsNeeded) {
                            {
                                TextButton(onClick = { speechErrorMessage.value = null }) {
                                    Text(stringResource(R.string.close))
                                }
                            }
                        } else null
                    )
                }
            }
        }
    }

    private fun initializeSpeechEngine() {
        speechEngine = TextToSpeech(this) { status ->
            speechEngineInitialized = true
            val engine = speechEngine
            if (status != TextToSpeech.SUCCESS || engine == null) {
                speechReady.value = false
                voiceAvailable.value = false
                return@TextToSpeech
            }

            val languageStatus = engine.isLanguageAvailable(contentLocale)
            voiceAvailable.value = languageStatus >= TextToSpeech.LANG_AVAILABLE
            if (voiceAvailable.value) {
                engine.useReaderVoice(contentLocale, readerVoice)
            }
            speechReady.value = true
        }

        speechEngine?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {
                runOnUiThread {
                    val chunkIndex = utteranceId?.substringAfterLast('-')?.toIntOrNull()
                    if (chunkIndex == nextSpeechChunk) {
                        speechChunks.getOrNull(chunkIndex)
                            ?.let { chunk ->
                                isSpeaking.value = true
                                highlightPrayerLine(chunk.lineIndex)
                            }
                    }
                }
            }

            override fun onDone(utteranceId: String?) {
                runOnUiThread {
                    val completedChunk = utteranceId
                        ?.substringAfterLast('-')
                        ?.toIntOrNull()
                    if (isSpeaking.value && completedChunk != null && completedChunk == nextSpeechChunk) {
                        nextSpeechChunk++
                        if (nextSpeechChunk >= speechChunks.size) {
                            isSpeaking.value = false
                            isSpeechPaused.value = false
                            speechChunks = emptyList()
                            nextSpeechChunk = 0
                            clearPrayerLineHighlight()
                        } else {
                            resumeSpeech(speechRate)
                        }
                    }
                }
            }

            @Suppress("OVERRIDE_DEPRECATION")
            override fun onError(utteranceId: String?) {
                runOnUiThread {
                    if (!isSpeaking.value) return@runOnUiThread
                    isSpeaking.value = false
                    isSpeechPaused.value = false
                    clearPrayerLineHighlight()
                    showSpeechError(getString(R.string.speech_initialization_failed))
                }
            }
        })
    }

    private fun resumeSpeech(rate: Float) {
        val engine = speechEngine
        if (engine == null || nextSpeechChunk >= speechChunks.size) {
            if (nextSpeechChunk >= speechChunks.size) {
                speechChunks = emptyList()
                nextSpeechChunk = 0
            }
            isSpeaking.value = false
            isSpeechPaused.value = false
            showSpeechError(getString(R.string.speech_initialization_failed))
            return
        }

        speechRate = rate
        engine.setSpeechRate(rate)
        val chunk = speechChunks[nextSpeechChunk]
        val result = engine.speak(
            chunk.text,
            TextToSpeech.QUEUE_FLUSH,
            null,
            "office-prayer-$nextSpeechChunk"
        )
        if (result == TextToSpeech.ERROR) {
            isSpeaking.value = false
            isSpeechPaused.value = false
            clearPrayerLineHighlight()
            showSpeechError(getString(R.string.speech_initialization_failed))
            return
        }
        isSpeaking.value = true
        isSpeechPaused.value = false
    }

    private fun pauseSpeech() {
        speechEngine?.stop()
        isSpeaking.value = false
        isSpeechPreparing.value = false
        isSpeechPaused.value = true
    }

    private fun stopSpeech() {
        speechRequestToken++
        speechEngine?.stop()
        isSpeaking.value = false
        isSpeechPreparing.value = false
        isSpeechPaused.value = false
        speechChunks = emptyList()
        nextSpeechChunk = 0
        clearPrayerLineHighlight()
    }

    private fun highlightPrayerLine(lineIndex: Int) {
        activeWebView?.evaluateJavascript(
            "window.highlightPrayerLine && window.highlightPrayerLine($lineIndex);",
            null
        )
    }

    private fun clearPrayerLineHighlight() {
        activeWebView?.evaluateJavascript(
            "window.clearPrayerLineHighlight && window.clearPrayerLineHighlight();",
            null
        )
    }

    private fun showSpeechError(message: String) {
        speechErrorMessage.value = message
    }

    private fun openSpeechSettings() {
        val ttsIntent = Intent("com.android.settings.TTS_SETTINGS")
        try {
            startActivity(ttsIntent)
        } catch (_: android.content.ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (_: android.content.ActivityNotFoundException) {
                showSpeechError(getString(R.string.speech_settings_unavailable))
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (speechEngineInitialized && !voiceAvailable.value) {
            speechEngine?.shutdown()
            initializeSpeechEngine()
        }
    }

    override fun onDestroy() {
        speechRequestToken++
        isSpeechPreparing.value = false
        speechEngine?.stop()
        speechEngine?.shutdown()
        speechEngine = null
        super.onDestroy()
    }
}
