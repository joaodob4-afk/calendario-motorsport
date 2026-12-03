package com.motorsport.calendario

import android.content.Context
import android.util.AtomicFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FormulaECachePreservationTest {

    private fun jsonComEtapas(quantidade: Int, temporada: String = "2026/27", horario: String = "A confirmar", removerSegundaCorridaPrimeiraEtapa: Boolean = false): String {
        var rodada = 1
        val etapas = (1..quantidade).joinToString(",\n") { numero ->
            val quantidadeCorridas = if (numero == 1 && removerSegundaCorridaPrimeiraEtapa) 1 else if (numero <= 8 && quantidade >= 13) 2 else 1
            val sessoes = (1..quantidadeCorridas).joinToString(",\n") {
                val nome = "Corrida (Rodada ${rodada++})"
                """{"nome":"$nome","data":"18/12/2026","horario":"$horario"}"""
            }
            """
            {
              "etapa": $numero,
              "circuito": "Circuito $numero",
              "pais": "Brasil",
              "inicio": "18/12/2026",
              "fim": "19/12/2026",
              "sessoes": [$sessoes]
            }
            """.trimIndent()
        }

        return """
            {
              "temporada": "$temporada",
              "categoria": "Formula E",
              "etapas": [$etapas]
            }
        """.trimIndent()
    }

    private fun cacheFile(context: Context): File =
        File(context.filesDir, "fe_calendar_cache.json")

    private fun limpar(context: Context) {
        val arquivo = cacheFile(context)
        arquivo.delete()
        File(arquivo.parentFile, "${arquivo.name}.bak").delete()
        File(arquivo.parentFile, "${arquivo.name}.new").delete()
    }

    /** Garante que o cache de teste seja mais recente que o asset do APK. */
    private fun marcarCacheComoRecente(context: Context) {
        assertTrue(cacheFile(context).setLastModified(System.currentTimeMillis() + 60_000L))
    }

    @Test
    fun calendarioMenorDaMesmaTemporadaPreservaEtapasOmitidas() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)

        try {
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(15)))
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(13)))
            assertEquals(
                15,
                org.json.JSONObject(cacheFile(context).readText()).getJSONArray("etapas").length()
            )
            marcarCacheComoRecente(context)
            assertEquals(15, FormulaECalendarJson.carregar(context).size)
        } finally {
            limpar(context)
        }
    }

    @Test
    fun calendarioMaiorDaMesmaTemporadaSegueQuantidadePublicada() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)

        try {
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(12)))
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(16)))
            assertEquals(
                16,
                org.json.JSONObject(cacheFile(context).readText()).getJSONArray("etapas").length()
            )
            marcarCacheComoRecente(context)
            assertEquals(16, FormulaECalendarJson.carregar(context).size)
        } finally {
            limpar(context)
        }
    }

    @Test
    fun preservaHorarioConhecidoQuandoFonteVoltaAConfirmar() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                FormulaECalendarJson.gravarCacheSeValido(
                    context,
                    jsonComEtapas(15, horario = "19:30")
                )
            )
            assertTrue(
                FormulaECalendarJson.gravarCacheSeValido(
                    context,
                    jsonComEtapas(15, horario = "A confirmar")
                )
            )
            val cache = org.json.JSONObject(
                AtomicFile(arquivo).openRead().bufferedReader().use { it.readText() }
            )
            val sessao = cache.getJSONArray("etapas").getJSONObject(0)
                .getJSONArray("sessoes").getJSONObject(0)
            assertEquals("19:30", sessao.getString("horario"))
            assertTrue(sessao.optBoolean("provisorio"))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun sessaoOmitidaPelaFonteContinuaNoCache() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)

        try {
            assertTrue(
                FormulaECalendarJson.gravarCacheSeValido(
                    context,
                    jsonComEtapas(15)
                )
            )

            assertTrue(
                FormulaECalendarJson.gravarCacheSeValido(
                    context,
                    jsonComEtapas(15, removerSegundaCorridaPrimeiraEtapa = true)
                )
            )
            assertEquals(
                15,
                org.json.JSONObject(cacheFile(context).readText()).getJSONArray("etapas").length()
            )
            assertEquals(15, FormulaECalendarJson.carregar(context).size)
            assertEquals(
                2,
                FormulaECalendarJson.carregar(context).first().sessoes.size
            )
            assertTrue(
                FormulaECalendarJson.carregar(context).first().sessoes.any {
                    it.nome == "Corrida"
                }
            )
        } finally {
            limpar(context)
        }
    }

    @Test
    fun temporadaNovaPodeTerQuantidadeDiferenteDeEtapas() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(15, "2026/27")))
            assertTrue(FormulaECalendarJson.gravarCacheSeValido(context, jsonComEtapas(13, "2027/28")))
            assertEquals(13, FormulaECalendarJson.carregar(context).size)
        } finally {
            limpar(context)
        }
    }
}
