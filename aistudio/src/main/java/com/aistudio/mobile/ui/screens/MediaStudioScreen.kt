package com.aistudio.mobile.ui.screens

import android.graphics.BitmapFactory
import android.provider.OpenableColumns
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.mobile.data.models.AttachmentItem
import com.aistudio.mobile.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MediaStudioScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val state by viewModel.mediaState.collectAsState()
    var tabIndex by remember { mutableIntStateOf(0) }
    var imagePrompt by remember { mutableStateOf("") }
    var ttsText by remember { mutableStateOf("") }
    var voiceName by remember { mutableStateOf("Kore") }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            var name = "audio.mp3"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) name = cursor.getString(idx) ?: name
                }
            }
            val mime = context.contentResolver.getType(uri) ?: "audio/mpeg"
            viewModel.transcribeAudio(AttachmentItem(uriString = uri.toString(), displayName = name, mimeType = mime))
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("استوديو الوسائط", fontWeight = FontWeight.Bold) })

        TabRow(selectedTabIndex = tabIndex) {
            Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("صور") })
            Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("تحويل لصوت") })
            Tab(selected = tabIndex == 2, onClick = { tabIndex = 2 }, text = { Text("تفريغ صوت") })
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tabIndex) {
                0 -> {
                    Text("توليد الصور عبر Nano Banana 3", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = imagePrompt,
                        onValueChange = { imagePrompt = it },
                        label = { Text("وصف الصورة") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 3
                    )
                    Button(
                        onClick = { viewModel.generateImage(imagePrompt) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("توليد الصورة")
                    }
                    state.generatedImageBase64?.let { b64 ->
                        val bitmap = remember(b64) {
                            runCatching {
                                val bytes = Base64.decode(b64, Base64.DEFAULT)
                                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                            }.getOrNull()
                        }
                        bitmap?.let {
                            Image(
                                bitmap = it.asImageBitmap(),
                                contentDescription = "الصورة المولدة",
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(12.dp))
                            )
                        }
                    }
                    if (state.generatedImageText.isNotBlank()) {
                        Text(state.generatedImageText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                1 -> {
                    Text("تحويل النص إلى كلام (Gemini 3.8 Flash TTS)", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = voiceName,
                        onValueChange = { voiceName = it },
                        label = { Text("اسم الصوت (مثال: Kore, Puck, Charon)") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = ttsText,
                        onValueChange = { ttsText = it },
                        label = { Text("النص المراد نطقه") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 4
                    )
                    Button(
                        onClick = { viewModel.generateSpeech(ttsText, voiceName) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("توليد الصوت")
                    }
                    if (state.ttsAudioBase64 != null) {
                        Text(
                            "تم إنشاء بيانات الصوت (${state.ttsAudioBase64!!.length} حرف Base64).",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                2 -> {
                    Text("تفريغ الملفات الصوتية (Gemini Transcribe 1)", style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        onClick = { audioPicker.launch(arrayOf("audio/*")) },
                        enabled = !state.isLoading,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("اختر ملفاً صوتياً للتفريغ")
                    }
                    if (state.transcriptText.isNotBlank()) {
                        Text(state.transcriptText, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            if (state.isLoading) {
                Spacer(Modifier.height(8.dp))
                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
            }
            state.statusMessage?.let { msg ->
                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
