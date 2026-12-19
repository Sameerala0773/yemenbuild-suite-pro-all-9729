package com.aistudio.mobile.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aistudio.mobile.data.models.AiModel
import com.aistudio.mobile.data.models.ModelCategory
import com.aistudio.mobile.data.models.RunSettings
import com.aistudio.mobile.data.models.SafetyCategory
import com.aistudio.mobile.data.models.SafetyThreshold
import com.aistudio.mobile.data.models.ThinkingLevel

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun RunSettingsSheet(
    models: List<AiModel>,
    initialSettings: RunSettings,
    onSave: (RunSettings) -> Unit,
    onDismiss: () -> Unit
) {
    var settings by remember { mutableStateOf(initialSettings) }
    var modelMenuExpanded by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = "إعدادات التشغيل (Run Settings)",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )

            // Model dropdown
            val chatModels = models.filter { it.category == ModelCategory.CHAT }.ifEmpty { models }
            ExposedDropdownMenuBox(
                expanded = modelMenuExpanded,
                onExpandedChange = { modelMenuExpanded = !modelMenuExpanded }
            ) {
                OutlinedTextField(
                    value = settings.modelId,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("النموذج") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(modelMenuExpanded) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .menuAnchor()
                )
                ExposedDropdownMenu(
                    expanded = modelMenuExpanded,
                    onDismissRequest = { modelMenuExpanded = false }
                ) {
                    chatModels.forEach { model ->
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(model.displayName, fontWeight = FontWeight.SemiBold)
                                    Text(model.id, style = MaterialTheme.typography.labelSmall)
                                }
                            },
                            onClick = {
                                settings = settings.copy(modelId = model.id)
                                modelMenuExpanded = false
                            }
                        )
                    }
                }
            }

            OutlinedTextField(
                value = settings.systemInstruction,
                onValueChange = { settings = settings.copy(systemInstruction = it) },
                label = { Text("تعليمات النظام (System Instructions)") },
                modifier = Modifier.fillMaxWidth(),
                minLines = 2,
                maxLines = 4
            )

            Text("مستوى التفكير (Thinking Level)", style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ThinkingLevel.entries.forEach { level ->
                    FilterChip(
                        selected = settings.thinkingLevel == level,
                        onClick = { settings = settings.copy(thinkingLevel = level) },
                        label = { Text(level.labelAr) }
                    )
                }
            }

            Text("درجة الإبداع (Temperature): ${"%.2f".format(settings.temperature)}")
            Slider(
                value = settings.temperature,
                onValueChange = { settings = settings.copy(temperature = it) },
                valueRange = 0f..2f
            )

            Text("Top-P: ${"%.2f".format(settings.topP)}")
            Slider(
                value = settings.topP,
                onValueChange = { settings = settings.copy(topP = it) },
                valueRange = 0.05f..1f
            )

            Text("Top-K: ${settings.topK}")
            Slider(
                value = settings.topK.toFloat(),
                onValueChange = { settings = settings.copy(topK = it.toInt()) },
                valueRange = 1f..100f
            )

            Text("الحد الأقصى للتوكنز (Max Output Tokens): ${settings.maxOutputTokens}")
            Slider(
                value = settings.maxOutputTokens.toFloat(),
                onValueChange = { settings = settings.copy(maxOutputTokens = (it.toInt() / 256) * 256) },
                valueRange = 256f..65536f
            )

            ToggleRow("البحث في جوجل (Grounding)", settings.enableGoogleSearch) {
                settings = settings.copy(enableGoogleSearch = it)
            }
            ToggleRow("تنفيذ الأكواد (Code Execution)", settings.enableCodeExecution) {
                settings = settings.copy(enableCodeExecution = it)
            }
            ToggleRow("مخرجات منظمة (JSON Schema)", settings.enableStructuredJson) {
                settings = settings.copy(enableStructuredJson = it)
            }

            if (settings.enableStructuredJson) {
                OutlinedTextField(
                    value = settings.jsonSchema,
                    onValueChange = { settings = settings.copy(jsonSchema = it) },
                    label = { Text("JSON Schema (اختياري)") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3
                )
            }

            Text("إعدادات الأمان (Safety Settings)", style = MaterialTheme.typography.titleMedium)
            SafetyCategory.entries.forEach { category ->
                val current = settings.safetySettings[category] ?: SafetyThreshold.BLOCK_MEDIUM_AND_ABOVE
                Column {
                    Text(category.labelAr, style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SafetyThreshold.entries.forEach { threshold ->
                            FilterChip(
                                selected = current == threshold,
                                onClick = {
                                    val updatedMap = settings.safetySettings.toMutableMap()
                                    updatedMap[category] = threshold
                                    settings = settings.copy(safetySettings = updatedMap)
                                },
                                label = { Text(threshold.labelAr) }
                            )
                        }
                    }
                }
            }

            Button(
                onClick = {
                    onSave(settings)
                    onDismiss()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("حفظ وتطبيق")
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ToggleRow(label: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
