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
            "Corrida"
        )

        assertEquals(nomes, nomes.filter(NascarSessoes::deveExibir))
    }

    @Test
    fun ocultaAtividadesDeGaragemCerimoniasEReunioes() {
        val nomes = listOf(
            "Garage Hours",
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
