package com.motorsport.calendario

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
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
internal enum class ResultadoAtualizacaoCalendario {
    ATUALIZADO,
    SEM_ALTERACOES,
    IGNORADO_INTERVALO,
    FALHOU;

    companion object {
        /** Prioriza uma gravação efetiva, depois intervalo, resposta sem mudanças e falha. */
        fun classificar(
            gravou: Boolean,
            semAlteracoes: Boolean,
            ignoradoIntervalo: Boolean
        ): ResultadoAtualizacaoCalendario = when {
            gravou -> ATUALIZADO
            ignoradoIntervalo -> IGNORADO_INTERVALO
            semAlteracoes -> SEM_ALTERACOES
            else -> FALHOU
        }
    }
}

internal class FonteDeCalendario<T>(
    private val nome: String,
    private val urlJson: String,
    private val arquivoAsset: String,
    private val arquivoCache: String,
    private val validarIndiceConfirmado: (String) -> Boolean = { true },
    private val mesclarCacheDaMesmaTemporada: ((String, String) -> String)? = null,
    private val aceitarCalendarioVazio: (String) -> Boolean = { false },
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

    private data class AssinaturaCarregamento(
        val cacheExiste: Boolean,
        val tamanhoCache: Long,
        val modificadoEm: Long,
        val ultimaAtualizacaoApk: Long
    )

    internal data class ResultadoCarregamento<T>(
        val eventos: List<T>,
        val fonteValida: Boolean
    )

    private data class CarregamentoEmMemoria<T>(
        val assinatura: AssinaturaCarregamento,
        val eventos: List<T>,
        val fonteValida: Boolean
    )

    @Volatile
    private var carregamentoEmMemoria: CarregamentoEmMemoria<T>? = null

    private fun assinaturaCarregamento(context: Context): AssinaturaCarregamento {
        val arquivo = File(context.filesDir, arquivoCache)
        return AssinaturaCarregamento(
            cacheExiste = arquivo.isFile,
            tamanhoCache = if (arquivo.isFile) arquivo.length() else 0L,
            modificadoEm = if (arquivo.isFile) arquivo.lastModified() else 0L,
            ultimaAtualizacaoApk = runCatching {
                InstalacaoDoApp.ultimaAtualizacao(context)
            }.getOrDefault(0L)
        )
    }

    /** Eventos do texto, ou null se o texto for inválido ou não tiver etapas. */
    private fun eventosValidos(texto: String): List<T>? {
        synchronized(memoria) {
            if (memoria.containsKey(texto)) return memoria[texto]
        }

        val resultado = try {
            interpretar(texto).takeIf { it.isNotEmpty() || aceitarCalendarioVazio(texto) }
        } catch (e: Exception) {
            registrarDescarte("$nome.validar", e)
            null
        }

        synchronized(memoria) { memoria[texto] = resultado }
        return resultado
    }

    /**
     * Cache baixado ou JSON do APK, o que for mais recente. A leitura do arquivo e do asset
     * acontece uma vez por versão local; chamadas seguintes reutilizam os eventos interpretados.
     * O tamanho/data do cache e a atualização do APK invalidam a cópia em memória.
     */
    fun carregar(context: Context): List<T> = carregarComResultado(context).eventos

    /**
     * Retorna também se havia uma fonte válida. Isso distingue um calendário válido sem
     * sessões com horário confirmado de uma falha em que cache e asset não puderam ser lidos.
     */
    internal fun carregarComResultado(context: Context): ResultadoCarregamento<T> {
        val app = context.applicationContext
        val assinatura = assinaturaCarregamento(app)
        carregamentoEmMemoria?.takeIf { it.assinatura == assinatura }?.let {
            return ResultadoCarregamento(it.eventos, it.fonteValida)
        }

        return synchronized(trava) {
            val assinaturaAtual = assinaturaCarregamento(app)
            carregamentoEmMemoria?.takeIf { it.assinatura == assinaturaAtual }?.let {
                return@synchronized ResultadoCarregamento(it.eventos, it.fonteValida)
            }

            val json = CalendarioJsonTemporada.selecionar(
                lerCache(app),
                lerAsset(app),
                cacheAnteriorAoApk(app)
            )
            val eventosValidos = json?.let(::eventosValidos)
            val eventos = eventosValidos.orEmpty()
            val fonteValida = eventosValidos != null
            val assinaturaFinal = assinaturaCarregamento(app)

            // Se uma gravação ocorreu durante a leitura, não memoriza um resultado possivelmente
            // misturado. A próxima chamada lê novamente o arquivo já estabilizado.
            if (assinaturaAtual == assinaturaFinal) {
                carregamentoEmMemoria = CarregamentoEmMemoria(assinaturaFinal, eventos, fonteValida)
            } else {
                carregamentoEmMemoria = null
            }
            ResultadoCarregamento(eventos, fonteValida)
        }
    }

    /**
     * Mantém a API antiga: os consumidores existentes só são avisados quando o cache muda.
     */
    fun atualizar(context: Context, aoTerminar: (() -> Unit)? = null) {
        atualizarComResultado(context) { resultado ->
            if (resultado == ResultadoAtualizacaoCalendario.ATUALIZADO) aoTerminar?.invoke()
        }
    }

    /**
     * Informa sempre o desfecho real da tentativa, inclusive quando a consulta é dispensada
     * pelo intervalo de revalidação. O callback é entregue na thread principal.
     */
    internal fun atualizarComResultado(
        context: Context,
        aoConcluir: (ResultadoAtualizacaoCalendario) -> Unit
    ) {
        val app = context.applicationContext

        ExecutoresDoApp.io.execute {
            var resultado = ResultadoAtualizacaoCalendario.FALHOU
            var conexao: HttpURLConnection? = null
            val preferencias = app.getSharedPreferences(PREFERENCIAS_HTTP, Context.MODE_PRIVATE)
            val chave = urlJson.hashCode().toString()
            val agora = System.currentTimeMillis()
            val cacheValido = cachePodeSerRevalidado(app)
            val ultimaVerificacao = preferencias.getLong("$chave.verificado_em", 0L)

            val dentroDoIntervalo = cacheValido && ultimaVerificacao > 0L &&
                agora >= ultimaVerificacao &&
                agora - ultimaVerificacao < INTERVALO_REVALIDACAO_MS

            if (dentroDoIntervalo) {
                resultado = ResultadoAtualizacaoCalendario.classificar(false, false, true)
            } else {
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
                    conexao.setRequestProperty("Cache-Control", "no-cache")
                    conexao.setRequestProperty("Pragma", "no-cache")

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
                            salvarValidadores(preferencias, chave, conexao, agora)
                            resultado = ResultadoAtualizacaoCalendario.classificar(false, true, false)
                        }
                        HttpURLConnection.HTTP_OK -> {
                            val texto = conexao.inputStream
                                .bufferedReader(Charsets.UTF_8)
                                .use { it.readText() }

                            val gravou = gravarCacheBaixado(app, texto)
                            if (gravou) {
                                salvarValidadores(preferencias, chave, conexao, agora)
                                resultado = ResultadoAtualizacaoCalendario.classificar(true, false, false)
                            } else {
                                throw java.io.IOException("A resposta remota não passou pela validação ou gravação")
                            }
                        }
                        else -> throw java.io.IOException("HTTP \${conexao.responseCode}")
                    }
                } catch (e: Exception) {
                    registrarFalha("$nome.atualizar", e)
                } finally {
                    try {
                        conexao?.disconnect()
                    } catch (e: Exception) {
                        registrarFalha("$nome.atualizar", e)
                    }
                }
            }

            Handler(Looper.getMainLooper()).post {
                try {
                    aoConcluir(resultado)
                } catch (e: Exception) {
                    registrarFalha("$nome.atualizar", e)
                }
            }
        }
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
        const val INTERVALO_REVALIDACAO_MS = 5L * 60L * 1000L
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
        if (eventosValidos(texto) == null) return false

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
                mesclarCacheDaMesmaTemporada?.invoke(texto, cacheAnterior) ?: texto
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
                carregamentoEmMemoria = null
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
