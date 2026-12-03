package com.motorsport.calendario

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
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
class F1CachePreservationTest {

    private fun jsonComCorridas(
        quantidade: Int,
        temporada: String = "2026",
        comSessoes: Boolean = false,
        omitirFirstPractice: Boolean = false,
        omitirHorarioFirstPractice: Boolean = false
    ): String {
        val corridas = (1..quantidade).joinToString(",\n") { numero ->
            val dia = numero.toString().padStart(2, '0')
            val sessoes = if (comSessoes) {
                val treino = when {
                    omitirFirstPractice -> ""
                    omitirHorarioFirstPractice -> """
                        ,"FirstPractice":{"date":"$temporada-03-$dia"}
                    """
                    else -> """
                        ,"FirstPractice":{"date":"$temporada-03-$dia","time":"10:00:00Z"}
                    """
                }
                val classificacao = """
                    ,"Qualifying":{"date":"$temporada-03-$dia","time":"14:00:00Z"}
                """
                treino + classificacao
            } else {
                ""
            }
            """
            {
              "season":"$temporada",
              "round":"$numero",
              "raceName":"Grande Prêmio de teste $numero",
              "Circuit":{
                "circuitId":"circuito_teste_$numero",
                "circuitName":"Circuito de teste $numero",
                "Location":{"locality":"Cidade","country":"Brazil"}
              },
              "date":"$temporada-03-$dia"
              $sessoes
            }
            """.trimIndent()
        }

        return """
            {
              "MRData":{
                "series":"f1",
                "RaceTable":{
                  "season":"$temporada",
                  "Races":[$corridas]
                }
              }
            }
        """.trimIndent()
    }

    private fun cacheFile(context: Context) =
        File(context.filesDir, "f1_races_cache.json")

    private fun limpar(context: Context) {
        cacheFile(context).delete()
        File(context.filesDir, "f1_races_cache.tmp").delete()
    }

    @Test
    fun cacheCorrompidoNaoPodeSerRevalidadoComEtag() {
        assertFalse(F1CalendarApi.cachePodeSerRevalidado(null))
        assertFalse(F1CalendarApi.cachePodeSerRevalidado("não é JSON"))
        assertTrue(F1CalendarApi.cachePodeSerRevalidado(jsonComCorridas(1)))
    }

    @Test
    fun cacheAusenteDescartaEtagsAntigosAntesDeSemearAsset() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val preferencias = context.getSharedPreferences("f1_revalidacao_http", Context.MODE_PRIVATE)
        preferencias.edit().putString("basico-etag-antigo", "antigo").apply()

