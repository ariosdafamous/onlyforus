package com.example.ui.components

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.CoupleDataInventory
import com.example.data.DateUtils
import com.example.data.Partner
import com.example.data.PartnerAvatars
import com.example.data.SyncStatus
import com.example.ui.JoinPairUiState
import com.example.ui.PairConnectionUiState
import com.example.ui.displayText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val COUPLE_CODE_PATTERN = Regex("^[A-Z0-9]{6,16}$")

private enum class PairActionDialog {
    CREATE,
    JOIN,
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PairSettingsSheet(
    coupleId: String,
    localDataInventory: CoupleDataInventory?,
    memberCount: Int,
    activePartner: Partner,
    lyovaAvatarKey: String,
    ulyashaAvatarKey: String,
    startDateEpochDay: Long?,
    syncStatus: SyncStatus,
    onSyncNow: () -> Unit,
    onExportBackup: (Uri) -> Unit,
    onImportBackup: (Uri) -> Unit,
    onUpdateFolderPath: (String) -> Unit,
    onAvatarChange: (Partner, String) -> Unit,
    onPickStartDate: () -> Unit,
    onOpenInvite: () -> Unit,
    onOpenTransfer: () -> Unit,
    onCreatePair: (Partner, String) -> Unit,
    onJoinPair: (String, Partner, String) -> Unit,
    onInspectLocalData: (String) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
    memberUids: List<String> = emptyList(),
    pairConnectionState: PairConnectionUiState = PairConnectionUiState(),
    joinState: JoinPairUiState = JoinPairUiState(),
    onCheckConnection: () -> Unit = {},
    onClearJoinResult: () -> Unit = {},
    onConfirmJoinReplacement: () -> Unit = {},
    onCancelJoinReplacement: () -> Unit = {},
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val clipboardManager = LocalClipboardManager.current
    var folderDraft by remember(syncStatus.sharedFolderPath) { mutableStateOf(syncStatus.sharedFolderPath) }
    var isEditingFolder by remember { mutableStateOf(false) }
    var restoreBackupUri by remember { mutableStateOf<Uri?>(null) }
    var showDetails by remember { mutableStateOf(false) }
    var pairDialog by remember { mutableStateOf<PairActionDialog?>(null) }
    var pairDialogShowDetails by remember { mutableStateOf(false) }
    var inviteCodeDraft by remember { mutableStateOf("") }
    var codeCopied by remember(coupleId) { mutableStateOf(false) }

    val distinctMemberCount = remember(memberUids) {
        memberUids.asSequence()
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .count()
    }
    val isInPair = if (memberUids.isNotEmpty()) distinctMemberCount >= 2 else memberCount >= 2
    val hasInviteCode = coupleId.isNotBlank()
    val joinCode = inviteCodeDraft.trim()
    val canJoinPair = joinCode.matches(COUPLE_CODE_PATTERN) && folderDraft.isNotBlank()
    val canCreatePair = folderDraft.isNotBlank()

    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip"),
        onResult = { uri -> if (uri != null) onExportBackup(uri) },
    )
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
        onResult = { uri -> if (uri != null) restoreBackupUri = uri },
    )

    val openPairDialog: (PairActionDialog) -> Unit = { dialog ->
        onInspectLocalData(coupleId)
        onClearJoinResult()
        inviteCodeDraft = ""
        pairDialogShowDetails = false
        pairDialog = dialog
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
            TextButton(
                onClick = onBack,
                modifier = Modifier.testTag("pair_settings_back_button"),
            ) {
                Text("Назад")
            }
            Text(
                text = "Настройки пары",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (joinState.isJoining || !joinState.message.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                PairJoinResultCard(state = joinState)
            }
            Spacer(modifier = Modifier.height(14.dp))

            PairStatusAndCodeCard(
                isInPair = isInPair,
                localMemberCount = if (memberUids.isNotEmpty()) distinctMemberCount else memberCount,
                inviteCode = coupleId.takeIf { hasInviteCode },
                codeCopied = codeCopied,
                pairConnectionState = pairConnectionState,
                syncStatus = syncStatus,
                onCheckConnection = onCheckConnection,
                onCopyCode = {
                    clipboardManager.setText(AnnotatedString(coupleId))
                    codeCopied = true
                },
            )

            Spacer(modifier = Modifier.height(14.dp))
            PairActionCard(
                title = "Создать пару",
                description = "Начните новую пару и пригласите партнёра",
                icon = Icons.Rounded.AddCircleOutline,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.testTag("pair_create_card"),
                onClick = { openPairDialog(PairActionDialog.CREATE) },
            )
            Spacer(modifier = Modifier.height(10.dp))
            PairActionCard(
                title = "Присоединиться к паре",
                description = "Подключитесь по коду приглашения партнёра",
                icon = Icons.Rounded.Group,
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.testTag("pair_join_card"),
                onClick = { openPairDialog(PairActionDialog.JOIN) },
            )

            if (hasInviteCode) {
                Spacer(modifier = Modifier.height(6.dp))
                TextButton(
                    onClick = onOpenInvite,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_invite_partner_button"),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Share,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Пригласить партнёра")
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            TextButton(
                onClick = {
                    val next = !showDetails
                    showDetails = next
                    if (next) onInspectLocalData(coupleId)
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pair_details_toggle"),
            ) {
                Text(if (showDetails) "Скрыть подробности" else "Дополнительно")
            }

            if (showDetails) {
                OutlinedButton(
                    onClick = onOpenTransfer,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("open_transfer_old_data_button"),
                ) {
                    Text("Перенести данные")
                }

                Spacer(modifier = Modifier.height(12.dp))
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

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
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
                                        syncStatus.isSyncing -> "Синхронизация…"
                                        syncStatus.lastError != null -> "Офлайн — изменения в очереди"
                                        else -> "Данные синхронизированы"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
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
                        Text(
                            text = "Папка на Яндекс Диске",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (isEditingFolder) {
                            OutlinedTextField(
                                value = folderDraft,
                                onValueChange = { folderDraft = it },
                                label = { Text("Путь к папке") },
                                placeholder = { Text("disk:/...") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("profile_folder_path_input"),
                            )
                            Text(
                                text = "Путь может отличаться на двух аккаунтах. Если он не подходит, приложение попробует найти папку по коду приглашения.",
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

                        Spacer(modifier = Modifier.height(14.dp))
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
                            onClick = {
                                importBackupLauncher.launch(
                                    arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed"),
                                )
                            },
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.fillMaxWidth().height(46.dp).testTag("import_backup_button"),
                        ) {
                            Text("Восстановить из копии")
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))
                LocalDataInventorySummary(localDataInventory)
            }
        }
    }

    when (pairDialog) {
        PairActionDialog.CREATE -> {
            AlertDialog(
                onDismissRequest = { pairDialog = null },
                title = { Text("Создать пару") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Новая пара начнётся отдельно. Если вы уже в паре, сначала перенесите данные.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(
                            onClick = { pairDialogShowDetails = !pairDialogShowDetails },
                            modifier = Modifier.testTag("pair_dialog_details_toggle"),
                        ) {
                            Text(if (pairDialogShowDetails) "Скрыть подробности" else "Дополнительно")
                        }
                        if (pairDialogShowDetails) {
                            OutlinedTextField(
                                value = folderDraft,
                                onValueChange = { folderDraft = it },
                                label = { Text("Папка для общих данных") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pair_folder_path_input"),
                            )
                            Text(
                                text = "Обычно менять путь не нужно. Если у вас уже есть общая папка, укажите её.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pairDialog = null
                            onDismiss()
                            onCreatePair(activePartner, folderDraft)
                        },
                        enabled = canCreatePair,
                        modifier = Modifier.testTag("create_pair_button"),
                    ) {
                        Text("Создать пару")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pairDialog = null }) {
                        Text("Отмена")
                    }
                },
            )
        }

        PairActionDialog.JOIN -> {
            AlertDialog(
                onDismissRequest = { pairDialog = null },
                title = { Text("Присоединиться к паре") },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedTextField(
                            value = inviteCodeDraft,
                            onValueChange = {
                                inviteCodeDraft = it.uppercase()
                                    .filter { char -> char in 'A'..'Z' || char in '0'..'9' }
                                    .take(16)
                            },
                            label = { Text("Код приглашения") },
                            singleLine = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("pair_invite_code_input"),
                        )
                        TextButton(
                            onClick = { pairDialogShowDetails = !pairDialogShowDetails },
                            modifier = Modifier.testTag("pair_dialog_details_toggle"),
                        ) {
                            Text(if (pairDialogShowDetails) "Скрыть подробности" else "Дополнительно")
                        }
                        if (pairDialogShowDetails) {
                            OutlinedTextField(
                                value = folderDraft,
                                onValueChange = { folderDraft = it },
                                label = { Text("Папка для общих данных") },
                                singleLine = true,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("pair_folder_path_input"),
                            )
                            Text(
                                text = "Обычно менять путь не нужно — приложение само найдёт общую папку.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pairDialog = null
                            onJoinPair(joinCode, activePartner, folderDraft)
                        },
                        enabled = canJoinPair,
                        modifier = Modifier.testTag("join_pair_button"),
                    ) {
                        Text(
                            text = "Присоединиться к паре",
                            textAlign = TextAlign.Center,
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pairDialog = null }) {
                        Text("Отмена")
                    }
                },
            )
        }

        null -> Unit
    }

    joinState.replacementPrompt?.let { prompt ->
        AlertDialog(
            onDismissRequest = onCancelJoinReplacement,
            title = { Text("Заменить старую пару?") },
            text = {
                Text(
                    "На этом устройстве сохранена старая пара ${prompt.existingCoupleId}. " +
                        "Чтобы присоединиться к паре ${prompt.targetCoupleId}, будут удалены только " +
                        "локальные данные старой пары. Облачная папка старой пары не изменится. " +
                        "Перенос данных не выполняется.",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmJoinReplacement,
                    modifier = Modifier.testTag("confirm_replace_local_pair_button"),
                ) {
                    Text("Заменить и присоединиться")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onCancelJoinReplacement,
                    modifier = Modifier.testTag("cancel_replace_local_pair_button"),
                ) {
                    Text("Отмена")
                }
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
}

@Composable
private fun PairJoinResultCard(state: JoinPairUiState) {
    val isError = state.isSuccess == false
    val isSuccess = state.isSuccess == true
    val containerColor = when {
        isError -> MaterialTheme.colorScheme.errorContainer
        isSuccess -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val contentColor = when {
        isError -> MaterialTheme.colorScheme.onErrorContainer
        isSuccess -> MaterialTheme.colorScheme.onSecondaryContainer
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = containerColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.18f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pair_join_result"),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.isJoining) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    color = contentColor,
                    strokeWidth = 2.dp,
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = state.message ?: if (state.isJoining) "Присоединяемся к паре…" else "",
                style = MaterialTheme.typography.bodySmall,
                color = contentColor,
                modifier = Modifier.testTag("pair_join_result_message"),
            )
        }
    }
}

@Composable
private fun PairStatusAndCodeCard(
    isInPair: Boolean,
    localMemberCount: Int,
    inviteCode: String?,
    codeCopied: Boolean,
    pairConnectionState: PairConnectionUiState,
    syncStatus: SyncStatus,
    onCheckConnection: () -> Unit,
    onCopyCode: () -> Unit,
) {
    val connectionStatus = pairConnectionState.effectiveStatus(syncStatus.lastError)
    val connectionError = pairConnectionState.effectiveErrorMessage(syncStatus.lastError)
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (isInPair) {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerLow
        },
        border = BorderStroke(
            width = 1.dp,
            color = if (isInPair) {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.35f)
            } else {
                MaterialTheme.colorScheme.outline
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("pair_status_card"),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = "Статус пары",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.Favorite,
                    contentDescription = null,
                    tint = if (isInPair) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = if (isInPair) "В паре" else "Без пары",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("pair_status_value"),
                )
            }
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (isInPair) {
                    "Партнёр уже присоединился · участников локально: $localMemberCount"
                } else {
                    "Партнёр ещё не присоединился · участников локально: $localMemberCount"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Spacer(modifier = Modifier.height(14.dp))
            Text(
                text = "Подключение",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pairConnectionState.isChecking) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        color = MaterialTheme.colorScheme.primary,
                        strokeWidth = 2.dp,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = if (pairConnectionState.isChecking && connectionStatus == null) {
                        "Проверяем подключение…"
                    } else {
                        connectionStatus.displayText()
                    },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("pair_connection_status"),
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Общая папка: ${folderAvailabilityText(pairConnectionState)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_folder"),
            )
            Text(
                text = "Чтение couple.json: ${coupleJsonReadableText(pairConnectionState)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_couple_json_read"),
            )
            Text(
                text = "Проверка couple.json: ${coupleJsonValidText(pairConnectionState)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_couple_json_valid"),
            )
            Text(
                text = "Участники в облаке: ${
                    pairConnectionState.cloudMemberUids
                        .takeIf { it.isNotEmpty() }
                        ?.joinToString(", ")
                        ?: "нет данных"
                }",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_members"),
            )
            Text(
                text = "Лёва: ${presenceText(pairConnectionState.lyovaPresent)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_lyova"),
            )
            Text(
                text = "Ульяша: ${presenceText(pairConnectionState.ulyashaPresent)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_ulyasha"),
            )
            Text(
                text = "Последняя успешная проверка: ${
                    pairConnectionState.lastSuccessfulCheckAt
                        ?.takeIf { it > 0L }
                        ?.let(::formatPairCheckTime)
                        ?: "ещё не было"
                }",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("pair_connection_last_success"),
            )
            if (pairConnectionState.folderPath.isNotBlank()) {
                Text(
                    text = "Проверенная папка: ${pairConnectionState.folderPath}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("pair_connection_path"),
                )
            }
            if (!connectionError.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Причина: $connectionError",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("pair_connection_error"),
                )
            }
            Spacer(modifier = Modifier.height(8.dp))
            OutlinedButton(
                onClick = onCheckConnection,
                enabled = !pairConnectionState.isChecking && !inviteCode.isNullOrBlank(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .testTag("pair_connection_check_button"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Проверить подключение")
            }

            if (!inviteCode.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(14.dp))
                Text(
                    text = "Код приглашения",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = inviteCode,
                        style = MaterialTheme.typography.headlineMedium.copy(letterSpacing = 2.sp),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("pair_invite_code"),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    FilledTonalButton(
                        onClick = onCopyCode,
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            horizontal = 14.dp,
                            vertical = 8.dp,
                        ),
                        modifier = Modifier.testTag("copy_pair_invite_code_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Копировать")
                    }
                }
                if (codeCopied) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Код скопирован",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("pair_code_copied"),
                        )
                    }
                }
            }
        }
    }
}

