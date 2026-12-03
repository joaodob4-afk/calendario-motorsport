package com.motorsport.calendario

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Regra única de carregamento e atualização do calendário de uma categoria:
 *
 *  1. o JSON embutido no APK sempre existe e funciona offline;
 *  2. o cache baixado vale se for da mesma temporada do APK ou de uma mais nova;
 *  3. com internet, o JSON do GitHub é baixado e só vai para o cache se for válido.
 *
 * Um JSON é válido quando [interpretar] devolve pelo menos uma etapa, sem lançar exceção.
 * Cada categoria só informa de onde vêm os dados e como interpretá-los.
 */
internal class FonteDeCalendario<T>(
    private val nome: String,
    private val urlJson: String,
    private val arquivoAsset: String,
    private val arquivoCache: String,
    private val validarIndiceConfirmado: (String) -> Boolean = { true },
    private val mesclarCacheDaMesmaTemporada: ((String, String) -> String)? = null,
    private val interpretar: (String) -> List<T>
) {
    private val trava = Any()

    // O mesmo texto é interpretado várias vezes (cache, asset e o escolhido, a cada tela que
    // abre). Guardamos o resultado dos últimos textos para não repetir o trabalho; um texto
    // diferente sempre é interpretado de novo.
    private val memoria = object : LinkedHashMap<String, List<T>?>(8, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<T>?>?): Boolean =
            size > 6
    }

    /** Eventos do texto, ou null se o texto for inválido ou não tiver etapas. */
    private fun eventosValidos(texto: String): List<T>? {
        synchronized(memoria) {
            if (memoria.containsKey(texto)) return memoria[texto]
        }

        val resultado = try {
            interpretar(texto).takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            registrarDescarte("$nome.validar", e)
            null
        }

        synchronized(memoria) { memoria[texto] = resultado }
        return resultado
    }

    /** Cache baixado ou JSON do APK, o que for mais recente. Lista vazia se nenhum for válido. */
    fun carregar(context: Context): List<T> {
        val json = CalendarioJsonTemporada.selecionar(
            lerCache(context),
            lerAsset(context),
            cacheAnteriorAoApk(context)
        ) ?: return emptyList()
        return eventosValidos(json).orEmpty()
    }

    /**
     * Baixa o calendário em segundo plano. Resposta inválida, sem internet ou erro de
     * gravação nunca alteram o cache anterior. [aoTerminar] roda na tela só se gravou.
     */
    fun atualizar(context: Context, aoTerminar: (() -> Unit)? = null) {
        val app = context.applicationContext

        Thread {
            var gravou = false
            var conexao: HttpURLConnection? = null
            val preferencias = app.getSharedPreferences(PREFERENCIAS_HTTP, Context.MODE_PRIVATE)
            val chave = urlJson.hashCode().toString()
            val agora = System.currentTimeMillis()
            val cacheValido = cachePodeSerRevalidado(app)
            val ultimaVerificacao = preferencias.getLong("$chave.verificado_em", 0L)

            // Só usa o intervalo e os validadores HTTP quando há uma cópia local íntegra.
            // Sem cache válido, força uma resposta completa para recuperar o arquivo.
            if (cacheValido && ultimaVerificacao > 0L && agora >= ultimaVerificacao &&
                agora - ultimaVerificacao < INTERVALO_REVALIDACAO_MS
            ) return@Thread
            if (!cacheValido) {
                preferencias.edit()
                    .remove("$chave.etag")
                    .remove("$chave.modificado_em")
                    .remove("$chave.verificado_em")
                    .apply()
            }

            try {
                conexao = URL(urlJson).openConnection() as HttpURLConnection
                conexao.connectTimeout = 10000
                conexao.readTimeout = 10000
                conexao.requestMethod = "GET"
                conexao.setRequestProperty("Accept", "application/json")

                if (cacheValido) {
                    preferencias.getString("$chave.etag", null)?.let {
                        conexao.setRequestProperty("If-None-Match", it)
                    }
                    preferencias.getString("$chave.modificado_em", null)?.let {
                        conexao.setRequestProperty("If-Modified-Since", it)
                    }
                }

                when (conexao.responseCode) {
                    HttpURLConnection.HTTP_NOT_MODIFIED -> {
                        if (!cacheValido) {
                            throw java.io.IOException("HTTP 304 sem cache local válido")
                        }
                        // A cópia local continua atual; só renovamos o momento da verificação.
                        salvarValidadores(preferencias, chave, conexao, agora)
                    }
                    HttpURLConnection.HTTP_OK -> {
                        val texto = conexao.inputStream
                            .bufferedReader(Charsets.UTF_8)
                            .use { it.readText() }

                        gravou = gravarCacheBaixado(app, texto)
                        if (gravou) salvarValidadores(preferencias, chave, conexao, agora)
                    }
                }
            } catch (e: Exception) {
                registrarFalha("$nome.atualizar", e)
                // Sem internet ou resposta inválida: o cache anterior continua valendo.
            } finally {
                try {
                    conexao?.disconnect()
                } catch (e: Exception) {
                    registrarFalha("$nome.atualizar", e)
                }
            }

            if (gravou && aoTerminar != null) {
                Handler(Looper.getMainLooper()).post {
                    try {
                        aoTerminar()
                    } catch (e: Exception) {
                        registrarFalha("$nome.atualizar", e)
                    }
                }
            }
        }.start()
    }

    internal fun cachePodeSerRevalidado(context: Context): Boolean =
        lerCache(context) != null

    private fun salvarValidadores(
        preferencias: android.content.SharedPreferences,
        chave: String,
        conexao: HttpURLConnection,
        verificadoEm: Long
    ) {
        preferencias.edit()
            .putLong("$chave.verificado_em", verificadoEm)
            .putString("$chave.etag", conexao.getHeaderField("ETag")
                ?: preferencias.getString("$chave.etag", null))
            .putString("$chave.modificado_em", conexao.getHeaderField("Last-Modified")
                ?: preferencias.getString("$chave.modificado_em", null))
            .apply()
    }

    private companion object {
        const val PREFERENCIAS_HTTP = "calendario_revalidacao_http"
        const val INTERVALO_REVALIDACAO_MS = 15L * 60L * 1000L
    }

    /**
     * Valida e grava no cache. Devolve false, sem tocar no cache, se o texto for
     * inválido ou se a gravação falhar.
     */
    fun gravarCache(context: Context, texto: String): Boolean =
        gravarCacheInterno(context, texto, exigirIndiceConfirmado = false)

    /** Só aceita conteúdo remoto produzido após a confirmação do índice oficial. */
    internal fun gravarCacheBaixado(context: Context, texto: String): Boolean =
        gravarCacheInterno(context, texto, exigirIndiceConfirmado = true)

    private fun gravarCacheInterno(
        context: Context,
        texto: String,
        exigirIndiceConfirmado: Boolean
    ): Boolean {
        val indiceConfirmado = !exigirIndiceConfirmado || try {
            validarIndiceConfirmado(texto)
        } catch (e: Exception) {
            registrarDescarte("$nome.indiceNaoConfirmado", e)
            false
        }
        if (!indiceConfirmado) return false

        return try {
            val cacheAnterior = lerCache(context)
            val conteudoFinal = if (cacheAnterior != null) {
                mesclarCacheDaMesmaTemporada?.invoke(texto, cacheAnterior)
                    ?: MescladorDeCalendarioJson.mesclar(texto, cacheAnterior)
            } else {
                texto
            }
            if (eventosValidos(conteudoFinal) == null) return false
            gravarAtomicamente(
                AtomicFile(File(context.filesDir, arquivoCache)),
                conteudoFinal
            )
            true
        } catch (e: Exception) {
            registrarFalha("$nome.gravarCache", e)
            false
        }
    }

    /**
     * Grava de forma atômica: se algo falhar no meio, o AtomicFile preserva a versão
     * anterior. Relança a exceção. O parâmetro [escrever] existe para os testes
     * simularem uma falha de escrita.
     */
    internal fun gravarAtomicamente(
        atomic: AtomicFile,
        texto: String,
        escrever: (FileOutputStream, ByteArray) -> Unit = { saida, bytes -> saida.write(bytes) }
    ) {
        synchronized(trava) {
            var saida: FileOutputStream? = null

            try {
                val temporario = atomic.startWrite()
                saida = temporario

                escrever(temporario, texto.toByteArray(Charsets.UTF_8))
                temporario.flush()
                temporario.fd.sync()

                atomic.finishWrite(temporario)
                saida = null
            } catch (e: Exception) {
                val pendente = saida
                if (pendente != null) {
                    try {
                        atomic.failWrite(pendente)
                    } catch (falha: Exception) {
                        registrarFalha("$nome.gravarAtomicamente", falha)
                    }
                }
                throw e
            }
        }
    }

    /**
     * O cache foi gravado antes da última instalação/atualização do APK? Então os dados embutidos
     * no APK novo são mais recentes e valem até o próximo download. Na dúvida, mantém o cache.
     */
    private fun cacheAnteriorAoApk(context: Context): Boolean =
        try {
            val arquivo = File(context.filesDir, arquivoCache)
            arquivo.isFile && arquivo.lastModified() < InstalacaoDoApp.ultimaAtualizacao(context)
        } catch (e: Exception) {
            registrarDescarte("$nome.cacheAnteriorAoApk", e)
            false
        }

    private fun lerCache(context: Context): String? {
        val arquivo = File(context.filesDir, arquivoCache)
        if (!arquivo.exists()) return null

        return synchronized(trava) {
            try {
                // O AtomicFile recupera o backup se a última gravação foi interrompida.
                val texto = AtomicFile(arquivo).openRead()
                    .bufferedReader(Charsets.UTF_8)
                    .use { it.readText() }

                texto.takeIf { eventosValidos(it) != null }
            } catch (e: Exception) {
                registrarFalha("$nome.lerCache", e)
                null
            }
        }
    }

    private fun lerAsset(context: Context): String? =
        try {
            context.assets.open(arquivoAsset)
                .bufferedReader(Charsets.UTF_8)
                .use { it.readText() }
                .takeIf { eventosValidos(it) != null }
        } catch (e: Exception) {
            registrarFalha("$nome.lerAsset", e)
            null
        }
}

