package com.motorsport.calendario

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.FileOutputStream
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

data class IndyCarSession(
    val nome: String,
    val data: String,
    val horario: String
)

data class IndyCarEvent(
    val etapa: Int,
    val nome: String,
    val circuito: String,
    val local: String,
    val pais: String,
    val inicio: String,
    val fim: String,
    val sessoes: List<IndyCarSession>
)

object IndyCarCalendarJson {

    private const val URL_JSON =
        "https://raw.githubusercontent.com/joaodob4-afk/" +
        "calendario-motorsport/main/app/src/main/assets/indycar_calendar.json"
    private const val MINIMO_ETAPAS_VALIDAS = 1
    private const val ARQUIVO_CACHE = "indycar_calendar_cache.json"

    private val formatoData: DateTimeFormatter =
        DateTimeFormatter.ofPattern("dd/MM/uuuu", Locale.ROOT)
            .withResolverStyle(ResolverStyle.STRICT)

    private val fonte = FonteDeCalendario(
        nome = "IndyCarCalendarJson",
        urlJson = URL_JSON,
        arquivoAsset = "indycar_calendar.json",
        arquivoCache = ARQUIVO_CACHE,
        validarIndiceConfirmado = { texto -> JSONObject(texto).optBoolean("indice_confirmado", false) },
        mesclarCacheDaMesmaTemporada = ::mesclarCacheDaMesmaTemporada
    ) { interpretar(it) }

