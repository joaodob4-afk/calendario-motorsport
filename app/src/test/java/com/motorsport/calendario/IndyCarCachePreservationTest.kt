package com.motorsport.calendario

import android.content.Context
import android.util.AtomicFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class IndyCarCachePreservationTest {

private fun jsonComEtapas(
    quantidade: Int,
    temporada: Int = 2027,
    horario: String = "12:30",
    incluirTreino: Boolean = false
): String {
    val etapas = (1..quantidade).joinToString(",\n") { numero ->
        val treino = if (incluirTreino) """
            {
              "nome": "Treino",
              "data": "01/05/$temporada",
              "horario": "11:30"
            },
        """.trimIndent() + "\n" else ""
        """
        {
          "etapa": $numero,
          "nome": "Etapa de teste $numero",
          "circuito": "Circuito de teste $numero",
          "local": "Cidade de teste",
          "pais": "Brasil",
          "inicio": "01/05/$temporada",
          "fim": "03/05/$temporada",
          "sessoes": [
            $treino
            {
              "nome": "Corrida",
              "data": "02/05/$temporada",
              "horario": "$horario"
            }
          ]
        }
        """.trimIndent()
    }

    return """
        {
          "indice_confirmado": true,
          "temporada": $temporada,
          "categoria": "IndyCar",
          "etapas": [
            $etapas
          ]
        }
    """.trimIndent()
}

private fun jsonValido(): String = jsonComEtapas(10)

private fun jsonComDuasCorridasMilwaukee(
    horarioCorrida1: String,
    horarioCorrida2: String
): String = """
    {
      "indice_confirmado": true,
      "temporada": 2027,
      "categoria": "IndyCar",
      "etapas": [
        {
          "etapa": 16,
          "nome": "Snap-on Makers and Fixers 250",
          "circuito": "Milwaukee Mile",
          "local": "West Allis, Wisconsin",
          "pais": "Estados Unidos",
          "inicio": "28/08/2027",
          "fim": "30/08/2027",
          "sessoes": [
            {"nome": "Classificação", "data": "29/08/2027", "horario": "12:00"},
            {"nome": "Corrida 1", "data": "28/08/2027", "horario": "$horarioCorrida1"}
          ]
        },
        {
          "etapa": 17,
          "nome": "Snap-on Milwaukee Mile 250",
          "circuito": "Milwaukee Mile",
          "local": "West Allis, Wisconsin",
          "pais": "Estados Unidos",
          "inicio": "29/08/2027",
          "fim": "30/08/2027",
          "sessoes": [
            {"nome": "Classificação", "data": "29/08/2027", "horario": "12:00"},
            {"nome": "Corrida 2", "data": "29/08/2027", "horario": "$horarioCorrida2"}
          ]
        }
      ]
    }
""".trimIndent()


private fun prepararArquivos(
    context: Context
): Pair<File, File> {
    val arquivoCache = File(
        context.filesDir,
        "indycar_calendar_cache.json"
    )

    val arquivoBackup = File(
        arquivoCache.parentFile,
        "${arquivoCache.name}.bak"
    )

    arquivoCache.delete()
    arquivoBackup.delete()

    return Pair(arquivoCache, arquivoBackup)
}

private fun gravarCacheAtualizado(context: Context, texto: String) {
    IndyCarCalendarJson.gravarCacheSeValido(context, texto)

    // Simula um download feito depois da instalação do APK. O carregador ignora
    // cache da mesma temporada que pareça mais antigo que o APK.
    val arquivoCache = File(context.filesDir, "indycar_calendar_cache.json")
    val ultimaAtualizacaoApk = context.packageManager
        .getPackageInfo(context.packageName, 0)
        .lastUpdateTime
    assertTrue(
        "Não foi possível ajustar a data do cache de teste",
        arquivoCache.setLastModified(maxOf(System.currentTimeMillis(), ultimaAtualizacaoApk + 1_000L))
    )
}

@Test
fun jsonInvalidoNaoSubstituiCacheValido() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) =
        prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(
            context,
            jsonValido()
        )

        assertTrue(arquivoCache.exists())

        val conteudoOriginal = arquivoCache.readText()

        val jsonInvalido = """
            {
              "temporada": 2026,
              "categoria": "IndyCar",
              "etapas": []
            }
        """.trimIndent()

        assertThrows(IllegalArgumentException::class.java) {
            IndyCarCalendarJson.gravarCacheSeValido(
                context,
                jsonInvalido
            )
        }

        assertEquals(
            conteudoOriginal,
            arquivoCache.readText()
        )
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun falhaControladaNaGravacaoPreservaCacheAnterior() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) =
        prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(
            context,
            jsonValido()
        )

        val conteudoOriginal = arquivoCache.readText()
        val atomicFile = AtomicFile(arquivoCache)

        val jsonNovoIncompleto =
            """{"temporada":2027,"etapas":["INCOMPLETO"]}"""

        assertThrows(IOException::class.java) {
            IndyCarCalendarJson.gravarAtomicamente(
                atomicFile,
                jsonNovoIncompleto
            ) { saida, bytes ->
                saida.write(
                    bytes,
                    0,
                    bytes.size / 2
                )

                throw IOException(
                    "Falha de escrita simulada"
                )
            }
        }

        val conteudoRecuperado = AtomicFile(arquivoCache)
            .openRead()
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

        assertEquals(
            conteudoOriginal,
            conteudoRecuperado
        )

        assertEquals(
            conteudoOriginal,
            arquivoCache.readText()
        )
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun recuperaCacheValidoAposGravacaoInterrompida() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) =
        prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(
            context,
            jsonValido()
        )

        val conteudoOriginal = arquivoCache.readText()
        val atomicFile = AtomicFile(arquivoCache)
        val escrita = atomicFile.startWrite()

        try {
            escrita.write(
                """{"temporada":2026,"etapas":["INCOMPLETO"]}"""
                    .toByteArray(Charsets.UTF_8)
            )
            escrita.flush()
        } finally {
            escrita.close()
        }

        val conteudoRecuperado = AtomicFile(arquivoCache)
            .openRead()
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }

        assertEquals(
            conteudoOriginal,
            conteudoRecuperado
        )

        assertEquals(
            conteudoOriginal,
            arquivoCache.readText()
        )
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun sessaoOmitidaNaFonteConfirmadaNaoVoltaDoCache() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        gravarCacheAtualizado(
            context,
            jsonComEtapas(18, incluirTreino = true)
        )

        gravarCacheAtualizado(
            context,
            jsonComEtapas(18)
        )

        val eventos = IndyCarCalendarJson.carregar(context)
        assertEquals(18, eventos.size)
        assertTrue(eventos.all { evento -> evento.sessoes.size == 1 && evento.sessoes.single().nome == "Corrida" })
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun horarioPendenteDaFonteConfirmadaNaoRecebeHorarioAntigo() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(
            context,
            jsonComEtapas(18)
        )

        IndyCarCalendarJson.gravarCacheSeValido(
            context,
            jsonComEtapas(18, horario = "A confirmar")
        )

        val eventos = IndyCarCalendarJson.carregar(context)
        assertEquals("A confirmar", eventos.first().sessoes.first { it.nome == "Corrida" }.horario)
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun horarioOficialAtualSubstituiHorarioAnterior() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(context, jsonComEtapas(18, horario = "12:30"))
        IndyCarCalendarJson.gravarCacheSeValido(context, jsonComEtapas(18, horario = "14:00"))

        val eventos = IndyCarCalendarJson.carregar(context)
        assertEquals("14:00", eventos.first().sessoes.first { it.nome == "Corrida" }.horario)
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun temporadaNovaPodeTerQuantidadeDiferenteDeEtapas() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        IndyCarCalendarJson.gravarCacheSeValido(context, jsonComEtapas(18, temporada = 2026))
        IndyCarCalendarJson.gravarCacheSeValido(context, jsonComEtapas(10, temporada = 2027))

        assertEquals(10, IndyCarCalendarJson.carregar(context).size)
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun etapasOmitidasNaFonteConfirmadaNaoVoltamDoCache() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        gravarCacheAtualizado(
            context,
            jsonComEtapas(18)
        )

        // O índice confirmado representa a lista oficial completa; etapas ausentes não voltam do cache.
        gravarCacheAtualizado(
            context,
            jsonComEtapas(9)
        )

        assertEquals(9, IndyCarCalendarJson.carregar(context).size)
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}

