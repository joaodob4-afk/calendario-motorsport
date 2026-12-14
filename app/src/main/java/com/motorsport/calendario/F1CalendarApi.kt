
package com.motorsport.calendario

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.OffsetDateTime

/**
 * Monta a lista de etapas da F1 a partir da API Jolpica,
 * guarda em cache com gravação segura e nunca lança exceção
 * para a interface do aplicativo.
 */
object F1CalendarApi {

    private const val URL_API =
        "https://api.jolpi.ca/ergast/f1/%d/races/?limit=100"

    // Cópia do calendário guardada no repositório (atualizada pelo workflow atualizar_f1).
    // Serve de semente na primeira abertura e de reserva quando a Jolpica está fora do ar.
    private const val ASSET_CALENDARIO = "f1_calendar.json"
    private const val URL_COPIA =
        "https://raw.githubusercontent.com/joaodob4-afk/calendario-motorsport/main/app/src/main/assets/f1_calendar.json"
    private const val SETE_DIAS_MS = 7L * 24 * 60 * 60 * 1000

    private const val ARQUIVO_CACHE = "f1_races_cache.json"
    private const val ARQUIVO_TEMPORARIO = "f1_races_cache.tmp"
    private const val MINIMO_CORRIDAS_VALIDAS = 1

    // Serializa atualizações que podem ser disparadas por mais de uma tela.
    private val cacheLock = Any()

    private val MESES = arrayOf(
        "JAN", "FEV", "MAR", "ABR", "MAI", "JUN",
        "JUL", "AGO", "SET", "OUT", "NOV", "DEZ"
    )

    private val CONHECIDOS = mapOf(
        "albert_park" to Pair("Austrália", "Melbourne"),
        "shanghai" to Pair("China", "Xangai"),
        "suzuka" to Pair("Japão", "Suzuka"),
        "bahrain" to Pair("Bahrein", "Sakhir"),
        "jeddah" to Pair("Arábia Saudita", "Jeddah"),
        "miami" to Pair("Estados Unidos", "Miami"),
        "villeneuve" to Pair("Canadá", "Montreal"),
        "monaco" to Pair("Mônaco", "Monte Carlo"),
        "catalunya" to Pair("Espanha", "Barcelona"),
        "red_bull_ring" to Pair("Áustria", "Spielberg"),
        "silverstone" to Pair("Reino Unido", "Silverstone"),
        "spa" to Pair("Bélgica", "Spa-Francorchamps"),
        "hungaroring" to Pair("Hungria", "Budapeste"),
        "zandvoort" to Pair("Holanda", "Zandvoort"),
        "monza" to Pair("Itália", "Monza"),
        "madring" to Pair("Espanha", "Madrid"),
        "baku" to Pair("Azerbaijão", "Baku"),
        "marina_bay" to Pair("Singapura", "Marina Bay"),
        "americas" to Pair("Estados Unidos", "Austin"),
        "rodriguez" to Pair("México", "Cidade do México"),
        "vegas" to Pair("Estados Unidos", "Las Vegas"),
        "losail" to Pair("Catar", "Lusail"),
        "yas_marina" to Pair("Abu Dhabi", "Yas Marina")
    )

    // O endpoint "alpha" (fonte principal) usa IDs opacos como "circuit_5jHWvmoM", que nunca
    // batem com CONHECIDOS. Nesse caso usamos a cidade que a própria API informa.
    private val CONHECIDOS_POR_CIDADE = mapOf(
        "melbourne" to Pair("Austrália", "Melbourne"),
        "shanghai" to Pair("China", "Xangai"),
        "suzuka" to Pair("Japão", "Suzuka"),
        "sakhir" to Pair("Bahrein", "Sakhir"),
        "jeddah" to Pair("Arábia Saudita", "Jeddah"),
        "miami" to Pair("Estados Unidos", "Miami"),
        "montreal" to Pair("Canadá", "Montreal"),
        "monte carlo" to Pair("Mônaco", "Monte Carlo"),
        "monaco" to Pair("Mônaco", "Monte Carlo"),
        "barcelona" to Pair("Espanha", "Barcelona"),
        "spielberg" to Pair("Áustria", "Spielberg"),
        "silverstone" to Pair("Reino Unido", "Silverstone"),
        "spa" to Pair("Bélgica", "Spa-Francorchamps"),
        "spa-francorchamps" to Pair("Bélgica", "Spa-Francorchamps"),
        "budapest" to Pair("Hungria", "Budapeste"),
        "zandvoort" to Pair("Holanda", "Zandvoort"),
        "monza" to Pair("Itália", "Monza"),
        "madrid" to Pair("Espanha", "Madrid"),
        "baku" to Pair("Azerbaijão", "Baku"),
        "marina bay" to Pair("Singapura", "Marina Bay"),
        "singapore" to Pair("Singapura", "Marina Bay"),
        "austin" to Pair("Estados Unidos", "Austin"),
        "mexico city" to Pair("México", "Cidade do México"),
        "las vegas" to Pair("Estados Unidos", "Las Vegas"),
        "lusail" to Pair("Catar", "Lusail"),
        "yas marina" to Pair("Abu Dhabi", "Yas Marina"),
        "abu dhabi" to Pair("Abu Dhabi", "Yas Marina"),
        "kuala lumpur" to Pair("Malásia", "Kuala Lumpur")
    )

