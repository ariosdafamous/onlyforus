package com.example.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.Partner
import com.example.data.WishlistItemDoc
import com.example.data.WishlistPriority
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PartnerAvatar

@Composable
fun WishlistOwnerSwitcher(
    selectedOwner: Partner,
    lyovaCount: Int,
    ulyashaCount: Int,
    onSelectOwner: (Partner) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        PartnerWishlistChip(
            partner = Partner.LYOVA,
            count = lyovaCount,
            selected = selectedOwner == Partner.LYOVA,
            onClick = { onSelectOwner(Partner.LYOVA) },
            modifier = Modifier
                .weight(1f)
                .testTag("wishlist_tab_lyova"),
        )
        PartnerWishlistChip(
            partner = Partner.ULYASHA,
            count = ulyashaCount,
            selected = selectedOwner == Partner.ULYASHA,
            onClick = { onSelectOwner(Partner.ULYASHA) },
            modifier = Modifier
                .weight(1f)
                .testTag("wishlist_tab_ulyasha"),
        )
    }
}

@Composable
private fun PartnerWishlistChip(
    partner: Partner,
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        if (partner == Partner.LYOVA) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val borderColor = if (selected) {
        if (partner == Partner.LYOVA) MaterialTheme.colorScheme.secondary.copy(alpha = 0.5f)
        else MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
    } else {
        MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)
    }

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = containerColor,
        border = BorderStroke(if (selected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PartnerAvatar(
                partner = partner,
                size = 34.dp,
                ringColor = borderColor,
                ringWidth = 1.5.dp,
            )
            Spacer(modifier = Modifier.width(10.dp))
            Column {
                Text(
                    text = partner.displayName,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (count == 0) "Пока пусто" else "$count желаний",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun WishlistItemCard(
    item: WishlistItemDoc,
    onEdit: () -> Unit,
    onTogglePurchased: () -> Unit,
    onDeleteConfirmed: () -> Unit,
) {
    val context = LocalContext.current
    var showDeleteDialog by remember { mutableStateOf(false) }
    val owner = Partner.fromStored(item.ownerPartner)
    val priority = WishlistPriority.fromStored(item.priority)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("wishlist_card_${item.id}"),
        shape = RoundedCornerShape(20.dp),
        color = if (item.purchased) {
            MaterialTheme.colorScheme.surfaceContainerLow
        } else {
            MaterialTheme.colorScheme.surfaceContainerLowest
        },
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.65f)),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 6.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Checkbox(
                checked = item.purchased,
                onCheckedChange = { onTogglePurchased() },
                colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.primary),
                modifier = Modifier.testTag("wishlist_check_${item.id}"),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 8.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val priorityBg = when (priority) {
                        WishlistPriority.DREAM -> MaterialTheme.colorScheme.tertiaryContainer
                        WishlistPriority.HIGH -> MaterialTheme.colorScheme.primaryContainer
                        WishlistPriority.NORMAL -> MaterialTheme.colorScheme.secondaryContainer
                    }
                    val priorityFg = when (priority) {
                        WishlistPriority.DREAM -> MaterialTheme.colorScheme.onTertiaryContainer
                        WishlistPriority.HIGH -> MaterialTheme.colorScheme.onPrimaryContainer
                        WishlistPriority.NORMAL -> MaterialTheme.colorScheme.onSecondaryContainer
                    }
                    Surface(shape = RoundedCornerShape(50), color = priorityBg) {
                        Text(
                            text = priority.labelFor(owner),
                            style = MaterialTheme.typography.labelSmall,
                            color = priorityFg,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                    if (item.priceHint.isNotBlank()) {
                        Text(
                            text = item.priceHint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (item.purchased) {
                        Text(
                            text = "· ${stringResource(R.string.wishlist_purchased_label)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDecoration = if (item.purchased) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (item.purchased) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (item.notes.isNotBlank()) {
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = item.notes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (item.link.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Surface(
                        onClick = {
                            runCatching {
                                val uri = Uri.parse(item.link)
                                if (uri.scheme in setOf("http", "https")) {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                                }
                            }
                        },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.OpenInNew,
                                contentDescription = stringResource(R.string.wishlist_open_link),
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(14.dp),
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.wishlist_open_link),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            IconButton(
                onClick = onEdit,
                modifier = Modifier.testTag("wishlist_edit_${item.id}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = stringResource(R.string.cd_edit),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(
                onClick = { showDeleteDialog = true },
                modifier = Modifier.testTag("wishlist_delete_${item.id}"),
            ) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = stringResource(R.string.cd_delete),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Удалить желание?") },
            text = { Text("«${item.title}» будет удалено из вишлиста ${owner.genitiveName}.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteConfirmed()
                        showDeleteDialog = false
                    },
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            },
        )
    }
}

@Composable
fun WishlistEmptyState(
    owner: Partner,
    onAddClick: () -> Unit,
) {
    EmptyStateCard(
        icon = Icons.Rounded.CardGiftcard,
        title = "Вишлист ${owner.genitiveName} пока пуст",
        body = stringResource(R.string.wishlist_empty_body),
        primaryActionLabel = stringResource(R.string.wishlist_add_button),
        onPrimaryAction = onAddClick,
        primaryActionTag = "wishlist_empty_add_button",
    )
}
