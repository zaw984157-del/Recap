package com.example.data.ai

import android.util.Base64
import com.example.data.model.SubtitleSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Real speech-to-text for the original video audio using the user's own
 * free Gemini API key (from Google AI Studio). The key is stored only on
 * the device in app settings and sent only to Google's Gemini endpoint.
 */
object GeminiTranscriber {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    // Inline audio requests must stay under ~20 MB total; base64 adds ~33%.
    private const val MAX_AUDIO_BYTES = 14L * 1024 * 1024

    private val models = listOf("gemini-2.5-flash", "gemini-2.0-flash")

    suspend fun transcribeAudioFile(
        audioFile: File,
        apiKey: String
    ): AiResponse<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        val key = apiKey.trim()
        if (key.isEmpty()) {
            return@withContext AiResponse.Error(
                "အသံကနေ စာသားပြောင်းရန် AI Engine Screen မှာ Gemini API Key (အခမဲ့) အရင်ထည့်ပေးပါ။"
            )
        }
        if (!audioFile.exists() || audioFile.length() == 0L) {
            return@withContext AiResponse.Error("Video ထဲက အသံဖိုင် ထုတ်မရပါ။")
        }
        if (audioFile.length() > MAX_AUDIO_BYTES) {
            return@withContext AiResponse.Error(
                "Video ရှည်လွန်းနေပါတယ်။ အသံဖိုင်က ${audioFile.length() / (1024 * 1024)} MB ရှိနေပြီး " +
                    "အခမဲ့ Gemini က တစ်ခါပို့ရင် 14 MB အောက်ပဲ လက်ခံပါတယ်။ " +
                    "Split Video Tool နဲ့ ၁၀-၁၅ မိနစ်စာ အပိုင်းခွဲပြီး တစ်ပိုင်းချင်း စမ်းပါ။"
            )
        }

        val audioBase64 = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
        val prompt = """
            Transcribe the spoken dialogue in this audio exactly as spoken, in its original language.
            Rules:
            - Output ONLY transcript lines, one line per sentence or short phrase.
            - Start every line with its start timestamp in [MM:SS] format, for example: [00:05] spoken words here
            - Do not translate. Do not summarize. Do not add explanations.
            - Skip music, sound effects and silence. If there is no speech at all, output exactly: NO_SPEECH
        """.trimIndent()

        var lastError = "Gemini API ချိတ်ဆက်မရပါ။"
        for (model in models) {
            try {
                val bodyJson = JSONObject().apply {
                    put(
                        "contents",
                        JSONArray().put(
                            JSONObject().put(
                                "parts",
                                JSONArray()
                                    .put(JSONObject().put("text", prompt))
                                    .put(
                                        JSONObject().put(
                                            "inline_data",
                                            JSONObject()
                                                .put("mime_type", "audio/mp4")
                                                .put("data", audioBase64)
                                        )
                                    )
                            )
                        )
                    )
                    put(
                        "generationConfig",
                        JSONObject()
                            .put("temperature", 0)
                            .put("maxOutputTokens", 8192)
                    )
                }
                val request = Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                    .header("x-goog-api-key", key)
                    .post(bodyJson.toString().toRequestBody(jsonMediaType))
                    .build()
                client.newCall(request).execute().use { response ->
                    val raw = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        lastError = when (response.code) {
                            400 -> "Gemini က အသံဖိုင်ကို လက်မခံပါ (HTTP 400)။ Video အသံ Format ကြောင့် ဖြစ်နိုင်ပါတယ်။"
                            401, 403 -> "Gemini API Key မမှန်ပါ (HTTP ${response.code})။ AI Engine မှာ Key ပြန်စစ်ထည့်ပါ။"
                            404 -> "Gemini Model $model မတွေ့ပါ (HTTP 404)။"
                            429 -> "Gemini Free Quota ပြည့်သွားပါပြီ (HTTP 429)။ ခဏနေမှ ပြန်စမ်းပါ။"
                            else -> "Gemini API Error HTTP ${response.code}"
                        }
                        // Only a missing model is worth retrying with the next model.
                        if (response.code != 404) {
                            return@withContext AiResponse.Error(lastError)
                        }
                    } else {
                        val text = JSONObject(raw)
                            .optJSONArray("candidates")
                            ?.optJSONObject(0)
                            ?.optJSONObject("content")
                            ?.optJSONArray("parts")
                            ?.optJSONObject(0)
                            ?.optString("text")
                            .orEmpty()
                            .trim()
                        if (text.isEmpty() || text.contains("NO_SPEECH")) {
                            return@withContext AiResponse.Error(
                                "Video အသံထဲမှာ စကားပြောတာ မတွေ့ပါ။ အသံပါတဲ့ Video ဟုတ်မဟုတ် စစ်ပါ။"
                            )
                        }
                        val segments = parseTimestampedLines(text)
                        if (segments.isEmpty()) {
                            return@withContext AiResponse.Error(
                                "Transcript ရပေမယ့် အချိန်မှတ်ပုံစံ မမှန်လို့ သုံးမရပါ။ ပြန်စမ်းကြည့်ပါ။"
                            )
                        }
                        return@withContext AiResponse.Success(
                            data = segments,
                            engineLabel = "Gemini Speech-to-Text ($model, ${segments.size} lines)",
                            isPlaceholderNotice = false
                        )
                    }
                }
            } catch (e: Exception) {
                lastError = "Gemini ချိတ်ဆက်မရပါ: ${e.localizedMessage ?: "network error"}"
            }
        }
        AiResponse.Error(lastError)
    }

    private fun parseTimestampedLines(text: String): List<SubtitleSegment> {
        val lineRegex = Regex("""\[(\d{1,3}):(\d{2})(?::(\d{2}))?]\s*(.+)""")
        val parsed = mutableListOf<Pair<Long, String>>()
        text.lines().forEach { rawLine ->
            val line = rawLine.trim()
            val match = lineRegex.find(line) ?: return@forEach
            val first = match.groupValues[1].toLongOrNull() ?: return@forEach
            val second = match.groupValues[2].toLongOrNull() ?: return@forEach
            val third = match.groupValues[3].toLongOrNull()
            val startMs = if (third != null) {
                ((first * 60 + second) * 60 + third) * 1000L
            } else {
                (first * 60 + second) * 1000L
            }
            val spoken = match.groupValues[4].trim()
            if (spoken.isNotEmpty()) parsed.add(startMs to spoken)
        }
        return parsed.mapIndexed { index, (startMs, spoken) ->
            val nextStart = parsed.getOrNull(index + 1)?.first
            val endMs = if (nextStart != null && nextStart > startMs) nextStart else startMs + 4_000L
            SubtitleSegment(
                id = index + 1,
                startMs = startMs,
                endMs = endMs,
                sourceText = spoken,
                translatedText = ""
            )
        }
    }
}