    private val PAISES = mapOf(
        "Australia" to "Austrália",
        "China" to "China",
        "Japan" to "Japão",
        "Bahrain" to "Bahrein",
        "Saudi Arabia" to "Arábia Saudita",
        "USA" to "Estados Unidos",
        "United States" to "Estados Unidos",
        "Canada" to "Canadá",
        "Monaco" to "Mônaco",
        "Spain" to "Espanha",
        "Austria" to "Áustria",
        "UK" to "Reino Unido",
        "United Kingdom" to "Reino Unido",
        "Great Britain" to "Reino Unido",
        "Belgium" to "Bélgica",
        "Hungary" to "Hungria",
        "Netherlands" to "Holanda",
        "Italy" to "Itália",
        "Azerbaijan" to "Azerbaijão",
        "Singapore" to "Singapura",
        "Mexico" to "México",
        "Brazil" to "Brasil",
        "Qatar" to "Catar",
        "Malaysia" to "Malásia",
        "UAE" to "Abu Dhabi",
        "United Arab Emirates" to "Abu Dhabi"
    )

    private val SESSOES = listOf(
        "FirstPractice", "SecondPractice", "ThirdPractice",
        "SprintQualifying", "SprintShootout", "Sprint", "Qualifying"
    )

    /**
     * Se o cache estiver ausente ou inválido, usa a cópia embutida como ponto de partida.
     * Um cache válido e mais recente é mantido.
     */
    fun semearDoAsset(context: Context): Boolean {
        val app = context.applicationContext
        try {
            val cache = File(app.filesDir, ARQUIVO_CACHE)
            val texto = {
                app.assets.open(ASSET_CALENDARIO).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
            if (!cache.isFile) {
                // Validadores antigos não podem representar um cache que já não existe.
                app.getSharedPreferences("f1_revalidacao_http", Context.MODE_PRIVATE)
                    .edit().clear().apply()
            } else {
                val cacheAtual = cache.readText(Charsets.UTF_8)
                if (!cachePodeSerRevalidado(cacheAtual)) {
                    // Um ETag não pode validar um arquivo local corrompido.
                    app.getSharedPreferences("f1_revalidacao_http", Context.MODE_PRIVATE)
                        .edit().clear().apply()
                } else {
                    // Cache baixado antes da última instalação do APK: o asset novo pode ser
                    // mais recente. Só substitui se a temporada do asset não for mais antiga.
                    val instalacao = app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime
                    if (cache.lastModified() >= instalacao) return false
                    val doAsset = temporadaDe(texto()) ?: return false
                    val doCache = temporadaDe(cacheAtual)
                    if (doCache != null && doAsset < doCache) return false
                }
            }
            return gravarCacheSeguro(app.filesDir, texto())
        } catch (e: java.io.FileNotFoundException) {
            // Este build não traz a cópia embutida: nada a semear.
            return false
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.semearDoAsset", e)
            return false
        }
    }

    internal fun cachePodeSerRevalidado(texto: String?): Boolean =
        !texto.isNullOrBlank() && runCatching {
            interpretar(texto).size >= MINIMO_CORRIDAS_VALIDAS
        }.getOrDefault(false)

    private fun temporadaDe(json: String): Int? =
        try {
            JSONObject(json).getJSONObject("MRData").getJSONObject("RaceTable")
                .optString("season", "").toIntOrNull()
        } catch (e: Exception) {
            registrarDescarte("F1CalendarApi.temporadaDe", e)
            null
        }

    fun carregarCache(context: Context): List<MainActivity.Etapa>? {
        semearDoAsset(context)
        return try {
            val arquivo = File(
                context.applicationContext.filesDir,
                ARQUIVO_CACHE
            )

            if (!arquivo.exists() || !arquivo.isFile) {
                return null
            }

            val lista = interpretar(arquivo.readText(Charsets.UTF_8))

            if (lista.size < MINIMO_CORRIDAS_VALIDAS) {
                null
            } else {
                lista
            }
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.carregarCache", e)
            null
        }
    }

    /**
     * Retorna o JSON de uma corrida específica usando o cache local.
     * Assim a tela de detalhes pode funcionar sem conexão.
     */
    fun corridaJsonDoCache(context: Context, circuitId: String): String? {
        if (circuitId.isBlank()) return null

        semearDoAsset(context)
        return try {
            val arquivo = File(
                context.applicationContext.filesDir,
                ARQUIVO_CACHE
            )
            if (!arquivo.isFile) return null

            val corridas = JSONObject(arquivo.readText(Charsets.UTF_8))
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races")

            for (i in 0 until corridas.length()) {
                val corrida = corridas.getJSONObject(i)
                val id = corrida.optJSONObject("Circuit")
                    ?.optString("circuitId", "") ?: ""
                if (id.equals(circuitId, ignoreCase = true)) {
                    return corrida.toString()
                }
            }
            null
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.corridaJsonDoCache", e)
            null
        }
    }

    /**
     * Relaciona a etapa selecionada com a resposta Ergast, mesmo quando a fonte detalhada
     * usa um ID opaco de circuito. Prioriza ID, depois temporada/rodada e, por último,
     * uma localização única dentro da mesma temporada.
     */
    internal fun encontrarCorridaCorrespondente(
        corridas: JSONArray,
        circuitId: String,
        resumo: JSONObject?
    ): JSONObject? {
        val circuitoResumo = resumo?.optJSONObject("Circuit") ?: JSONObject()
        val localResumo = circuitoResumo.optJSONObject("Location") ?: JSONObject()
        val temporada = resumo?.optString("season", "").orEmpty().trim()
        val rodada = resumo?.optString("round", "").orEmpty().trim()
        val cidade = localResumo.optString("locality", "").trim()
        val pais = localResumo.optString("country", "").trim()

        fun mesmaTemporada(corrida: JSONObject): Boolean {
            val temporadaApi = corrida.optString("season", "").trim()
            return temporada.isBlank() || temporadaApi.isBlank() || temporadaApi == temporada
        }

        val candidatas = (0 until corridas.length()).mapNotNull { corridas.optJSONObject(it) }
            .filter(::mesmaTemporada)

        candidatas.firstOrNull { corrida ->
            corrida.optJSONObject("Circuit")
                ?.optString("circuitId", "")
                ?.equals(circuitId, ignoreCase = true) == true
        }?.let { return it }

        if (rodada.isNotBlank()) {
            candidatas.firstOrNull { it.optString("round", "").trim() == rodada }
                ?.let { return it }
        }

        if (cidade.isNotBlank()) {
            val porLocal = candidatas.filter { corrida ->
                val localApi = corrida.optJSONObject("Circuit")?.optJSONObject("Location")
                    ?: return@filter false
                val mesmaCidade = localApi.optString("locality", "").trim()
                    .equals(cidade, ignoreCase = true)
                val mesmoPais = pais.isBlank() || localApi.optString("country", "").trim()
                    .equals(pais, ignoreCase = true)
                mesmaCidade && mesmoPais
            }
            if (porLocal.size == 1) return porLocal.single()
        }

        return null
    }

    fun atualizar(
        context: Context,
        aoTerminar: (() -> Unit)? = null
    ) {
        val app = context.applicationContext

        ExecutoresDoApp.io.execute {
            var gravou = semearDoAsset(app)
            var apiRespondeu = false

            try {
                val hoje = LocalDate.now()
                val anoAtual = hoje.year
                val cacheInicial = lerCacheTexto(app)
                val temporadaCache = temporadaDoCalendario(cacheInicial)
                // Um cache/asset já validado da próxima temporada não deve ser
                // substituído por uma consulta tardia à temporada que acabou.
                var ano = if (temporadaCache == anoAtual + 1) temporadaCache else anoAtual

                var respostaDetalhada = try {
                    baixarCalendarioComValidacao(
                        app,
                        "https://api.jolpi.ca/f1/alpha/schedules/$ano/",
                        "detalhado",
                        ano
                    )
                } catch (e: Exception) {
                    registrarFalha("F1CalendarApi.atualizar.detalhado", e)
                    null
                }
                var normalizado = respostaDetalhada?.texto?.let { normalizarProgramacaoDetalhada(it, cacheInicial) }
                val calendarioParaAvaliar = normalizado ?: cacheInicial?.takeIf {
                    temporadaDoCalendario(it) == ano
                }

                // Depois da última corrida, tenta a próxima temporada. A troca só ocorre
                // quando a fonte futura devolve um calendário válido ou confirma um 304
                // para um cache que realmente pertence àquela temporada.
                if (ano == anoAtual && calendarioParaAvaliar != null &&
                    temporadaConcluida(calendarioParaAvaliar, hoje)
                ) {
                    val proximoAno = anoAtual + 1
                    try {
                        val respostaProxima = baixarCalendarioComValidacao(
                            app,
                            "https://api.jolpi.ca/f1/alpha/schedules/$proximoAno/",
                            "detalhado",
                            proximoAno
                        )
                        val normalizadoProximo = respostaProxima?.texto?.let { normalizarProgramacaoDetalhada(it, cacheInicial) }
                        when {
                            respostaProxima?.inalterado == true -> {
                                ano = proximoAno
                                respostaDetalhada = respostaProxima
                                normalizado = null
                                apiRespondeu = true
                            }
                            normalizadoProximo != null &&
                                temporadaDoCalendario(normalizadoProximo) == proximoAno &&
                                interpretar(normalizadoProximo).size >= MINIMO_CORRIDAS_VALIDAS -> {
                                ano = proximoAno
                                respostaDetalhada = respostaProxima
                                normalizado = normalizadoProximo
                            }
                        }
                    } catch (e: Exception) {
                        registrarFalha("F1CalendarApi.atualizar.proximaTemporada", e)
                    }
                }

                if (respostaDetalhada?.inalterado == true) {
                    apiRespondeu = true
                } else if (normalizado != null &&
                    temporadaDoCalendario(normalizado) == ano &&
                    interpretar(normalizado).size >= MINIMO_CORRIDAS_VALIDAS
                ) {
                    val comHorariosAnteriores = preservarHorariosDaTemporadaAnterior(
                        normalizado, lerCacheTexto(app)
                    )
                    gravou = gravarCacheSeguro(app.filesDir, comHorariosAnteriores)
                    if (gravou) {
                        respostaDetalhada?.let { salvarValidadoresF1(app, it) }
                        apiRespondeu = true
                    }
                } else {
                    // Compatibilidade: se a fonte detalhada falhar, consulta o endpoint
                    // básico da mesma temporada, nunca o endpoint genérico /current/.
                    val respostaBasica = baixarCalendarioComValidacao(
                        app, URL_API.format(ano), "basico-$ano", ano
                    )
                    if (respostaBasica?.inalterado == true) {
                        apiRespondeu = true
                    } else {
                        val basico = respostaBasica?.texto
                        if (basico != null && temporadaDoCalendario(basico) == ano &&
                            interpretar(basico).size >= MINIMO_CORRIDAS_VALIDAS
                        ) {
                            apiRespondeu = true
                            if (!cacheDaTemporadaTemSessoes(app, ano)) {
                                val comHorariosAnteriores = preservarHorariosDaTemporadaAnterior(
                                    basico, lerCacheTexto(app)
                                )
                                gravou = gravarCacheSeguro(app.filesDir, comHorariosAnteriores)
                            }
                            salvarValidadoresF1(app, respostaBasica)
                        }
                    }
                }
            } catch (e: Exception) {
                registrarFalha("F1CalendarApi.atualizar", e)
                // Sem internet ou resposta válida: preserva o cache anterior.
            }

            if (!apiRespondeu && !cacheRecente(app)) {
                if (atualizarPelaCopiaDoRepositorio(app)) gravou = true
            }

            if (gravou && aoTerminar != null) {
                Handler(Looper.getMainLooper()).post {
                    try {
                        aoTerminar()
                    } catch (e: Exception) {
                        registrarFalha("F1CalendarApi.atualizar", e)
                    }
                }
            }
        }
    }

    internal fun temporadaDoCalendario(texto: String?): Int? = try {
        if (texto.isNullOrBlank()) null else JSONObject(texto)
            .getJSONObject("MRData")
            .getJSONObject("RaceTable")
            .optString("season", "")
            .toIntOrNull()
    } catch (e: Exception) {
        registrarDescarte("F1CalendarApi.temporadaDoCalendario", e)
        null
    }

    internal fun temporadaConcluida(texto: String, hoje: LocalDate): Boolean = try {
        val corridas = JSONObject(texto).getJSONObject("MRData")
            .getJSONObject("RaceTable").getJSONArray("Races")
        if (corridas.length() == 0) {
            false
        } else {
            val datas = (0 until corridas.length()).mapNotNull { indice ->
                corridas.optJSONObject(indice)?.optString("date", "")
                    ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            }
            datas.isNotEmpty() && datas.maxOrNull()!!.isBefore(hoje)
        }
    } catch (e: Exception) {
        registrarDescarte("F1CalendarApi.temporadaConcluida", e)
        false
    }

    private fun lerCacheTexto(context: Context): String? = try {
        val arquivo = File(context.applicationContext.filesDir, ARQUIVO_CACHE)
        if (arquivo.isFile) arquivo.readText(Charsets.UTF_8) else null
    } catch (e: Exception) {
        registrarFalha("F1CalendarApi.lerCacheTexto", e)
        null
    }

    /** Mescla horários do cache da temporada anterior sem substituir dados atuais. */
    internal fun preservarHorariosDaTemporadaAnterior(
        novoTexto: String,
        anteriorTexto: String?
    ): String {
        if (anteriorTexto.isNullOrBlank()) return novoTexto
        return try {
            val novo = JSONObject(novoTexto)
            val anterior = JSONObject(anteriorTexto)
            val tabelaNova = novo.getJSONObject("MRData").getJSONObject("RaceTable")
            val tabelaAntiga = anterior.getJSONObject("MRData").getJSONObject("RaceTable")
            val temporadaNova = tabelaNova.optString("season")
            val temporadaAntiga = tabelaAntiga.optString("season")
            if (temporadaNova.isBlank() || temporadaNova == temporadaAntiga) return novoTexto

            val corridasNovas = tabelaNova.getJSONArray("Races")
            val corridasAntigas = tabelaAntiga.getJSONArray("Races")
            val antigasPorCircuito = mutableMapOf<String, MutableList<JSONObject>>()

            fun chave(corrida: JSONObject): String {
                val circuito = corrida.optJSONObject("Circuit") ?: JSONObject()
                val local = circuito.optJSONObject("Location") ?: JSONObject()
                val nome = circuito.optString("circuitName").trim().lowercase()
                val pais = local.optString("country").trim().lowercase()
                return "$nome|$pais"
            }

            for (i in 0 until corridasAntigas.length()) {
                val antiga = corridasAntigas.optJSONObject(i) ?: continue
                antigasPorCircuito.getOrPut(chave(antiga)) { mutableListOf() }.add(antiga)
            }

            var preservados = 0
            for (i in 0 until corridasNovas.length()) {
                val corrida = corridasNovas.optJSONObject(i) ?: continue
                val candidatas = antigasPorCircuito[chave(corrida)] ?: continue
                if (candidatas.size != 1) continue
                val antiga = candidatas.single()

                val deslocamento = try {
                    java.time.temporal.ChronoUnit.DAYS.between(
                        LocalDate.parse(antiga.getString("date")),
                        LocalDate.parse(corrida.getString("date"))
                    )
                } catch (e: Exception) {
                    registrarDescarte("F1CalendarApi.preservarHorarios", e)
                    0L
                }

                if (!corrida.has("time") && antiga.has("time") && !antiga.optBoolean("time_provisorio")) {
                    corrida.put("time", antiga.getString("time"))
                    corrida.put("time_provisorio", true)
                    preservados++
                }

                for (campo in SESSOES) {
                    val sessaoAntiga = antiga.optJSONObject(campo) ?: continue
                    if (sessaoAntiga.optBoolean("provisorio")) continue
                    val sessaoAtual = corrida.optJSONObject(campo)
                    if (sessaoAtual?.optString("time").orEmpty().isNotBlank()) continue

                    val copia = JSONObject(sessaoAntiga.toString())
                    val dataAntiga = copia.optString("date")
                    if (dataAntiga.isNotBlank()) {
                        try {
                            copia.put("date", LocalDate.parse(dataAntiga).plusDays(deslocamento).toString())
                        } catch (e: Exception) {
                            registrarDescarte("F1CalendarApi.preservarHorarios.data", e)
                        }
                    }
                    copia.put("provisorio", true)
                    corrida.put(campo, copia)
                    preservados++
                }
            }
            if (preservados > 0) {
                android.util.Log.i("F1CalendarApi", "Horários provisórios recuperados: $preservados")
            }
            novo.toString()
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.preservarHorarios", e)
            novoTexto
        }
    }

    /**
     * Detecta se já existe cache da temporada atual com programação de sessões.
     * O endpoint básico não deve apagar esses horários se o endpoint detalhado falhar.
     */
    private fun cacheDaTemporadaTemSessoes(context: Context, ano: Int): Boolean {
        return try {
            val arquivo = File(context.applicationContext.filesDir, ARQUIVO_CACHE)
            if (!arquivo.isFile) return false

            val tabela = JSONObject(arquivo.readText(Charsets.UTF_8))
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")

            if (tabela.optString("season", "") != ano.toString()) return false

            val corridas = tabela.getJSONArray("Races")
            for (i in 0 until corridas.length()) {
                val corrida = corridas.getJSONObject(i)
                for (sessao in SESSOES) {
                    if (corrida.optJSONObject(sessao) != null) return true
                }
            }
            false
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.cacheDaTemporadaTemSessoes", e)
            false
        }
    }

    private fun cacheRecente(context: Context): Boolean {
        val arquivo = File(context.applicationContext.filesDir, ARQUIVO_CACHE)
        return arquivo.isFile && System.currentTimeMillis() - arquivo.lastModified() < SETE_DIAS_MS
    }

    private fun atualizarPelaCopiaDoRepositorio(app: Context): Boolean {
        return try {
            val texto = baixarTexto(URL_COPIA)
            interpretar(texto).size >= MINIMO_CORRIDAS_VALIDAS &&
                gravarCacheSeguro(app.filesDir, texto)
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.atualizarPelaCopiaDoRepositorio", e)
            false
        }
    }

    // Usado apenas como último recurso quando as APIs da F1 falham e o cache está antigo.
    private fun baixarTexto(endereco: String): String {
        var conexao: HttpURLConnection? = null
        try {
            conexao = URL(endereco).openConnection() as HttpURLConnection
            conexao.connectTimeout = 10000
            conexao.readTimeout = 10000
            conexao.requestMethod = "GET"
            conexao.setRequestProperty("User-Agent", "CalendarioMotorsport/1.0")
            conexao.setRequestProperty("Accept", "application/json")
            if (conexao.responseCode != HttpURLConnection.HTTP_OK) {
                throw java.io.IOException("HTTP ${conexao.responseCode}")
            }
            return conexao.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conexao?.disconnect()
        }
    }

    private data class RespostaCalendarioF1(
        val texto: String?,
        val etag: String?,
        val lastModified: String?,
        val verificadoEm: Long,
        val chave: String,
        val inalterado: Boolean = false
    )

    private fun baixarCalendarioComValidacao(
        context: Context,
        endereco: String,
        identificador: String,
        temporadaEsperada: Int? = null
    ): RespostaCalendarioF1? {
        val preferencias = context.getSharedPreferences("f1_revalidacao_http", Context.MODE_PRIVATE)
        val chave = "$identificador-${endereco.hashCode()}"
        val agora = System.currentTimeMillis()
        val textoCache = lerCacheTexto(context)
        val cacheValido = cachePodeSerRevalidado(textoCache) &&
            (temporadaEsperada == null || temporadaDoCalendario(textoCache) == temporadaEsperada)
        val ultimaVerificacao = preferencias.getLong("$chave.verificado_em", 0L)
        if (cacheValido && ultimaVerificacao > 0L && agora >= ultimaVerificacao &&
            agora - ultimaVerificacao < INTERVALO_REVALIDACAO_MS
        ) {
            return RespostaCalendarioF1(null, null, null, agora, chave, inalterado = true)
        }
        if (!cacheValido) {
            preferencias.edit()
                .remove("$chave.etag")
                .remove("$chave.modificado_em")
                .remove("$chave.verificado_em")
                .apply()
        }

        var conexao: HttpURLConnection? = null
        try {
            conexao = URL(endereco).openConnection() as HttpURLConnection
            conexao.connectTimeout = 10000
            conexao.readTimeout = 10000
            conexao.requestMethod = "GET"
            conexao.setRequestProperty("User-Agent", "CalendarioMotorsport/1.0")
            conexao.setRequestProperty("Accept", "application/json")
            if (cacheValido) {
                preferencias.getString("$chave.etag", null)?.let {
                    conexao.setRequestProperty("If-None-Match", it)
                }
                preferencias.getString("$chave.modificado_em", null)?.let {
                    conexao.setRequestProperty("If-Modified-Since", it)
                }
            }

            return when (conexao.responseCode) {
                HttpURLConnection.HTTP_NOT_MODIFIED -> {
                    if (!cacheValido) {
                        throw java.io.IOException("HTTP 304 sem cache local válido")
                    }
                    preferencias.edit().putLong("$chave.verificado_em", agora).apply()
                    RespostaCalendarioF1(null, null, null, agora, chave, inalterado = true)
                }
                HttpURLConnection.HTTP_OK -> RespostaCalendarioF1(
                    conexao.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() },
                    conexao.getHeaderField("ETag"),
                    conexao.getHeaderField("Last-Modified"),
                    agora,
                    chave
                )
                else -> throw java.io.IOException("HTTP ${conexao.responseCode}")
            }
        } finally {
            conexao?.disconnect()
        }
    }

