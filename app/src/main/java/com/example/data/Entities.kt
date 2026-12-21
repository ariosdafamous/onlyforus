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
    SHARED("Общая заметка"),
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
    GIFT("Подарки"),
    INTIMATE("18+ для двоих");

    companion object {
        fun fromStored(value: String?): IdeaCategory =
            entries.firstOrNull { it.name == value } ?: DATE
    }
}

enum class WishlistPriority(val label: String) {
    DREAM("Мечта"),
    HIGH("Очень хочу"),
    NORMAL("Буду рад(а)");

    fun labelFor(owner: Partner): String = when (this) {
        NORMAL -> if (owner == Partner.LYOVA) "Буду рад" else "Буду рада"
        else -> label
    }

    companion object {
        fun fromStored(value: String?): WishlistPriority =
            entries.firstOrNull { it.name == value } ?: NORMAL
    }
}

enum class GamePlatform(val label: String) {
    PC("ПК"),
    PS("PlayStation"),
    SWITCH("Switch"),
    XBOX("Xbox"),
    MOBILE("Телефон"),
    OTHER("Другое");

    companion object {
        fun fromStored(value: String?): GamePlatform =
            entries.firstOrNull { it.name == value } ?: PC
    }
}

enum class GameStatus(val label: String) {
    WANT_TO_PLAY("Хотим сыграть"),
    COMPLETED("Пройденные");

    companion object {
        fun fromStored(value: String?): GameStatus =
            entries.firstOrNull { it.name == value } ?: WANT_TO_PLAY
    }
}
