package com.example.data.ai

import com.example.data.model.AiEngineMode
import com.example.data.model.AiSettings
import com.example.data.model.SubtitleSegment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

sealed class AiResponse<out T> {
    data class Success<T>(
        val data: T,
        val engineLabel: String,
        val isPlaceholderNotice: Boolean = false
    ) : AiResponse<T>()

    data class Error(val message: String) : AiResponse<Nothing>()
}

data class FreeServerCheckResult(
    val name: String,
    val ok: Boolean,
    val detail: String,
    val latencyMs: Long
)

/**
 * Single AI repository interface used by all MyaRecap tools.
 * Supports:
 * 1. Free Cloud Servers (zero API key, automatic fallback):
 *    - MyMemory Free Translation API
 *    - Lingva Translate public instances
 *    - Pollinations.ai open text endpoint
 * 2. Offline Glossary (100% on-device Burmese phrase mapping)
 * 3. Local LAN OpenAI-compatible Server (Ollama / LM Studio / LocalAI — zero API keys!)
 * 4. Sample Preview (clearly labeled template preview)
 */
interface AiRepository {
    suspend fun translateSegments(
        segments: List<SubtitleSegment>,
        settings: AiSettings,
        onBatchProgress: (done: Int, total: Int, stage: String) -> Unit
    ): AiResponse<List<SubtitleSegment>>

    suspend fun generateRecapScript(
        sourceNotes: String,
        tone: String,
        targetMinutes: Int,
        settings: AiSettings
    ): AiResponse<String>

    suspend fun generateCaptionAndHashtags(
        title: String,
        scriptSnippet: String,
        settings: AiSettings
    ): AiResponse<Pair<String, String>>

    suspend fun testLocalServer(serverUrl: String, modelName: String): AiResponse<String>

    suspend fun testFreeServers(): List<FreeServerCheckResult>
}

