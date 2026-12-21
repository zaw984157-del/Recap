package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import com.example.media.BurmeseVoiceOption
import com.example.media.OnlineBurmeseTts
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/**
 * RecapFlix all-in-one dubbing studio: the website UI in a WebView,
 * with native Edge TTS (Thiha/Nilar) and native file saving bridged in,
 * because browsers block direct Edge TTS websocket connections.
 */
class RecapFlixActivity : Activity() {

    private lateinit var webView: WebView
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        webView = WebView(this)
        setContentView(webView)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = true
            mediaPlaybackRequiresUserGesture = false
            cacheMode = WebSettings.LOAD_DEFAULT
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url.toString()
                // Keep the app page inside; open external links in the browser.
                return if (url.startsWith("file:///android_asset/") || url.startsWith("blob:") || url.startsWith("data:")) {
                    false
                } else {
                    try {
                        startActivity(Intent(Intent.ACTION_VIEW, request.url))
                    } catch (_: Exception) {
                    }
                    true
                }
            }
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = callback
                val intent = try {
                    params.createIntent()
                } catch (_: Exception) {
                    Intent(Intent.ACTION_GET_CONTENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                    }
                }
                return try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST)
                    true
                } catch (_: Exception) {
                    fileChooserCallback = null
                    false
                }
            }
        }
        webView.addJavascriptInterface(TtsBridge(), "AndroidTTS")
        webView.loadUrl("file:///android_asset/recapflix.html")
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FILE_CHOOSER_REQUEST) {
            val result = WebChromeClient.FileChooserParams.parseResult(resultCode, data)
            fileChooserCallback?.onReceiveValue(result)
            fileChooserCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            @Suppress("DEPRECATION")
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        if (::webView.isInitialized) webView.destroy()
        super.onDestroy()
    }

    inner class TtsBridge {

        /** Called from JS: AndroidTTS.synthesize(text, voiceName, ratePct, pitchHz, callbackId) */
        @JavascriptInterface
        fun synthesize(text: String, voiceName: String, ratePct: Int, pitchHz: Int, callbackId: Int) {
            val voice = if (voiceName.contains("Thiha", ignoreCase = true)) {
                BurmeseVoiceOption.THIHA
            } else {
                BurmeseVoiceOption.NILAR
            }
            val rate = 1f + ratePct / 100f
            val pitch = 1f + pitchHz / 40f
            scope.launch {
                try {
                    val result = OnlineBurmeseTts.synthesizeToMp3(
                        context = this@RecapFlixActivity,
                        text = text,
                        voice = voice,
                        pitch = pitch,
                        rate = rate,
                        fileBaseName = "recapflix_tts_${System.currentTimeMillis()}",
                        saveToMusic = false
                    )
                    if (result == null) {
                        val err = OnlineBurmeseTts.lastError ?: "Edge TTS မရပါ"
                        jsCallback(callbackId, null, err)
                    } else {
                        val bytes = result.cacheFile.readBytes()
                        val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                        jsCallback(callbackId, b64, null)
                    }
                } catch (e: Exception) {
                    jsCallback(callbackId, null, e.localizedMessage ?: "အသံ ထုတ်မရပါ")
                }
            }
        }

        /** Called from JS: AndroidTTS.saveFile(name, base64, mimeType) -> Downloads/RecapFlix */
        @JavascriptInterface
        fun saveFile(name: String, base64: String, mimeType: String) {
            scope.launch {
                try {
                    val bytes = Base64.decode(base64, Base64.DEFAULT)
                    val safeName = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
                    val savedTo: String
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val values = ContentValues().apply {
                            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName)
                            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                            put(
                                MediaStore.MediaColumns.RELATIVE_PATH,
                                "${Environment.DIRECTORY_DOWNLOADS}/RecapFlix"
                            )
                            put(MediaStore.MediaColumns.IS_PENDING, 1)
                        }
                        val uri = contentResolver.insert(
                            MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                        ) ?: throw IllegalStateException("save failed")
                        contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                        values.clear()
                        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                        contentResolver.update(uri, values, null, null)
                        savedTo = "Downloads/RecapFlix/$safeName"
                    } else {
                        val dir = File(
                            getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "RecapFlix"
                        ).apply { mkdirs() }
                        val file = File(dir, safeName)
                        file.writeBytes(bytes)
                        savedTo = file.absolutePath
                    }
                    Toast.makeText(
                        this@RecapFlixActivity, "သိမ်းပြီးပြီ ✓ $savedTo", Toast.LENGTH_LONG
                    ).show()
                } catch (e: Exception) {
                    Toast.makeText(
                        this@RecapFlixActivity,
                        "ဖိုင် သိမ်းမရပါ — ${e.localizedMessage ?: ""}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }

        private fun jsCallback(callbackId: Int, base64: String?, error: String?) {
            val b64Arg = if (base64 == null) "null" else JSONObject.quote(base64)
            val errArg = if (error == null) "null" else JSONObject.quote(error)
            val js = "window.__ttsDone && window.__ttsDone($callbackId, $b64Arg, $errArg);"
            webView.post { webView.evaluateJavascript(js, null) }
        }
    }

    companion object {
        private const val FILE_CHOOSER_REQUEST = 4101
    }
}
