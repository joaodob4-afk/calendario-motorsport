package com.motorsport.calendario

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * Carregamento, validação e conversão do calendário de F2 e F3 (mesmo formato de JSON).
 * Cada categoria só informa a origem dos dados: ver F2CalendarJson e F3CalendarJson.
 */
abstract class CalendarioFormulaJunior(
    internal val categoria: String,
    urlJson: String,
    arquivoAsset: String,
    arquivoCache: String,
    exigirIndiceConfirmado: Boolean = false,
    private val filtrarSessao: ((String) -> Boolean)? = null,
    private val permitirCalendarioVazio: Boolean = false,
    private val preservarCacheDaMesmaTemporada: Boolean = true
) {

    // Algumas categorias, como NASCAR, podem ter um calendário oficial publicado
    // antes da divulgação de qualquer sessão de pista.
    private val minimoEtapasValidas = if (permitirCalendarioVazio) 0 else 1

    private val formatoData = DateTimeFormatter
        .ofPattern("dd/MM/uuuu")
        .withResolverStyle(ResolverStyle.STRICT)

    private val fonte = FonteDeCalendario(
        nome = "${categoria}CalendarJson",
        urlJson = urlJson,
        arquivoAsset = arquivoAsset,
        arquivoCache = arquivoCache,
        validarIndiceConfirmado = { texto ->
            !exigirIndiceConfirmado || JSONObject(texto).optBoolean("indice_confirmado", false)
        },
        mesclarCacheDaMesmaTemporada = if (preservarCacheDaMesmaTemporada) {
            ::mesclarCacheDaMesmaTemporada
        } else {
            { novo, _ -> novo }
        },
        aceitarCalendarioVazio = { texto ->
            permitirCalendarioVazio && runCatching {
                val raiz = JSONObject(texto)
                raiz.optString("categoria").trim().equals(categoria, ignoreCase = true) &&
                    raiz.optJSONArray("etapas")?.length() == 0
            }.getOrDefault(false)
        }
    ) { interpretar(it) }

    /**
     * Mantém sessões e etapas conhecidas se uma resposta da mesma temporada vier incompleta.
     * A fonte continua prevalecendo quando publica um horário confirmado.
     */
    private fun mesclarCacheDaMesmaTemporada(
        novoTexto: String,
        anteriorTexto: String
    ): String {
        return try {
            val novo = JSONObject(novoTexto)
            val anterior = JSONObject(anteriorTexto)
            val temporadaNova = novo.optString("temporada")
            if (temporadaNova.isBlank() || temporadaNova != anterior.optString("temporada") ||
                novo.optString("categoria") != anterior.optString("categoria")
            ) return novoTexto

            val etapasNovas = novo.optJSONArray("etapas") ?: return novoTexto
            val etapasAntigas = anterior.optJSONArray("etapas") ?: return novoTexto

            fun chave(valor: String): String = Formatacao.normalizar(valor)
            fun data(texto: String): LocalDate? =
                runCatching { LocalDate.parse(texto, formatoData) }.getOrNull()
            fun dataEtapa(etapa: JSONObject): LocalDate? {
                data(etapa.optString("inicio"))?.let { return it }
                val sessoes = etapa.optJSONArray("sessoes") ?: return null
                return (0 until sessoes.length())
                    .mapNotNull { sessoes.optJSONObject(it)?.optString("data") }
                    .mapNotNull(::data)
                    .minOrNull()
            }
            fun identidade(etapa: JSONObject): Triple<String, String, String> = Triple(
                chave(etapa.optString("nomeEvento")),
                chave(etapa.optString("circuito")),
                chave(etapa.optString("pais"))
            )

            val antigas = (0 until etapasAntigas.length())
                .mapNotNull { indice -> etapasAntigas.optJSONObject(indice)?.let { indice to it } }
            val novas = (0 until etapasNovas.length())
                .mapNotNull { indice -> etapasNovas.optJSONObject(indice)?.let { indice to it } }
            val usadas = mutableSetOf<Int>()
            val associadas = mutableMapOf<Int, Int>()

            for ((indiceNovo, etapaNova) in novas) {
                val idNova = identidade(etapaNova)
                val candidatasExatas = antigas.filter { (indiceAntigo, etapaAntiga) ->
                    indiceAntigo !in usadas && identidade(etapaAntiga) == idNova &&
                        idNova.second.isNotBlank() && idNova.third.isNotBlank()
                }
                var escolhida = candidatasExatas.singleOrNull()?.first

                if (escolhida == null && idNova.second.isNotBlank() && idNova.third.isNotBlank()) {
                    val candidatas = antigas.filter { (indiceAntigo, etapaAntiga) ->
                        indiceAntigo !in usadas &&
                            chave(etapaAntiga.optString("circuito")) == idNova.second &&
                            chave(etapaAntiga.optString("pais")) == idNova.third
                    }
                    escolhida = when {
                        candidatas.size == 1 -> candidatas.single().first
                        candidatas.size > 1 && dataEtapa(etapaNova) != null -> {
                            val atual = dataEtapa(etapaNova)!!
                            val distancias = candidatas.mapNotNull { (indice, etapaAntiga) ->
                                dataEtapa(etapaAntiga)?.let {
                                    indice to kotlin.math.abs(
                                        java.time.temporal.ChronoUnit.DAYS.between(it, atual)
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
                    porNome.getOrPut(chave(sessao.optString("nome"))) { mutableListOf() }.add(sessao)
                }

                val ocorrencias = mutableMapOf<String, Int>()
                for (i in 0 until sessoesAntigas.length()) {
                    val sessaoAntiga = sessoesAntigas.optJSONObject(i) ?: continue
                    val nome = chave(sessaoAntiga.optString("nome"))
                    if (nome.isBlank()) continue
                    val ocorrencia = ocorrencias.getOrDefault(nome, 0)
                    ocorrencias[nome] = ocorrencia + 1
                    val destino = porNome[nome]?.getOrNull(ocorrencia)
                    val horarioAntigo = sessaoAntiga.optString("horario").trim()
                    val horarioAtual = destino?.optString("horario").orEmpty().trim()
                    val pendente = horarioAtual.isBlank() ||
                        horarioAtual.equals("A confirmar", true) ||
                        horarioAtual.equals("TBA", true) ||
                        horarioAtual.equals("TBC", true)

                    if (destino != null) {
                        if (!sessaoAntiga.optBoolean("provisorio") && pendente &&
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
                    sessoesAtuais.put(copia)
                    porNome.getOrPut(nome) { mutableListOf() }.add(copia)
                }
            }

            // Etapas inteiras omitidas também permanecem disponíveis, sempre como provisórias.
            for ((indiceAntigo, etapaAntiga) in antigas) {
                if (indiceAntigo in usadas) continue
                val copia = JSONObject(etapaAntiga.toString())
                copia.put("provisorio", true)
                copia.optJSONArray("sessoes")?.let { sessoes ->
                    for (i in 0 until sessoes.length()) {
                        sessoes.optJSONObject(i)?.put("provisorio", true)
                    }
                }
                etapasNovas.put(copia)
            }

            // O número é ordinal de exibição; renumeramos após recuperar etapas no meio da lista.
            val ordenadas = (0 until etapasNovas.length())
                .mapNotNull { etapasNovas.optJSONObject(it) }
                .sortedBy { dataEtapa(it) ?: LocalDate.MAX }
            val resultado = JSONArray()
            ordenadas.forEachIndexed { indice, etapa ->
                etapa.put("etapa", indice + 1)
                resultado.put(etapa)
            }
            novo.put("etapas", resultado)
            novo.toString()
        } catch (e: Exception) {
            registrarFalha("${categoria}CalendarJson.mesclarCache", e)
            novoTexto
        }
    }

    /** Cache baixado ou JSON do APK, o que for mais recente. Lista vazia se nenhum for válido. */
    fun carregar(context: Context): List<FormulaJuniorEvent> =
        fonte.carregar(context).map { it.noFusoDoAparelho() }.sortedBy { it.etapa }

    /** Indica se cache ou asset continha um calendário válido, mesmo sem horários confirmados. */
    internal fun fonteDisponivel(context: Context): Boolean =
        fonte.carregarComResultado(context).fonteValida

    /** Atualiza em segundo plano; mantém compatibilidade com os consumidores existentes. */
    fun atualizar(context: Context, aoTerminar: (() -> Unit)? = null) =
        fonte.atualizar(context, aoTerminar)

    /** Retorna também se atualizou, não houve mudança, foi ignorado ou falhou. */
    internal fun atualizarComResultado(
        context: Context,
        aoConcluir: (ResultadoAtualizacaoCalendario) -> Unit
    ) = fonte.atualizarComResultado(context, aoConcluir)

    /** Valida e grava no cache. Devolve false, sem tocar no cache, se for inválido. */
    internal fun gravarCacheSeguro(context: Context, conteudo: String): Boolean =
        fonte.gravarCache(context, conteudo)

    fun comoEtapas(eventos: List<FormulaJuniorEvent>): List<MainActivity.Etapa> {
        val lista = mutableListOf<MainActivity.Etapa>()

        for (evento in eventos) {
            try {
                val inicio = LocalDate.parse(evento.inicio, formatoData)
                val fim = LocalDate.parse(evento.fim, formatoData)

                if (fim.isBefore(inicio)) continue

                val pais = if (
                    evento.pais == "Emirados Árabes Unidos"
                ) {
                    "Abu Dhabi"
                } else {
                    evento.pais
                }

                lista.add(
                    MainActivity.Etapa(
                        categoria = categoria,
                        pais = pais,
                        circuito = evento.circuito,
                        data = F1CalendarApi.formatarPeriodo(inicio, fim),
                        dataInicio = inicio.toString(),
                        dataFim = fim.toString(),
                        nomeEvento = evento.nomeEvento
                    )
                )
            } catch (e: Exception) {
                registrarDescarte("${categoria}CalendarJson.comoEtapas", e)
                // Ignora somente a etapa cuja data é inválida.
            }
        }

        return lista.sortedBy { it.dataInicio }
    }
    /**
     * Rejeita calendários incompletos, etapas duplicadas,
     * datas inválidas, intervalos invertidos e sessões malformadas.
     */
    private fun interpretar(json: String): List<FormulaJuniorEvent> {
        return try {
            val raiz = JSONObject(json)
            if (!raiz.optString("categoria").trim().equals(categoria, ignoreCase = true)) {
                return emptyList()
            }
            val etapas = raiz.getJSONArray("etapas")

            if (etapas.length() < minimoEtapasValidas) {
                return emptyList()
            }

            val eventos = mutableListOf<FormulaJuniorEvent>()
            val numerosEtapas = mutableSetOf<Int>()

            for (i in 0 until etapas.length()) {
                val etapa = etapas.getJSONObject(i)

                val numero = etapa.getInt("etapa")
                val circuito = etapa.getString("circuito").trim()
                val pais = etapa.getString("pais").trim()
                val inicioTexto = etapa.getString("inicio")
                val fimTexto = etapa.getString("fim")

                if (numero <= 0) return emptyList()
                if (!numerosEtapas.add(numero)) return emptyList()
                if (circuito.isBlank() || pais.isBlank()) {
                    return emptyList()
                }

                val inicio = LocalDate.parse(inicioTexto, formatoData)
                val fim = LocalDate.parse(fimTexto, formatoData)

                if (fim.isBefore(inicio)) return emptyList()

                val sessoesJson = etapa.getJSONArray("sessoes")

                val sessoes = mutableListOf<FormulaJuniorSession>()

                for (j in 0 until sessoesJson.length()) {
                    val sessao = sessoesJson.getJSONObject(j)

                    val nome = sessao.getString("nome").trim()
                    val data = sessao.getString("data")
                    val horario = sessao.optString(
                        "horario",
                        "A confirmar"
                    ).ifBlank { "A confirmar" }

                    if (nome.isBlank()) return emptyList()

                    // A data da sessão precisa ser válida.
                    LocalDate.parse(data, formatoData)

                    if (filtrarSessao == null || filtrarSessao.invoke(nome)) {
                        sessoes.add(
                            FormulaJuniorSession(
                                nome = nome,
                                data = data,
                                horario = horario
                            )
                        )
                    }
                }

                eventos.add(
                    FormulaJuniorEvent(
                        etapa = numero,
                        circuito = circuito,
                        pais = pais,
                        inicio = inicioTexto,
                        fim = fimTexto,
                        sessoes = sessoes,
                        nomeEvento = etapa.optString("nomeEvento").trim()
                    )
                )
            }

            eventos.sortedBy { it.etapa }
        } catch (e: Exception) {
            registrarDescarte("${categoria}CalendarJson.interpretar", e)
            emptyList()
        }
    }
}