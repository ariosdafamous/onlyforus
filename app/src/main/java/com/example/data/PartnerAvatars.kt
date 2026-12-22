package com.example.data

data class PartnerAvatarOption(
    val key: String,
    val emoji: String,
    val label: String,
)

object PartnerAvatars {
    val options = listOf(
        PartnerAvatarOption("default", "💗", "Родной"),
        PartnerAvatarOption("cat", "🐱", "Котик"),
        PartnerAvatarOption("fox", "🦊", "Лис"),
        PartnerAvatarOption("bear", "🐻", "Мишка"),
        PartnerAvatarOption("bunny", "🐰", "Зайка"),
        PartnerAvatarOption("panda", "🐼", "Панда"),
        PartnerAvatarOption("frog", "🐸", "Лягушка"),
        PartnerAvatarOption("dog", "🐶", "Пёсик"),
        PartnerAvatarOption("ghost", "👻", "Привидение"),
        PartnerAvatarOption("alien", "👽", "Пришелец"),
        PartnerAvatarOption("cherry", "🍒", "Вишенки"),
        PartnerAvatarOption("star", "⭐", "Звезда"),
    )

    fun sanitizeKey(value: String?): String =
        options.firstOrNull { it.key == value }?.key ?: "default"

    fun emojiFor(value: String?): String =
        options.firstOrNull { it.key == sanitizeKey(value) }?.emoji ?: options.first().emoji
}
