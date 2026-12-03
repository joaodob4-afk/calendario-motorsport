package com.motorsport.calendario

import java.text.Normalizer
import java.util.Locale

/** Mantém visíveis apenas as sessões esportivas principais das três séries NASCAR. */
internal object NascarSessoes {
    enum class Tipo {
        TREINO,
        TREINO_E_CLASSIFICACAO,
        CLASSIFICACAO,
        CORRIDA,
        CORRIDA_CLASSIFICATORIA,
        OUTRA
    }

    private fun normalizar(nome: String): String =
        Normalizer.normalize(nome.trim(), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)

    fun tipo(nome: String): Tipo {
        val normalizado = normalizar(nome)
        return when {
            normalizado == "practice / qualifying" -> Tipo.TREINO_E_CLASSIFICACAO
            Regex("^practice(?:\\s+\\d+)?(?:\\s*\\(impound\\))?$").matches(normalizado) ||
                Regex("^treino(?:\\s+livre)?(?:\\s+\\d+)?$").matches(normalizado) -> Tipo.TREINO
            Regex("^qualifying\\s+race\\s+\\d+$").matches(normalizado) -> Tipo.CORRIDA_CLASSIFICATORIA
            Regex("^qualifying(?:\\s*\\(impound\\))?$").matches(normalizado) ||
                Regex("^classificacao(?:\\s+\\d+)?$").matches(normalizado) -> Tipo.CLASSIFICACAO
            Regex("^(?:race|corrida)(?:\\s+\\d+)?$").matches(normalizado) -> Tipo.CORRIDA
            else -> Tipo.OUTRA
        }
    }

    fun numero(nome: String): String =
        Regex("^(?:practice|race|corrida)\\s+(\\d+)$", RegexOption.IGNORE_CASE)
            .find(nome.trim())?.groupValues?.get(1).orEmpty()

    fun deveExibir(nome: String): Boolean = tipo(nome) != Tipo.OUTRA
}