    private fun mesclarCacheDaMesmaTemporada(
        novoTexto: String,
        anteriorTexto: String
    ): String {
        return try {
            val novo = JSONObject(novoTexto)
            // O índice oficial confirmado é a fonte completa: não ressuscitar sessões
            // ou etapas que foram removidas/omitidas no calendário publicado.
            if (novo.optBoolean("indice_confirmado", false)) return novoTexto
            val anterior = JSONObject(anteriorTexto)
            val temporadaNova = novo.optInt("temporada", 0)
            if (temporadaNova <= 0 || temporadaNova != anterior.optInt("temporada", 0)) {
                return novoTexto
            }

            val etapasNovas = novo.optJSONArray("etapas") ?: return novoTexto
            val etapasAntigas = anterior.optJSONArray("etapas") ?: return novoTexto

            fun chave(valor: String): String = Formatacao.normalizar(valor)

            fun identidade(etapa: JSONObject): String = listOf(
                chave(etapa.optString("nome")),
                chave(etapa.optString("circuito")),
                chave(etapa.optString("pais"))
            ).joinToString("|")

            fun pista(etapa: JSONObject): String = listOf(
                chave(etapa.optString("circuito")),
                chave(etapa.optString("pais"))
            ).joinToString("|")

            fun data(texto: String): LocalDate? =
                runCatching { LocalDate.parse(texto, formatoData) }.getOrNull()

            fun dataInicio(etapa: JSONObject): LocalDate? {
                data(etapa.optString("inicio"))?.let { return it }
                val sessoes = etapa.optJSONArray("sessoes") ?: return null
                return (0 until sessoes.length())
                    .mapNotNull { sessoes.optJSONObject(it)?.optString("data") }
                    .mapNotNull(::data)
                    .minOrNull()
            }

            val antigasPorIdentidade = mutableMapOf<String, MutableList<Int>>()
            val antigasPorPista = mutableMapOf<String, MutableList<Int>>()
            for (i in 0 until etapasAntigas.length()) {
                val etapa = etapasAntigas.optJSONObject(i) ?: continue
                antigasPorIdentidade.getOrPut(identidade(etapa)) { mutableListOf() }.add(i)
                antigasPorPista.getOrPut(pista(etapa)) { mutableListOf() }.add(i)
            }

            val usadas = mutableSetOf<Int>()
            val etapasAssociadas = mutableMapOf<Int, Int>()
            for (i in 0 until etapasNovas.length()) {
                val atual = etapasNovas.optJSONObject(i) ?: continue
                val exatas = antigasPorIdentidade[identidade(atual)].orEmpty()
                    .filterNot { it in usadas }
                val candidatas = if (exatas.size == 1) {
                    exatas
                } else {
                    antigasPorPista[pista(atual)].orEmpty().filterNot { it in usadas }
                }
                val antigaIndice = when {
                    candidatas.size == 1 -> candidatas.single()
                    candidatas.size > 1 && dataInicio(atual) != null -> {
                        val dataAtual = dataInicio(atual)!!
                        val distancias = candidatas.mapNotNull { indice ->
                            val antiga = etapasAntigas.optJSONObject(indice) ?: return@mapNotNull null
                            dataInicio(antiga)?.let { indice to kotlin.math.abs(
                                java.time.temporal.ChronoUnit.DAYS.between(it, dataAtual)
                            ) }
                        }.sortedBy { it.second }
                        if (distancias.size == 1 ||
                            (distancias.size > 1 && distancias[0].second < distancias[1].second)
                        ) distancias.firstOrNull()?.first else null
                    }
                    else -> null
                } ?: continue
                usadas.add(antigaIndice)
                etapasAssociadas[i] = antigaIndice
            }

            var preservadas = 0
            for ((indiceNova, indiceAntiga) in etapasAssociadas) {
                val atual = etapasNovas.optJSONObject(indiceNova) ?: continue
                val antiga = etapasAntigas.optJSONObject(indiceAntiga) ?: continue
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
                        if (pendente && horarioAntigo.isNotBlank() &&
                            !horarioAntigo.equals("A confirmar", true) &&
                            !horarioAntigo.equals("TBA", true) &&
                            !horarioAntigo.equals("TBC", true)
                        ) {
                            destino.put("horario", horarioAntigo)
                            destino.put("data", sessaoAntiga.optString("data"))
                            destino.put("provisorio", true)
                            preservadas++
                        } else if (destino.optString("data").isBlank()) {
                            destino.put("data", sessaoAntiga.optString("data"))
                        }
                        continue
                    }

                    val copia = JSONObject(sessaoAntiga.toString())
                    copia.put("provisorio", true)
                    sessoesAtuais.put(copia)
                    porNome.getOrPut(nome) { mutableListOf() }.add(copia)
                    preservadas++
                }

                val sessoesOrdenadas = (0 until sessoesAtuais.length())
                    .mapNotNull { sessoesAtuais.optJSONObject(it) }
                    .sortedWith(
                        compareBy<JSONObject> {
                            data(it.optString("data")) ?: LocalDate.MAX
                        }.thenBy {
                            val horario = it.optString("horario")
                            if (horario.equals("A confirmar", true) ||
                                horario.equals("TBA", true) || horario.equals("TBC", true)
                            ) LocalTime.MAX
                            else runCatching { LocalTime.parse(horario) }.getOrDefault(LocalTime.MAX)
                        }
                    )
                val sessoesOrdenadasJson = JSONArray()
                sessoesOrdenadas.forEach { sessoesOrdenadasJson.put(it) }
                atual.put("sessoes", sessoesOrdenadasJson)

                val datas = sessoesOrdenadas.mapNotNull { data(it.optString("data")) }
                if (datas.isNotEmpty()) {
                    val inicioAtual = data(atual.optString("inicio"))
                    val fimAtual = data(atual.optString("fim"))
                    val menor = datas.minOrNull()!!
                    val maior = datas.maxOrNull()!!
                    if (inicioAtual == null || menor.isBefore(inicioAtual)) {
                        atual.put("inicio", menor.format(formatoData))
                    }
                    if (fimAtual == null || maior.isAfter(fimAtual)) {
                        atual.put("fim", maior.format(formatoData))
                    }
                }
            }

            // Eventos inteiros omitidos permanecem no cache até a fonte voltar a publicá-los.
            for (i in 0 until etapasAntigas.length()) {
                if (i in usadas) continue
                val copia = etapasAntigas.optJSONObject(i)?.let { JSONObject(it.toString()) } ?: continue
                copia.put("provisorio", true)
                copia.optJSONArray("sessoes")?.let { sessoes ->
                    for (j in 0 until sessoes.length()) {
                        sessoes.optJSONObject(j)?.put("provisorio", true)
                    }
                    preservadas += sessoes.length()
                }
                etapasNovas.put(copia)
            }