    private fun salvarValidadoresF1(context: Context, resposta: RespostaCalendarioF1) {
        context.getSharedPreferences("f1_revalidacao_http", Context.MODE_PRIVATE)
            .edit()
            .putLong("${resposta.chave}.verificado_em", resposta.verificadoEm)
            .apply {
                resposta.etag?.let { putString("${resposta.chave}.etag", it) }
                resposta.lastModified?.let {
                    putString("${resposta.chave}.modificado_em", it)
                }
            }
            .apply()
    }

    private const val INTERVALO_REVALIDACAO_MS = 15L * 60L * 1000L

    /**
     * Converte o endpoint alpha (data.events[].schedule[]) para o formato
     * Ergast já consumido pelas telas de calendário e detalhes.
     */
    internal fun normalizarProgramacaoDetalhada(texto: String, calendarioAnterior: String? = null): String? {
        return try {
            val raiz = JSONObject(texto).getJSONObject("data")
            val eventos = raiz.getJSONArray("events")
            val corridas = JSONArray()
            val tabelaAnterior = calendarioAnterior?.let {
                runCatching {
                    JSONObject(it).getJSONObject("MRData").getJSONObject("RaceTable")
                }.getOrNull()
            }
            val temporadaAtual = raiz.optInt("year", java.time.LocalDate.now().year).toString()
            val corridasAnteriores = if (tabelaAnterior?.optString("season") == temporadaAtual) {
                tabelaAnterior.optJSONArray("Races") ?: JSONArray()
            } else JSONArray()

            for (i in 0 until eventos.length()) {
                val evento = eventos.getJSONObject(i)
                val round = evento.optJSONObject("round") ?: continue
                val circuito = evento.optJSONObject("circuit") ?: continue
                val agenda = evento.optJSONArray("schedule") ?: JSONArray()
                val sessões = JSONObject()

                var dataCorrida = ""
                var horaCorrida = ""
                for (j in 0 until agenda.length()) {
                    val sessao = agenda.optJSONObject(j) ?: continue
                    val codigo = sessao.optString("code", "").uppercase()
                    val timestamp = sessao.optString("timestamp", "")
                    if (timestamp.isBlank() || timestamp == "null") continue
                    val instante = try {
                        java.time.OffsetDateTime.parse(timestamp)
                            .withOffsetSameInstant(java.time.ZoneOffset.UTC)
                    } catch (e: Exception) {
                        registrarDescarte("F1CalendarApi.normalizarProgramacaoDetalhada", e)
                        try {
                            java.time.Instant.parse(timestamp).atOffset(java.time.ZoneOffset.UTC)
                        } catch (e: Exception) {
                            registrarDescarte("F1CalendarApi.normalizarProgramacaoDetalhada", e)
                            continue
                        }
                    }
                    val data = instante.toLocalDate().toString()
                    val hora = instante.toLocalTime().toString().take(8) + "Z"
                    val campo = when (codigo) {
                        "FP1" -> "FirstPractice"
                        "FP2" -> "SecondPractice"
                        "FP3" -> "ThirdPractice"
                        "Q" -> "Qualifying"
                        "SQ" -> "SprintQualifying"
                        "SR", "S" -> "Sprint"
                        "R" -> {
                            dataCorrida = data
                            horaCorrida = hora
                            null
                        }
                        else -> null
                    }
                    if (campo != null) {
                        sessões.put(campo, JSONObject().put("date", data).put("time", hora))
                    }
                }
                // Sem R, nunca usa a data do treino. Reaproveita somente a data
                // já armazenada para a mesma temporada, rodada e circuito.
                if (dataCorrida.isBlank()) {
                    val numeroRodada = round.optInt("number", i + 1).toString()
                    val idCircuito = circuito.optString("id", "round_${i + 1}")
                    val anteriores = (0 until corridasAnteriores.length()).mapNotNull { indice ->
                        corridasAnteriores.optJSONObject(indice)?.takeIf { antiga ->
                            antiga.optString("round") == numeroRodada &&
                                antiga.optJSONObject("Circuit")?.optString("circuitId") == idCircuito &&
                                antiga.optString("date").isNotBlank()
                        }
                    }
                    if (anteriores.size != 1) return null
                    val anterior = anteriores.single()
                    dataCorrida = anterior.optString("date")
                    horaCorrida = anterior.optString("time")
                }
                val local = JSONObject()
                    .put("locality", circuito.optString("locality", ""))
                    .put("country", circuito.optString("country", ""))
                val circuitoErgast = JSONObject()
                    .put("circuitId", circuito.optString("id", "round_${i + 1}"))
                    .put("circuitName", circuito.optString("name", "Circuito"))
                    .put("Location", local)
                val corrida = JSONObject()
                    .put("season", raiz.optInt("year", java.time.LocalDate.now().year).toString())
                    .put("round", round.optInt("number", i + 1).toString())
                    .put("raceName", round.optString("name", "Grande Prêmio"))
                    .put("Circuit", circuitoErgast)
                    .put("date", dataCorrida)
                if (horaCorrida.isNotBlank()) corrida.put("time", horaCorrida)
                val nomes = sessões.keys()
                while (nomes.hasNext()) {
                    val nome = nomes.next()
                    corrida.put(nome, sessões.getJSONObject(nome))
                }
                corridas.put(corrida)
            }
            if (corridas.length() < MINIMO_CORRIDAS_VALIDAS) return null
            JSONObject().put("MRData", JSONObject()
                .put("series", "f1")
                .put("RaceTable", JSONObject()
                    .put("season", raiz.optInt("year", java.time.LocalDate.now().year).toString())
                    .put("Races", corridas)))
                .toString()
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.normalizarProgramacaoDetalhada", e)
            null
        }
    }