class StudioAiRepository : AiRepository {
    private val fastClient = OkHttpClient.Builder()
        .connectTimeout(7, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val llmClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    private val lingvaHosts = listOf(
        "https://lingva.ml",
        "https://lingva.lunar.icu"
    )

    override suspend fun translateSegments(
        segments: List<SubtitleSegment>,
        settings: AiSettings,
        onBatchProgress: (done: Int, total: Int, stage: String) -> Unit
    ): AiResponse<List<SubtitleSegment>> = withContext(Dispatchers.IO) {
        if (segments.isEmpty()) return@withContext AiResponse.Error("ဘာသာပြန်ရန် စာတန်းမရှိသေးပါ။")

        when (settings.mode) {
            AiEngineMode.FREE_CLOUD -> translateViaFreeServers(segments, onBatchProgress)

            AiEngineMode.LOCAL_GLOSSARY -> {
                val results = mutableListOf<SubtitleSegment>()
                segments.forEachIndexed { index, seg ->
                    onBatchProgress(index, segments.size, "Prepare")
                    delay(70)
                    onBatchProgress(index, segments.size, "Reply")
                    val translated = MyanmarOfflineGlossary.translateLine(seg.sourceText)
                    results.add(seg.copy(translatedText = translated))
                    onBatchProgress(index + 1, segments.size, "Check")
                }
                AiResponse.Success(
                    data = results,
                    engineLabel = "Offline Glossary (100% Local)",
                    isPlaceholderNotice = false
                )
            }

            AiEngineMode.SAMPLE_PREVIEW -> {
                val sampleLines = listOf(
                    "မင်းက အမှန်တရားကို ဒီလောက်ကြာအောင် ဖုံးကွယ်ထားခဲ့တာလား။",
                    "ဒီည မင်းမသွားလို့ မဖြစ်ဘူး… ငါတို့အားလုံး အန္တရာယ်ရှိနေပြီ။",
                    "မင်းကို ဘယ်သူမှ ထိခိုက်အောင် မလုပ်နိုင်စေရဘူးလို့ ငါကတိပေးတယ်။",
                    "နောက်ဆုံးတော့ မင်းငါ့ကို လိမ်ခဲ့တယ်ဆိုတာ အားလုံးသိသွားကြပြီ။",
                    "ဒီလက်စားချေမှုက အခုမှ စတင်တာပါ… ဘယ်သူမှ ထွက်ပြေးလို့မရဘူး။",
                    "အချိန်တိုင်း မင်းအနားမှာပဲ နေချင်ခဲ့တာပါ။"
                )
                val results = mutableListOf<SubtitleSegment>()
                segments.forEachIndexed { index, seg ->
                    onBatchProgress(index, segments.size, "Prepare")
                    delay(90)
                    onBatchProgress(index, segments.size, "Send")
                    delay(120)
                    onBatchProgress(index, segments.size, "Reply")
                    val previewText = if (seg.translatedText.isNotBlank() && !seg.translatedText.startsWith("[Sample]")) {
                        seg.translatedText
                    } else {
                        val glossaryHit = MyanmarOfflineGlossary.translateLine(seg.sourceText)
                        if (!glossaryHit.startsWith("[Local]")) glossaryHit
                        else sampleLines[index % sampleLines.size]
                    }
                    results.add(seg.copy(translatedText = previewText))
                    onBatchProgress(index + 1, segments.size, "Check")
                }
                AiResponse.Success(
                    data = results,
                    engineLabel = "Sample Preview (Template)",
                    isPlaceholderNotice = true
                )
            }

            AiEngineMode.LOCAL_LAN_LLM -> {
                val baseUrl = normalizeLocalBaseUrl(settings.localServerUrl)
                    ?: return@withContext AiResponse.Error(
                        "Local Server URL မမှန်ပါ (\"${settings.localServerUrl.trim()}\")။\n" +
                            "Ollama/LM Studio သုံးရန် http://192.168.1.10:11434/v1 ကဲ့သို့ ထည့်ပါ (သို့) Free Cloud Servers သို့ ပြောင်းသုံးပါ။"
                    )
                val batchSize = 6
                val batches = segments.chunked(batchSize)
                val translatedAll = mutableListOf<SubtitleSegment>()
                var done = 0
                try {
                    for (batch in batches) {
                        onBatchProgress(done, segments.size, "Prepare")
                        val prompt = buildString {
                            appendLine("Translate each numbered subtitle line into natural spoken Burmese (Myanmar Unicode) suitable for short drama videos. Reply strictly as numbered lines matching the input count (e.g. 1. ...).")
                            batch.forEachIndexed { i, seg ->
                                appendLine("${i + 1}. ${seg.sourceText}")
                            }
                        }
                        onBatchProgress(done, segments.size, "Send")
                        val reply = callOpenAiChat(
                            client = llmClient,
                            chatUrl = "$baseUrl/chat/completions",
                            modelName = settings.localModelName.ifBlank { "qwen2.5:7b" },
                            userPrompt = prompt
                        )
                        onBatchProgress(done, segments.size, "Reply")
                        val lines = parseNumberedLines(reply, batch.size)
                        batch.forEachIndexed { i, seg ->
                            val line = lines.getOrNull(i)?.takeIf { it.isNotBlank() }
                                ?: MyanmarOfflineGlossary.translateLine(seg.sourceText)
                            translatedAll.add(seg.copy(translatedText = line))
                        }
                        done += batch.size
                        onBatchProgress(done, segments.size, "Check")
                    }
                    AiResponse.Success(
                        data = translatedAll,
                        engineLabel = "Local Server (${settings.localModelName})",
                        isPlaceholderNotice = false
                    )
                } catch (e: Exception) {
                    AiResponse.Error(
                        "Local AI Server ချိတ်ဆက်မရပါ: ${friendlyNetworkError(e)}\nFree Cloud Servers (သို့) Offline Glossary သို့ ပြောင်းသုံးနိုင်ပါသည်။"
                    )
                }
            }
        }
    }

    private fun translateViaFreeServers(
        segments: List<SubtitleSegment>,
        onBatchProgress: (done: Int, total: Int, stage: String) -> Unit
    ): AiResponse<List<SubtitleSegment>> {
        val results = mutableListOf<SubtitleSegment>()
        val usedProviders = linkedSetOf<String>()
        var onlineHits = 0
        var offlineFallbackCount = 0

        segments.forEachIndexed { index, seg ->
            val src = seg.sourceText.trim()
            if (src.isEmpty()) {
                results.add(seg)
                onBatchProgress(index + 1, segments.size, "Check")
                return@forEachIndexed
            }

            onBatchProgress(index, segments.size, "Prepare")
            val detectedLang = detectSourceLang(src)
            onBatchProgress(index, segments.size, "Send")

            // 1) Try MyMemory Free API (no API key, fast, supports Burmese 'my')
            var translated: String? = tryMyMemoryTranslate(src, detectedLang)
            if (!translated.isNullOrBlank()) {
                usedProviders.add("MyMemory")
            }

            // 2) Fallback: Try Lingva Translate public mirrors
            if (translated.isNullOrBlank()) {
                translated = tryLingvaTranslate(src)
                if (!translated.isNullOrBlank()) {
                    usedProviders.add("Lingva")
                }
            }

            onBatchProgress(index, segments.size, "Reply")

            if (!translated.isNullOrBlank()) {
                onlineHits++
                results.add(seg.copy(translatedText = translated))
            } else {
                offlineFallbackCount++
                results.add(seg.copy(translatedText = MyanmarOfflineGlossary.translateLine(src)))
            }
            onBatchProgress(index + 1, segments.size, "Check")
        }

        // 3) If every single line failed MyMemory + Lingva, try Pollinations free batch LLM once
        if (onlineHits == 0) {
            try {
                val prompt = buildString {
                    appendLine("Translate each numbered subtitle line into natural spoken Burmese (Myanmar Unicode). Reply ONLY with numbered lines matching input count.")
                    segments.forEachIndexed { i, seg ->
                        appendLine("${i + 1}. ${seg.sourceText}")
                    }
                }
                val reply = callPollinationsText(prompt)
                val parsed = parseNumberedLines(reply, segments.size)
                if (parsed.isNotEmpty() && parsed.any { containsMyanmar(it) }) {
                    val upgraded = segments.mapIndexed { i, seg ->
                        val line = parsed.getOrNull(i)?.takeIf { it.isNotBlank() }
                            ?: results[i].translatedText
                        seg.copy(translatedText = line)
                    }
                    return AiResponse.Success(
                        data = upgraded,
                        engineLabel = "Pollinations Free AI (${segments.size}/${segments.size} lines)",
                        isPlaceholderNotice = false
                    )
                }
            } catch (_: Exception) {
                // Keep offline glossary fallback
            }
        }

        val label = when {
            onlineHits > 0 && offlineFallbackCount == 0 ->
                "Free Server: ${usedProviders.joinToString(" + ")} ($onlineHits/${segments.size} online)"
            onlineHits > 0 ->
                "Free Server: ${usedProviders.joinToString(" + ")} ($onlineHits online, $offlineFallbackCount local fallback)"
            else ->
                "Offline Glossary fallback (Free servers unreachable — check internet or VPN)"
        }
        return AiResponse.Success(
            data = results,
            engineLabel = label,
            isPlaceholderNotice = onlineHits == 0
        )
    }

    override suspend fun generateRecapScript(
        sourceNotes: String,
        tone: String,
        targetMinutes: Int,
        settings: AiSettings
    ): AiResponse<String> = withContext(Dispatchers.IO) {
        val cleanInput = sourceNotes.trim()
        if (cleanInput.isBlank()) {
            return@withContext AiResponse.Error("Script ထုတ်ရန် Transcript (သို့) ဇာတ်လမ်းမှတ်စု အရင်ထည့်ပေးပါ။ Video ထည့်ပြီး စာတန်းထုတ်ပြီးမှ Recap ထုတ်နိုင်ပါမည်။")
        }
        when (settings.mode) {
            AiEngineMode.LOCAL_LAN_LLM -> {
                val baseUrl = normalizeLocalBaseUrl(settings.localServerUrl)
                    ?: return@withContext AiResponse.Error(
                        "Local Server URL မမှန်ပါ။ http://192.168.1.10:11434/v1 ကဲ့သို့ ထည့်ပါ (သို့) Free Cloud Servers သို့ ပြောင်းပါ။"
                    )
                try {
                    val prompt = """
                        Write a gripping Burmese (Myanmar Unicode) movie recap voice-over script (~$targetMinutes minutes, tone: $tone) based on these notes:
                        $cleanInput
                        Include: [Hook], [Main Story], [Climax], and [Ending CTA].
                    """.trimIndent()
                    val reply = callOpenAiChat(
                        client = llmClient,
                        chatUrl = "$baseUrl/chat/completions",
                        modelName = settings.localModelName.ifBlank { "qwen2.5:7b" },
                        userPrompt = prompt
                    )
                    AiResponse.Success(reply, "Local Server (${settings.localModelName})", false)
                } catch (e: Exception) {
                    AiResponse.Error("Local AI Server ချိတ်ဆက်မရပါ: ${friendlyNetworkError(e)}")
                }
            }

            AiEngineMode.FREE_CLOUD -> {
                try {
                    val prompt = """
                        Write a short engaging Burmese (Myanmar Unicode) movie recap narration script (tone: $tone, length: about $targetMinutes minutes).
                        Base the script ONLY on the transcript/notes below. Do not invent characters, names or events that are not in it.
                        Transcript/notes: $cleanInput
                        Structure with [Hook], [Main Story], [Climax], [Ending CTA]. Respond in natural spoken Burmese only.
                    """.trimIndent()
                    val reply = callPollinationsText(prompt)
                    if (reply.isNotBlank() && reply.length > 40) {
                        AiResponse.Success(reply, "Pollinations Free AI Server", false)
                    } else {
                        AiResponse.Error("AI Server က Script ပြန်မပေးပါ။ ခဏနေမှ ပြန်စမ်းပါ (သို့) VPN ဖွင့်စမ်းပါ။")
                    }
                } catch (e: Exception) {
                    AiResponse.Error("AI Server ချိတ်ဆက်မရပါ: ${friendlyNetworkError(e)}\nTemplate Script အစားထိုး မထုတ်ပေးပါ။ Internet/VPN စစ်ပြီး ပြန်စမ်းပါ။")
                }
            }

            AiEngineMode.LOCAL_GLOSSARY, AiEngineMode.SAMPLE_PREVIEW -> {
                delay(350)
                buildFallbackRecapScript(cleanInput, tone, targetMinutes, "Local Template Preview")
            }
        }
    }

    override suspend fun generateCaptionAndHashtags(
        title: String,
        scriptSnippet: String,
        settings: AiSettings
    ): AiResponse<Pair<String, String>> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim().ifBlank { "ဒီနေ့ ဇာတ်လမ်းအကျဉ်း" }
        when (settings.mode) {
            AiEngineMode.LOCAL_LAN_LLM -> {
                val baseUrl = normalizeLocalBaseUrl(settings.localServerUrl)
                    ?: return@withContext AiResponse.Error(
                        "Local Server URL မမှန်ပါ။ Free Cloud Servers သို့ ပြောင်းသုံးပါ။"
                    )
                try {
                    val prompt = """
                        Create a catchy Burmese TikTok/Reels post caption and 6 hashtags for a movie recap titled "$cleanTitle".
                        Context: ${scriptSnippet.take(300)}
                        Return two sections separated by "---": first the Burmese caption, second the space-separated hashtags.
                    """.trimIndent()
                    val reply = callOpenAiChat(
                        client = llmClient,
                        chatUrl = "$baseUrl/chat/completions",
                        modelName = settings.localModelName.ifBlank { "qwen2.5:7b" },
                        userPrompt = prompt
                    )
                    val (cap, tags) = splitCaptionAndTags(reply)
                    AiResponse.Success(cap to tags, "Local Server (${settings.localModelName})", false)
                } catch (e: Exception) {
                    AiResponse.Error("Local AI Server ချိတ်ဆက်မရပါ: ${friendlyNetworkError(e)}")
                }
            }

            AiEngineMode.FREE_CLOUD -> {
                try {
                    val prompt = """
                        Create a short viral Burmese (Myanmar Unicode) TikTok/Reels caption and 6 Burmese/English hashtags for a movie recap titled "$cleanTitle".
                        Context: ${scriptSnippet.take(260)}
                        Separate caption and hashtags strictly with --- on its own line.
                    """.trimIndent()
                    val reply = callPollinationsText(prompt)
                    if (reply.isNotBlank()) {
                        val (cap, tags) = splitCaptionAndTags(reply)
                        AiResponse.Success(cap to tags, "Pollinations Free AI Server", false)
                    } else {
                        AiResponse.Success(
                            data = MyanmarOfflineGlossary.buildOfflineCaption(cleanTitle),
                            engineLabel = "Offline Template Fallback",
                            isPlaceholderNotice = true
                        )
                    }
                } catch (_: Exception) {
                    AiResponse.Success(
                        data = MyanmarOfflineGlossary.buildOfflineCaption(cleanTitle),
                        engineLabel = "Offline Template Fallback (Free server busy/unreachable)",
                        isPlaceholderNotice = true
                    )
                }
            }

            AiEngineMode.LOCAL_GLOSSARY, AiEngineMode.SAMPLE_PREVIEW -> {
                delay(240)
                AiResponse.Success(
                    data = MyanmarOfflineGlossary.buildOfflineCaption(cleanTitle),
                    engineLabel = "Local Template Preview",
                    isPlaceholderNotice = true
                )
            }
        }
    }