private fun folderAvailabilityText(state: PairConnectionUiState): String = when {
    state.checkedAt == null && !state.isChecking -> "не проверялась"
    state.folderAvailable == true -> "доступна"
    state.folderAvailable == false -> "недоступна"
    else -> "не удалось проверить"
}

private fun coupleJsonReadableText(state: PairConnectionUiState): String =
    when (state.coupleJsonReadable) {
        true -> "прочитан"
        false -> "ошибка чтения"
        null -> "не проверялось"
    }

private fun coupleJsonValidText(state: PairConnectionUiState): String =
    when (state.coupleJsonValid) {
        true -> "данные пары подтверждены"
        false -> "проверка не прошла"
        null -> "не проверялась"
    }

private fun presenceText(value: Boolean?): String = when (value) {
    true -> "есть"
    false -> "нет"
    null -> "не проверено"
}

private fun formatPairCheckTime(timestampMillis: Long): String =
    SimpleDateFormat("d MMM yyyy, HH:mm", Locale.forLanguageTag("ru-RU")).format(Date(timestampMillis))

@Composable
private fun PairActionCard(
    title: String,
    description: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(24.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.14f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 116.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = contentColor.copy(alpha = 0.12f),
                contentColor = contentColor,
                modifier = Modifier.size(52.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = contentColor,
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.82f),
                )
            }
        }
    }
}

