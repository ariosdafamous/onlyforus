package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CardGiftcard
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.GameDoc
import com.example.data.GamePlatform
import com.example.data.GameStatus
import com.example.data.GeneratedGameSuggestion
import com.example.data.Partner
import com.example.data.WishlistItemDoc
import com.example.data.WishlistPriority
import com.example.ui.AiGamesUiState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddWishlistItemSheet(
    defaultOwner: Partner,
    initialItem: WishlistItemDoc? = null,
    onSave: (
        owner: Partner,
        title: String,
        notes: String,
        link: String,
        priceHint: String,
        priority: WishlistPriority,
        initialItem: WishlistItemDoc?,
    ) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var owner by remember(initialItem) {
        mutableStateOf(initialItem?.let { Partner.fromStored(it.ownerPartner) } ?: defaultOwner)
    }
    var title by remember(initialItem) { mutableStateOf(initialItem?.title.orEmpty()) }
    var notes by remember(initialItem) { mutableStateOf(initialItem?.notes.orEmpty()) }
    var link by remember(initialItem) { mutableStateOf(initialItem?.link.orEmpty()) }
    var priceHint by remember(initialItem) { mutableStateOf(initialItem?.priceHint.orEmpty()) }
    var priority by remember(initialItem) {
        mutableStateOf(initialItem?.let { WishlistPriority.fromStored(it.priority) } ?: WishlistPriority.HIGH)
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
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.CardGiftcard,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = if (initialItem == null) {
                        stringResource(R.string.wishlist_new_title)
                    } else {
                        "Редактировать желание"
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Partner.entries.forEach { partner ->
                    FilterChip(
                        selected = owner == partner,
                        onClick = { owner = partner },
                        leadingIcon = { PartnerAvatar(partner = partner, size = 20.dp) },
                        label = { Text("Для ${partner.genitiveName}") },
                        modifier = Modifier.testTag("wishlist_owner_${partner.name.lowercase()}"),
                    )
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(100) },
                label = { Text("Что хочется?") },
                placeholder = { Text("Например, виниловый проигрыватель") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("wishlist_title_input"),
            )

            OutlinedTextField(
                value = priceHint,
                onValueChange = { priceHint = it.take(40) },
                label = { Text("Ориентир по цене (необязательно)") },
                placeholder = { Text("Например, ~3 500 ₽") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = link,
                onValueChange = { link = it.take(300) },
                label = { Text("Ссылка (необязательно)") },
                placeholder = { Text("https://...") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it.take(240) },
                label = { Text("Детали: размер, цвет, повод") },
                minLines = 2,
                maxLines = 4,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                WishlistPriority.entries.forEach { p ->
                    FilterChip(
                        selected = priority == p,
                        onClick = { priority = p },
                        label = { Text(p.labelFor(owner)) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    onSave(owner, title, notes, link, priceHint, priority, initialItem)
                    onDismiss()
                },
                enabled = title.trim().isNotEmpty(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("wishlist_save_button"),
            ) {
                Text(if (initialItem == null) stringResource(R.string.action_save) else "Сохранить изменения")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AddGameSheet(
    defaultStatus: GameStatus,
    onSave: (title: String, platform: GamePlatform, genre: String, coop: Boolean, status: GameStatus, rating: Int, review: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var title by remember { mutableStateOf("") }
    var genre by remember { mutableStateOf("") }
    var platform by remember { mutableStateOf(GamePlatform.PC) }
    var coop by remember { mutableStateOf(true) }
    var status by remember { mutableStateOf(defaultStatus) }
    var rating by remember { mutableIntStateOf(5) }
    var review by remember { mutableStateOf("") }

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
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.SportsEsports,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = "Добавить игру",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GameStatus.entries.forEach { st ->
                    FilterChip(
                        selected = status == st,
                        onClick = { status = st },
                        label = { Text(st.label) },
                        modifier = Modifier.testTag("game_status_${st.name.lowercase()}"),
                    )
                }
            }

            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(100) },
                label = { Text("Название игры") },
                placeholder = { Text("Например, It Takes Two") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("game_title_input"),
            )

            OutlinedTextField(
                value = genre,
                onValueChange = { genre = it.take(50) },
                label = { Text("Жанр (необязательно)") },
                placeholder = { Text("Приключение, платформер, RPG…") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                GamePlatform.entries.forEach { p ->
                    FilterChip(
                        selected = platform == p,
                        onClick = { platform = p },
                        label = { Text(p.label) },
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "Кооп / играем вдвоём",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    Switch(
                        checked = coop,
                        onCheckedChange = { coop = it },
                    )
                }
            }

            if (status == GameStatus.COMPLETED) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "Ваша оценка",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    StarRatingPicker(rating = rating, onRatingChange = { rating = it })
                    OutlinedTextField(
                        value = review,
                        onValueChange = { review = it.take(400) },
                        label = { Text("Впечатления (необязательно)") },
                        placeholder = { Text("Чем запомнилась игра?") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
            Button(
                onClick = {
                    onSave(
                        title,
                        platform,
                        genre,
                        coop,
                        status,
                        if (status == GameStatus.COMPLETED) rating else 0,
                        if (status == GameStatus.COMPLETED) review else "",
                    )
                    onDismiss()
                },
                enabled = title.trim().isNotEmpty(),
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("game_save_button"),
            ) {
                Text(stringResource(R.string.action_save))
            }
        }
    }
}

@Composable
fun CompleteGameDialog(
    game: GameDoc,
    onConfirm: (rating: Int, review: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var rating by remember(game.id) { mutableIntStateOf(if (game.rating in 1..5) game.rating else 5) }
    var review by remember(game.id) { mutableStateOf(game.review) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (game.status == GameStatus.COMPLETED.name) "Оценка игры" else "Ура, прошли игру!",
                style = MaterialTheme.typography.headlineSmall,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = game.title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                StarRatingPicker(rating = rating, onRatingChange = { rating = it })
                OutlinedTextField(
                    value = review,
                    onValueChange = { review = it.take(400) },
                    label = { Text("Впечатления (необязательно)") },
                    minLines = 2,
                    maxLines = 4,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    onConfirm(rating, review)
                    onDismiss()
                },
                shape = RoundedCornerShape(50),
            ) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    )
}

@Composable
private fun StarRatingPicker(
    rating: Int,
    onRatingChange: (Int) -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (star in 1..5) {
            IconButton(onClick = { onRatingChange(star) }) {
                Icon(
                    imageVector = if (star <= rating) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                    contentDescription = "Оценка $star из 5",
                    tint = if (star <= rating) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outline,
                    modifier = Modifier.size(30.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun AiGamesSheet(
    state: AiGamesUiState,
    onGenerate: (moodHint: String, preferredPlatform: GamePlatform?, coopOnly: Boolean) -> Unit,
    onSaveGame: (GeneratedGameSuggestion) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var moodHint by remember { mutableStateOf("") }
    var selectedPlatform by remember { mutableStateOf<GamePlatform?>(null) }
    var coopOnly by remember { mutableStateOf(true) }
    val savedKeys = remember { mutableStateListOf<String>() }

    val quickMoods = remember {
        listOf(
            "Уютный вечер",
            "Сильный сюжет",
            "Платформер",
            "Головоломки",
            "Инди",
            "Посмеяться",
        )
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
                .padding(bottom = 28.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Rounded.AutoAwesome,
                    contentDescription = stringResource(R.string.cd_ai_sparkle),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = stringResource(R.string.games_ai_sheet_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.games_ai_sheet_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(modifier = Modifier.height(14.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                FilterChip(
                    selected = coopOnly,
                    onClick = { coopOnly = !coopOnly },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Groups,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text("Кооп / вдвоём") },
                )
                FilterChip(
                    selected = selectedPlatform == null,
                    onClick = { selectedPlatform = null },
                    label = { Text("Любая") },
                )
                GamePlatform.entries.forEach { p ->
                    FilterChip(
                        selected = selectedPlatform == p,
                        onClick = { selectedPlatform = p },
                        label = { Text(p.label) },
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = moodHint,
                onValueChange = { moodHint = it.take(140) },
                label = { Text("Во что тянет поиграть? (необязательно)") },
                placeholder = { Text("Например, несложная игра на пару вечеров") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("ai_games_hint_input"),
            )

            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                quickMoods.forEach { chip ->
                    Surface(
                        onClick = {
                            moodHint = if (moodHint.isBlank()) chip else "$moodHint, $chip".take(140)
                        },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.height(48.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = chip,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))
            Button(
                onClick = {
                    savedKeys.clear()
                    onGenerate(moodHint, selectedPlatform, coopOnly)
                },
                enabled = state !is AiGamesUiState.Loading,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("ai_games_generate_button"),
            ) {
                if (state is AiGamesUiState.Loading) {
                    CircularProgressIndicator(
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(stringResource(R.string.games_ai_loading))
                } else {
                    Icon(
                        imageVector = Icons.Rounded.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.games_ai_generate))
                }
            }

            when (state) {
                is AiGamesUiState.Error -> {
                    Spacer(modifier = Modifier.height(14.dp))
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ErrorOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = state.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                            )
                        }
                    }
                }

                is AiGamesUiState.Success -> {
                    Spacer(modifier = Modifier.height(18.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.games.forEachIndexed { index, game ->
                            val key = "${game.title}|${game.platform.name}"
                            val isSaved = key in savedKeys
                            Surface(
                                shape = RoundedCornerShape(20.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                                border = BorderStroke(
                                    1.dp,
                                    MaterialTheme.colorScheme.outline.copy(alpha = 0.7f),
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("ai_generated_game_$index"),
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = buildString {
                                            append(game.platform.label)
                                            if (game.genre.isNotBlank()) append(" · ${game.genre}")
                                            if (game.coop) append(" · Кооп")
                                        },
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = game.title,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (game.pitch.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = game.pitch,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    Spacer(modifier = Modifier.height(12.dp))
                                    FilledTonalButton(
                                        onClick = {
                                            if (!isSaved) {
                                                savedKeys.add(key)
                                                onSaveGame(game)
                                            }
                                        },
                                        enabled = !isSaved,
                                        shape = RoundedCornerShape(50),
                                        modifier = Modifier
                                            .height(48.dp)
                                            .testTag("ai_save_game_$index"),
                                    ) {
                                        Icon(
                                            imageVector = if (isSaved) Icons.Rounded.Check else Icons.Rounded.Add,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (isSaved) {
                                                stringResource(R.string.games_ai_saved)
                                            } else {
                                                stringResource(R.string.games_ai_save)
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                AiGamesUiState.Idle, AiGamesUiState.Loading -> Unit
            }
        }
    }
}