    /**
     * Salva o JSON completo do calendário recebido pela tela, preservando
     * os campos de todas as sessões para consulta offline.
     */
    fun salvarCalendarioCompleto(context: Context, json: String): Boolean {
        return try {
            val corridas = JSONObject(json)
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races")
            if (corridas.length() < MINIMO_CORRIDAS_VALIDAS) {
                return false
            }
            gravarCacheSeguro(context.applicationContext.filesDir, json)
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.salvarCalendarioCompleto", e)
            false
        }
    }

    /**
     * Escreve primeiro em um arquivo temporário no mesmo diretório.
     * Só substitui o cache quando a gravação temporária está completa.
     * Se a substituição falhar, preserva o cache anterior.
     */
    internal fun gravarCacheSeguro(
        diretorio: File,
        conteudo: String
    ): Boolean = synchronized(cacheLock) {
        val destino = File(diretorio, ARQUIVO_CACHE)
        val temporario = File(diretorio, ARQUIVO_TEMPORARIO)

        try {
            if (!diretorio.exists() && !diretorio.mkdirs()) {
                return@synchronized false
            }
            if (!diretorio.isDirectory) {
                return@synchronized false
            }

            // Valida antes de criar ou substituir qualquer arquivo.
            if (interpretar(conteudo).size < MINIMO_CORRIDAS_VALIDAS) {
                return@synchronized false
            }
            val conteudoFinal = mesclarCamposConhecidos(destino, conteudo)
            if (interpretar(conteudoFinal).isEmpty()) {
                temporario.delete()
                return@synchronized false
            }

            FileOutputStream(temporario, false).use { saida ->
                saida.write(conteudoFinal.toByteArray(Charsets.UTF_8))
                saida.flush()
                saida.fd.sync()
            }

            // Confere novamente o arquivo escrito antes da troca.
            val textoGravado = temporario.readText(Charsets.UTF_8)
            if (interpretar(textoGravado).size < MINIMO_CORRIDAS_VALIDAS) {
                temporario.delete()
                return@synchronized false
            }

            // O arquivo temporário fica no mesmo diretório; se a troca falhar,
            // o cache antigo permanece disponível.
            val substituiu = temporario.renameTo(destino)
            if (!substituiu) temporario.delete()
            substituiu
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.gravarCacheSeguro", e)
            try {
                temporario.delete()
            } catch (e: Exception) {
                registrarFalha("F1CalendarApi.gravarCacheSeguro", e)
                // A limpeza não deve afetar o aplicativo.
            }
            false
        }
    }

