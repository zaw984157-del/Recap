package com.example.media

import android.content.ContentValues
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

class TtsVoiceEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var tts: TextToSpeech? = null
    private var mediaPlayer: MediaPlayer? = null
    private var activeJob: Job? = null

    private val _isReady = MutableStateFlow(false)
    val isReady: StateFlow<Boolean> = _isReady.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _isSynthesizing = MutableStateFlow(false)
    val isSynthesizing: StateFlow<Boolean> = _isSynthesizing.asStateFlow()

    private val _statusMessage = MutableStateFlow("Free Burmese AI Voice Ready (Nilar / Thiha / Cloud MP3)")
    val statusMessage: StateFlow<String> = _statusMessage.asStateFlow()

    private val _hasBurmeseVoice = MutableStateFlow(false)
    val hasBurmeseVoice: StateFlow<Boolean> = _hasBurmeseVoice.asStateFlow()

    private val _selectedVoice = MutableStateFlow(BurmeseVoiceOption.NILAR)
    val selectedVoice: StateFlow<BurmeseVoiceOption> = _selectedVoice.asStateFlow()

    init {
        tts = TextToSpeech(context.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val burmeseLocale = Locale("my", "MM")
                val res = tts?.isLanguageAvailable(burmeseLocale) ?: TextToSpeech.LANG_NOT_SUPPORTED
                if (res >= TextToSpeech.LANG_AVAILABLE) {
                    tts?.language = burmeseLocale
                    _hasBurmeseVoice.value = true
                    _statusMessage.value = "Burmese AI Voice + Local my-MM Ready!"
                } else {
                    tts?.language = Locale.getDefault()
                    _hasBurmeseVoice.value = false
                    _statusMessage.value = "Online Free Burmese AI Voice Ready (Nilar · Thiha · Cloud MP3)"
                }
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {
                        _isSpeaking.value = true
                    }

                    override fun onDone(utteranceId: String?) {
                        _isSpeaking.value = false
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onError(utteranceId: String?) {
                        _isSpeaking.value = false
                    }
                })
                _isReady.value = true
            }
        }
    }

    fun selectVoice(option: BurmeseVoiceOption) {
        _selectedVoice.value = option
        _statusMessage.value = "Selected: ${option.burmeseLabel}"
    }

    /**
     * Plays Burmese AI Voice cleanly using:
     * 1. Free Edge Neural Burmese AI (Nilar / Thiha) -> MP3
     * 2. Free Cloud Burmese MP3 fallback (works on Xiaomi/Mi AI devices with zero voice pack!)
     * 3. Local Android TTS fallback only if device actually has my-MM voice installed
     */
    fun speak(
        text: String,
        pitch: Float = 1.0f,
        rate: Float = 1.0f,
        voiceOption: BurmeseVoiceOption = _selectedVoice.value
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        stop()

        _isSynthesizing.value = true
        _statusMessage.value = "မြန်မာ AI အသံ ထုတ်နေသည် (${voiceOption.shortLabel})..."

        activeJob = scope.launch {
            val result = OnlineBurmeseTts.synthesizeToMp3(
                context = context,
                text = clean,
                voice = voiceOption,
                pitch = pitch,
                rate = rate,
                fileBaseName = "myarecap_preview_tmp",
                saveToMusic = false
            )
            _isSynthesizing.value = false

            if (result != null && result.cacheFile.exists()) {
                _statusMessage.value = "Playing: ${result.engineLabel}"
                playMp3File(result.cacheFile)
            } else if (_isReady.value && _hasBurmeseVoice.value) {
                _statusMessage.value = "Playing via Local Burmese TTS..."
                runCatching {
                    tts?.setPitch(pitch.coerceIn(0.6f, 1.8f))
                    tts?.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
                    tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "myarecap_preview")
                }.onFailure {
                    _statusMessage.value = "Voice playback failed — check internet or VPN."
                }
            } else {
                _statusMessage.value = "မြန်မာအသံ ဆာဗာ ချိတ်ဆက်မရပါ (${OnlineBurmeseTts.lastError ?: "unknown"}) — Internet / VPN စစ်ဆေးပြီး ပြန်နှိပ်ပါ။"
            }
        }
    }

    /**
     * Synthesizes real Burmese AI voice and saves as MP3 in Music/MyaRecap (with local WAV fallback).
     */
    fun exportVoiceAudio(
        text: String,
        pitch: Float,
        rate: Float,
        fileBaseName: String,
        voiceOption: BurmeseVoiceOption = _selectedVoice.value,
        onComplete: (savedPath: String?, engineLabel: String?) -> Unit
    ) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            onComplete(null, null)
            return
        }
        activeJob?.cancel()
        _isSynthesizing.value = true
        _statusMessage.value = "Generating Burmese AI voice MP3 (${voiceOption.shortLabel})..."

        activeJob = scope.launch {
            val res = OnlineBurmeseTts.synthesizeToMp3(
                context = context,
                text = clean,
                voice = voiceOption,
                pitch = pitch,
                rate = rate,
                fileBaseName = fileBaseName,
                saveToMusic = true
            )
            _isSynthesizing.value = false

            if (res != null && res.savedMediaStorePath != null) {
                _statusMessage.value = "Saved MP3 via ${res.engineLabel}"
                onComplete(res.savedMediaStorePath, res.engineLabel)
            } else if (_isReady.value && _hasBurmeseVoice.value) {
                exportWavLocalFallback(clean, pitch, rate, fileBaseName) { wavPath ->
                    onComplete(wavPath, if (wavPath != null) "Local Burmese TTS (WAV)" else null)
                }
            } else {
                _statusMessage.value = "အသံဖိုင်ထုတ်မရပါ (${OnlineBurmeseTts.lastError ?: "unknown"}) — Internet / VPN ဖွင့်ပြီး ပြန်စမ်းပါ။"
                onComplete(null, null)
            }
        }
    }

    private fun playMp3File(file: File) {
        stopPlayerOnly()
        runCatching {
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(file.absolutePath)
                setOnPreparedListener {
                    _isSpeaking.value = true
                    start()
                }
                setOnCompletionListener {
                    _isSpeaking.value = false
                    stopPlayerOnly()
                }
                setOnErrorListener { _, _, _ ->
                    _isSpeaking.value = false
                    _statusMessage.value = "Audio playback error."
                    stopPlayerOnly()
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
        }.onFailure {
            _isSpeaking.value = false
            _statusMessage.value = "Could not play generated MP3."
        }
    }

    private fun exportWavLocalFallback(
        text: String,
        pitch: Float,
        rate: Float,
        fileBaseName: String,
        onComplete: (String?) -> Unit
    ) {
        val safeName = "${fileBaseName.replace(Regex("[^a-zA-Z0-9_]"), "_")}.wav"
        val cacheWav = File(context.cacheDir, safeName)
        if (cacheWav.exists()) cacheWav.delete()

        tts?.setPitch(pitch.coerceIn(0.6f, 1.8f))
        tts?.setSpeechRate(rate.coerceIn(0.5f, 2.0f))
        val utteranceId = "export_${System.currentTimeMillis()}"
        tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {
                _isSpeaking.value = true
            }

            override fun onDone(id: String?) {
                _isSpeaking.value = false
                if (id == utteranceId && cacheWav.exists() && cacheWav.length() > 0L) {
                    val saved = saveWav(cacheWav, safeName)
                    onComplete(saved)
                } else {
                    onComplete(null)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                _isSpeaking.value = false
                if (id == utteranceId) onComplete(null)
            }
        })
        tts?.synthesizeToFile(text, null, cacheWav, utteranceId)
    }

    fun stop() {
        activeJob?.cancel()
        _isSynthesizing.value = false
        stopPlayerOnly()
        runCatching { tts?.stop() }
        _isSpeaking.value = false
    }

    private fun stopPlayerOnly() {
        runCatching {
            mediaPlayer?.stop()
        }
        runCatching {
            mediaPlayer?.release()
        }
        mediaPlayer = null
    }

    private fun saveWav(src: File, displayName: String): String? {
        return try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_MUSIC}/MyaRecap")
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
            }
            val uri = context.contentResolver.insert(collection, values) ?: return null
            context.contentResolver.openOutputStream(uri)?.use { out ->
                src.inputStream().use { input -> input.copyTo(out) }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                context.contentResolver.update(uri, values, null, null)
            }
            "Music/MyaRecap/$displayName"
        } catch (_: Exception) {
            null
        }
    }

    fun release() {
        stop()
        runCatching { tts?.shutdown() }
    }
}
