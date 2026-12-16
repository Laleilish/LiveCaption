package com.livecaption.app

enum class CaptionColor(
    val id: String,
    val displayName: String,
    val colorInt: Int
) {
    WHITE("white", "Putih", 0xFFFFFFFF.toInt()),
    YELLOW("yellow", "Kuning", 0xFFFFE14D.toInt()),
    CYAN("cyan", "Biru", 0xFF7DD3FC.toInt()),
    MINT("mint", "Hijau", 0xFF86EFAC.toInt()),
    PINK("pink", "Merah Muda", 0xFFFDA4AF.toInt()),
    AMBER("amber", "Oranye", 0xFFFDBA74.toInt());

    companion object {
        fun fromId(id: String?): CaptionColor {
            return entries.firstOrNull { it.id == id } ?: WHITE
        }
    }
}
