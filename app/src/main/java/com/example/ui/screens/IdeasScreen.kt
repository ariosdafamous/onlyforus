package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FavoriteBorder
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DateIdeaDoc
import com.example.data.IdeaCategory
import com.example.data.Partner
import com.example.data.WishlistItemDoc
import com.example.ui.CoupleUiState
import com.example.ui.IdeasSubTab
import com.example.ui.components.AuthorSwitchChip
import com.example.ui.components.EmptyStateCard
import com.example.ui.components.PartnerAvatar

@Composable
fun IdeasScreen(
    uiState: CoupleUiState,
    onSwitchProfileClick: () -> Unit,
    onSelectSubTab: (IdeasSubTab) -> Unit,
    onSelectWishlistOwner: (Partner) -> Unit,
    onAddWishlistClick: () -> Unit,
    onEditWishlistItem: (WishlistItemDoc) -> Unit,
    onToggleWishlistPurchased: (WishlistItemDoc) -> Unit,
    onDeleteWishlistItem: (String) -> Unit,
    onSelectCategory: (IdeaCategory?) -> Unit,
    onAddIdeaClick: () -> Unit,
    onOpenAiIdeas: () -> Unit,
    onLoadStarterPack: () -> Unit,
    onLoadIntimatePack: () -> Unit,
    onPickRandomIdea: () -> Unit,
    onDismissSpotlight: () -> Unit,
    onToggleDone: (DateIdeaDoc) -> Unit,
    onToggleFavorite: (DateIdeaDoc) -> Unit,
    onDeleteIdea: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val filteredIdeas = uiState.filteredIdeas
    val totalCount = uiState.ideas.size
    val doneCount = uiState.completedIdeasCount
    val filteredWishlist = uiState.filteredWishlist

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
                        text = stringResource(R.string.ideas_title),
                        style = MaterialTheme.typography.headlineLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    Text(
                        text = if (uiState.ideasSubTab == IdeasSubTab.WISHLIST) {
                            "Вишлисты Лёвы и Ульяши"
                        } else {
                            stringResource(R.string.ideas_subtitle)
                        },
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

        // Sub-tab switcher: Свидания | Вишлист
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                IdeasSubTab.entries.forEach { tab ->
                    FilterChip(
                        selected = uiState.ideasSubTab == tab,
                        onClick = { onSelectSubTab(tab) },
                        label = {
                            val label = if (tab == IdeasSubTab.WISHLIST) {
                                val totalWishes = uiState.lyovaWishlistCount + uiState.ulyashaWishlistCount
                                if (totalWishes > 0) "${tab.label} ($totalWishes)" else tab.label
                            } else {
                                tab.label
                            }
                            Text(label)
                        },
                        modifier = Modifier.testTag("ideas_subtab_${tab.name.lowercase()}"),
                    )
                }
            }
        }

        if (uiState.ideasSubTab == IdeasSubTab.WISHLIST) {
            item {
                WishlistOwnerSwitcher(
                    selectedOwner = uiState.wishlistOwner,
                    lyovaCount = uiState.lyovaWishlistCount,
                    ulyashaCount = uiState.ulyashaWishlistCount,
                    onSelectOwner = onSelectWishlistOwner,
                )
            }
            if (filteredWishlist.isEmpty()) {
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    WishlistEmptyState(
                        owner = uiState.wishlistOwner,
                        onAddClick = onAddWishlistClick,
                    )
                }
            } else {
                items(items = filteredWishlist, key = { it.id }) { item ->
                    WishlistItemCard(
                        item = item,
                        onEdit = { onEditWishlistItem(item) },
                        onTogglePurchased = { onToggleWishlistPurchased(item) },
                        onDeleteConfirmed = { onDeleteWishlistItem(item.id) },
                    )
                }
            }
            return@LazyColumn
        }

        // Cozy Banner with progress and random picker
        item {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                tonalElevation = 1.dp,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(156.dp),
                ) {
                    Image(
                        painter = painterResource(R.drawable.img_cozy_dates),
                        contentDescription = stringResource(R.string.cd_cozy_dates_banner),
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colors = listOf(
                                        Color(0xD92B211E),
                                        Color(0x992B211E),
                                        Color(0x332B211E),
                                    ),
                                ),
                            ),
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column {
                            Text(
                                text = if (totalCount == 0) {
                                    "Копилка свиданий"
                                } else {
                                    "Выполнено $doneCount из $totalCount"
                                },
                                style = MaterialTheme.typography.headlineSmall,
                                color = Color.White,
                            )
                            if (totalCount > 0) {
                                Spacer(modifier = Modifier.height(8.dp))
                                LinearProgressIndicator(
                                    progress = { doneCount.toFloat() / totalCount.toFloat() },
                                    color = MaterialTheme.colorScheme.tertiary,
                                    trackColor = Color.White.copy(alpha = 0.28f),
                                    modifier = Modifier
                                        .fillMaxWidth(0.65f)
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(50)),
                                )
                            } else {
                                Text(
                                    text = "Сохраняйте планы на уютные вечера",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color.White.copy(alpha = 0.88f),
                                )
                            }
                        }

                        Button(
                            onClick = onPickRandomIdea,
                            enabled = uiState.ideas.any { !it.done },
                            shape = RoundedCornerShape(50),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.White,
                                contentColor = Color(0xFF2B211E),
                                disabledContainerColor = Color.White.copy(alpha = 0.45f),
                                disabledContentColor = Color(0xFF2B211E).copy(alpha = 0.6f),
                            ),
                            modifier = Modifier
                                .height(48.dp)
                                .testTag("random_idea_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Casino,
                                contentDescription = stringResource(R.string.cd_random_idea),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.ideas_random_button))
                        }
                    }
                }
            }
        }

        // AI Date Idea Picker Card
        item {
            Surface(
                onClick = onOpenAiIdeas,
                shape = RoundedCornerShape(22.dp),
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.secondary.copy(alpha = 0.25f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("open_ai_ideas_card"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = stringResource(R.string.cd_ai_sparkle),
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(24.dp),
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.ai_ideas_card_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Text(
                            text = stringResource(R.string.ai_ideas_card_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        }

        // Random Idea Spotlight
        item {
            AnimatedVisibility(
                visible = uiState.spotlightIdea != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically(),
            ) {
                uiState.spotlightIdea?.let { chosen ->
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("spotlight_idea_card"),
                        shape = RoundedCornerShape(22.dp),
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.4f)),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onTertiaryContainer,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Идея на сегодня",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                Text(
                                    text = chosen.title,
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                                if (chosen.details.isNotBlank()) {
                                    Text(
                                        text = chosen.details,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f),
                                    )
                                }
                            }
                            IconButton(onClick = onDismissSpotlight) {
                                Icon(
                                    imageVector = Icons.Rounded.Close,
                                    contentDescription = stringResource(R.string.cd_close),
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer,
                                )
                            }
                        }
                    }
                }
            }
        }

        // Category Filters
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = uiState.ideaFilter == null,
                    onClick = { onSelectCategory(null) },
                    label = { Text(stringResource(R.string.filter_all)) },
                    modifier = Modifier.testTag("idea_filter_all"),
                )
                IdeaCategory.entries.forEach { cat ->
                    FilterChip(
                        selected = uiState.ideaFilter == cat,
                        onClick = { onSelectCategory(cat) },
                        label = { Text(cat.label) },
                        modifier = Modifier.testTag("idea_filter_${cat.name.lowercase()}"),
                    )
                }
            }
        }

        if (filteredIdeas.isEmpty()) {
            item {
                Spacer(modifier = Modifier.height(8.dp))
                val isIntimateTab = uiState.ideaFilter == IdeaCategory.INTIMATE
                EmptyStateCard(
                    icon = Icons.Rounded.AutoAwesome,
                    title = if (isIntimateTab) "Идеи 18+ для двоих" else stringResource(R.string.ideas_empty_title),
                    body = if (isIntimateTab) {
                        "Чувственные и романтичные идеи только для вас двоих — добавьте готовую подборку или свои."
                    } else {
                        stringResource(R.string.ideas_empty_body)
                    },
                    primaryActionLabel = if (isIntimateTab) {
                        "Добавить подборку 18+"
                    } else {
                        stringResource(R.string.ideas_new_title)
                    },
                    onPrimaryAction = if (isIntimateTab) onLoadIntimatePack else onAddIdeaClick,
                    primaryActionTag = if (isIntimateTab) "ideas_load_intimate_button" else "ideas_empty_add_button",
                    secondaryActionLabel = if (isIntimateTab) {
                        stringResource(R.string.ideas_new_title)
                    } else if (totalCount == 0) {
                        stringResource(R.string.ideas_load_pack)
                    } else null,
                    onSecondaryAction = if (isIntimateTab) {
                        onAddIdeaClick
                    } else if (totalCount == 0) {
                        onLoadStarterPack
                    } else null,
                )
            }
        } else {
            items(items = filteredIdeas, key = { it.id }) { idea ->
                IdeaCard(
                    idea = idea,
                    onToggleDone = { onToggleDone(idea) },
                    onToggleFavorite = { onToggleFavorite(idea) },
                    onDelete = { onDeleteIdea(idea.id) },
                )
            }
        }
    }
}

