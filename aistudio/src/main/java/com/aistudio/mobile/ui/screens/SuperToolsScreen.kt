package com.aistudio.mobile.ui.screens

import android.app.Activity
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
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
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.mobile.service.HeliumBackgroundService
import com.aistudio.mobile.ui.viewmodel.MainViewModel
import com.aistudio.mobile.voice.VoiceAssistantHelper

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SuperToolsScreen(
    viewModel: MainViewModel,
    onRunPromptInChat: (String) -> Unit
) {
    val context = LocalContext.current
    val toolsState by viewModel.superToolsState.collectAsState()
    val templates by viewModel.promptTemplates.collectAsState()

    var tabIndex by remember { mutableIntStateOf(0) }
    var projectName by remember { mutableStateOf("MySmartApp") }
    var projectIdea by remember { mutableStateOf("") }
    var errorLog by remember { mutableStateOf("") }
    var backgroundGoal by remember { mutableStateOf("") }
    var newTplTitle by remember { mutableStateOf("") }
    var newTplContent by remember { mutableStateOf("") }
    var lastSpoken by remember { mutableStateOf("") }

    val voiceHelper = remember(context) { VoiceAssistantHelper(context) }
    DisposableEffect(Unit) {
        onDispose { voiceHelper.release() }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            val spoken = res.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull().orEmpty()
            if (spoken.isNotBlank()) {
                lastSpoken = spoken
                onRunPromptInChat(spoken)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("مركز الأدوات الذكية", fontWeight = FontWeight.Bold) })

        TabRow(selectedTabIndex = tabIndex) {
            Tab(selected = tabIndex == 0, onClick = { tabIndex = 0 }, text = { Text("منشئ المشاريع") })
            Tab(selected = tabIndex == 1, onClick = { tabIndex = 1 }, text = { Text("مكتبة القوالب") })
            Tab(selected = tabIndex == 2, onClick = { tabIndex = 2 }, text = { Text("الطبيب والصوت") })
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (tabIndex) {
                0 -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Text(
                                "منشئ مشاريع أندرويد (Helium → YemenBuild)",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            OutlinedTextField(
                                value = projectName,
                                onValueChange = { projectName = it },
                                label = { Text("اسم المشروع") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = projectIdea,
                                onValueChange = { projectIdea = it },
                                label = { Text("وصف فكرة التطبيق والميزات المطلوبة") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 4
                            )
                            Button(
                                onClick = { viewModel.generateProjectZip(projectName, projectIdea) },
                                enabled = !toolsState.isBuildingProject,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("توليد المشروع وحزمه ZIP")
                            }
                            if (toolsState.isBuildingProject) {
                                CircularProgressIndicator(modifier = Modifier.align(Alignment.CenterHorizontally))
                            }
                            toolsState.lastProjectStatus?.let { msg ->
                                Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                            }
                            toolsState.lastProjectZip?.let { zipFile ->
                                OutlinedButton(
                                    onClick = {
                                        val share = viewModel.createShareZipIntent(zipFile)
                                        context.startActivity(android.content.Intent.createChooser(share, "إرسال إلى YemenBuild"))
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("مشاركة / إرسال ${zipFile.name} إلى YemenBuild")
                                }
                            }
                        }
                    }
                }
                1 -> {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("إضافة قالب جديد (يُحفظ في Room v2)", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = newTplTitle,
                                onValueChange = { newTplTitle = it },
                                label = { Text("عنوان القالب") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = newTplContent,
                                onValueChange = { newTplContent = it },
                                label = { Text("نص الأمر (Prompt)") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2
                            )
                            Button(
                                onClick = {
                                    if (newTplTitle.isNotBlank() && newTplContent.isNotBlank()) {
                                        viewModel.addPromptTemplate(newTplTitle, newTplContent)
                                        newTplTitle = ""
                                        newTplContent = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("حفظ القالب")
                            }
                        }
                    }

                    templates.forEach { tpl ->
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(tpl.title, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleSmall)
                                Text(tpl.content, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Button(
                                    onClick = { onRunPromptInChat(tpl.content) },
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("تشغيل فوري")
                                }
                            }
                        }
                    }
                }
                2 -> {
                    // Build Doctor
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("طبيب البناء التلقائي (Build Doctor)", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = errorLog,
                                onValueChange = { errorLog = it },
                                label = { Text("الصق سجل خطأ Gradle أو GitHub Actions") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 4
                            )
                            Button(
                                onClick = {
                                    if (errorLog.isNotBlank()) {
                                        onRunPromptInChat("حلل خطأ البناء التالي من Gradle/GitHub Actions واشرح السبب بالعربي مع كود التصحيح الجاهز:\n\n$errorLog")
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("تشخيص الخطأ بـ Helium")
                            }
                        }
                    }

                    // Background Foreground Agent
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("تنفيذ مهمة في الخلفية (Foreground Agent)", fontWeight = FontWeight.Bold)
                            OutlinedTextField(
                                value = backgroundGoal,
                                onValueChange = { backgroundGoal = it },
                                label = { Text("اكتب المهمة الكبيرة لتنفيذها في الخلفية") },
                                modifier = Modifier.fillMaxWidth(),
                                minLines = 2
                            )
                            Button(
                                onClick = {
                                    if (backgroundGoal.isNotBlank()) {
                                        HeliumBackgroundService.start(context, backgroundGoal.trim())
                                        Toast.makeText(context, "بدأت مهمة Helium في الخلفية — سيصلك إشعار عند الانتهاء", Toast.LENGTH_LONG).show()
                                        backgroundGoal = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("إرسال للخلفية مع إشعار")
                            }
                        }
                    }

                    // Live Arabic Voice Assistant
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("المساعد الصوتي الفوري (عربي)", fontWeight = FontWeight.Bold)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        runCatching {
                                            speechLauncher.launch(VoiceAssistantHelper.createArabicSpeechIntent())
                                        }.onFailure {
                                            Toast.makeText(context, "التعرف على الصوت غير متاح على هذا الجهاز", Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("🎙️ تحدث الآن")
                                }
                                OutlinedButton(
                                    onClick = {
                                        val lastReply = viewModel.messages.value.lastOrNull()?.text.orEmpty()
                                        voiceHelper.speak(lastReply.ifBlank { "لا يوجد رد لقراءته بعد." })
                                    },
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Text("🔊 اقرأ آخر رد")
                                }
                            }
                            if (lastSpoken.isNotBlank()) {
                                Text("آخر أمر صوتي: $lastSpoken", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
