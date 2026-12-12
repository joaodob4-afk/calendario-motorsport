package com.motorsport.calendario

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClassificadorDeSessoesTest {
    @Test
    fun reconheceCorridasEmPortuguesEIngles() {
        listOf(
            "Corrida", "Corrida 1", "Corrida Sprint", "Corrida Principal",
            "Race", "Race 1", "Sprint Race", "Feature Race",
            "Qualifying Race 1", "E-Prix Unleashed (Round 8)"
        ).forEach { assertTrue("Deveria reconhecer: $it", ClassificadorDeSessoes.ehCorrida(it)) }
    }

    @Test
    fun naoConfundeTreinosClassificacoesOuRaceControlComCorridas() {
        listOf(
            "Treino Livre 1", "Practice", "Classificação", "Qualifying",
            "Warm-up", "Pre-Race Show", "Pit Stop Competition", "Fast Friday",
            "Race Control"
        ).forEach { assertFalse("Não deveria reconhecer: $it", ClassificadorDeSessoes.ehCorrida(it)) }
    }

    @Test
    fun planoDeAvisosMantemCompatibilidadeComClassificador() {
        listOf("Race", "Feature Race", "Corrida", "E-Prix Unleashed").forEach {
            assertTrue(PlanoDeAvisos.ehCorrida(it))
        }
    }
}