    override suspend fun testLocalServer(serverUrl: String, modelName: String): AiResponse<String> =
        withContext(Dispatchers.IO) {
            val base = normalizeLocalBaseUrl(serverUrl)
                ?: return@withContext AiResponse.Error(
                    "URL မမှန်ပါ (\"${serverUrl.trim()}\")။\nဥပမာ: http://192.168.1.10:11434/v1 ဖြင့် ထည့်ပါ။ (PC/Termux မရှိရင် Free Cloud Servers ကို ရွေးပါ)"
                )
            try {
                val request = Request.Builder()
                    .url("$base/models")
                    .get()
                    .build()
                fastClient.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        AiResponse.Success(
                            "Local AI Server ချိတ်ဆက်အောင်မြင်ပါသည်! (HTTP ${response.code} · $modelName)",
                            "Local Server"
                        )
                    } else {
                        AiResponse.Error("Server မှ HTTP ${response.code} ပြန်လာပါသည်။ URL နှင့် Ollama/LM Studio ဖွင့်ထားခြင်း ရှိမရှိ စစ်ဆေးပါ။")
                    }
                }
            } catch (e: Exception) {
                AiResponse.Error("ချိတ်ဆက်မရပါ: ${friendlyNetworkError(e)}")
            }
        }

    override suspend fun testFreeServers(): List<FreeServerCheckResult> = coroutineScope {
        val myMemory = async(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val out = tryMyMemoryTranslate("How are you today?", "en")
            val ms = System.currentTimeMillis() - start
            if (!out.isNullOrBlank()) {
                FreeServerCheckResult("MyMemory API (Translate)", true, "OK → $out", ms)
            } else {
                FreeServerCheckResult("MyMemory API (Translate)", false, "Unreachable or rate-limited", ms)
            }
        }

        val lingva = async(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            val out = tryLingvaTranslate("hello")
            val ms = System.currentTimeMillis() - start
            if (!out.isNullOrBlank()) {
                FreeServerCheckResult("Lingva Mirror (Translate)", true, "OK → $out", ms)
            } else {
                FreeServerCheckResult("Lingva Mirror (Translate)", false, "Mirror unreachable / blocked", ms)
            }
        }

        val pollinations = async(Dispatchers.IO) {
            val start = System.currentTimeMillis()
            try {
                val req = Request.Builder()
                    .url("https://text.pollinations.ai/models")
                    .header("User-Agent", "MyaRecap-Android/1.0")
                    .get()
                    .build()
                fastClient.newCall(req).execute().use { res ->
                    val ms = System.currentTimeMillis() - start
                    if (res.isSuccessful) {
                        FreeServerCheckResult("Pollinations AI (Script/Caption)", true, "Online (HTTP ${res.code})", ms)
                    } else {
                        FreeServerCheckResult("Pollinations AI (Script/Caption)", false, "Busy (HTTP ${res.code})", ms)
                    }
                }
            } catch (e: Exception) {
                val ms = System.currentTimeMillis() - start
                FreeServerCheckResult("Pollinations AI (Script/Caption)", false, friendlyNetworkError(e), ms)
            }
        }

        listOf(myMemory.await(), lingva.await(), pollinations.await())
    }

    private fun tryMyMemoryTranslate(text: String, sourceLang: String): String? {
        return try {
            val encoded = URLEncoder.encode(text.take(450), "UTF-8")
            val pair = URLEncoder.encode("$sourceLang|my", "UTF-8")
            val request = Request.Builder()
                .url("https://api.mymemory.translated.net/get?q=$encoded&langpair=$pair")
                .header("User-Agent", "MyaRecap-Android/1.0")
                .get()
                .build()
            fastClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                val status = json.optInt("responseStatus", 200)
                if (status == 429) return null
                val translated = json.optJSONObject("responseData")
                    ?.optString("translatedText")
                    ?.trim()
                    .orEmpty()
                if (translated.isBlank() ||
                    translated.contains("MYMEMORY WARNING", ignoreCase = true) ||
                    translated.contains("INVALID LANGUAGE PAIR", ignoreCase = true) ||
                    !looksCleanMyanmarOrText(translated)
                ) null else translated
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun tryLingvaTranslate(text: String): String? {
        val safeText = text.take(400).replace("/", " ")
        val encoded = URLEncoder.encode(safeText, "UTF-8").replace("+", "%20")
        for (host in lingvaHosts) {
            try {
                val request = Request.Builder()
                    .url("$host/api/v1/auto/my/$encoded")
                    .header("User-Agent", "MyaRecap-Android/1.0")
                    .get()
                    .build()
                fastClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use
                    val raw = response.body?.string().orEmpty()
                    val translated = JSONObject(raw).optString("translation").trim()
                    if (translated.isNotBlank()) return translated
                }
            } catch (_: Exception) {
                // Try next Lingva mirror
            }
        }
        return null
    }

    private fun callPollinationsText(userPrompt: String): String {
        val bodyJson = JSONObject().apply {
            put("model", "openai")
            put("temperature", 0.5)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", "You are a helpful Burmese (Myanmar Unicode) movie recap writer and translator.")
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
            )
        }
        val postRequest = Request.Builder()
            .url("https://text.pollinations.ai/openai")
            .header("User-Agent", "MyaRecap-Android/1.0")
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()
        return try {
            llmClient.newCall(postRequest).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("HTTP ${response.code}")
                val raw = response.body?.string().orEmpty()
                val json = JSONObject(raw)
                json.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                    .trim()
            }
        } catch (_: Exception) {
            // Simple GET fallback supported by Pollinations open classic endpoint
            val encoded = URLEncoder.encode(userPrompt.take(700), "UTF-8").replace("+", "%20")
            val getReq = Request.Builder()
                .url("https://text.pollinations.ai/$encoded")
                .header("User-Agent", "MyaRecap-Android/1.0")
                .get()
                .build()
            llmClient.newCall(getReq).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("HTTP ${res.code}")
                res.body?.string().orEmpty().trim()
            }
        }
    }

    private fun callOpenAiChat(
        client: OkHttpClient,
        chatUrl: String,
        modelName: String,
        userPrompt: String
    ): String {
        val bodyJson = JSONObject().apply {
            put("model", modelName)
            put("temperature", 0.3)
            put(
                "messages",
                JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", "You are a helpful Burmese movie recap and subtitle translator.")
                    })
                    put(JSONObject().apply {
                        put("role", "user")
                        put("content", userPrompt)
                    })
                }
            )
        }
        val request = Request.Builder()
            .url(chatUrl)
            .post(bodyJson.toString().toRequestBody(jsonMediaType))
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}: ${response.message}")
            }
            val raw = response.body?.string().orEmpty()
            val json = JSONObject(raw)
            return json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    private fun normalizeLocalBaseUrl(raw: String): String? {
        val trimmed = raw.trim().trimEnd('/')
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) return null
        if (trimmed.contains(" ")) return null
        // Validate host portion exists
        val afterScheme = trimmed.substringAfter("://")
        val hostPart = afterScheme.substringBefore("/")
        if (hostPart.isBlank()) return null
        // Auto-append /v1 if user entered bare Ollama host:port like http://192.168.1.5:11434
        return if (trimmed.endsWith(":11434") || trimmed.endsWith(":1234")) {
            "$trimmed/v1"
        } else {
            trimmed
        }
    }

    private fun detectSourceLang(text: String): String {
        return when {
            text.any { it in '\u3040'..'\u30FF' } -> "ja"
            text.any { it in '\uAC00'..'\uD7AF' } -> "ko"
            text.any { it in '\u0E00'..'\u0E7F' } -> "th"
            text.any { it in '\u4E00'..'\u9FFF' } -> "zh-CN"
            else -> "en"
        }
    }

    private fun containsMyanmar(text: String): Boolean =
        text.any { it in '\u1000'..'\u109F' }

    /**
     * Rejects broken crowd-sourced strings starting with invalid Myanmar combining marks
     * or containing garbled repeated subjoined glyphs (e.g. "ၧ္ဋ္ဋ္ဋ္ကား").
     */
    private fun looksCleanMyanmarOrText(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        val first = trimmed.first()
        if (first in listOf('\u102B', '\u102C', '\u102D', '\u102E', '\u102F', '\u1030', '\u1032', '\u1036', '\u1037', '\u1038', '\u1039', '\u103A')) {
            return false
        }
        // Reject corrupted Shan/Mon extended glyph junk from bad translation memory entries
        if (trimmed.contains('\u1067') && trimmed.contains('\u1039')) return false
        val viramaCount = trimmed.count { it == '\u1039' }
        if (viramaCount >= 3 && viramaCount * 3 >= trimmed.length) return false
        return true
    }

    private fun splitCaptionAndTags(reply: String): Pair<String, String> {
        val parts = reply.split("---")
        val caption = parts.getOrNull(0)?.trim().orEmpty().ifBlank { reply.trim() }
        val tags = parts.getOrNull(1)?.trim().orEmpty()
            .ifBlank { "#ဇာတ်လမ်းအကျဉ်း #မြန်မာစာတန်းထိုး #MyaRecap #MovieRecapMM #ViralReels" }
        return caption to tags
    }

    private fun buildFallbackRecapScript(
        cleanInput: String,
        tone: String,
        targetMinutes: Int,
        label: String
    ): AiResponse.Success<String> {
        val script = """
            [Hook — အဖွင့် ၅ စက္ကန့်]
            လူတိုင်းထင်ထားသလို မဟုတ်ဘဲ ဒီဇာတ်လမ်းရဲ့ အစစ်အမှန်လျှို့ဝှက်ချက်က ဒီညမှာ ပေါ်လာပါတော့မယ်။ ($tone · ~$targetMinutes မိနစ်)

            [ဇာတ်လမ်းအကျဉ်း — Main Story]
            "$cleanInput" ကို အခြေခံပြီး ပြောရရင် အဓိကဇာတ်ကောင်ဟာ အတိတ်က နာကျင်စရာတွေကို ဖုံးကွယ်ထားခဲ့ရပါတယ်။ အစပိုင်းမှာ သာမန်တွေ့ဆုံမှုတစ်ခုလို့ ထင်ခဲ့ကြပေမယ့် နောက်ကွယ်မှာတော့ မထင်မှတ်ထားတဲ့ လျှို့ဝှက်အကြံအစည်ကြီး ရှိနေပါတယ်။

            [အထွတ်အထိပ် — Climax]
            အမှန်တရားကို သိလိုက်ရတဲ့ အခိုက်အတန့်မှာတော့ ဘယ်သူ့ကို ယုံရမလဲ ဆိုတာ ဆုံးဖြတ်ဖို့ အရမ်းခက်ခဲသွားခဲ့ပါတယ်။

            [နိဂုံး — Ending CTA]
            ဒီဇာတ်လမ်းရဲ့ အဆက်ကို သိချင်ရင် Like & Follow လုပ်ထားပေးပြီး Comment မှာ ခံစားချက်လေး ရေးခဲ့ပါဦးနော်။
        """.trimIndent()
        return AiResponse.Success(
            data = script,
            engineLabel = label,
            isPlaceholderNotice = true
        )
    }

    private fun parseNumberedLines(raw: String, expectedCount: Int): List<String> {
        val lines = raw.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { it.replace(Regex("^\\d+[.):\\-]\\s*"), "") }
        return if (lines.size >= expectedCount) lines.take(expectedCount) else lines
    }

    private fun friendlyNetworkError(e: Exception): String {
        val msg = e.localizedMessage.orEmpty()
        return when {
            msg.contains("Unable to resolve host", ignoreCase = true) ->
                "Server လိပ်စာ ရှာမတွေ့ပါ ($msg) — URL (သို့) Internet/VPN စစ်ပါ။"
            msg.contains("timeout", ignoreCase = true) ->
                "ချိတ်ဆက်ချိန် ကြာလွန်းနေပါသည် (Timeout) — Internet/VPN ပြန်စစ်ပါ။"
            msg.contains("Connection refused", ignoreCase = true) ->
                "Server ပိတ်နေပါသည် (Connection refused)။"
            else -> msg.ifBlank { "Network error" }
        }
    }
}