            val ordenadas = (0 until etapasNovas.length())
                .mapNotNull { etapasNovas.optJSONObject(it) }
                .sortedBy { dataInicio(it) ?: LocalDate.MAX }
            val numeros = ordenadas.map { it.optInt("etapa", 0) }
            if (numeros.any { it <= 0 } || numeros.size != numeros.toSet().size) {
                ordenadas.forEachIndexed { indice, etapa -> etapa.put("etapa", indice + 1) }
            }
            val resultado = JSONArray()
            ordenadas.forEach { resultado.put(it) }
            novo.put("etapas", resultado)
            if (preservadas > 0) {
                android.util.Log.i(
                    "IndyCarCalendarJson",
                    "Sessões e etapas preservadas na mesma temporada: $preservadas"
                )
            }
            novo.toString()
        } catch (e: Exception) {
            registrarFalha("IndyCarCalendarJson.mesclarCache", e)
            novoTexto
        }
    }

    /** Cache baixado ou JSON do APK, o que for mais recente. Lista vazia se nenhum for válido. */
    fun carregar(context: Context): List<IndyCarEvent> =
        fonte.carregar(context).map { it.noFusoDoAparelho() }.sortedBy { it.etapa }

    internal fun fonteDisponivel(context: Context): Boolean =
        fonte.carregarComResultado(context).fonteValida

    /** Atualiza em segundo plano; mantém compatibilidade com os consumidores existentes. */
    fun atualizar(context: Context, aoTerminar: (() -> Unit)? = null) =
        fonte.atualizar(context, aoTerminar)

    /** Retorna o desfecho real da tentativa de atualização. */
    internal fun atualizarComResultado(
        context: Context,
        aoConcluir: (ResultadoAtualizacaoCalendario) -> Unit
    ) = fonte.atualizarComResultado(context, aoConcluir)

    /** Valida e grava no cache. Lança exceção se o calendário for inválido ou a gravação falhar. */
    internal fun gravarCacheSeValido(context: Context, texto: String) {
        interpretar(texto) // lança exceção se o calendário for inválido
        if (!fonte.gravarCache(context, texto)) {
            throw java.io.IOException("Não foi possível gravar o cache da IndyCar")
        }
    }

    /** Gravação atômica; o parâmetro [escrever] permite simular falhas nos testes. */
    internal fun gravarAtomicamente(
        atomic: AtomicFile,
        texto: String,
        escrever: (FileOutputStream, ByteArray) -> Unit = { saida, bytes -> saida.write(bytes) }
    ) = fonte.gravarAtomicamente(atomic, texto, escrever)

    /** Converte os eventos para o formato usado pela tela inicial. */
    fun comoEtapas(
        eventos: List<IndyCarEvent>
    ): List<MainActivity.Etapa> {
        val lista = mutableListOf<MainActivity.Etapa>()

        for (evento in eventos) {
            try {
                val inicio = LocalDate.parse(evento.inicio, formatoData)
                val fim = LocalDate.parse(evento.fim, formatoData)

                if (fim.isBefore(inicio)) continue

                val pais =
                    if (evento.pais == "Emirados Árabes Unidos") {
                        "Abu Dhabi"
                    } else {
                        evento.pais
                    }

                lista.add(
                    MainActivity.Etapa(
                        categoria = "IndyCar",
                        pais = pais,
                        circuito = evento.circuito,
                        data = F1CalendarApi.formatarPeriodo(inicio, fim),
                        dataInicio = inicio.toString(),
                        dataFim = fim.toString(),
                        nomeEvento = evento.nome,
                        local = evento.local
                    )
                )
            } catch (e: Exception) {
                registrarDescarte("IndyCarCalendarJson.comoEtapas", e)
                // Ignora apenas a etapa que não puder ser convertida.
            }
        }

        return lista.sortedBy { it.dataInicio }
    }
    /**
     * Interpreta e valida o calendário inteiro.
     * Lança uma exceção se encontrar dados inválidos.
     */
    private fun interpretar(json: String): List<IndyCarEvent> {
        val raiz = JSONObject(json)

        require(raiz.optInt("temporada", 0) > 0) {
            "Temporada ausente ou inválida."
        }

        require(
            raiz.optString("categoria")
                .equals("IndyCar", ignoreCase = true)
        ) {
            "Categoria inválida."
        }

        val etapas = raiz.optJSONArray("etapas")
            ?: throw IllegalArgumentException("Lista de etapas ausente.")

        require(etapas.length() >= MINIMO_ETAPAS_VALIDAS) {
    "Calendário incompleto: apenas ${etapas.length()} etapas."
}
        val eventos = mutableListOf<IndyCarEvent>()
        val numerosEtapas = mutableSetOf<Int>()

        for (i in 0 until etapas.length()) {
            val etapaJson = etapas.getJSONObject(i)

            val numero = etapaJson.getInt("etapa")

            require(numero > 0) {
                "Número de etapa inválido."
            }

            require(numerosEtapas.add(numero)) {
                "Número de etapa duplicado: $numero."
            }

            val circuito = textoObrigatorio(etapaJson, "circuito")
            val nome = textoOpcional(etapaJson, "nome")
                .ifBlank { circuito }
            val local = textoOpcional(etapaJson, "local")
            val pais = textoObrigatorio(etapaJson, "pais")
            val inicioTexto = textoObrigatorio(etapaJson, "inicio")
            val fimTexto = textoObrigatorio(etapaJson, "fim")

            val inicio = analisarData(inicioTexto)
            val fim = analisarData(fimTexto)

            require(!fim.isBefore(inicio)) {
                "Data final anterior à inicial na etapa $numero."
            }

            val sessoesJson = etapaJson.optJSONArray("sessoes")
                ?: throw IllegalArgumentException(
                    "Sessões ausentes na etapa $numero."
                )

            require(sessoesJson.length() > 0) {
                "Etapa $numero sem sessões."
            }

            val sessoes = mutableListOf<IndyCarSession>()

            for (j in 0 until sessoesJson.length()) {
                val sessaoJson = sessoesJson.getJSONObject(j)

                val nomeSessao = textoObrigatorio(
                    sessaoJson,
                    "nome"
                )

                val dataSessaoTexto = textoObrigatorio(
                    sessaoJson,
                    "data"
                )

                val dataSessao = analisarData(dataSessaoTexto)

                require(
                    !dataSessao.isBefore(inicio) &&
                        !dataSessao.isAfter(fim)
                ) {
                    "Data de sessão fora do período da etapa $numero."
                }

                val horario = textoOpcional(
                    sessaoJson,
                    "horario"
                ).ifBlank { "A confirmar" }

                require(horarioValido(horario)) {
                    "Horário inválido na etapa $numero: $horario."
                }

                sessoes.add(
                    IndyCarSession(
                        nome = nomeSessao,
                        data = dataSessaoTexto,
                        horario = horario
                    )
                )
            }

            eventos.add(
                IndyCarEvent(
                    etapa = numero,
                    nome = nome,
                    circuito = circuito,
                    local = local,
                    pais = pais,
                    inicio = inicioTexto,
                    fim = fimTexto,
                    sessoes = sessoes
                )
            )
        }

        return eventos
    }

    private fun textoObrigatorio(
        objeto: JSONObject,
        campo: String
    ): String {
        val valor = objeto.optString(campo, "").trim()

        require(valor.isNotEmpty() && valor != "null") {
            "Campo obrigatório ausente ou vazio: $campo."
        }

        return valor
    }

    private fun textoOpcional(
        objeto: JSONObject,
        campo: String
    ): String {
        if (!objeto.has(campo) || objeto.isNull(campo)) {
            return ""
        }

        return objeto.optString(campo, "").trim()
    }

    private fun analisarData(texto: String): LocalDate {
        return LocalDate.parse(texto, formatoData)
    }

    private fun horarioValido(horario: String): Boolean {
        if (
            horario.equals("A confirmar", ignoreCase = true) ||
            horario.equals("TBA", ignoreCase = true)
        ) {
            return true
        }

        return Regex("""^(?:[01]\d|2[0-3]):[0-5]\d$""")
            .matches(horario)
    }
}