@Composable
private fun IdeaCard(
    idea: DateIdeaDoc,
    onToggleDone: () -> Unit,
    onToggleFavorite: () -> Unit,
    onDelete: () -> Unit,
) {
    val author = Partner.fromStored(idea.author)
    val category = IdeaCategory.fromStored(idea.category)

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("idea_card_${idea.id}"),
        shape = RoundedCornerShape(20.dp),
        color = if (idea.done) {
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
                checked = idea.done,
                onCheckedChange = { onToggleDone() },
                colors = CheckboxDefaults.colors(checkedColor = MaterialTheme.colorScheme.secondary),
                modifier = Modifier.testTag("idea_check_${idea.id}"),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 8.dp),
            ) {
                Text(
                    text = idea.title,
                    style = MaterialTheme.typography.titleMedium.copy(
                        textDecoration = if (idea.done) TextDecoration.LineThrough else TextDecoration.None,
                    ),
                    color = if (idea.done) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                if (idea.details.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = idea.details,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    PartnerAvatar(partner = author, size = 20.dp)
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "${author.displayName} · ${category.label}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onToggleFavorite) {
                Icon(
                    imageVector = if (idea.favorite) Icons.Rounded.Favorite else Icons.Rounded.FavoriteBorder,
                    contentDescription = stringResource(R.string.cd_toggle_favorite),
                    tint = if (idea.favorite) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = onDelete) {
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
