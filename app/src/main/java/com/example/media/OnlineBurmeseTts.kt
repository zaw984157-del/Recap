package com.example.media

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLEncoder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.math.roundToInt

enum class BurmeseVoiceOption(
    val shortLabel: String,
    val burmeseLabel: String,
    val edgeVoiceName: String,
    val preferCloudMp3: Boolean = false
) {
    NILAR(
        shortLabel = "Nilar (F)",
        burmeseLabel = "နီလာ · မိန်းကလေး AI",
        edgeVoiceName = "my-MM-NilarNeural"
    ),
    THIHA(
        shortLabel = "Thiha (M)",
        burmeseLabel = "သီဟ · ယောက်ျားလေး AI",
        edgeVoiceName = "my-MM-ThihaNeural"
    ),
    CLOUD_MY(
        shortLabel = "Standard",
        burmeseLabel = "Cloud Burmese MP3",
        edgeVoiceName = "my-MM-NilarNeural",
        preferCloudMp3 = true
    )
}

data class TtsAudioResult(
    val cacheFile: File,
    val savedMediaStorePath: String?,
    val engineLabel: String
)

/**
 * Free, zero-API-key Burmese AI Voice synthesizer.
 * Works on ANY Android phone (even Xiaomi / Mi AI Speech Engine with no my-MM pack!):
 * 1. Microsoft Edge Neural TTS WebSocket (my-MM-NilarNeural / my-MM-ThihaNeural)
 * 2. Automatic fallback: Free Google Translate Burmese MP3 TTS (chunked cleanly)
 */
object OnlineBurmeseTts {
    private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
    private const val CHROMIUM_FULL_VERSION = "143.0.3650.75"

    /** Last Edge TTS failure detail, shown to the user instead of failing silently. */
    @Volatile
    var lastError: String? = null
        private set
    private const val WIN_EPOCH_OFFSET_SEC = 11644473600L

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    suspend fun synthesizeToMp3(
        context: Context,
        text: String,
        voice: BurmeseVoiceOption,
        pitch: Float,
        rate: Float,
        fileBaseName: String,
        saveToMusic: Boolean = true
    ): TtsAudioResult? = withContext(Dispatchers.IO) {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return@withContext null

        var mp3Bytes: ByteArray? = null
        var engineLabel = ""

        // 1) Try Microsoft Edge Neural Burmese AI voice (Nilar / Thiha) first.
        // Long scripts are split into <=300 char chunks; every chunk must
        // succeed or we fall through to the Google MP3 fallback as a whole,
        // so voices never mix inside one file.
        if (!voice.preferCloudMp3) {
            val chunks = splitBurmeseChunks(cleanText, maxChars = 300)
            val combined = ByteArrayOutputStream()
            var allChunksOk = chunks.isNotEmpty()
            for (chunk in chunks) {
                val part = tryEdgeNeuralTts(chunk, voice.edgeVoiceName, pitch, rate, useV2 = true)
                    ?: tryEdgeNeuralTts(chunk, voice.edgeVoiceName, pitch, rate, useV2 = false)
                if (part == null || part.size <= 256) {
                    allChunksOk = false
                    break
                }
                combined.write(part)
            }
            if (allChunksOk && combined.size() > 512) {
                mp3Bytes = combined.toByteArray()
                engineLabel = "Edge Neural AI (${voice.shortLabel})"
                lastError = null
            } else {
                mp3Bytes = null
            }
        }

        // 2) Fallback: Free Cloud Burmese MP3 TTS (super reliable, zero voice pack needed!)
        if (mp3Bytes == null && voice != BurmeseVoiceOption.THIHA) {
            // Google fallback is female-only; never use it to fake the male voice.
            mp3Bytes = tryCloudBurmeseMp3(cleanText)
            if (mp3Bytes != null && mp3Bytes.size > 512) {
                engineLabel = "Google Cloud MP3 (Edge မရပါ: ${lastError ?: "unknown"})"
            } else {
                mp3Bytes = null
            }
        }

        if (mp3Bytes == null) return@withContext null

        val safeName = "${fileBaseName.replace(Regex("[^a-zA-Z0-9_]"), "_")}.mp3"
        val cacheFile = File(context.cacheDir, safeName)
        FileOutputStream(cacheFile).use { it.write(mp3Bytes) }

        val savedPath = if (saveToMusic) {
            saveMp3ToMusic(context, cacheFile, safeName)
        } else null

        TtsAudioResult(
            cacheFile = cacheFile,
            savedMediaStorePath = savedPath,
            engineLabel = engineLabel
        )
    }

