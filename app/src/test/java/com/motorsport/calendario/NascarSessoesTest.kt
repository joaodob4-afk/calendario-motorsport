package com.motorsport.calendario

import org.junit.Assert.assertEquals
import org.junit.Test

class NascarSessoesTest {
    @Test
    fun mantemTreinosClassificacoesEProvas() {
        val nomes = listOf(
            "Practice",
            "Practice 1",
            "Practice (Impound)",
            "Practice / Qualifying",
            "Qualifying",
            "Qualifying (Impound)",
            "Qualifying Race 1",
            "Corrida",
            "Race 1",
            "Race 2",
            "Corrida 1",
            "Corrida 2"
        )

        assertEquals(nomes, nomes.filter(NascarSessoes::deveExibir))
    }

    @Test
    fun classificaTiposDeSessaoParaTraduzirNaTela() {
        assertEquals(NascarSessoes.Tipo.TREINO, NascarSessoes.tipo("Practice 1"))
        assertEquals(
            NascarSessoes.Tipo.TREINO_E_CLASSIFICACAO,
            NascarSessoes.tipo("Practice / Qualifying")
        )
        assertEquals(
            NascarSessoes.Tipo.CLASSIFICACAO,
            NascarSessoes.tipo("Qualifying (Impound)")
        )
        assertEquals(
            NascarSessoes.Tipo.CORRIDA_CLASSIFICATORIA,
            NascarSessoes.tipo("Qualifying Race 1")
        )
        assertEquals(NascarSessoes.Tipo.CORRIDA, NascarSessoes.tipo("Race 2"))
        assertEquals("1", NascarSessoes.numero("Practice 1"))
        assertEquals("2", NascarSessoes.numero("Race 2"))
    }

    @Test
    fun ocultaAtividadesDeGaragemCerimoniasEReunioes() {
        val nomes = listOf(
            "Garage Hours",
            "Race Control",
            "Race Inspection",
            "Driver Introductions",
            "Driver / Crew Chief Meeting",
            "Technical Inspections",
            "Haulers Enter",
            "Autograph Session",
            "Random Drawing (Qualifying Lineup)",
            "Grid Access Open to Properly Credentialed Guests"
        )

        assertEquals(emptyList<String>(), nomes.filter(NascarSessoes::deveExibir))
    }
}