@Composable
private fun LocalDataInventorySummary(inventory: CoupleDataInventory?) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("local_data_inventory"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Text(
                text = "Локальные данные",
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(4.dp))
            if (inventory == null) {
                Text(
                    text = "Проверяем локальные записи и очередь синхронизации…",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    text = "Записей: ${inventory.totalRecords} · заметки: ${inventory.notes}; идеи: ${inventory.ideas}; " +
                        "даты: ${inventory.specialDates}; воспоминания: ${inventory.memories}; " +
                        "желания: ${inventory.wishlistItems}; игры: ${inventory.games}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Лёва обнял Ульяшу: ${inventory.lyovaHugs}; Ульяша обняла Лёву: ${inventory.ulyashaHugs}; " +
                        "неразобранных объятий: ${inventory.legacyHugCount}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "Операций в очереди: ${inventory.pendingOperations}; с фото: ${inventory.pendingPhotoOperations}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (inventory.unavailableBackupPhotos > 0) {
                    Text(
                        text = "Не готовы к резервному копированию фото: ${inventory.unavailableBackupPhotos}. " +
                            "Сначала восстановите эти файлы или завершите их синхронизацию.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                } else {
                    Text(
                        text = "Локальные файлы фото для резервной копии готовы. Это ещё не проверка облачной копии.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
