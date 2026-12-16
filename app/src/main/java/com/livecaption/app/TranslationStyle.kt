package com.livecaption.app

enum class TranslationStyle(
    val id: String,
    val displayName: String
) {
    FANSUB("fansub", "Santai / Fansub"),
    NATURAL("natural", "Natural"),
    FORMAL("formal", "Formal"),
    EXPLICIT("explicit", "Eksplisit"),
    CUSTOM("custom", "Custom");

    companion object {
        fun fromId(id: String?): TranslationStyle {
            return entries.firstOrNull { it.id == id } ?: FANSUB
        }
    }
}
