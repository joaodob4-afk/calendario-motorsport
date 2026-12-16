package com.motorsport.calendario

import android.content.Context
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class NascarCalendarsTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun calendarioVazioDaFonteOficialNaoRestauraEtapasDoCacheAntigo() {
        val calendarios = listOf(
            Triple(NascarCupCalendarJson, "NASCAR Cup Series", "nascar_cup_calendar_cache.json"),
            Triple(NascarXfinityCalendarJson, "NASCAR O'Reilly Auto Parts Series", "nascar_xfinity_calendar_cache.json"),
            Triple(NascarTruckCalendarJson, "NASCAR Craftsman Truck Series", "nascar_truck_calendar_cache.json")
        )

        for ((calendario, categoria, arquivo) in calendarios) {
            File(context.filesDir, arquivo).delete()
            File(context.filesDir, "$arquivo.bak").delete()

            val cacheAntigo = """
                {
                  "temporada": 2027,
                  "categoria": "$categoria",
                  "etapas": [{
                    "etapa": 1,
                    "nomeEvento": "Etapa antiga",
                    "circuito": "Pista antiga",
                    "pais": "Estados Unidos",
                    "inicio": "21/02/2027",
                    "fim": "21/02/2027",
                    "sessoes": [{
                      "nome": "Corrida",
                      "data": "21/02/2027",
                      "horario": "15:30"
                    }]
                  }]
                }
            """.trimIndent()
            val calendarioVazio = """
                {
                  "temporada": 2027,
                  "categoria": "$categoria",
                  "etapas": []
                }
            """.trimIndent()

            assertTrue(calendario.gravarCacheSeguro(context, cacheAntigo))
            assertTrue(calendario.gravarCacheSeguro(context, calendarioVazio))
            assertTrue(calendario.fonteDisponivel(context))
            assertTrue(calendario.carregar(context).isEmpty())
        }
    }


    @Test
    fun tresCategoriasNascarsPreservamMarcacaoDeSessaoProvisoria() {
        val calendarios = listOf(
            Triple(NascarCupCalendarJson, "NASCAR Cup Series", "nascar_cup_calendar_cache.json"),
            Triple(NascarXfinityCalendarJson, "NASCAR O'Reilly Auto Parts Series", "nascar_xfinity_calendar_cache.json"),
            Triple(NascarTruckCalendarJson, "NASCAR Craftsman Truck Series", "nascar_truck_calendar_cache.json")
        )

        for ((calendario, categoria, arquivo) in calendarios) {
            val cache = File(context.filesDir, arquivo)
            val backup = File(context.filesDir, "$arquivo.bak")
            cache.delete()
            backup.delete()
            val json = """
                {
                  "temporada": 2027,
                  "categoria": "$categoria",
                  "etapas": [{
                    "etapa": 1,
                    "nomeEvento": "Etapa de teste",
                    "circuito": "Pista de teste",
                    "pais": "Estados Unidos",
                    "inicio": "21/02/2027",
                    "fim": "21/02/2027",
                    "sessoes": [{
                      "nome": "Corrida",
                      "data": "21/02/2027",
                      "horario": "15:30",
                      "provisorio": true
                    }]
                  }]
                }
            """.trimIndent()

            try {
                assertTrue(calendario.gravarCacheSeguro(context, json))
                assertTrue(calendario.carregar(context).single().sessoes.single().provisorio)
            } finally {
                cache.delete()
                backup.delete()
            }
        }
    }


}
