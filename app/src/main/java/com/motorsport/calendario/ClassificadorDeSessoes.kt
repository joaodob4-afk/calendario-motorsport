package com.motorsport.calendario

/**
 * Classifica nomes de sessões independentemente do fluxo que os consome.
 *
 * A mesma regra é usada pelo filtro de etapas (para determinar o fim do evento)
 * e pelas preferências de notificações (modo "somente corridas").
 */
internal object ClassificadorDeSessoes {

    fun ehCorrida(nome: String): Boolean {
        val original = Formatacao.normalizar(nome)
        if (original.startsWith("race control")) return false

        // Algumas fontes (principalmente NASCAR) entregam os nomes em inglês.
        // A tradução é usada apenas para classificar; o nome original não é alterado.
        val normalizado = Formatacao.normalizar(TraducaoDeSessoes.paraPortugues(nome))
        return normalizado.startsWith("corrida") ||
            original.contains("e-prix unleashed") ||
            original.contains("e prix unleashed")
    }
}