/**
 * Mescla calendários no formato comum de etapas/sessões, sem deixar respostas parciais
 * da mesma temporada apagarem dados já conhecidos. Usado por Moto e Fórmula E.
 */
internal object MescladorDeCalendarioJson {
    private val formatoData = DateTimeFormatter.ofPattern("dd/MM/uuuu")
        .withResolverStyle(ResolverStyle.STRICT)

    fun mesclar(novoTexto: String, anteriorTexto: String): String {
        return try {
            val novo = JSONObject(novoTexto)
            val anterior = JSONObject(anteriorTexto)
            val temporadaNova = novo.optString("temporada")
            val temporadaAnterior = anterior.optString("temporada")
            val categoriaNova = novo.optString("categoria")
            if (categoriaNova.isBlank() ||
                !CalendarioJsonTemporada.mesmaTemporada(temporadaNova, temporadaAnterior) ||
                categoriaNova != anterior.optString("categoria")
            ) return novoTexto

            val etapasNovas = novo.optJSONArray("etapas") ?: return novoTexto
            val etapasAntigas = anterior.optJSONArray("etapas") ?: return novoTexto

            fun chave(valor: String) = Formatacao.normalizar(valor)
            val sufixoRodada = Regex("""\s*\(rodada\s+\d+\)$""", RegexOption.IGNORE_CASE)
            fun chaveSessao(valor: String) = chave(valor.replace(sufixoRodada, ""))
            fun data(valor: String): LocalDate? =
                runCatching { LocalDate.parse(valor, formatoData) }.getOrNull()
            fun nome(etapa: JSONObject): String =
                chave(etapa.optString("nomeEvento").ifBlank { etapa.optString("nome") })
            fun circuito(etapa: JSONObject) = chave(etapa.optString("circuito"))
            fun pais(etapa: JSONObject) = chave(etapa.optString("pais"))
            fun dataInicio(etapa: JSONObject): LocalDate? {
                data(etapa.optString("inicio"))?.let { return it }
                val sessoes = etapa.optJSONArray("sessoes") ?: return null
                return (0 until sessoes.length())
                    .mapNotNull { sessoes.optJSONObject(it)?.optString("data") }
                    .mapNotNull(::data)
                    .minOrNull()
            }

            val antigas = (0 until etapasAntigas.length())
                .mapNotNull { i -> etapasAntigas.optJSONObject(i)?.let { i to it } }
            val novas = (0 until etapasNovas.length())
                .mapNotNull { i -> etapasNovas.optJSONObject(i)?.let { i to it } }
            val usadas = mutableSetOf<Int>()
            val associadas = mutableMapOf<Int, Int>()

            for ((indiceNovo, atual) in novas) {
                val nomeAtual = nome(atual)
                val circuitoAtual = circuito(atual)
                val paisAtual = pais(atual)
                val exatas = antigas.filter { (indice, antiga) ->
                    indice !in usadas && circuitoAtual.isNotBlank() && paisAtual.isNotBlank() &&
                        nome(antiga) == nomeAtual && circuito(antiga) == circuitoAtual &&
                        pais(antiga) == paisAtual
                }
                var escolhida = exatas.singleOrNull()?.first

                if (escolhida == null && circuitoAtual.isNotBlank() && paisAtual.isNotBlank()) {
                    val candidatas = antigas.filter { (indice, antiga) ->
                        indice !in usadas && circuito(antiga) == circuitoAtual && pais(antiga) == paisAtual
                    }
                    escolhida = when {
                        candidatas.size == 1 -> candidatas.single().first
                        candidatas.size > 1 && dataInicio(atual) != null -> {
                            val diaAtual = dataInicio(atual)!!
                            val distancias = candidatas.mapNotNull { (indice, antiga) ->
                                dataInicio(antiga)?.let {
                                    indice to kotlin.math.abs(
                                        java.time.temporal.ChronoUnit.DAYS.between(it, diaAtual)
                                    )
                                }
                            }.sortedBy { it.second }
                            if (distancias.size == 1 ||
                                (distancias.size > 1 && distancias[0].second < distancias[1].second)
                            ) distancias.firstOrNull()?.first else null
                        }
                        else -> null
                    }
                }

                if (escolhida != null) {
                    usadas.add(escolhida)
                    associadas[indiceNovo] = escolhida
                }
            }

            for ((indiceNovo, indiceAntigo) in associadas) {
                val atual = etapasNovas.optJSONObject(indiceNovo) ?: continue
                val antiga = etapasAntigas.optJSONObject(indiceAntigo) ?: continue
                val sessoesAtuais = atual.optJSONArray("sessoes") ?: JSONArray().also {
                    atual.put("sessoes", it)
                }
                val sessoesAntigas = antiga.optJSONArray("sessoes") ?: continue
                val porNome = mutableMapOf<String, MutableList<JSONObject>>()
                for (i in 0 until sessoesAtuais.length()) {
                    val sessao = sessoesAtuais.optJSONObject(i) ?: continue
                    porNome.getOrPut(chaveSessao(sessao.optString("nome"))) { mutableListOf() }.add(sessao)
                }

                val ocorrencias = mutableMapOf<String, Int>()
                for (i in 0 until sessoesAntigas.length()) {
                    val sessaoAntiga = sessoesAntigas.optJSONObject(i) ?: continue
                    val chaveDaSessao = chaveSessao(sessaoAntiga.optString("nome"))
                    if (chaveDaSessao.isBlank()) continue
                    val ocorrencia = ocorrencias.getOrDefault(chaveDaSessao, 0)
                    ocorrencias[chaveDaSessao] = ocorrencia + 1
                    val destino = porNome[chaveDaSessao]?.getOrNull(ocorrencia)
                    val horarioAntigo = sessaoAntiga.optString("horario").trim()
                    val horarioAtual = destino?.optString("horario").orEmpty().trim()
                    val horarioPendente = horarioAtual.isBlank() ||
                        horarioAtual.equals("A confirmar", true) ||
                        horarioAtual.equals("TBA", true) ||
                        horarioAtual.equals("TBC", true)

                    if (destino != null) {
                        if (!sessaoAntiga.optBoolean("provisorio") && horarioPendente &&
                            horarioAntigo.isNotBlank() &&
                            !horarioAntigo.equals("A confirmar", true) &&
                            !horarioAntigo.equals("TBA", true) &&
                            !horarioAntigo.equals("TBC", true)
                        ) {
                            destino.put("horario", horarioAntigo)
                            if (destino.optString("data").isBlank()) {
                                destino.put("data", sessaoAntiga.optString("data"))
                            }
                            destino.put("provisorio", true)
                        }
                        continue
                    }

                    val copia = JSONObject(sessaoAntiga.toString())
                    copia.put("provisorio", true)
                    copia.put("nome_provisorio", true)
                    sessoesAtuais.put(copia)
                    porNome.getOrPut(chaveDaSessao) { mutableListOf() }.add(copia)
                }

                val ordenadas = (0 until sessoesAtuais.length())
                    .mapNotNull { sessoesAtuais.optJSONObject(it) }
                    .sortedWith(compareBy<JSONObject> {
                        data(it.optString("data")) ?: LocalDate.MAX
                    }.thenBy {
                        val horario = it.optString("horario")
                        if (horario.isBlank() || horario.equals("A confirmar", true) ||
                            horario.equals("TBA", true) || horario.equals("TBC", true)
                        ) LocalTime.MAX else runCatching {
                            LocalTime.parse(horario)
                        }.getOrDefault(LocalTime.MAX)
                    })
                val sessoesOrdenadas = JSONArray()
                ordenadas.forEach { sessoesOrdenadas.put(it) }
                atual.put("sessoes", sessoesOrdenadas)

                val dias = ordenadas.mapNotNull { data(it.optString("data")) }
                if (dias.isNotEmpty()) {
                    val inicio = data(atual.optString("inicio"))
                    val fim = data(atual.optString("fim"))
                    val menor = dias.minOrNull()!!
                    val maior = dias.maxOrNull()!!
                    if (inicio == null || menor.isBefore(inicio)) {
                        atual.put("inicio", menor.format(formatoData))
                    }
                    if (fim == null || maior.isAfter(fim)) {
                        atual.put("fim", maior.format(formatoData))
                    }
                }
            }

            for ((indiceAntigo, etapaAntiga) in antigas) {
                if (indiceAntigo in usadas) continue
                val copia = JSONObject(etapaAntiga.toString())
                copia.put("provisorio", true)
                copia.optJSONArray("sessoes")?.let { sessoes ->
                    for (i in 0 until sessoes.length()) {
                        sessoes.optJSONObject(i)?.let {
                            it.put("provisorio", true)
                            it.put("nome_provisorio", true)
                        }
                    }
                }
                etapasNovas.put(copia)
            }

            // Rodadas FE podem ser renumeradas quando a fonte acrescenta/remove uma rodada.
            // Mantém os números atuais da fonte e tira apenas o sufixo de uma sessão antiga
            // que colidiria com uma rodada atual; a sessão continua visível como provisória.
            val regexRodada = Regex("""\\bRodada\\s+(\\d+)\\b""", RegexOption.IGNORE_CASE)
            val rodadasAtuais = mutableSetOf<Int>()
            val sessoesProvisorias = mutableListOf<JSONObject>()
            for (i in 0 until etapasNovas.length()) {
                val sessoes = etapasNovas.optJSONObject(i)?.optJSONArray("sessoes") ?: continue
                for (j in 0 until sessoes.length()) {
                    val sessao = sessoes.optJSONObject(j) ?: continue
                    val numero = regexRodada.find(sessao.optString("nome"))?.groupValues?.getOrNull(1)?.toIntOrNull()
                        ?: continue
                    if (sessao.optBoolean("nome_provisorio")) {
                        sessoesProvisorias.add(sessao)
                    } else {
                        rodadasAtuais.add(numero)
                    }
                }
            }
            for (sessao in sessoesProvisorias) {
                val nome = sessao.optString("nome")
                val numero = regexRodada.find(nome)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: continue
                if (!rodadasAtuais.add(numero)) {
                    sessao.put(
                        "nome",
                        nome.replace(Regex("""\\s*\\(Rodada\\s+\\d+\\)""", RegexOption.IGNORE_CASE), "")
                    )
                }
            }

            val ordenadas = (0 until etapasNovas.length())
                .mapNotNull { etapasNovas.optJSONObject(it) }
                .sortedBy { dataInicio(it) ?: LocalDate.MAX }
            val resultado = JSONArray()
            ordenadas.forEachIndexed { indice, etapa ->
                etapa.put("etapa", indice + 1)
                resultado.put(etapa)
            }
            novo.put("etapas", resultado)
            novo.toString()
        } catch (e: Exception) {
            registrarFalha("MescladorDeCalendarioJson.mesclar", e)
            novoTexto
        }
    }
}

/** Momento da última instalação/atualização do APK (não muda enquanto o processo vive). */
private object InstalacaoDoApp {
    @Volatile
    private var momento: Long? = null

    fun ultimaAtualizacao(context: Context): Long =
        momento ?: context.packageManager
            .getPackageInfo(context.packageName, 0)
            .lastUpdateTime
            .also { momento = it }
}
