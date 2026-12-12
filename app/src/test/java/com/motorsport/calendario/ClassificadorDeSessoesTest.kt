package com.motorsport.calendario

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassificadorDeSessoesTest {

    @Test
    fun reconheceCorridasEmPortuguesEIngles() {
        listOf(
            "Corrida", "Corrida 1", "Corrida Sprint", "Corrida Feature 2",
            "Race", "Race 1", "Sprint Race", "Feature Race",
            "Qualifying Race 1", "Qualifying Race 2",
            "E-Prix Unleashed (Rodada 8)"
        ).forEach { assertTrue("Deveria reconhecer: $it", ClassificadorDeSessoes.ehCorrida(it)) }
    }

    @Test
    fun naoConfundeTreinosClassificacoesOuRaceControlComCorridas() {
        listOf(
            "Treino Livre 1", "Practice", "Classificação", "Qualifying",
            "Warm-up", "Pre-Race Show", "Competição de Pit Stop",
            "Fast Friday", "Race Control"
        ).forEach { assertFalse("Não deveria reconhecer: $it", ClassificadorDeSessoes.ehCorrida(it)) }
    }

    @Test
    fun classificacaoNaoModificaONomeOriginal() {
        val nome = "Qualifying Race 1"
        ClassificadorDeSessoes.ehCorrida(nome)
        assertTrue(nome == "Qualifying Race 1")
    }
}
