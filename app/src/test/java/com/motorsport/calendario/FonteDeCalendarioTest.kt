package com.motorsport.calendario

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

/**
 * Testa a regra comum de carregamento e cache usada por F2, F3, Fórmula E e IndyCar,
 * com um formato de dados mínimo (só uma lista "etapas").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class FonteDeCalendarioTest {

    private val arquivoCache = "teste_fonte_cache.json"
    private val context: Context get() = RuntimeEnvironment.getApplication()

    /** Válido se tiver a lista "etapas" com pelo menos um item. */
    private fun interpretar(texto: String): List<String> {
        val etapas = JSONObject(texto).getJSONArray("etapas")
        require(etapas.length() > 0) { "calendário sem etapas" }
        return (0 until etapas.length()).map { etapas.get(it).toString() }
    }

    private fun json(temporada: Int, etapas: Int): String =
        """{"temporada": $temporada, "etapas": [${(1..etapas).joinToString(",")}]}"""

    /** [asset] "f2_calendar.json" existe no APK; o padrão não existe (simula APK sem dados). */
    private fun fonte(asset: String = "nao_existe.json", exigirIndiceConfirmado: Boolean = false) =
        FonteDeCalendario(
            "Teste", "http://localhost/nao-usado", asset, arquivoCache,
            validarIndiceConfirmado = { texto ->
                !exigirIndiceConfirmado || JSONObject(texto).optBoolean("indice_confirmado", false)
            }
        ) { interpretar(it) }

    @Before
    fun limparCache() {
        File(context.filesDir, arquivoCache).delete()
        File(context.filesDir, "$arquivoCache.bak").delete()
    }

    @Test
    fun semCacheEsemAssetDevolveListaVazia() {
        assertTrue(fonte().carregar(context).isEmpty())
    }

    @Test
    fun semCacheUsaOCalendarioEmbutidoNoApk() {
        // f2_calendar.json é o JSON real do APK, que não tem o formato do teste;
        // por isso usamos o interpretador real do F2 para provar que o asset é lido.
        val eventos = F2CalendarJson.carregar(context)
        assertTrue(eventos.isNotEmpty())
    }

    @Test
    fun cacheComumPreservaSessoesMotoEFormulaEQuandoRespostaParcialEInvalidaSozinha() {
        val fonte = FonteDeCalendario(
            "TesteFormulaE",
            "http://localhost/nao-usado",
            "nao_existe.json",
            arquivoCache
        ) { texto ->
            val etapas = JSONObject(texto).getJSONArray("etapas")
            require(etapas.length() > 0)
            (0 until etapas.length()).map { indice ->
                val sessoes = etapas.getJSONObject(indice).getJSONArray("sessoes")
                require((0 until sessoes.length()).any {
                    val nome = sessoes.getJSONObject(it).getString("nome")
                    nome.contains("Corrida") || nome.contains("E-Prix Unleashed")
                }) { "etapa sem corrida" }
                etapas.getJSONObject(indice).optString("circuito")
            }
        }
        val anterior = """
            {
              "temporada": "2026/27",
              "categoria": "Formula E",
              "etapas": [{
                "etapa": 1,
                "circuito": "Tóquio",
                "pais": "Japão",
                "inicio": "15/01/2027",
                "fim": "16/01/2027",
                "sessoes": [
                  {"nome": "Treino Livre", "data": "15/01/2027", "horario": "20:00"},
                  {"nome": "Corrida (Rodada 1)", "data": "16/01/2027", "horario": "08:00"}
                ]
              }]
            }
        """.trimIndent()
        val parcial = """
            {
              "temporada": "2027",
              "categoria": "Formula E",
              "etapas": [{
                "etapa": 1,
                "circuito": "Tóquio",
                "pais": "Japão",
                "inicio": "15/01/2027",
                "fim": "16/01/2027",
                "sessoes": [
                  {"nome": "Treino Livre", "data": "15/01/2027", "horario": "A confirmar"}
                ]
              }]
            }
        """.trimIndent()

        assertTrue(fonte.gravarCache(context, anterior))
        assertTrue(fonte.gravarCache(context, parcial))

        val cache = JSONObject(File(context.filesDir, arquivoCache).readText())
        val sessoes = cache.getJSONArray("etapas").getJSONObject(0).getJSONArray("sessoes")
        assertEquals(2, sessoes.length())
        assertEquals("20:00", sessoes.getJSONObject(0).getString("horario"))
        assertTrue((0 until sessoes.length()).any {
            sessoes.getJSONObject(it).getString("nome") == "Corrida (Rodada 1)"
        })
    }

    @Test
    fun cacheComumNaoMesclaTemporadasDiferentes() {
        val fonte = FonteDeCalendario(
            "TesteMoto",
            "http://localhost/nao-usado",
            "nao_existe.json",
            arquivoCache
        ) { interpretar(it) }
        val anterior = """{"temporada": 2026, "categoria": "MotoGP", "etapas": [{"etapa":1,"circuito":"Buriram","pais":"Tailândia","inicio":"05/03/2026","fim":"07/03/2026","sessoes":[{"nome":"Corrida","data":"07/03/2026","horario":"05:00"}]}]}"""
        val nova = """{"temporada": 2027, "categoria": "MotoGP", "etapas": [{"etapa":1,"circuito":"Buriram","pais":"Tailândia","inicio":"05/03/2027","fim":"07/03/2027","sessoes":[{"nome":"Corrida","data":"07/03/2027","horario":"A confirmar"}]}]}"""

        assertTrue(fonte.gravarCache(context, anterior))
        assertTrue(fonte.gravarCache(context, nova))
        val cache = JSONObject(File(context.filesDir, arquivoCache).readText())
        assertEquals("2027", cache.optString("temporada"))
        val sessao = cache.getJSONArray("etapas").getJSONObject(0)
            .getJSONArray("sessoes").getJSONObject(0)
        assertEquals("A confirmar", sessao.getString("horario"))
    }

    @Test
    fun cacheValidoEGravadoELido() {
        val fonte = fonte()

        assertTrue(fonte.gravarCache(context, json(2026, 3)))
        assertEquals(3, fonte.carregar(context).size)
    }

    @Test
    fun conteudoInvalidoNaoGravaENaoAlteraOCacheAnterior() {
        val fonte = fonte()
        assertTrue(fonte.gravarCache(context, json(2026, 5)))

        assertFalse(fonte.gravarCache(context, "isto não é um json"))
        assertFalse(fonte.gravarCache(context, """{"temporada": 2026, "etapas": []}"""))
        assertFalse(fonte.gravarCache(context, """{"temporada": 2026}"""))

        assertEquals(5, fonte.carregar(context).size)
    }

    @Test
    fun downloadSemIndiceConfirmadoPreservaCacheAnterior() {
        val fonte = fonte(exigirIndiceConfirmado = true)
        assertTrue(fonte.gravarCache(context, json(2026, 4)))
        assertFalse(fonte.gravarCacheBaixado(context, json(2026, 9)))
        assertEquals(4, fonte.carregar(context).size)
    }

    @Test
    fun downloadComIndiceConfirmadoAtualizaCache() {
        val fonte = fonte(exigirIndiceConfirmado = true)
        assertTrue(fonte.gravarCache(context, json(2026, 4)))
        val confirmado = json(2026, 6).replace("\"temporada\"", "\"indice_confirmado\": true, \"temporada\"")
        assertTrue(fonte.gravarCacheBaixado(context, confirmado))
        assertEquals(6, fonte.carregar(context).size)
    }

    @Test
    fun cacheInvalidoNaoPodeUsarValidadoresHttp() {
        val fonte = fonte()
        val arquivo = File(context.filesDir, arquivoCache)
        arquivo.writeText(json(2026, 3), Charsets.UTF_8)
        assertTrue(fonte.cachePodeSerRevalidado(context))

        arquivo.writeText("""{"temporada": 2026, "etapas": []}""", Charsets.UTF_8)
        assertFalse(fonte.cachePodeSerRevalidado(context))
    }

    @Test
    fun cacheAusenteNaoPodeUsarValidadoresHttp() {
        assertFalse(fonte().cachePodeSerRevalidado(context))
    }

    @Test
    fun conteudoInvalidoNaoCriaArquivoDeCache() {
        assertFalse(fonte().gravarCache(context, "lixo"))
        assertFalse(File(context.filesDir, arquivoCache).exists())
    }

    @Test
    fun falhaDeEscritaRelancaAExcecaoEPreservaOCacheAnterior() {
        val fonte = fonte()
        val destino = File(context.filesDir, arquivoCache)
        assertTrue(fonte.gravarCache(context, json(2026, 4)))

        assertThrows(IOException::class.java) {
            fonte.gravarAtomicamente(AtomicFile(destino), json(2026, 9)) { saida, bytes ->
                saida.write(bytes, 0, 5)
                throw IOException("falha simulada")
            }
        }

        assertEquals(4, fonte.carregar(context).size)
    }
}
