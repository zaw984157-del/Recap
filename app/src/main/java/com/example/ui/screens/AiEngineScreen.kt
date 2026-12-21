package com.example.ui.screens

import android.content.Intent
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.ai.FreeServerCheckResult
import com.example.data.model.AiEngineMode
import com.example.data.model.AiSettings
import com.example.media.MediaEngine
import com.example.media.TtsVoiceEngine
import com.example.ui.components.PastelActionChip
import com.example.ui.theme.CardInkDark
import com.example.ui.theme.PastelAqua
import com.example.ui.theme.PastelLavender
import com.example.ui.theme.PastelLime
import com.example.ui.theme.PastelMint
import com.example.ui.theme.StudioBg
import com.example.ui.theme.StudioInk
import com.example.ui.theme.StudioInkMuted
import com.example.ui.theme.StudioLime
import com.example.ui.theme.StudioOnLime
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSuccess
import com.example.ui.theme.StudioSurface

private val StatusErrorRed = Color(0xFFFF6B6B)

@Composable
fun AiEngineScreen(
    settings: AiSettings,
    testStatus: String?,
    testIsError: Boolean,
    isTesting: Boolean,
    freeServerResults: List<FreeServerCheckResult>,
    isTestingFreeServers: Boolean,
    ttsEngine: TtsVoiceEngine,
    onSaveSettings: (AiSettings) -> Unit,
    onTestLocalServer: () -> Unit,
    onTestFreeServers: () -> Unit
) {
    val context = LocalContext.current
    val hasBurmeseTts by ttsEngine.hasBurmeseVoice.collectAsState()
    var serverUrl by remember(settings.localServerUrl) { mutableStateOf(settings.localServerUrl) }
    var modelName by remember(settings.localModelName) { mutableStateOf(settings.localModelName) }
    var geminiKey by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }

    val urlLooksInvalid = serverUrl.trim().isNotEmpty() &&
        !serverUrl.trim().startsWith("http://") &&
        !serverUrl.trim().startsWith("https://")

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(StudioBg),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text("AI Engine", style = MaterialTheme.typography.displaySmall, color = StudioInk)
            Text("Free Public AI Servers & On-Device Engines (API Key မလို)", style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
        }

        // Built-in Free Cloud Servers Live Status & Test Card
        item {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.5.dp, if (settings.mode == AiEngineMode.FREE_CLOUD) StudioLime else StudioOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, tint = StudioLime)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Free Cloud Servers (Recommended)",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = StudioInk
                            )
                            Text(
                                "MyMemory · Lingva · Pollinations AI — အခမဲ့ အသုံးပြုနိုင်ပြီး Auto-fallback ပါဝင်ပါသည်။",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioInkMuted
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = { onSaveSettings(settings.copy(mode = AiEngineMode.FREE_CLOUD)) },
                            modifier = Modifier.weight(1f).testTag("use_free_cloud_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioLime, contentColor = StudioOnLime),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(if (settings.mode == AiEngineMode.FREE_CLOUD) "Active ✓" else "Use Free")
                        }
                        Button(
                            onClick = onTestFreeServers,
                            enabled = !isTestingFreeServers,
                            modifier = Modifier.weight(1f).testTag("test_free_servers_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = PastelMint, contentColor = CardInkDark),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (isTestingFreeServers) {
                                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CardInkDark)
                            } else {
                                Text("Test Servers")
                            }
                        }
                    }

                    if (freeServerResults.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            freeServerResults.forEach { res ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        Icon(
                                            imageVector = if (res.ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                                            contentDescription = null,
                                            tint = if (res.ok) StudioSuccess else StatusErrorRed,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Column {
                                            Text(res.name, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold), color = StudioInk)
                                            Text(res.detail, style = MaterialTheme.typography.labelSmall, color = if (res.ok) StudioInkMuted else StatusErrorRed)
                                        }
                                    }
                                    Text("${res.latencyMs}ms", style = MaterialTheme.typography.labelSmall, color = StudioInkMuted)
                                }
                            }
                        }
                    } else {
                        Text(
                            "\"Test Servers\" ကို နှိပ်ပြီး ဖုန်းအင်တာနက် / VPN ပေါ်မှာ မည်သည့် Free Server ချိတ်ဆက်ရသည်ကို စစ်ဆေးနိုင်ပါသည်။",
                            style = MaterialTheme.typography.labelSmall,
                            color = StudioInkMuted
                        )
                    }
                }
            }
        }

        // Gemini Speech-to-Text (free API key from Google AI Studio)
        item {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.5.dp, if (settings.geminiApiKey.isNotBlank()) StudioLime else StudioOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.CloudDone, contentDescription = null, tint = StudioLime)
                        Spacer(Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Gemini Speech-to-Text (Video အသံ → စာသား)",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                color = StudioInk
                            )
                            Text(
                                "Video ထဲမှာ စာတန်းမပါရင် မူရင်းအသံပြောတာတွေကို စာသားပြောင်းပေးမယ်။ " +
                                    "Google AI Studio (aistudio.google.com) မှာ API Key အခမဲ့ ယူပြီး ဒီမှာ ထည့်ပါ။ " +
                                    "Key က ဖုန်းထဲမှာပဲ သိမ်းထားပြီး Google ဆီကိုပဲ ပို့ပါတယ်။",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioInkMuted
                            )
                        }
                    }
                    OutlinedTextField(
                        value = geminiKey,
                        onValueChange = { geminiKey = it },
                        label = { Text("Gemini API Key (အခမဲ့)") },
                        placeholder = { Text("AIza...") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("gemini_api_key_input")
                    )
                    Button(
                        onClick = { onSaveSettings(settings.copy(geminiApiKey = geminiKey.trim())) },
                        modifier = Modifier.fillMaxWidth().testTag("save_gemini_key_button"),
                        colors = ButtonDefaults.buttonColors(containerColor = StudioLime, contentColor = StudioOnLime),
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Text(if (settings.geminiApiKey.isNotBlank()) "Saved ✓ — Update Key" else "Save Gemini Key")
                    }
                }
            }
        }

        // Engine Mode Selector
        item {
            Text("Select Translation & Script Engine", style = MaterialTheme.typography.titleMedium, color = StudioInk)
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AiEngineMode.entries.forEach { mode ->
                    val selected = settings.mode == mode
                    val desc = when (mode) {
                        AiEngineMode.FREE_CLOUD -> "ဖရီး Public Server ၃ ခု (MyMemory → Lingva → Pollinations AI) ကို အလိုအလျောက် ချိတ်ဆက်သုံးမည်။"
                        AiEngineMode.LOCAL_GLOSSARY -> "အင်တာနက်မလိုဘဲ ဖုန်းထဲက အဘိဓာန်ဖြင့် ချက်ချင်း ဘာသာပြန်ပေးမည် (100% Offline)။"
                        AiEngineMode.LOCAL_LAN_LLM -> "ကိုယ်ပိုင် PC / Termux တွင် ဖွင့်ထားသော Ollama / LM Studio server (http://192.168.x.x:11434/v1) ဖြင့် ချိတ်မည်။"
                        AiEngineMode.SAMPLE_PREVIEW -> "စမ်းသပ်ကြည့်ရှုရန် အဆင်သင့် Template စာသားများ ထုတ်ပေးမည်။"
                    }
                    val chipColor = when (mode) {
                        AiEngineMode.FREE_CLOUD -> PastelLime
                        AiEngineMode.LOCAL_GLOSSARY -> PastelMint
                        AiEngineMode.LOCAL_LAN_LLM -> PastelAqua
                        AiEngineMode.SAMPLE_PREVIEW -> PastelLavender
                    }
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { onSaveSettings(settings.copy(mode = mode)) }
                            .testTag("ai_mode_${mode.name.lowercase()}"),
                        color = StudioSurface,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(if (selected) 1.5.dp else 1.dp, if (selected) StudioLime else StudioOutline)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSaveSettings(settings.copy(mode = mode)) },
                                colors = RadioButtonDefaults.colors(selectedColor = StudioLime, unselectedColor = StudioInkMuted)
                            )
                            Spacer(Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f).padding(top = 8.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(mode.label, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = StudioInk)
                                    PastelActionChip(text = mode.badge, containerColor = chipColor)
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(desc, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
                            }
                        }
                    }
                }
            }
        }

        // Local LAN Server Configuration (Optional — PC / Termux only)
        item {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, StudioOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Dns, contentDescription = null, tint = StudioLime)
                        Spacer(Modifier.width(8.dp))
                        Text("Optional: Own Ollama / LM Studio Server", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = StudioInk)
                    }
                    Text(
                        "PC/Termux မရှိရင် ဒီအပိုင်းကို ဖြည့်စရာမလိုပါ — အပေါ်က Free Cloud Servers ကိုပဲ ရွေးသုံးနိုင်ပါတယ်။",
                        style = MaterialTheme.typography.bodySmall,
                        color = StudioInkMuted
                    )
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("OpenAI-Compatible Base URL") },
                        placeholder = { Text("http://192.168.1.10:11434/v1") },
                        isError = urlLooksInvalid,
                        supportingText = if (urlLooksInvalid) {
                            { Text("http:// သို့မဟုတ် https:// ဖြင့် စတင်ထည့်ပေးပါ (ဥပမာ http://192.168.1.10:11434/v1)", color = StatusErrorRed) }
                        } else null,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("local_ai_url_input")
                    )
                    OutlinedTextField(
                        value = modelName,
                        onValueChange = { modelName = it },
                        label = { Text("Model Name (e.g. qwen2.5:7b, gemma3:4b)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("local_ai_model_input")
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = {
                                onSaveSettings(settings.copy(localServerUrl = serverUrl.trim(), localModelName = modelName.trim(), mode = AiEngineMode.LOCAL_LAN_LLM))
                            },
                            modifier = Modifier.weight(1f).testTag("save_local_ai_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioLime, contentColor = StudioOnLime),
                            shape = RoundedCornerShape(14.dp)
                        ) { Text("Save & Use") }
                        Button(
                            onClick = {
                                onSaveSettings(settings.copy(localServerUrl = serverUrl.trim(), localModelName = modelName.trim()))
                                onTestLocalServer()
                            },
                            enabled = !isTesting,
                            modifier = Modifier.weight(1f).testTag("test_local_ai_button"),
                            colors = ButtonDefaults.buttonColors(containerColor = PastelMint, contentColor = CardInkDark),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            if (isTesting) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = CardInkDark)
                            else Text("Test Server")
                        }
                    }
                    if (!testStatus.isNullOrBlank()) {
                        Text(
                            text = testStatus,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (testIsError) StatusErrorRed else StudioSuccess
                        )
                    }
                }
            }
        }

        // Device Telemetry Card
        item {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, StudioOutline)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Storage, contentDescription = null, tint = StudioLime)
                        Spacer(Modifier.width(8.dp))
                        Text("On-Device Engine Status", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = StudioInk)
                    }
                    StatusLine("Available Phone Storage", MediaEngine.getAvailableStorageGb(), true)
                    StatusLine("Video Subtitle OCR (ZH + EN)", "Ready (ML Kit Offline)", true)
                    StatusLine("Free Burmese AI Voice", "Ready (Nilar · Thiha · MP3)", true)
                    StatusLine("MediaExtractor / MediaMuxer", "Ready (Lossless Split)", true)
                    StatusLine(
                        "Local my-MM TTS (Optional)",
                        if (hasBurmeseTts) "Installed ✓" else "Optional offline backup",
                        true
                    )
                    StatusLine("Room SQLite Local Database", "Ready (Offline Projects)", true)
                    StatusLine("SRT / Cover PNG Renderer", "Ready (MediaStore Export)", true)
                    if (!hasBurmeseTts) {
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                                }
                            },
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, StudioOutline)
                        ) {
                            Icon(Icons.Filled.RecordVoiceOver, contentDescription = null, tint = StudioInkMuted, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Optional: Open Android TTS Settings", color = StudioInkMuted)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusLine(label: String, value: String, ok: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall, color = StudioInkMuted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = if (ok) Icons.Filled.CheckCircle else Icons.Filled.ErrorOutline,
                contentDescription = null,
                tint = if (ok) StudioSuccess else StatusErrorRed,
                modifier = Modifier.size(14.dp)
            )
            Spacer(Modifier.width(4.dp))
            Text(value, style = MaterialTheme.typography.labelSmall, color = if (ok) StudioInk else StatusErrorRed)
        }
    }
}