        try {
            assertTrue(F1CalendarApi.semearDoAsset(context))
            assertTrue(preferencias.all.isEmpty())
        } finally {
            limpar(context)
            preferencias.edit().clear().apply()
        }
    }

    @Test
    fun cacheCorrompidoEhSubstituidoPeloAssetEmbutido() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            arquivo.writeText("JSON corrompido", Charsets.UTF_8)
            assertTrue(F1CalendarApi.semearDoAsset(context))

            assertTrue(F1CalendarApi.cachePodeSerRevalidado(arquivo.readText(Charsets.UTF_8)))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun calendarioMenorDaMesmaTemporadaPreservaEtapasAusentes() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, comSessoes = true)
                )
            )
            val original = arquivo.readText()

            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(10)
                )
            )

            assertFalse(original == arquivo.readText())
            val corridas = JSONObject(arquivo.readText())
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races")
            assertEquals(20, corridas.length())
            val treino = corridas.getJSONObject(0).optJSONObject("FirstPractice")
            assertTrue(treino != null)
            assertTrue(treino!!.optBoolean("provisorio"))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun calendarioDaMesmaTemporadaPreservaSessoesOmitidas() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, comSessoes = true)
                )
            )
            val original = arquivo.readText()

            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, comSessoes = false)
                )
            )

            assertFalse(original == arquivo.readText())
            val corridas = JSONObject(arquivo.readText())
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races")
            assertEquals(20, corridas.length())
            val treino = corridas.getJSONObject(0).optJSONObject("FirstPractice")
            assertTrue(treino != null)
            assertTrue(treino!!.optBoolean("provisorio"))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun sessaoOmitidaNaMesmaTemporadaContinuaNoCache() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, comSessoes = true)
                )
            )
            val original = arquivo.readText()

            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(
                        20,
                        comSessoes = true,
                        omitirFirstPractice = true
                    )
                )
            )
            assertFalse(original == arquivo.readText())
            val corrida = JSONObject(arquivo.readText())
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races").getJSONObject(0)
            val treino = corrida.optJSONObject("FirstPractice")
            assertTrue(treino != null)
            assertTrue(treino!!.optBoolean("provisorio"))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun sessaoAindaPublicadaPreservaHorarioSeFonteTemporariamenteOmitirHora() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, comSessoes = true)
                )
            )
            val original = arquivo.readText()

            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(
                        20,
                        comSessoes = true,
                        omitirHorarioFirstPractice = true
                    )
                )
            )
            assertFalse(original == arquivo.readText())
            val corrida = JSONObject(arquivo.readText())
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races").getJSONObject(0)
            assertEquals("10:00:00Z", corrida.getJSONObject("FirstPractice").getString("time"))
        } finally {
            limpar(context)
        }
    }

    @Test
    fun temporadaNovaPodeTerMenosCorridas() {
        val context = RuntimeEnvironment.getApplication()
        limpar(context)
        val arquivo = cacheFile(context)

        try {
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(20, temporada = "2026", comSessoes = true)
                )
            )
            assertTrue(
                F1CalendarApi.gravarCacheSeguro(
                    context.filesDir,
                    jsonComCorridas(10, temporada = "2027")
                )
            )

            val tabela = JSONObject(arquivo.readText())
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
            assertEquals("2027", tabela.getString("season"))
            assertEquals(10, tabela.getJSONArray("Races").length())
        } finally {
            limpar(context)
        }
    }
    @Test
    fun horariosDaTemporadaAnteriorSaoUsadosAtePublicacaoDaNova() {
        val anterior = jsonComCorridas(1, temporada = "2026", comSessoes = true)
        val novo = jsonComCorridas(1, temporada = "2027", comSessoes = false)

        val resultado = F1CalendarApi.preservarHorariosDaTemporadaAnterior(novo, anterior)
        val corrida = JSONObject(resultado)
            .getJSONObject("MRData")
            .getJSONObject("RaceTable")
            .getJSONArray("Races")
            .getJSONObject(0)

        assertEquals("10:00:00Z", corrida.getJSONObject("FirstPractice").getString("time"))
        assertEquals("2027-03-01", corrida.getJSONObject("FirstPractice").getString("date"))
        assertTrue(corrida.getJSONObject("FirstPractice").getBoolean("provisorio"))
    }

    @Test
    fun horariosDaMesmaTemporadaNaoSaoRestauradosSeFonteRemoveuSessao() {
        val anterior = jsonComCorridas(1, temporada = "2027", comSessoes = true)
        val novo = jsonComCorridas(1, temporada = "2027", comSessoes = false)

        val resultado = F1CalendarApi.preservarHorariosDaTemporadaAnterior(novo, anterior)
        val corrida = JSONObject(resultado)
            .getJSONObject("MRData")
            .getJSONObject("RaceTable")
            .getJSONArray("Races")
            .getJSONObject(0)

        assertFalse(corrida.has("FirstPractice"))
    }

    @Test
    fun fallbackDaF1EncontraEtapaQuandoIdsDeCircuitoDiferem() {
        val corridas = JSONArray(
            """[
                {
                    "season":"2026",
                    "round":"5",
                    "Circuit":{
                        "circuitId":"albert_park",
                        "Location":{"locality":"Melbourne","country":"Australia"}
                    }
                }
            ]"""
        )
        val resumo = JSONObject(
            """{
                "season":"2026",
                "round":"5",
                "Circuit":{
                    "circuitId":"circuit_5jHWvmoM",
                    "Location":{"locality":"Melbourne","country":"Australia"}
                }
            }"""
        )

        val resultado = F1CalendarApi.encontrarCorridaCorrespondente(
            corridas, "circuit_5jHWvmoM", resumo
        )

        assertEquals("5", resultado?.optString("round"))
        assertEquals("albert_park", resultado?.getJSONObject("Circuit")?.optString("circuitId"))
    }

    @Test
    fun fallbackDaF1NaoConfundeRodadasDeTemporadasDiferentes() {
        val corridas = JSONArray(
            """[
                {
                    "season":"2026",
                    "round":"1",
                    "Circuit":{
                        "circuitId":"albert_park",
                        "Location":{"locality":"Melbourne","country":"Australia"}
                    }
                }
            ]"""
        )
        val resumo = JSONObject(
            """{
                "season":"2027",
                "round":"1",
                "Circuit":{
                    "circuitId":"circuit_5jHWvmoM",
                    "Location":{"locality":"Melbourne","country":"Australia"}
                }
            }"""
        )

        assertEquals(
            null,
            F1CalendarApi.encontrarCorridaCorrespondente(corridas, "circuit_5jHWvmoM", resumo)
        )
    }

}
