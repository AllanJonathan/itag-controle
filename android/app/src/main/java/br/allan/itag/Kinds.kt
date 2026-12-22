package br.allan.itag

import androidx.compose.ui.graphics.Color

/** Tipos de objeto onde a tag pode estar presa. */
data class Kind(val id: String, val emoji: String, val label: String)

object Kinds {
    val all = listOf(
        Kind("chaves", "🔑", "Chaves"),
        Kind("bolsa", "👜", "Bolsa"),
        Kind("carteira", "👛", "Carteira"),
        Kind("mochila", "🎒", "Mochila"),
        Kind("mala", "🧳", "Mala"),
        Kind("pet", "🐶", "Pet"),
        Kind("carro", "🚗", "Carro"),
        Kind("moto", "🏍️", "Moto"),
        Kind("bike", "🚲", "Bicicleta"),
        Kind("controle", "🎮", "Controle"),
        Kind("guarda-chuva", "☂️", "Guarda-chuva"),
        Kind("outro", "📍", "Outro"),
    )
    fun of(id: String?) = all.firstOrNull { it.id == id } ?: all.last()
    /** Nome padrão sugerido pelo tipo (só aplicado se o usuário ainda não escolheu um nome próprio). */
    fun isDefaultName(name: String) = name.isBlank() || name.equals("iTAG", true) || name.equals("Tag", true) ||
        name.startsWith("iTAG", true) || all.any { it.label == name }
}

object TagColors {
    val all = listOf(
        Color(0xFFE0462B), // tijolo
        Color(0xFFF2A33A), // âmbar
        Color(0xFF2FA36B), // verde
        Color(0xFF1F8A8A), // petróleo
        Color(0xFF2F7BF6), // azul
        Color(0xFF5B4BB7), // violeta
        Color(0xFFE0559B), // rosa
        Color(0xFF6B6259), // grafite
    )
    fun of(i: Int) = all[i.mod(all.size)]
}
