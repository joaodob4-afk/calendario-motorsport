package com.motorsport.calendario

/**
 * Regra de domínio para identificar sessões de corrida.
 * Compartilhada pela tela de etapas e pelas preferências de notificações.
 */
internal object ClassificadorDeSessoes {
    fun ehCorrida(nome: String): Boolean {
        val original = Formatacao.normalizar(nome)
        if (original.startsWith("race control")) return false

        // Algumas fontes (principalmente NASCAR) entregam nomes em inglês.
        // A tradução é usada só para classificar; o nome original permanece intacto.
        val normalizado = Formatacao.normalizar(TraducaoDeSessoes.paraPortugues(nome))
        return normalizado.startsWith("corrida") ||
            original.contains("e-prix unleashed") ||
            original.contains("e prix unleashed")
    }
}
