package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.ui.GigaChatConfigUiState
import com.example.ui.theme.ThemeStyle

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AppSettingsSheet(
    gigaChatConfigState: GigaChatConfigUiState,
    themeStyle: ThemeStyle,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onSaveGigaChatKey: (String) -> Unit,
    onClearGigaChatKey: () -> Unit,
    onSignOut: () -> Unit,
    onCheckUpdates: () -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var isEditingGigaChat by remember { mutableStateOf(false) }
    var gigaChatKeyDraft by remember { mutableStateOf("") }
    var showGigaChatKey by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            TextButton(
                onClick = onBack,
                modifier = Modifier.testTag("app_settings_back_button"),
            ) {
                Text("Назад")
            }
            Text(
                text = "Настройки приложения",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(16.dp))

            // GigaChat Free AI Key Card (stored encrypted in Android Keystore)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(
                    width = 1.dp,
                    color = if (gigaChatConfigState.isConfigured) {
                        MaterialTheme.colorScheme.secondary.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (gigaChatConfigState.isVerifying) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = if (gigaChatConfigState.isConfigured) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.primary
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Помощник ИИ · GigaChat",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = when {
                                    gigaChatConfigState.isVerifying -> "Проверяем ключ в GigaChat…"
                                    gigaChatConfigState.isConfigured -> "Ключ сохранён в Keystore — ИИ готов"
                                    else -> "Бесплатный ключ (Сбер ID) в developers.sber.ru"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!isEditingGigaChat) {
                            TextButton(
                                onClick = { isEditingGigaChat = true },
                                enabled = !gigaChatConfigState.isVerifying,
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("edit_gigachat_key_button"),
                            ) {
                                Text(if (gigaChatConfigState.isConfigured) "Изменить" else "Настроить")
                            }
                        }
                    }

                    if (!gigaChatConfigState.statusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = gigaChatConfigState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (gigaChatConfigState.isError) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.secondary
                            },
                        )
                    }

                    if (isEditingGigaChat) {
                        Spacer(modifier = Modifier.height(10.dp))
                        Text(
                            text = "Вставьте Authorization Key (Base64) для личного доступа GIGACHAT_API_PERS. Ключ хранится только на этом телефоне.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        OutlinedTextField(
                            value = gigaChatKeyDraft,
                            onValueChange = { gigaChatKeyDraft = it },
                            label = { Text("Authorization Key (Base64)") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            leadingIcon = {
                                Icon(
                                    imageVector = Icons.Rounded.Key,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            trailingIcon = {
                                IconButton(
                                    onClick = { showGigaChatKey = !showGigaChatKey },
                                    modifier = Modifier.testTag("toggle_gigachat_key_visibility"),
                                ) {
                                    Icon(
                                        imageVector = if (showGigaChatKey) {
                                            Icons.Rounded.VisibilityOff
                                        } else {
                                            Icons.Rounded.Visibility
                                        },
                                        contentDescription = if (showGigaChatKey) "Скрыть ключ" else "Показать ключ",
                                    )
                                }
                            },
                            visualTransformation = if (showGigaChatKey) {
                                VisualTransformation.None
                            } else {
                                PasswordVisualTransformation()
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gigachat_key_input"),
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (gigaChatConfigState.isConfigured) {
                                TextButton(
                                    onClick = {
                                        onClearGigaChatKey()
                                        gigaChatKeyDraft = ""
                                        isEditingGigaChat = false
                                    },
                                    enabled = !gigaChatConfigState.isVerifying,
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("clear_gigachat_key_button"),
                                ) {
                                    Text(
                                        text = "Удалить",
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                }
                            } else {
                                Spacer(modifier = Modifier.width(1.dp))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = {
                                        gigaChatKeyDraft = ""
                                        isEditingGigaChat = false
                                    },
                                    enabled = !gigaChatConfigState.isVerifying,
                                    modifier = Modifier.height(48.dp),
                                ) {
                                    Text("Отмена")
                                }
                                Spacer(modifier = Modifier.width(4.dp))
                                FilledTonalButton(
                                    onClick = {
                                        onSaveGigaChatKey(gigaChatKeyDraft)
                                        gigaChatKeyDraft = ""
                                        isEditingGigaChat = false
                                    },
                                    enabled = gigaChatKeyDraft.isNotBlank() && !gigaChatConfigState.isVerifying,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .height(48.dp)
                                        .testTag("save_gigachat_key_button"),
                                ) {
                                    if (gigaChatConfigState.isVerifying) {
                                        CircularProgressIndicator(
                                            strokeWidth = 2.dp,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                    }
                                    Text("Проверить")
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Theme Picker (Classic / Monet / dark-only Monet AMOLED)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Palette,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Оформление",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Monet берёт цвета обоев и следует системной теме. Monet AMOLED всегда тёмная: чёрный фон независимо от настроек Android.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ThemeStyle.entries.forEach { style ->
                            FilterChip(
                                selected = style == themeStyle,
                                onClick = { onThemeStyleChange(style) },
                                label = { Text(style.label) },
                                modifier = Modifier.testTag("theme_option_${style.name.lowercase()}"),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            TextButton(
                onClick = onCheckUpdates,
                modifier = Modifier.fillMaxWidth().testTag("check_updates_button"),
            ) {
                Text("Проверить обновления")
            }

            Spacer(modifier = Modifier.height(16.dp))
            OutlinedButton(
                onClick = {
                    onDismiss()
                    onSignOut()
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("sign_out_button"),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Logout,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Выйти из Яндекс ID")
            }
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = "версия ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth(),
                textAlign = TextAlign.Center,
            )
        }
    }
}