    /**
     * A fonte oficial pode atualizar horários, mas uma resposta parcial da mesma temporada
     * não deve apagar sessões ou etapas já conhecidas. Campos oficiais não vazios prevalecem.
     */
    private fun mesclarCamposConhecidos(destino: File, novoTexto: String): String {
        if (!destino.isFile) return novoTexto

        return try {
            val raizNova = JSONObject(novoTexto)
            val tabelaNova = raizNova.getJSONObject("MRData").getJSONObject("RaceTable")
            val tabelaAntiga = JSONObject(destino.readText(Charsets.UTF_8))
                .getJSONObject("MRData").getJSONObject("RaceTable")
            if (tabelaNova.optString("season", "") != tabelaAntiga.optString("season", "")) {
                return novoTexto
            }

            val corridasNovas = tabelaNova.getJSONArray("Races")
            val corridasAntigas = tabelaAntiga.getJSONArray("Races")

            fun conhecido(valor: String): Boolean {
                val texto = valor.trim()
                return texto.isNotEmpty() &&
                    !texto.equals("null", ignoreCase = true) &&
                    !texto.equals("A confirmar", ignoreCase = true) &&
                    !texto.equals("TBD", ignoreCase = true) &&
                    !texto.equals("TBA", ignoreCase = true)
            }

            fun campoConhecido(objeto: JSONObject, campo: String): Boolean {
                val valor = objeto.optString(campo, "")
                if (!conhecido(valor)) return false
                return when (campo) {
                    "date" -> runCatching { LocalDate.parse(valor) }.isSuccess
                    "time" -> runCatching {
                        OffsetDateTime.parse("2000-01-01T$valor")
                    }.isSuccess
                    else -> true
                }
            }

            fun circuitoId(corrida: JSONObject): String =
                corrida.optJSONObject("Circuit")?.optString("circuitId", "")?.trim().orEmpty()

            val antigasPorCircuito = mutableMapOf<String, JSONObject>()
            for (i in 0 until corridasAntigas.length()) {
                val antiga = corridasAntigas.optJSONObject(i) ?: continue
                val id = circuitoId(antiga)
                if (id.isNotBlank()) antigasPorCircuito[id] = antiga
            }

            val idsNovos = mutableSetOf<String>()
            for (i in 0 until corridasNovas.length()) {
                val nova = corridasNovas.optJSONObject(i) ?: continue
                val id = circuitoId(nova)
                if (id.isNotBlank()) idsNovos.add(id)
                val antiga = antigasPorCircuito[id] ?: continue

                for (campo in listOf("date", "time")) {
                    if (!campoConhecido(nova, campo) && campoConhecido(antiga, campo)
                    ) {
                        nova.put(campo, antiga.optString(campo))
                        nova.put(
                            if (campo == "time") "time_provisorio" else "date_provisorio",
                            true
                        )
                    }
                }

                for (nomeSessao in SESSOES) {
                    val sessaoAntiga = antiga.optJSONObject(nomeSessao) ?: continue
                    val sessaoNova = nova.optJSONObject(nomeSessao)
                    if (sessaoNova == null) {
                        val copia = JSONObject(sessaoAntiga.toString())
                        copia.put("provisorio", true)
                        nova.put(nomeSessao, copia)
                        continue
                    }

                    for (campo in listOf("date", "time")) {
                        if (!campoConhecido(sessaoNova, campo) && campoConhecido(sessaoAntiga, campo)
                        ) {
                            sessaoNova.put(campo, sessaoAntiga.optString(campo))
                            sessaoNova.put("provisorio", true)
                        }
                    }
                }
            }

            // Corridas inteiras omitidas pela resposta também permanecem no cache.
            for (i in 0 until corridasAntigas.length()) {
                val antiga = corridasAntigas.optJSONObject(i) ?: continue
                val id = circuitoId(antiga)
                if (id.isBlank() || id in idsNovos) continue

                val copia = JSONObject(antiga.toString())
                copia.put("provisorio", true)
                if (campoConhecido(copia, "time")) {
                    copia.put("time_provisorio", true)
                }
                if (campoConhecido(copia, "date")) {
                    copia.put("date_provisorio", true)
                }
                for (nomeSessao in SESSOES) {
                    copia.optJSONObject(nomeSessao)?.put("provisorio", true)
                }
                corridasNovas.put(copia)
            }

            // As etapas recuperadas entram na posição cronológica correta.
            val ordenadas = (0 until corridasNovas.length())
                .mapNotNull { corridasNovas.optJSONObject(it) }
                .sortedBy { corrida ->
                    runCatching { LocalDate.parse(corrida.optString("date")) }
                        .getOrDefault(LocalDate.MAX)
                }
            val resultado = JSONArray()
            ordenadas.forEach { resultado.put(it) }
            tabelaNova.put("Races", resultado)

            raizNova.toString()
        } catch (e: Exception) {
            registrarFalha("F1CalendarApi.conhecido", e)
            // Se não for possível ler o cache antigo, não bloqueia a fonte nova.
            novoTexto
        }
    }

