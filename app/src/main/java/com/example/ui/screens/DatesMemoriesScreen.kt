package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.data.DateUtils
import com.example.data.Partner
import com.example.ui.CoupleUiState
import com.example.ui.DatesSubTab
import com.example.ui.MemoryUi
import com.example.ui.SpecialDateUi
import com.example.ui.components.AuthorSwitchChip
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PartnerAvatar
import com.example.ui.components.specialDateIcon
import java.io.File

@Composable
fun DatesMemoriesScreen(
    uiState: CoupleUiState,
    onSwitchProfileClick: () -> Unit,
    onSelectSubTab: (DatesSubTab) -> Unit,
    onAddDateClick: () -> Unit,
    onDeleteDate: (String) -> Unit,
    onAddMemoryClick: () -> Unit,
    onDeleteMemory: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var pendingDeleteDate by remember { mutableStateOf<SpecialDateUi?>(null) }
    var pendingDeleteMemory by remember { mutableStateOf<MemoryUi?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.dates_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = stringResource(R.string.dates_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                AuthorSwitchChip(
                    activePartner = uiState.activePartner,
                    onClick = onSwitchProfileClick,
                )
            }
        }

        item {
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                DatesSubTab.entries.forEachIndexed { index, tab ->
                    SegmentedButton(
                        selected = tab == uiState.datesSubTab,
                        onClick = { onSelectSubTab(tab) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = DatesSubTab.entries.size,
                        ),
                        label = { Text(tab.label) },
                        modifier = Modifier.testTag("dates_subtab_${tab.name.lowercase()}"),
                    )
                }
            }
        }

        if (uiState.datesSubTab == DatesSubTab.EVENTS) {
            if (uiState.specialDates.isEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    EmptyStateCard(
                        icon = Icons.Rounded.CalendarMonth,
                        title = stringResource(R.string.dates_empty_title),
                        body = stringResource(R.string.dates_empty_body),
                        primaryActionLabel = stringResource(R.string.home_add_date),
                        onPrimaryAction = onAddDateClick,
                        primaryActionTag = "dates_empty_add_button",
                    )
                }
            } else {
                items(items = uiState.specialDates, key = { it.doc.id }) { event ->
                    SpecialDateCard(
                        event = event,
                        onDeleteClick = { pendingDeleteDate = event },
                    )
                }
            }
        } else {
            if (uiState.memories.isEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    EmptyStateCard(
                        icon = Icons.Rounded.PhotoLibrary,
                        title = stringResource(R.string.memories_empty_title),
                        body = stringResource(R.string.memories_empty_body),
                        primaryActionLabel = stringResource(R.string.memories_new_title),
                        onPrimaryAction = onAddMemoryClick,
                        primaryActionTag = "memories_empty_add_button",
                    )
                }
            } else {
                items(items = uiState.memories, key = { it.doc.id }) { memory ->
                    MemoryCard(
                        memoryUi = memory,
                        onDeleteClick = { pendingDeleteMemory = memory },
                    )
                }
            }
        }
    }

    pendingDeleteDate?.let { event ->
        AlertDialog(
            onDismissRequest = { pendingDeleteDate = null },
            title = { Text("Удалить событие?") },
            text = { Text("«${event.doc.title}» будет удалено из календаря.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteDate(event.doc.id)
                        pendingDeleteDate = null
                    },
                ) {
                    Text(
                        stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteDate = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }

    pendingDeleteMemory?.let { memory ->
        AlertDialog(
            onDismissRequest = { pendingDeleteMemory = null },
            title = { Text("Удалить воспоминание?") },
            text = { Text("«${memory.doc.title}» будет удалено из альбома.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteMemory(memory.doc.id)
                        pendingDeleteMemory = null
                    },
                ) {
                    Text(
                        stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteMemory = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
private fun SpecialDateCard(
    event: SpecialDateUi,
    onDeleteClick: () -> Unit,
) {
    val isToday = event.daysUntil == 0L
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("special_date_card_${event.doc.id}"),
        shape = RoundedCornerShape(22.dp),
        color = if (isToday) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        border = BorderStroke(
            1.dp,
            if (isToday) {
                MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
            },
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        if (isToday) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = specialDateIcon(event.doc.iconKey),
                    contentDescription = null,
                    tint = if (isToday) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    },
                    modifier = Modifier.size(22.dp),
                )
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = event.doc.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = event.formattedDate,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (event.doc.repeatsYearly) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Icon(
                            imageVector = Icons.Rounded.Repeat,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(13.dp),
                        )
                    }
                }
            }
            Surface(
                shape = RoundedCornerShape(50),
                color = if (isToday) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
            ) {
                Text(
                    text = event.countdownLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isToday) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                )
            }
            IconButton(onClick = onDeleteClick) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun MemoryCard(
    memoryUi: MemoryUi,
    onDeleteClick: () -> Unit,
) {
    val memory = memoryUi.doc
    val author = Partner.fromStored(memory.author)
    val photoFile = remember(memoryUi.localPhotoPath) {
        memoryUi.localPhotoPath?.let { path -> File(path).takeIf { it.exists() } }
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("memory_card_${memory.id}"),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
    ) {
        Column {
            if (photoFile != null) {
                AsyncImage(
                    model = photoFile,
                    contentDescription = stringResource(R.string.cd_memory_photo),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(210.dp)
                        .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
                )
            }
            Column(modifier = Modifier.padding(start = 18.dp, end = 8.dp, top = 14.dp, bottom = 14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = DateUtils.formatEpochDay(memory.epochDay),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    IconButton(onClick = onDeleteClick) {
                        Icon(
                            imageVector = Icons.Rounded.DeleteOutline,
                            contentDescription = stringResource(R.string.cd_delete),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = memory.title,
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(end = 10.dp),
                )
                if (memory.story.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = memory.story,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(end = 10.dp),
                    )
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PartnerAvatar(partner = author, size = 24.dp)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = author.displayName,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
