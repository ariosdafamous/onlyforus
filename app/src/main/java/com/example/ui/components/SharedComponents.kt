package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Cake
import androidx.compose.material.icons.rounded.Coffee
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.SentimentSatisfied
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.VolunteerActivism
import androidx.compose.material.icons.rounded.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.MoodType
import com.example.data.PartnerAvatars
import com.example.data.NotePaperTint
import com.example.data.Partner
import com.example.ui.theme.NoteBlush
import com.example.ui.theme.NoteBlushDark
import com.example.ui.theme.NoteCream
import com.example.ui.theme.NoteCreamDark
import com.example.ui.theme.NotePeach
import com.example.ui.theme.NotePeachDark
import com.example.ui.theme.NoteSage
import com.example.ui.theme.NoteSageDark

val LocalPartnerAvatarKeys = staticCompositionLocalOf<Map<Partner, String>> { emptyMap() }

@Composable
fun PartnerAvatar(
    partner: Partner,
    size: Dp,
    modifier: Modifier = Modifier,
    ringColor: Color? = null,
    ringWidth: Dp = 2.dp,
    avatarKey: String? = null,
) {
    val drawableRes = when (partner) {
        Partner.LYOVA -> R.drawable.img_avatar_lyova
        Partner.ULYASHA -> R.drawable.img_avatar_ulyasha
    }
    val contentDesc = when (partner) {
        Partner.LYOVA -> stringResource(R.string.cd_avatar_lyova)
        Partner.ULYASHA -> stringResource(R.string.cd_avatar_ulyasha)
    }
    val selectedKey = PartnerAvatars.sanitizeKey(
        avatarKey ?: LocalPartnerAvatarKeys.current[partner],
    )

    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .then(
                if (ringColor != null) {
                    Modifier.border(ringWidth, ringColor, CircleShape)
                } else {
                    Modifier
                },
            )
            .background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentAlignment = Alignment.Center,
    ) {
        if (selectedKey == "default") {
            Image(
                painter = painterResource(drawableRes),
                contentDescription = contentDesc,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Text(
                text = PartnerAvatars.emojiFor(selectedKey),
                fontSize = (size.value * 0.52f).sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
fun AuthorSwitchChip(
    activePartner: Partner,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        tonalElevation = 1.dp,
        modifier = modifier.testTag("author_switch_button"),
    ) {
        Row(
            modifier = Modifier
                .padding(start = 8.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PartnerAvatar(
                partner = activePartner,
                size = 32.dp,
                ringColor = if (activePartner == Partner.LYOVA) {
                    MaterialTheme.colorScheme.secondary
                } else {
                    MaterialTheme.colorScheme.primary
                },
                ringWidth = 1.5.dp,
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = activePartner.displayName,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(modifier = Modifier.width(2.dp))
            Icon(
                imageVector = Icons.Rounded.KeyboardArrowDown,
                contentDescription = stringResource(R.string.cd_switch_profile),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

fun moodIcon(mood: MoodType): ImageVector = when (mood) {
    MoodType.IN_LOVE -> Icons.Rounded.Favorite
    MoodType.HAPPY -> Icons.Rounded.WbSunny
    MoodType.COZY -> Icons.Rounded.Coffee
    MoodType.MISS_YOU -> Icons.Rounded.AutoAwesome
    MoodType.HUG_NEEDED -> Icons.Rounded.VolunteerActivism
    MoodType.TIRED -> Icons.Rounded.Bedtime
}

@Composable
fun moodTint(mood: MoodType): Color = when (mood) {
    MoodType.IN_LOVE -> MaterialTheme.colorScheme.primary
    MoodType.HAPPY -> MaterialTheme.colorScheme.tertiary
    MoodType.COZY -> MaterialTheme.colorScheme.secondary
    MoodType.MISS_YOU -> MaterialTheme.colorScheme.primary
    MoodType.HUG_NEEDED -> MaterialTheme.colorScheme.primary
    MoodType.TIRED -> MaterialTheme.colorScheme.secondary
}

@Composable
fun notePaperColor(tint: NotePaperTint): Color {
    val dark = isSystemInDarkTheme()
    return when (tint) {
        NotePaperTint.CREAM -> if (dark) NoteCreamDark else NoteCream
        NotePaperTint.PEACH -> if (dark) NotePeachDark else NotePeach
        NotePaperTint.BLUSH -> if (dark) NoteBlushDark else NoteBlush
        NotePaperTint.SAGE -> if (dark) NoteSageDark else NoteSage
    }
}

fun specialDateIcon(key: String): ImageVector = when (key) {
    "CAKE" -> Icons.Rounded.Cake
    "FLIGHT" -> Icons.Rounded.Flight
    "HOME" -> Icons.Rounded.Home
    "STAR" -> Icons.Rounded.Star
    else -> Icons.Rounded.Favorite
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    primaryActionLabel: String? = null,
    onPrimaryAction: (() -> Unit)? = null,
    primaryActionTag: String = "empty_state_action",
    secondaryActionLabel: String? = null,
    onSecondaryAction: (() -> Unit)? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(28.dp),
                )
            }
            Spacer(modifier = Modifier.height(16.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            if (primaryActionLabel != null && onPrimaryAction != null) {
                Spacer(modifier = Modifier.height(20.dp))
                Button(
                    onClick = onPrimaryAction,
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag(primaryActionTag),
                ) {
                    Text(
                        text = primaryActionLabel,
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
            if (secondaryActionLabel != null && onSecondaryAction != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Surface(
                    onClick = onSecondaryAction,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("empty_state_secondary_action"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SentimentSatisfied,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = secondaryActionLabel,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}
