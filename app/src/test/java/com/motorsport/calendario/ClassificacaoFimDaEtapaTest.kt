package com.motorsport.calendario

import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class ClassificacaoFimDaEtapaTest {

    private val etapa = MainActivity.Etapa(
        categoria = "NASCAR Cup Series",
        pais = "USA",
        circuito = "Daytona",
        data = "",
        dataInicio = "2026-12-12",
        dataFim = "2026-12-12"
    )

    private fun sessao(nome: String) = SessaoParaAviso(
        categoria = "NASCAR Cup Series",
        local = "Daytona",
        nome = nome,
        inicio = ZonedDateTime.parse("2026-12-12T12:00:00-03:00[America/Sao_Paulo]")
    )

    @Test
    fun nomeRaceEmInglesDefineFimPeloHorarioDaCorrida() {
        val ajustada = RegrasDeFiltro.comFimPorHorario(listOf(etapa), listOf(sessao("Race"))).single()

        assertEquals(
            sessao("Race").inicio.toInstant().plusSeconds(4 * 60 * 60L).toEpochMilli(),
            ajustada.terminaEmMs
        )
    }

    @Test
    fun treinoESprintNaoDefinemFimDoEvento() {
        listOf("Practice", "Sprint Race").forEach { nome ->
            val ajustada = RegrasDeFiltro.comFimPorHorario(listOf(etapa), listOf(sessao(nome))).single()
            assertEquals("$nome não deve definir o fim", 0L, ajustada.terminaEmMs)
        }
    }
}
