package com.aistudio.mobile.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.aistudio.mobile.auth.GoogleAuthManager
import android.content.Intent
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.rememberCoroutineScope
import com.aistudio.mobile.ui.viewmodel.MainViewModel
import com.suite.shareddb.DatabaseSyncProvider
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val context = LocalContext.current
    val apiKey by viewModel.apiKey.collectAsState()
    val webClientId by viewModel.webClientId.collectAsState()
    val darkTheme by viewModel.darkTheme.collectAsState()
    val userProfile by viewModel.userProfile.collectAsState()
    val syncConfig by viewModel.syncConfig.collectAsState()
    val scope = rememberCoroutineScope()

    var selectedProvider by remember(syncConfig) { mutableStateOf(syncConfig.provider) }
    var fbProjectId by remember(syncConfig) { mutableStateOf(syncConfig.firebaseProjectId) }
    var fbApiKey by remember(syncConfig) { mutableStateOf(syncConfig.firebaseApiKey) }
    var sbUrl by remember(syncConfig) { mutableStateOf(syncConfig.supabaseUrl) }
    var sbAnonKey by remember(syncConfig) { mutableStateOf(syncConfig.supabaseAnonKey) }
    var appsScriptUrl by remember(syncConfig) { mutableStateOf(syncConfig.appsScriptUrl) }

    var keyInput by remember(apiKey) { mutableStateOf(apiKey) }
    var clientIdInput by remember(webClientId) { mutableStateOf(webClientId) }
    val appSha1 = remember(context) { GoogleAuthManager.getAppSha1Fingerprint(context) }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(title = { Text("الإعدادات والحساب", fontWeight = FontWeight.Bold) })

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Google Sign-In Section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("تسجيل الدخول عبر قوقل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (userProfile.isSignedIn) {
                        Text("مسجل الدخول: ${userProfile.displayName}")
                        Text(userProfile.email, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { viewModel.signOutGoogle(context) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("تسجيل الخروج")
                        }
                    } else {
                        OutlinedTextField(
                            value = clientIdInput,
                            onValueChange = { clientIdInput = it },
                            label = { Text("Web Client ID (OAuth 2.0)") },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = { viewModel.updateWebClientId(clientIdInput) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("حفظ المعرف")
                            }
                            Button(
                                onClick = {
                                    viewModel.updateWebClientId(clientIdInput)
                                    viewModel.signInWithGoogle(context)
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("دخول بقوقل")
                            }
                        }
                    }
                    Text(
                        text = "بصمة SHA-1 التلقائية (ثابتة لكل البناءات):",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = appSha1,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    OutlinedButton(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("SHA-1", appSha1))
                            Toast.makeText(context, "تم نسخ بصمة SHA-1", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("نسخ بصمة SHA-1")
                    }
                    OutlinedButton(
                        onClick = {
                            GoogleAuthManager.openInCustomTab(context, GoogleAuthManager.AI_STUDIO_URL)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("فتح جلسة Google AI Studio في المتصفح")
                    }
                }
            }

            // Gemini API Key Section
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("مفتاح Gemini API", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        label = { Text("API Key (يُحفظ مشفراً على جهازك)") },
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { viewModel.updateApiKey(keyInput) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("حفظ المفتاح")
                        }
                        OutlinedButton(
                            onClick = { GoogleAuthManager.openInCustomTab(context, GoogleAuthManager.API_KEY_URL) },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("جلب مفتاح")
                        }
                    }
                    OutlinedButton(
                        onClick = { viewModel.refreshModels() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("تحديث قائمة النماذج من API")
                    }
                }
            }


            // Database & Cloud Sync Section (All Options)
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        "قواعد البيانات والمزامنة السحابية",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        "اختر مزوّد قاعدة البيانات النشط (Room v2 المحلي يعمل دائماً مع الوحدة المشتركة :shared-db):",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        DatabaseSyncProvider.entries.forEach { provider ->
                            FilterChip(
                                selected = selectedProvider == provider,
                                onClick = { selectedProvider = provider },
                                label = { Text(provider.labelAr) }
                            )
                        }
                    }

                    when (selectedProvider) {
                        DatabaseSyncProvider.FIREBASE_FIRESTORE -> {
                            OutlinedTextField(
                                value = fbProjectId,
                                onValueChange = { fbProjectId = it },
                                label = { Text("Firebase Project ID") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = fbApiKey,
                                onValueChange = { fbApiKey = it },
                                label = { Text("Firebase Web API Key (اختياري)") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        DatabaseSyncProvider.SUPABASE -> {
                            OutlinedTextField(
                                value = sbUrl,
                                onValueChange = { sbUrl = it },
                                label = { Text("Supabase Project URL") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                            OutlinedTextField(
                                value = sbAnonKey,
                                onValueChange = { sbAnonKey = it },
                                label = { Text("Supabase Anon Key") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        DatabaseSyncProvider.APPS_SCRIPT -> {
                            OutlinedTextField(
                                value = appsScriptUrl,
                                onValueChange = { appsScriptUrl = it },
                                label = { Text("Google Apps Script Web App URL") },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true
                            )
                        }
                        DatabaseSyncProvider.LOCAL_ROOM -> Unit
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                viewModel.updateSyncConfig(
                                    syncConfig.copy(
                                        provider = selectedProvider,
                                        firebaseProjectId = fbProjectId,
                                        firebaseApiKey = fbApiKey,
                                        supabaseUrl = sbUrl,
                                        supabaseAnonKey = sbAnonKey,
                                        appsScriptUrl = appsScriptUrl
                                    )
                                )
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("حفظ الإعدادات")
                        }
                        Button(
                            onClick = {
                                viewModel.updateSyncConfig(
                                    syncConfig.copy(
                                        provider = selectedProvider,
                                        firebaseProjectId = fbProjectId,
                                        firebaseApiKey = fbApiKey,
                                        supabaseUrl = sbUrl,
                                        supabaseAnonKey = sbAnonKey,
                                        appsScriptUrl = appsScriptUrl
                                    )
                                )
                                viewModel.runCloudSync()
                            },
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("مزامنة الآن")
                        }
                    }

                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val backup = viewModel.exportFullDatabaseBackup()
                                val share = Intent(Intent.ACTION_SEND).apply {
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, backup)
                                }
                                context.startActivity(Intent.createChooser(share, "تصدير نسخة احتياطية JSON"))
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("تصدير نسخة احتياطية كاملة (Room JSON)")
                    }
                }
            }

            // Appearance & Maintenance
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("الوضع الداكن")
                        Switch(checked = darkTheme, onCheckedChange = { viewModel.toggleDarkTheme(it) })
                    }
                    OutlinedButton(
                        onClick = { viewModel.clearAllHistory() },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("مسح جميع المحادثات المحفوظة")
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}
