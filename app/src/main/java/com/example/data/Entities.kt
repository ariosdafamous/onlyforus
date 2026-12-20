package com.example.data

enum class Partner(val displayName: String, val genitiveName: String) {
    LYOVA("Лёва", "Лёвы"),
    ULYASHA("Ульяша", "Ульяши");

    companion object {
        fun fromStored(value: String?): Partner =
            entries.firstOrNull { it.name == value } ?: LYOVA
    }
}

enum class MoodType(val label: String) {
    IN_LOVE("Влюблён(а)"),
    HAPPY("Радостно"),
    COZY("Уютно"),
    MISS_YOU("Скучаю"),
    HUG_NEEDED("Хочу обнимашек"),
    TIRED("Устал(а)");

    fun labelFor(partner: Partner): String = when (this) {
        IN_LOVE -> if (partner == Partner.LYOVA) "Влюблён" else "Влюблена"
        TIRED -> if (partner == Partner.LYOVA) "Устал" else "Устала"
        else -> label
    }

    companion object {
        fun fromStored(value: String?): MoodType? =
            if (value.isNullOrBlank()) null else entries.firstOrNull { it.name == value }
    }
}

enum class NoteCategory(val label: String) {
    COMPLIMENT("Комплимент"),
    LETTER("Письмо"),
    MISS_YOU("Скучаю"),
    GRATITUDE("Благодарность");

    companion object {
        fun fromStored(value: String?): NoteCategory =
            entries.firstOrNull { it.name == value } ?: COMPLIMENT
    }
}

enum class NotePaperTint(val label: String) {
    CREAM("Крем"),
    PEACH("Персик"),
    BLUSH("Роза"),
    SAGE("Шалфей");

    companion object {
        fun fromStored(value: String?): NotePaperTint =
            entries.firstOrNull { it.name == value } ?: CREAM
    }
}

enum class IdeaCategory(val label: String) {
    DATE("Свидания"),
    HOME("Дома"),
    TRAVEL("Поездки"),
    GIFT("Подарки");

    companion object {
        fun fromStored(value: String?): IdeaCategory =
            entries.firstOrNull { it.name == value } ?: DATE
    }
}
