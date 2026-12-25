package com.example.ui.components

import com.example.BuildConfig

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import android.content.Intent
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.DateUtils
import com.example.data.CoupleDataInventory
import com.example.data.IdeaCategory
import com.example.data.MoodType
import com.example.data.NoteCategory
import com.example.data.NotePaperTint
import com.example.data.Partner
import com.example.data.PartnerAvatars
import com.example.data.SyncStatus
import com.example.ui.AiTextUiState
import com.example.ui.GigaChatConfigUiState
import com.example.ui.PairMigrationUiState
import com.example.ui.theme.ThemeStyle

private val COUPLE_CODE_PATTERN = Regex("^[A-Z0-9]{6,16}$")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProfileSwitcherSheet(
    coupleId: String,
    localDataInventory: CoupleDataInventory?,
    pairMigrationState: PairMigrationUiState?,
    memberCount: Int,
    activePartner: Partner,
    lyovaAvatarKey: String,
    ulyashaAvatarKey: String,
    startDateEpochDay: Long?,
    syncStatus: SyncStatus,
    gigaChatConfigState: GigaChatConfigUiState,
    themeStyle: ThemeStyle,
    onThemeStyleChange: (ThemeStyle) -> Unit,
    onSyncNow: () -> Unit,
    onExportBackup: (Uri) -> Unit,
    onImportBackup: (Uri) -> Unit,
    onUpdateFolderPath: (String) -> Unit,
    onSaveGigaChatKey: (String) -> Unit,
    onClearGigaChatKey: () -> Unit,
    onSelectPartner: (Partner) -> Unit,
    onAvatarChange: (Partner, String) -> Unit,
    onPickStartDate: () -> Unit,
    onCodeCopied: () -> Unit,
    onCreatePair: (Partner, String) -> Unit,
    onJoinPair: (String, Partner, String) -> Unit,
    onInspectLocalData: (String) -> Unit,
    onStartSpaceMigration: (String, String) -> Unit,
    onSignOut: () -> Unit,
    onCheckUpdates: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboardManager = LocalClipboardManager.current
    val context = LocalContext.current
    var folderDraft by remember(syncStatus.sharedFolderPath) { mutableStateOf(syncStatus.sharedFolderPath) }
    var isEditingFolder by remember { mutableStateOf(false) }
    var isEditingGigaChat by remember { mutableStateOf(false) }
    var gigaChatKeyDraft by remember { mutableStateOf("") }
    var showGigaChatKey by remember { mutableStateOf(false) }
    var restoreBackupUri by remember { mutableStateOf<Uri?>(null) }
    var showPairManagement by remember { mutableStateOf(false) }
    var inviteCodeDraft by remember { mutableStateOf("") }
    var migrationTargetDraft by remember { mutableStateOf("") }

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
        onResult = { uri -> if (uri != null) onExportBackup(uri) },
    )
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> if (uri != null) restoreBackupUri = uri },
    )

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
            Text(
                text = stringResource(R.string.profile_sheet_title),
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.profile_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Partner.entries.forEach { partner ->
                    val selected = partner == activePartner
                    val accent = if (partner == Partner.LYOVA) {
                        MaterialTheme.colorScheme.secondary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                    Surface(
                        onClick = { onSelectPartner(partner) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("select_partner_${partner.name.lowercase()}"),
                        shape = RoundedCornerShape(24.dp),
                        color = if (selected) {
                            accent.copy(alpha = 0.14f)
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) accent else MaterialTheme.colorScheme.outline,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp, horizontal = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PartnerAvatar(
                                partner = partner,
                                size = 60.dp,
                                ringColor = if (selected) accent else null,
                                ringWidth = 2.5.dp,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = partner.displayName,
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (selected) {
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "Вы",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = accent,
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(18.dp))
            Text(
                text = "Аватарки вашей пары",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Выберите отдельный образ для каждого профиля. Выбор появится и на втором телефоне после синхронизации.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(12.dp))
            Partner.entries.forEach { partner ->
                val selectedKey = if (partner == Partner.LYOVA) lyovaAvatarKey else ulyashaAvatarKey
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PartnerAvatar(partner = partner, size = 42.dp, avatarKey = selectedKey)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = partner.displayName,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PartnerAvatars.options.forEach { option ->
                        FilterChip(
                            selected = selectedKey == option.key,
                            onClick = { onAvatarChange(partner, option.key) },
                            label = { Text("${option.emoji} ${option.label}") },
                            modifier = Modifier.testTag("avatar_${partner.name.lowercase()}_${option.key}"),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
            }

            // Yandex Disk Sync & Invite Code Card
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (syncStatus.isSyncing) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                        } else {
                            Icon(
                                imageVector = if (syncStatus.lastError == null) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                                contentDescription = null,
                                tint = if (syncStatus.lastError == null) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = when {
                                    syncStatus.isSyncing -> "Синхронизация с Яндекс Диском…"
                                    syncStatus.lastError != null -> "Офлайн — изменения в очереди"
                                    memberCount >= 2 -> "Яндекс Диск синхронизирован (2 из 2)"
                                    else -> "Яндекс Диск подключён (1 из 2)"
                                },
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            val detailText = buildString {
                                if (syncStatus.lastSyncedAt > 0L) {
                                    append("Обновлено: ")
                                    append(DateUtils.formatRelativeTimestamp(syncStatus.lastSyncedAt))
                                } else {
                                    append("Ещё не синхронизировано")
                                }
                                if (syncStatus.pendingOpsCount > 0) {
                                    append(" · В очереди: ")
                                    append(syncStatus.pendingOpsCount)
                                }
                            }
                            Text(
                                text = detailText,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (!syncStatus.lastError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = syncStatus.lastError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    if (isEditingFolder) {
                        OutlinedTextField(
                            value = folderDraft,
                            onValueChange = { folderDraft = it },
                            label = { Text("Путь к общей папке") },
                            placeholder = { Text("disk:/...") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("profile_folder_path_input"),
                        )
                        Text(
                            text = "Путь к общей папке может отличаться на двух аккаунтах. Если указанный путь не подходит, приложение попробует найти папку по коду вашей пары.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(
                                onClick = {
                                    folderDraft = syncStatus.sharedFolderPath
                                    isEditingFolder = false
                                },
                                modifier = Modifier.height(48.dp),
                            ) {
                                Text("Отмена")
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            FilledTonalButton(
                                onClick = {
                                    onUpdateFolderPath(folderDraft)
                                    isEditingFolder = false
                                },
                                enabled = folderDraft.isNotBlank() && !syncStatus.isSyncing,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("save_folder_path_button"),
                            ) {
                                Text("Сохранить")
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.FolderOpen,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = syncStatus.sharedFolderPath,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(
                                onClick = { isEditingFolder = true },
                                modifier = Modifier
                                    .height(48.dp)
                                    .testTag("edit_folder_path_button"),
                            ) {
                                Text("Изменить")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    FilledTonalButton(
                        onClick = onSyncNow,
                        enabled = !syncStatus.isSyncing,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("sync_now_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sync,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(if (syncStatus.isSyncing) "Синхронизация…" else "Синхронизировать")
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Резервная копия",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "Экспорт включает данные пары, очередь синхронизации и доступные фотографии. Токены Яндекс ID и ключ ИИ не экспортируются. Файл не зашифрован.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { exportBackupLauncher.launch("OnlyForUs-backup.zip") },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(46.dp).testTag("export_backup_button"),
                    ) {
                        Text("Создать резервную копию")
                    }
                    OutlinedButton(
                        onClick = { importBackupLauncher.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) },
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.fillMaxWidth().height(46.dp).testTag("import_backup_button"),
                    ) {
                        Text("Восстановить из копии")
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = "Код приглашения",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(
                                text = coupleId,
                                style = MaterialTheme.typography.headlineSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Row {
                            IconButton(
                                onClick = {
                                    clipboardManager.setText(AnnotatedString(coupleId))
                                    onCodeCopied()
                                },
                                modifier = Modifier.testTag("copy_invite_code_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.ContentCopy,
                                    contentDescription = "Скопировать код",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            IconButton(
                                onClick = {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(
                                            Intent.EXTRA_TEXT,
                                            "Присоединяйся к нашему приложению «Лёва и Ульяша»! Наш код приглашения: $coupleId. Общая папка: ${syncStatus.sharedFolderPath}",
                                        )
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "Поделиться кодом"))
                                },
                                modifier = Modifier.testTag("share_invite_code_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Share,
                                    contentDescription = "Поделиться кодом",
                                    tint = MaterialTheme.colorScheme.secondary,
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedButton(
                onClick = {
                    showPairManagement = true
                    onInspectLocalData(coupleId)
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier.fillMaxWidth().testTag("manage_pair_button"),
            ) {
                Text("Управление парой: создать или присоединиться")
            }

            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                onClick = {
                    onDismiss()
                    onPickStartDate()
                },
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("profile_edit_start_date"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.CalendarMonth,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.profile_anniversary_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = startDateEpochDay?.let { DateUtils.formatEpochDay(it) }
                                ?: stringResource(R.string.profile_anniversary_unset),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = if (startDateEpochDay == null) "Выбрать" else "Изменить",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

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

            if (showPairManagement) {
                val isPairMigrationRunning = pairMigrationState?.isRunning == true
                val migrationTargetCode = migrationTargetDraft.trim()
                val canStartMigration = !isPairMigrationRunning &&
                    migrationTargetCode.matches(COUPLE_CODE_PATTERN) &&
                    !migrationTargetCode.equals(coupleId.trim(), ignoreCase = true)
                val joinCode = inviteCodeDraft.trim()
                val canJoinPair = !isPairMigrationRunning &&
                    joinCode.matches(COUPLE_CODE_PATTERN) &&
                    folderDraft.isNotBlank()
                val canCreatePair = !isPairMigrationRunning && folderDraft.isNotBlank()
                AlertDialog(
                    onDismissRequest = { showPairManagement = false },
                    title = { Text("Управление парой") },
                    text = {
                        Column(
                            modifier = Modifier.verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                "Текущий код пары: $coupleId. До завершения переноса профиль и активная папка остаются прежними.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            if (localDataInventory == null) {
                                Text(
                                    "Проверяем локальные записи и очередь синхронизации…",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            } else {
                                Text(
                                    "Локальные данные (включая удалённые записи): " +
                                        "${localDataInventory.totalRecords} записей",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "Заметки: ${localDataInventory.notes}; идеи: ${localDataInventory.ideas}; " +
                                        "даты: ${localDataInventory.specialDates}; воспоминания: ${localDataInventory.memories}; " +
                                        "желания: ${localDataInventory.wishlistItems}; игры: ${localDataInventory.games}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "Лёва обнял Ульяшу: ${localDataInventory.lyovaHugs}; " +
                                        "Ульяша обняла Лёву: ${localDataInventory.ulyashaHugs}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "Старые неразобранные объятия: ${localDataInventory.legacyHugCount}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                Text(
                                    "Операций в очереди синхронизации: ${localDataInventory.pendingOperations}; " +
                                        "с фото: ${localDataInventory.pendingPhotoOperations}",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                if (localDataInventory.unavailableBackupPhotos > 0) {
                                    Text(
                                        "Не готовы к резервному копированию фото: ${localDataInventory.unavailableBackupPhotos}. " +
                                            "Сначала восстановите эти файлы или завершите их синхронизацию.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                } else {
                                    Text(
                                        "Проверка локальных файлов фото для резервной копии пройдена. Это ещё не проверка облачной копии.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Перенос в пространство Лёвы",
                                style = MaterialTheme.typography.titleSmall,
                            )
                            Text(
                                "Данные текущего пространства ($coupleId) можно перенести в пространство, " +
                                    "код которого вы укажете. Старое пространство остаётся на месте; профиль и папка " +
                                    "переключатся только после успешного переноса и отдельного подключения.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = migrationTargetDraft,
                                onValueChange = {
                                    migrationTargetDraft = it.uppercase()
                                        .filter { char -> char in 'A'..'Z' || char in '0'..'9' }
                                        .take(16)
                                },
                                label = { Text("Код пространства, куда переносим") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("migration_target_code_input"),
                            )
                            Button(
                                onClick = { onStartSpaceMigration(coupleId, migrationTargetCode) },
                                enabled = canStartMigration,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("start_space_migration_button"),
                            ) {
                                Text(
                                    text = "Перенести данные",
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            pairMigrationState?.let { state ->
                                Text(
                                    if (state.isRunning) {
                                        "Перенос выполняется…"
                                    } else if (state.stage != null) {
                                        "Этап: ${state.stage}. ${state.message}"
                                    } else {
                                        state.message
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                state.journal?.let { journal ->
                                    Text(
                                        "Заметки: ${journal.notesMerged}, идеи: ${journal.ideasMerged}, даты: ${journal.datesMerged}, " +
                                            "воспоминания: ${journal.memoriesMerged}, желания: ${journal.wishlistMerged}, игры: ${journal.gamesMerged}; " +
                                            "очередь: ${journal.outboxRewired}; фото в ожидании: ${journal.mediaPending}",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                            Text(
                                "Присоединиться к другой паре или создать новую пару можно только после завершённого переноса. " +
                                    "Текущее пространство не удаляется и остаётся на месте.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            OutlinedTextField(
                                value = inviteCodeDraft,
                                onValueChange = {
                                    inviteCodeDraft = it.uppercase()
                                        .filter { char -> char in 'A'..'Z' || char in '0'..'9' }
                                        .take(16)
                                },
                                label = { Text("Код пары, к которой подключиться") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("pair_invite_code_input"),
                            )
                            OutlinedTextField(
                                value = folderDraft,
                                onValueChange = { folderDraft = it },
                                label = { Text("Путь общей папки Яндекс Диска") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("pair_folder_path_input"),
                            )
                            Button(
                                onClick = {
                                    showPairManagement = false
                                    onJoinPair(joinCode, activePartner, folderDraft)
                                },
                                enabled = canJoinPair,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("join_pair_button"),
                            ) {
                                Text(
                                    text = "Присоединиться",
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    showPairManagement = false
                                    onCreatePair(activePartner, folderDraft)
                                },
                                enabled = canCreatePair,
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .testTag("create_pair_button"),
                            ) {
                                Text(
                                    text = "Создать новую пару",
                                    textAlign = TextAlign.Center,
                                    softWrap = true,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    },
                    confirmButton = {},
                    dismissButton = {
                        TextButton(onClick = { showPairManagement = false }) { Text("Отмена") }
                    },
                )
            }

            restoreBackupUri?.let { uri ->
                AlertDialog(
                    onDismissRequest = { restoreBackupUri = null },
                    title = { Text("Восстановить резервную копию?") },
                    text = {
                        Text("Текущие локальные данные приложения будут заменены содержимым архива. Сначала убедитесь, что у вас есть свежая копия текущих данных.")
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                onImportBackup(uri)
                                restoreBackupUri = null
                            },
                        ) { Text("Восстановить") }
                    },
                    dismissButton = {
                        TextButton(onClick = { restoreBackupUri = null }) { Text("Отмена") }
                    },
                )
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

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun MoodPickerSheet(
    partner: Partner,
    currentMood: MoodType?,
    currentStatus: String,
    onSave: (MoodType, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var selectedMood by remember { mutableStateOf(currentMood ?: MoodType.HAPPY) }
    var statusText by remember { mutableStateOf(currentStatus) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PartnerAvatar(partner = partner, size = 44.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    text = stringResource(R.string.mood_sheet_title, partner.displayName),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(16.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MoodType.entries.forEach { mood ->
                    val selected = mood == selectedMood
                    FilterChip(
                        selected = selected,
                        onClick = { selectedMood = mood },
                        label = { Text(mood.labelFor(partner)) },
                        leadingIcon = {
                            Icon(
                                imageVector = moodIcon(mood),
                                contentDescription = null,
                                tint = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else moodTint(mood),
                                modifier = Modifier.size(18.dp),
                            )
                        },
                        modifier = Modifier.testTag("mood_option_${mood.name.lowercase()}"),
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = statusText,
                onValueChange = { statusText = it.take(80) },
                placeholder = { Text(stringResource(R.string.mood_status_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("mood_status_input"),
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    onSave(selectedMood, statusText)
                    onDismiss()
                },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_mood_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddNoteSheet(
    author: Partner,
    aiDraftState: AiTextUiState,
    onDraftWithAi: (category: NoteCategory, hint: String, onTextUpdated: (String) -> Unit) -> Unit,
    onStopAiDraft: () -> Unit,
    onSave: (String, String, NoteCategory, NotePaperTint) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(NoteCategory.COMPLIMENT) }
    var tint by remember { mutableStateOf(NotePaperTint.PEACH) }

    val quickPhrases = remember(author) {
        if (author == Partner.LYOVA) {
            listOf("Очень скучаю по тебе", "Спасибо, что ты рядом", "Ты невероятная")
        } else {
            listOf("Очень скучаю по тебе", "Спасибо, что ты рядом", "С тобой так тепло")
        }
    }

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
            Row(verticalAlignment = Alignment.CenterVertically) {
                PartnerAvatar(partner = author, size = 40.dp)
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = stringResource(R.string.notes_new_title),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    Text(
                        text = "От имени: ${author.displayName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(modifier = Modifier.height(16.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                NoteCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = cat == category,
                        onClick = { category = cat },
                        label = { Text(cat.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(60) },
                label = { Text(stringResource(R.string.notes_placeholder_title)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("note_title_input"),
            )
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                val isBusy = aiDraftState is AiTextUiState.Loading || aiDraftState is AiTextUiState.Streaming
                FilledTonalButton(
                    onClick = {
                        if (isBusy) {
                            onStopAiDraft()
                        } else {
                            onDraftWithAi(category, title.ifBlank { body }) { generated ->
                                body = generated
                            }
                        }
                    },
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("ai_write_note_button"),
                ) {
                    if (aiDraftState is AiTextUiState.Loading) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(R.string.ai_note_draft_loading))
                    } else if (aiDraftState is AiTextUiState.Streaming) {
                        Icon(
                            imageVector = Icons.Rounded.StopCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.ai_note_draft_stop))
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = stringResource(R.string.cd_ai_sparkle),
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.ai_note_draft_button))
                    }
                }
            }

            if (aiDraftState is AiTextUiState.Error) {
                Spacer(modifier = Modifier.height(8.dp))
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("ai_note_error_card"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = aiDraftState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = body,
                onValueChange = { body = it.take(600) },
                label = { Text(stringResource(R.string.notes_placeholder_body)) },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("note_body_input"),
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickPhrases.forEach { phrase ->
                    Surface(
                        onClick = {
                            body = if (body.isBlank()) phrase else "$body $phrase"
                        },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Box(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = phrase,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = "Оттенок бумаги",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                NotePaperTint.entries.forEach { paper ->
                    val selected = paper == tint
                    Box(
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(notePaperColor(paper))
                            .border(
                                width = if (selected) 2.5.dp else 1.dp,
                                color = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = CircleShape,
                            )
                            .clickable { tint = paper },
                        contentAlignment = Alignment.Center,
                    ) {
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = paper.label,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    if (body.isNotBlank()) {
                        onSave(title, body, category, tint)
                        onDismiss()
                    }
                },
                enabled = body.isNotBlank(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_note_button"),
            ) {
                Text(stringResource(R.string.notes_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddIdeaSheet(
    author: Partner,
    onSave: (String, String, IdeaCategory) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var details by remember { mutableStateOf("") }
    var category by remember { mutableStateOf(IdeaCategory.DATE) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.ideas_new_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Предлагает: ${author.displayName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IdeaCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = cat == category,
                        onClick = { category = cat },
                        label = { Text(cat.label) },
                    )
                }
            }
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(80) },
                label = { Text(stringResource(R.string.ideas_placeholder_title)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("idea_title_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = details,
                onValueChange = { details = it.take(200) },
                label = { Text(stringResource(R.string.ideas_placeholder_note)) },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("idea_details_input"),
            )
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onSave(title, details, category)
                        onDismiss()
                    }
                },
                enabled = title.isNotBlank(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_idea_button"),
            ) {
                Text(stringResource(R.string.ideas_save))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddSpecialDateSheet(
    onSave: (String, Long, Boolean, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var epochDay by remember { mutableLongStateOf(DateUtils.todayEpochDay()) }
    var repeatsYearly by remember { mutableStateOf(true) }
    var iconKey by remember { mutableStateOf("HEART") }
    var showDatePicker by remember { mutableStateOf(false) }

    val iconOptions = listOf("HEART" to "Сердце", "CAKE" to "Праздник", "FLIGHT" to "Поездка", "HOME" to "Дом", "STAR" to "Мечта")

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
        ) {
            Text(
                text = stringResource(R.string.dates_new_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Spacer(modifier = Modifier.height(16.dp))
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(60) },
                label = { Text(stringResource(R.string.dates_placeholder_title)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("special_date_title_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showDatePicker = true },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp)
                    .testTag("special_date_pick_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(DateUtils.formatEpochDay(epochDay))
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.dates_repeat_yearly),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Switch(
                    checked = repeatsYearly,
                    onCheckedChange = { repeatsYearly = it },
                )
            }
            Spacer(modifier = Modifier.height(12.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                iconOptions.forEach { (key, label) ->
                    val selected = iconKey == key
                    Surface(
                        onClick = { iconKey = key },
                        shape = CircleShape,
                        color = if (selected) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerLow
                        },
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        ),
                        modifier = Modifier.size(48.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = specialDateIcon(key),
                                contentDescription = label,
                                tint = if (selected) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.size(22.dp),
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onSave(title, epochDay, repeatsYearly, iconKey)
                        onDismiss()
                    }
                },
                enabled = title.isNotBlank(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_special_date_button"),
            ) {
                Text(stringResource(R.string.dates_save))
            }
        }
    }

    if (showDatePicker) {
        SimpleDatePickerDialog(
            initialEpochDay = epochDay,
            onDateSelected = {
                epochDay = it
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddMemorySheet(
    author: Partner,
    onSave: (String, String, Long, Uri?) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var story by remember { mutableStateOf("") }
    var epochDay by remember { mutableLongStateOf(DateUtils.todayEpochDay()) }
    var photoUri by remember { mutableStateOf<Uri?>(null) }
    var showDatePicker by remember { mutableStateOf(false) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
    ) { uri ->
        if (uri != null) photoUri = uri
    }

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
            Text(
                text = stringResource(R.string.memories_new_title),
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text = "Сохраняет: ${author.displayName}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(16.dp))

            if (photoUri != null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(20.dp)),
                ) {
                    AsyncImage(
                        model = photoUri,
                        contentDescription = stringResource(R.string.cd_memory_photo),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().height(180.dp),
                    )
                    IconButton(
                        onClick = { photoUri = null },
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(8.dp)
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.85f), CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = stringResource(R.string.cd_close),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(10.dp))
            }

            OutlinedButton(
                onClick = {
                    photoPickerLauncher.launch(
                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                    )
                },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .testTag("memory_pick_photo_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.AddPhotoAlternate,
                    contentDescription = stringResource(R.string.cd_pick_photo),
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    if (photoUri == null) {
                        stringResource(R.string.memories_pick_photo)
                    } else {
                        stringResource(R.string.memories_change_photo)
                    },
                )
            }

            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(80) },
                label = { Text(stringResource(R.string.memories_placeholder_title)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("memory_title_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedTextField(
                value = story,
                onValueChange = { story = it.take(600) },
                label = { Text(stringResource(R.string.memories_placeholder_body)) },
                minLines = 3,
                maxLines = 6,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("memory_story_input"),
            )
            Spacer(modifier = Modifier.height(12.dp))
            OutlinedButton(
                onClick = { showDatePicker = true },
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.CalendarMonth,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(DateUtils.formatEpochDay(epochDay))
            }

            Spacer(modifier = Modifier.height(20.dp))
            Button(
                onClick = {
                    if (title.isNotBlank()) {
                        onSave(title, story, epochDay, photoUri)
                        onDismiss()
                    }
                },
                enabled = title.isNotBlank(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("save_memory_button"),
            ) {
                Text(stringResource(R.string.memories_save))
            }
        }
    }

    if (showDatePicker) {
        SimpleDatePickerDialog(
            initialEpochDay = epochDay,
            onDateSelected = {
                epochDay = it
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SimpleDatePickerDialog(
    initialEpochDay: Long?,
    onDateSelected: (Long) -> Unit,
    onDismiss: () -> Unit,
) {
    val initialMillis = DateUtils.localEpochDayToUtcMillis(
        initialEpochDay ?: DateUtils.todayEpochDay(),
    )
    val state = rememberDatePickerState(initialSelectedDateMillis = initialMillis)
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let {
                        onDateSelected(DateUtils.utcMillisToLocalEpochDay(it))
                    }
                },
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        DatePicker(state = state)
    }
}