    private suspend fun tryEdgeNeuralTts(
        text: String,
        voiceName: String,
        pitch: Float,
        rate: Float,
        useV2: Boolean
    ): ByteArray? = withTimeoutOrNull(25_000L) {
        suspendCancellableCoroutine { cont ->
        val connId = UUID.randomUUID().toString().replace("-", "")
        val reqId = UUID.randomUUID().toString().replace("-", "")
        // Since Oct 2026 Microsoft migrated Edge Read Aloud to a v2 endpoint
        // with a new Sec-MS-GEC token format; the old v1 handshake gets 403.
        val url = if (useV2) {
            "wss://api.msedgeservices.com/tts/cognitiveservices/websocket/v1" +
                "?Ocp-Apim-Subscription-Key=$TRUSTED_CLIENT_TOKEN" +
                "&Sec-MS-GEC=${generateSecMsGecV2()}" +
                "&Sec-MS-GEC-Version=2-$CHROMIUM_FULL_VERSION"
        } else {
            "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1" +
                "?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
                "&Sec-MS-GEC=${generateSecMsGec()}" +
                "&Sec-MS-GEC-Version=1-$CHROMIUM_FULL_VERSION" +
                "&ConnectionId=$connId"
        }

        val requestBuilder = Request.Builder()
            .url(url)
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header("Accept-Language", "en-US,en;q=0.9")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36 Edg/143.0.0.0"
            )
        if (useV2) {
            requestBuilder.header("Host", "speech.platform.bing.com")
        }
        val request = requestBuilder.build()

        val audioOut = ByteArrayOutputStream()
        var finished = false
        val ratePct = ((rate - 1.0f) * 100f).roundToInt().coerceIn(-40, 60)
        val rateStr = if (ratePct >= 0) "+$ratePct%" else "$ratePct%"
        val pitchHz = ((pitch - 1.0f) * 40f).roundToInt().coerceIn(-25, 25)
        val pitchStr = if (pitchHz >= 0) "+${pitchHz}Hz" else "${pitchHz}Hz"

        fun complete(bytes: ByteArray?) {
            if (!finished && cont.isActive) {
                finished = true
                cont.resume(bytes)
            }
        }

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                val configPayload = "Content-Type:application/json; charset=utf-8\r\n" +
                    "Path:speech.config\r\n\r\n" +
                    """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"true"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                webSocket.send(configPayload)

                val escaped = escapeXml(text)
                val prosodyRate = if (ratePct == 0) "default" else rateStr
                val prosodyPitch = if (pitchHz == 0) "default" else pitchStr
                val ssml = "<speak version=\"1.0\" xmlns=\"http://www.w3.org/2001/10/synthesis\" xmlns:mstts=\"https://www.w3.org/2001/mstts\" xml:lang=\"my-MM\">" +
                    "<voice name=\"$voiceName\"><prosody rate=\"$prosodyRate\" pitch=\"$prosodyPitch\" volume=\"default\">" +
                    escaped +
                    "</prosody></voice></speak>"
                val ssmlPayload = "X-RequestId:$reqId\r\n" +
                    "Content-Type:application/ssml+xml\r\n" +
                    "Path:ssml\r\n\r\n" +
                    ssml
                webSocket.send(ssmlPayload)
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val raw = bytes.toByteArray()
                if (raw.size < 2) return
                val headerLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                val audioStart = 2 + headerLen
                if (audioStart < raw.size) {
                    val headerStr = String(raw, 2, headerLen.coerceAtMost(raw.size - 2), Charsets.UTF_8)
                    if (headerStr.contains("Path:audio")) {
                        audioOut.write(raw, audioStart, raw.size - audioStart)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end")) {
                    val result = audioOut.toByteArray()
                    webSocket.close(1000, "done")
                    complete(if (result.size > 256) result else null)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                lastError = if (response != null) {
                    "Edge TTS HTTP ${response.code}"
                } else {
                    "Edge TTS: ${t.localizedMessage ?: "connection failed"}"
                }
                complete(null)
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                val result = audioOut.toByteArray()
                complete(if (result.size > 256) result else null)
            }
        }

        val ws = client.newWebSocket(request, listener)
        cont.invokeOnCancellation {
            runCatching { ws.cancel() }
        }
        }
    }

    /**
     * Chunks long Burmese scripts into <=150 char sentences and merges real MP3 frames.
     * Requires zero API key and zero on-device voice pack.
     */
    private fun tryCloudBurmeseMp3(fullText: String): ByteArray? {
        val chunks = splitBurmeseChunks(fullText, maxChars = 140)
        if (chunks.isEmpty()) return null
        val combined = ByteArrayOutputStream()
        var successCount = 0

        for (chunk in chunks) {
            try {
                val encoded = URLEncoder.encode(chunk, "UTF-8")
                val url = "https://translate.googleapis.com/translate_tts?ie=UTF-8&tl=my&client=tw-ob&q=$encoded"
                val req = Request.Builder()
                    .url(url)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36")
                    .header("Referer", "https://translate.google.com/")
                    .get()
                    .build()
                client.newCall(req).execute().use { res ->
                    if (res.isSuccessful) {
                        val bytes = res.body?.bytes()
                        if (bytes != null && bytes.size > 200) {
                            combined.write(bytes)
                            successCount++
                        }
                    }
                }
            } catch (_: Exception) {
                // Skip chunk failure and keep remaining audio if possible
            }
        }
        return if (successCount > 0) combined.toByteArray() else null
    }

    private fun splitBurmeseChunks(text: String, maxChars: Int): List<String> {
        val normalized = text.replace("\r\n", "\n")
            .split(Regex("(?<=[။\\n.!?])"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val chunks = mutableListOf<String>()
        var buffer = StringBuilder()
        for (part in normalized) {
            if (part.length > maxChars) {
                if (buffer.isNotEmpty()) {
                    chunks.add(buffer.toString().trim())
                    buffer = StringBuilder()
                }
                var idx = 0
                while (idx < part.length) {
                    val end = (idx + maxChars).coerceAtMost(part.length)
                    chunks.add(part.substring(idx, end).trim())
                    idx = end
                }
            } else if (buffer.length + part.length + 1 <= maxChars) {
                if (buffer.isNotEmpty()) buffer.append(" ")
                buffer.append(part)
            } else {
                chunks.add(buffer.toString().trim())
                buffer = StringBuilder(part)
            }
        }
        if (buffer.isNotEmpty()) chunks.add(buffer.toString().trim())
        return chunks
    }

    private fun saveMp3ToMusic(context: Context, src: File, displayName: String): String? {
        return try {
            val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            } else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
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

    private fun generateSecMsGec(): String {
        var ticks = (System.currentTimeMillis() / 1000L) + WIN_EPOCH_OFFSET_SEC
        ticks -= (ticks % 300L) // Round down to nearest 5 minutes
        ticks *= 10_000_000L // Convert seconds to 100-ns Windows file time ticks
        val strToHash = "$ticks$TRUSTED_CLIENT_TOKEN"
        val digest = MessageDigest.getInstance("SHA-256").digest(strToHash.toByteArray(Charsets.US_ASCII))
        return digest.joinToString("") { "%02X".format(it) }
    }

    /**
     * Sec-MS-GEC v2 token (CS64-SHA256), ported from the open-source
     * edge-tts / node-edge-tts implementations after Microsoft's
     * October 2026 handshake change.
     */
    private fun generateSecMsGecV2(): String {
        var ticks = (System.currentTimeMillis() / 1000L) + WIN_EPOCH_OFFSET_SEC
        ticks -= (ticks % 300L)
        ticks *= 10_000_000L
        val data = "$ticks$TRUSTED_CLIENT_TOKEN".toByteArray(Charsets.US_ASCII)
        val prefix = "Copyright (C) Microsoft Corporation. All rights reserved."
            .toByteArray(Charsets.US_ASCII)
        val sha = MessageDigest.getInstance("SHA-256").apply {
            update(prefix)
            update(data)
        }.digest()
        val cs64Hex = cs64Digest(data, sha).joinToString("") { "%02X".format(it) }
        val shaHex = sha.joinToString("") { "%02X".format(it) }
        return "$cs64Hex-$shaHex"
    }

    private fun rol16(x: Int): Int = (x shl 16) or (x ushr 16)

    private fun cs64Digest(data: ByteArray, shaDigest: ByteArray): ByteArray {
        val coefficients = arrayOf(
            intArrayOf(0xE82E91B1.toInt(), 0xB32700D0.toInt()),
            intArrayOf(0x44DE24C6, 0x88DFF51D.toInt()),
            intArrayOf(0x3BEB65BC, 0x29514038),
            intArrayOf(0xC89C5933.toInt(), 0xB328CBDF.toInt()),
            intArrayOf(0x8D1EC211.toInt(), 0xD405B4D5.toInt()),
            intArrayOf(0x314EF5D5, 0x26E55F3C),
            intArrayOf(0xE92491B1.toInt(), 0x607801C6),
            intArrayOf(0xF0A5B9D5.toInt(), 0x82B2C1FB.toInt()),
            intArrayOf(0x06064CF3, 0xFA51A3DA.toInt()),
            intArrayOf(0xDA79FA60.toInt(), 0x207CC464),
            intArrayOf(0xBED20560.toInt(), 0x3C3C74F3),
            intArrayOf(0x89F9C9F8.toInt(), 0xD2D14B61.toInt()),
            intArrayOf(0x35FA38C6, 0xBB04A2C1.toInt()),
            intArrayOf(0xCB49E3C6.toInt(), 0xC5626167.toInt())
        )
        val shaBuf = ByteBuffer.wrap(shaDigest).order(ByteOrder.LITTLE_ENDIAN)
        val keyA = shaBuf.getInt(0) or 1
        val keyB = shaBuf.getInt(4) or 1
        val factors = intArrayOf(keyA * 0x82893933.toInt(), keyB * 0x82893933.toInt())
        val terms = coefficients.mapIndexed { i, c -> c[0] * factors[i % 2] }.toMutableList()
        val offsets = coefficients.map { it[1] }.toMutableList()

        val padded = ByteArray(((data.size + 1 + 7) / 8) * 8)
        System.arraycopy(data, 0, padded, 1, data.size)
        val paddedBuf = ByteBuffer.wrap(padded).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until padded.size / 4) {
            val word = paddedBuf.getInt(i * 4)
            var term = word * (if (i % 2 == 0) keyA else keyB)
            var offset = rol16(word) * (if (i % 2 == 0) 0xEF0569FB.toInt() else 0xC31713DB.toInt())
            if (i == 0) {
                term += 0xF2F90B1A.toInt() * factors[0]
                offset += 0x0B1A0000
            }
            terms.add(term)
            offsets.add(offset)
        }

        var swapAcc = 0
        var swapLast = 0
        var state = 0
        var acc = 0
        var i = 0
        while (i < terms.size) {
            val x = terms[i]
            val y = terms[i + 1]
            var t = rol16(offsets[i] + x)
            var q = t * 0x76F50F34
            swapAcc += rol16(q) * 0xC3EFEA97.toInt() + q
            t = rol16(offsets[i + 1] + y)
            q = t * 0x1881CE3C
            swapLast = rol16(q) * 0x35BD1EC9 + q
            swapAcc += swapLast
            state = state * keyA + x
            for (k in intArrayOf(0xCF98B111.toInt(), 0x87085B9F.toInt(), 0x12CEB96D, 0x257E1D83)) {
                state = rol16(state) * k
            }
            acc += state
            t = state * keyB + y
            t = rol16(t) * 0xA27416F5.toInt()
            t = rol16(t) * 0xD38396FF.toInt()
            state = rol16(rol16(t) * 0x7C932B89) * 0xBFA49F69.toInt()
            acc += state
            i += 2
        }
        val result = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        result.putInt(swapLast xor state)
        result.putInt(swapAcc xor acc)
        return result.array()
    }

    private fun isoTimestamp(): String {
        val sdf = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date())
    }

    private fun escapeXml(input: String): String =
        input.replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")
}
