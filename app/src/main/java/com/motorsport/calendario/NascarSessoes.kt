package com.motorsport.calendario

import java.text.Normalizer
import java.util.Locale

/** Mantém visíveis apenas as sessões esportivas principais das três séries NASCAR. */
internal object NascarSessoes {
    fun deveExibir(nome: String): Boolean {
        val normalizado = Normalizer.normalize(nome.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)

        return normalizado.startsWith("practice") ||
            normalizado.startsWith("treino") ||
            normalizado.startsWith("qualifying") ||
            normalizado.startsWith("classificacao") ||
            Regex("^race(?:\\\\s+\\\\d+)?$").matches(normalizado) ||
            Regex("^corrida(?:\\\\s+\\\\d+)?$").matches(normalizado)
    }
}
