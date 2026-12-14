package com.motorsport.calendario

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class F1CalendarApiTest {

    private fun resposta(codigoDaSessaoFinal: String): String =
        """
        {
          "data": {
            "year": 2026,
            "events": [{
              "round": {"number": 1, "name": "Australian Grand Prix"},
              "circuit": {
                "id": "albert_park",
                "name": "Albert Park",
                "locality": "Melbourne",
                "country": "Australia"
              },
              "schedule": [
                {"code": "FP1", "timestamp": "2026-03-06T01:30:00Z"},
                {"code": "$codigoDaSessaoFinal", "timestamp": "2026-03-08T04:00:00Z"}
              ]
            }]
          }
        }
        """.trimIndent()

    @Test
    fun rejeitaProgramacaoSemSessaoDeCorridaSemUsarDataDoTreino() {
        assertNull(F1CalendarApi.normalizarProgramacaoDetalhada(resposta("Q")))
    }

    @Test
    fun aceitaSessoesParciaisUsandoDataDoCacheDaMesmaTemporada() {
        val anterior = """
            {"MRData":{"RaceTable":{"season":"2026","Races":[{
              "round":"1","date":"2026-03-08","time":"04:00:00Z",
              "Circuit":{"circuitId":"albert_park"}
            }]}}}
        """.trimIndent()
        val normalizado = F1CalendarApi.normalizarProgramacaoDetalhada(resposta("Q"), anterior)
        val corrida = JSONObject(normalizado!!)
            .getJSONObject("MRData").getJSONObject("RaceTable")
            .getJSONArray("Races").getJSONObject(0)
        assertEquals("2026-03-08", corrida.getString("date"))
        assertEquals("04:00:00Z", corrida.getString("time"))
        assertEquals("2026-03-06", corrida.getJSONObject("FirstPractice").getString("date"))
    }

    @Test
    fun naoReutilizaDataDeOutraTemporada() {
        val anterior = """
            {"MRData":{"RaceTable":{"season":"2025","Races":[{
              "round":"1","date":"2025-03-08",
              "Circuit":{"circuitId":"albert_park"}
            }]}}}
        """.trimIndent()
        assertNull(F1CalendarApi.normalizarProgramacaoDetalhada(resposta("Q"), anterior))
    }

    @Test
    fun identificaTemporadaDoCalendarioNormalizado() {
        val calendario = F1CalendarApi.normalizarProgramacaoDetalhada(resposta("R"))!!
        assertEquals(2026, F1CalendarApi.temporadaDoCalendario(calendario))
    }

    @Test
    fun consideraTemporadaConcluidaSomenteDepoisDaUltimaCorrida() {
        val calendario = F1CalendarApi.normalizarProgramacaoDetalhada(resposta("R"))!!
        assertEquals(false, F1CalendarApi.temporadaConcluida(calendario, java.time.LocalDate.parse("2026-03-08")))
        assertEquals(true, F1CalendarApi.temporadaConcluida(calendario, java.time.LocalDate.parse("2026-03-09")))
    }

    @Test
    fun calendarioSemCorridasNaoEhConsideradoConcluido() {
        val vazio = """{"MRData":{"RaceTable":{"season":"2026","Races":[]}}}"""
        assertEquals(false, F1CalendarApi.temporadaConcluida(vazio, java.time.LocalDate.parse("2026-12-11")))
    }

    @Test
    fun usaDataDaSessaoDeCorridaQuandoElaEstaPublicada() {
        val normalizado = F1CalendarApi.normalizarProgramacaoDetalhada(resposta("R"))
        val corrida = JSONObject(normalizado!!)
            .getJSONObject("MRData")
            .getJSONObject("RaceTable")
            .getJSONArray("Races")
            .getJSONObject(0)

        assertEquals("2026-03-08", corrida.getString("date"))
        assertEquals("04:00Z", corrida.getString("time"))
    }
}
