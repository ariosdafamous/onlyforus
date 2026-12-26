package com.example.ui.auth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddCircleOutline
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.Partner
import com.example.ui.components.PartnerAvatar

private enum class SetupStep {
    CHOOSE,
    CREATE,
    JOIN,
}

@Composable
fun CoupleSetupScreen(
    isBusy: Boolean,
    defaultFolderPath: String,
    errorMessage: String?,
    onCreateCouple: (Partner, String) -> Unit,
    onJoinCouple: (String, Partner, String) -> Unit,
    onSignOut: () -> Unit,
    modifier: Modifier = Modifier,
    discoveryErrorMessage: String? = null,
    discoveryWarningMessage: String? = null,
    onRetryDiscovery: (() -> Unit)? = null,
    hasDiscoveredPairs: Boolean = false,
    onConfirmCreateCouple: ((Partner, String) -> Unit)? = null,
) {
    var step by remember { mutableStateOf(SetupStep.CHOOSE) }
    var selectedRole by remember { mutableStateOf(Partner.LYOVA) }
    var inviteCode by remember { mutableStateOf("") }
    var folderPath by remember(defaultFolderPath) { mutableStateOf(defaultFolderPath) }
    var showDetails by remember { mutableStateOf(false) }
    var showCreateConfirmation by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 480.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            when (step) {
                SetupStep.CHOOSE -> {
                    Text(
                        text = "Как начать?",
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Создайте пару или присоединитесь к партнёру — всё остальное просто.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    if (!discoveryErrorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        DiscoveryErrorCard(
                            message = discoveryErrorMessage,
                            onRetryDiscovery = onRetryDiscovery,
                            isBusy = isBusy,
                        )
                    }
                    if (!discoveryWarningMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        DiscoveryWarningCard(
                            message = discoveryWarningMessage,
                            onRetryDiscovery = onRetryDiscovery,
                            isBusy = isBusy,
                        )
                    }
                    Spacer(modifier = Modifier.height(24.dp))
                    SetupActionCard(
                        title = "Создать пару",
                        description = "Начните пользоваться приложением вместе и пригласите партнёра",
                        icon = Icons.Rounded.AddCircleOutline,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.testTag("onboarding_create_pair_card"),
                        enabled = !isBusy,
                        onClick = {
                            showDetails = false
                            step = SetupStep.CREATE
                        },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    SetupActionCard(
                        title = "Присоединиться к паре",
                        description = "Введите код приглашения от партнёра",
                        icon = Icons.Rounded.Group,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.testTag("onboarding_join_pair_card"),
                        enabled = !isBusy,
                        onClick = {
                            showDetails = false
                            step = SetupStep.JOIN
                        },
                    )
                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        OnboardingErrorText(errorMessage)
                    }
                    Spacer(modifier = Modifier.height(18.dp))
                    TextButton(onClick = onSignOut) {
                        Text("Выйти из аккаунта")
                    }
                }

                SetupStep.CREATE -> {
                    SetupBackButton(onClick = {
                        showDetails = false
                        step = SetupStep.CHOOSE
                    })
                    Text(
                        text = "Создать пару",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Выберите, кто вы в паре, и пригласите партнёра.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    SetupRoleSelector(
                        selectedRole = selectedRole,
                        enabled = !isBusy,
                        onSelectRole = { selectedRole = it },
                    )
                    Spacer(modifier = Modifier.height(20.dp))
                    Button(
                        onClick = {
                            if (hasDiscoveredPairs) {
                                showCreateConfirmation = true
                            } else {
                                onCreateCouple(selectedRole, folderPath)
                            }
                        },
                        enabled = !isBusy,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("create_couple_button"),
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.AddCircleOutline,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Создать пару")
                        }
                    }
                    SetupDetailsToggle(
                        expanded = showDetails,
                        enabled = !isBusy,
                        onClick = { showDetails = !showDetails },
                    )
                    if (showDetails) {
                        SetupDetailsCard {
                            Text(
                                text = "Чтобы партнёр мог подключиться, откройте ему доступ к общей папке на Яндекс Диске с правом редактирования и передайте код приглашения.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = folderPath,
                                onValueChange = { folderPath = it.take(120) },
                                label = { Text("Папка для общих данных") },
                                placeholder = { Text("disk:/onlyforus/onlyforuscloud") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("setup_folder_path_input"),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Обычно менять путь не нужно — приложение само найдёт общую папку.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        OnboardingErrorText(errorMessage)
                    }
                }

                SetupStep.JOIN -> {
                    SetupBackButton(onClick = {
                        showDetails = false
                        step = SetupStep.CHOOSE
                    })
                    Text(
                        text = "Присоединиться к паре",
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Введите код приглашения от партнёра и выберите, кто вы в паре.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(18.dp))
                    SetupRoleSelector(
                        selectedRole = selectedRole,
                        enabled = !isBusy,
                        onSelectRole = { selectedRole = it },
                    )
                    Spacer(modifier = Modifier.height(14.dp))
                    OutlinedTextField(
                        value = inviteCode,
                        onValueChange = {
                            inviteCode = it.uppercase()
                                .filter { ch -> ch.isLetterOrDigit() }
                                .take(16)
                        },
                        label = { Text("Код приглашения") },
                        singleLine = true,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("invite_code_input"),
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onJoinCouple(inviteCode, selectedRole, folderPath) },
                        enabled = !isBusy && inviteCode.length >= 6,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp)
                            .testTag("join_couple_button"),
                    ) {
                        if (isBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                color = MaterialTheme.colorScheme.onPrimary,
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.Group,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Присоединиться к паре")
                        }
                    }
                    SetupDetailsToggle(
                        expanded = showDetails,
                        enabled = !isBusy,
                        onClick = { showDetails = !showDetails },
                    )
                    if (showDetails) {
                        SetupDetailsCard {
                            Text(
                                text = "Партнёр должен открыть вам доступ к общей папке на Яндекс Диске с правом редактирования. Если папка не нашлась сама, укажите путь к ней вручную.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(modifier = Modifier.height(10.dp))
                            OutlinedTextField(
                                value = folderPath,
                                onValueChange = { folderPath = it.take(120) },
                                label = { Text("Папка для общих данных") },
                                placeholder = { Text("disk:/onlyforus/onlyforuscloud") },
                                singleLine = true,
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("setup_folder_path_input"),
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Обычно менять путь не нужно — приложение само найдёт общую папку.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    if (!errorMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(14.dp))
                        OnboardingErrorText(errorMessage)
                    }
                }
            }
        }
    }

    if (showCreateConfirmation) {
        AlertDialog(
            onDismissRequest = { if (!isBusy) showCreateConfirmation = false },
            title = { Text("Создать новую пару?") },
            text = {
                Text(
                    "У вас уже есть доступная пара. Создание новой пары не подключит вас к ней. " +
                        "Всё равно создать новую пару?",
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCreateConfirmation = false
                        val action = onConfirmCreateCouple ?: onCreateCouple
                        action(selectedRole, folderPath)
                    },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("confirm_create_pair_with_existing_button"),
                ) {
                    Text("Создать новую")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showCreateConfirmation = false },
                    enabled = !isBusy,
                    modifier = Modifier.testTag("cancel_create_pair_with_existing_button"),
                ) {
                    Text("Отмена")
                }
            },
        )
    }
}

@Composable
private fun SetupBackButton(onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding_setup_back_button"),
    ) {
        Text("Назад", modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun SetupActionCard(
    title: String,
    description: String,
    icon: ImageVector,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(26.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, contentColor.copy(alpha = 0.14f)),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 132.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = CircleShape,
                color = contentColor.copy(alpha = 0.12f),
                contentColor = contentColor,
                modifier = Modifier.size(56.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                    )
                }
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = contentColor,
                )
                Spacer(modifier = Modifier.height(4.dp))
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
private fun SetupRoleSelector(
    selectedRole: Partner,
    enabled: Boolean,
    onSelectRole: (Partner) -> Unit,
) {
    Text(
        text = "Кто вы в паре?",
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Spacer(modifier = Modifier.height(10.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Partner.entries.forEach { partner ->
            val selected = selectedRole == partner
            val accent = if (partner == Partner.LYOVA) {
                MaterialTheme.colorScheme.secondary
            } else {
                MaterialTheme.colorScheme.primary
            }
            Surface(
                onClick = { if (enabled) onSelectRole(partner) },
                enabled = enabled,
                modifier = Modifier
                    .weight(1f)
                    .testTag("setup_role_${partner.name.lowercase()}"),
                shape = RoundedCornerShape(24.dp),
                color = if (selected) accent.copy(alpha = 0.14f) else MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(
                    width = if (selected) 2.dp else 1.dp,
                    color = if (selected) accent else MaterialTheme.colorScheme.outline,
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 18.dp, horizontal = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    PartnerAvatar(
                        partner = partner,
                        size = 68.dp,
                        ringColor = if (selected) accent else null,
                        ringWidth = 2.5.dp,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = partner.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupDetailsToggle(
    expanded: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Spacer(modifier = Modifier.height(8.dp))
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.testTag("onboarding_details_toggle"),
    ) {
        Text(if (expanded) "Скрыть подробности" else "Подробнее о доступе")
    }
}

@Composable
private fun SetupDetailsCard(content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding_details_card"),
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            content()
        }
    }
}

@Composable
private fun DiscoveryErrorCard(
    message: String,
    onRetryDiscovery: (() -> Unit)?,
    isBusy: Boolean,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding_discovery_error"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center,
                modifier = Modifier.testTag("onboarding_discovery_error_text"),
            )
            Text(
                text = "Это не мешает создать пару или присоединиться вручную.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                textAlign = TextAlign.Center,
            )
            if (onRetryDiscovery != null) {
                TextButton(
                    onClick = onRetryDiscovery,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("onboarding_discovery_retry_button"),
                ) {
                    Text("Повторить поиск")
                }
            }
        }
    }
}

@Composable
private fun DiscoveryWarningCard(
    message: String,
    onRetryDiscovery: (() -> Unit)?,
    isBusy: Boolean,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding_discovery_warning"),
        shape = RoundedCornerShape(18.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                textAlign = TextAlign.Center,
            )
            if (onRetryDiscovery != null) {
                TextButton(
                    onClick = onRetryDiscovery,
                    enabled = !isBusy,
                    modifier = Modifier.testTag("onboarding_discovery_retry_button"),
                ) {
                    Text("Повторить поиск")
                }
            }
        }
    }
}

@Composable
private fun OnboardingErrorText(message: String) {
    Text(
        text = message,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        textAlign = TextAlign.Center,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding_error"),
    )
}