    private fun interpretar(json: String): List<MainActivity.Etapa> {
        return try {
            val corridas = JSONObject(json)
                .getJSONObject("MRData")
                .getJSONObject("RaceTable")
                .getJSONArray("Races")

            val lista = mutableListOf<MainActivity.Etapa>()

            for (i in 0 until corridas.length()) {
                val corrida = corridas.getJSONObject(i)
                val circuito = corrida.getJSONObject("Circuit")
                val circuitId = circuito.getString("circuitId")
                // Nome que a própria fonte dá à corrida ("Australian Grand Prix"). O texto
                // "Grande Prêmio" é o que o app grava quando a fonte não traz nome.
                val nomeDaFonte = corrida.optString("raceName", "").trim()
                    .takeIf { it.isNotBlank() && it != "Grande Prêmio" }.orEmpty()
                val local = circuito.optJSONObject("Location")
                val localidade = local?.optString("locality", "") ?: ""
                val paisIngles = local?.optString("country", "") ?: ""

                // Datas no fuso do celular: a corrida pode cair em outro dia que no horário UTC da API.
                val fim = try {
                    Fuso.dataDaF1(corrida.getString("date"), corrida.optString("time", ""))
                        ?: throw IllegalArgumentException("data da corrida inválida")
                } catch (e: Exception) {
                    registrarDescarte("F1CalendarApi.interpretar", e)
                    continue
                }

                var inicio = fim.minusDays(2)
                var menor: LocalDate? = null

                for (chave in SESSOES) {
                    val sessao = corrida.optJSONObject(chave)
                    val texto = sessao?.optString("date", "") ?: ""

                    if (texto.isBlank()) continue

                    val data = Fuso.dataDaF1(texto, sessao?.optString("time", "") ?: "")
                    if (data == null) {
                        registrarDescarte(
                            "F1CalendarApi.interpretar",
                            IllegalArgumentException("data da sessão inválida")
                        )
                        continue
                    }

                    if (menor == null || data.isBefore(menor)) {
                        menor = data
                    }
                }

                if (
                    menor != null &&
                    !menor.isAfter(fim) &&
                    !menor.isBefore(fim.minusDays(4))
                ) {
                    inicio = menor
                }

                val conhecido = CONHECIDOS[circuitId]
                    ?: CONHECIDOS_POR_CIDADE[Formatacao.normalizar(localidade)]
                val pais = conhecido?.first
                    ?: PAISES[paisIngles]
                    ?: paisIngles
                val cidade = conhecido?.second ?: localidade

                lista.add(
                    MainActivity.Etapa(
                        categoria = "F1",
                        pais = pais,
                        circuito = cidade,
                        data = formatarPeriodo(inicio, fim),
                        dataInicio = inicio.toString(),
                        circuitId = circuitId,
                        dataFim = fim.toString(),
                        nomeEvento = nomeDaFonte
                    )
                )
            }

            lista.sortedBy { it.dataInicio }
        } catch (e: Exception) {
            registrarDescarte("F1CalendarApi.interpretar", e)
            emptyList()
        }
    }

    fun formatarPeriodo(
        inicio: LocalDate,
        fim: LocalDate
    ): String {
        fun dia(d: LocalDate) =
            d.dayOfMonth.toString().padStart(2, '0')

        fun mes(d: LocalDate) =
            MESES[d.monthValue - 1]

        return when {
            inicio == fim ->
                "${dia(fim)} ${mes(fim)}"

            inicio.monthValue == fim.monthValue ->
                "${dia(inicio)}–${dia(fim)} ${mes(fim)}"

            else ->
                "${dia(inicio)} ${mes(inicio)}–${dia(fim)} ${mes(fim)}"
        }
    }
}