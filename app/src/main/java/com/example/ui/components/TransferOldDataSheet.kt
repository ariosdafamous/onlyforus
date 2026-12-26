package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.ui.TransferOldDataStatus
import com.example.ui.TransferOldDataUiState

private val TRANSFER_COUPLE_CODE_PATTERN = Regex("^[A-Z0-9]{6,16}$")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransferOldDataSheet(
    sourceCoupleId: String,
    state: TransferOldDataUiState,
    onConfirmTransfer: (String) -> Unit,
    onBack: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var targetCode by remember { mutableStateOf("") }
    val normalizedTargetCode = targetCode.trim().uppercase()
    val isTargetCodeValid = normalizedTargetCode.matches(TRANSFER_COUPLE_CODE_PATTERN) &&
        !normalizedTargetCode.equals(sourceCoupleId.trim(), ignoreCase = true)
    val canConfirm = isTargetCodeValid && !state.isRunning && !state.isCompleted
    val actionLabel = when (state.status) {
        TransferOldDataStatus.MIGRATING -> "Переносим данные…"
        TransferOldDataStatus.CONNECTING -> "Подключаемся к новой паре…"
        TransferOldDataStatus.ERROR -> "Повторить перенос"
        else -> "Подтвердить перенос и подключиться"
    }

    ModalBottomSheet(
        onDismissRequest = {
            if (!state.isRunning) onDismiss()
        },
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
                enabled = !state.isRunning,
                modifier = Modifier.testTag("transfer_old_data_back_button"),
            ) {
                Text("Назад")
            }
            Text(
                text = "Перенести данные",
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "Данные будут перенесены из текущей пары в другую пару по коду приглашения. После переноса приложение подключится к ней.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(14.dp))

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transfer_old_data_summary"),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Что перенесётся",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Заметки, идеи, важные даты, воспоминания, желания, игры и объятия.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transfer_old_data_warning"),
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Исходные данные сохраняются",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Текущая пара не удаляется и не изменяется. Если перенос или подключение не удастся, вы останетесь в текущей паре.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Spacer(modifier = Modifier.height(14.dp))
            OutlinedTextField(
                value = targetCode,
                onValueChange = {
                    targetCode = it.uppercase()
                        .filter { char -> char in 'A'..'Z' || char in '0'..'9' }
                        .take(16)
                },
                label = { Text("Код приглашения") },
                placeholder = { Text("Например, ABC12345") },
                singleLine = true,
                enabled = !state.isRunning && !state.isCompleted,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("transfer_target_code_input"),
            )

            if (state.isRunning) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transfer_progress"),
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (state.isError) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transfer_error"),
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(14.dp),
                    )
                }
            }

            if (state.isCompleted) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("transfer_success"),
                ) {
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.padding(14.dp),
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("transfer_done_button"),
                ) {
                    Text("Готово")
                }
            } else {
                Spacer(modifier = Modifier.height(16.dp))
                Button(
                    onClick = { onConfirmTransfer(normalizedTargetCode) },
                    enabled = canConfirm,
                    shape = RoundedCornerShape(50),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 50.dp)
                        .testTag("confirm_transfer_old_data_button"),
                ) {
                    Text(
                        text = actionLabel,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        }
    }
}