@Test
fun horariosPendentesDasCorridasNaoRecebemHorariosAntigos() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)

    try {
        gravarCacheAtualizado(
            context,
            jsonComDuasCorridasMilwaukee("19:00", "14:00")
        )

        gravarCacheAtualizado(
            context,
            jsonComDuasCorridasMilwaukee("A confirmar", "A confirmar")
        )

        val eventos = IndyCarCalendarJson.carregar(context)
        assertEquals(2, eventos.size)
        assertEquals(
            "A confirmar",
            eventos.first { it.nome == "Snap-on Makers and Fixers 250" }
                .sessoes.first { it.nome == "Corrida 1" }.horario
        )
        assertEquals(
            "A confirmar",
            eventos.first { it.nome == "Snap-on Milwaukee Mile 250" }
                .sessoes.first { it.nome == "Corrida 2" }.horario
        )
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}



@Test
fun parserPreservaMarcacaoDeSessaoProvisoria() {
    val context = RuntimeEnvironment.getApplication()
    val (arquivoCache, arquivoBackup) = prepararArquivos(context)
    try {
        val json = jsonComEtapas(1)
            .replace("\"horario\": \"12:30\"", "\"horario\": \"12:30\", \"provisorio\": true")
        IndyCarCalendarJson.gravarCacheSeValido(context, json)
        assertTrue(IndyCarCalendarJson.carregar(context).single().sessoes.single().provisorio)
    } finally {
        arquivoCache.delete()
        arquivoBackup.delete()
    }
}


}
