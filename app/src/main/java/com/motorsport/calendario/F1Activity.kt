package com.motorsport.calendario

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import org.json.JSONObject
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

class F1Activity : AppCompatActivity() {

    // Visual igual ao da tela inicial: a cor de destaque é a da categoria (ver DetalheEstilo).
    private val estilo by lazy { DetalheEstilo(this, "F1") }
    private val preto: Int get() = estilo.fundo
    private val verde: Int get() = estilo.corDeDestaque
    private val branco: Int get() = estilo.textoPrincipal
    private val cinza: Int get() = estilo.textoSuave
    private val fundoCorrida: Int get() = estilo.fundoCorrida

    // Apesar do nome, é o fuso atual do aparelho (os horários da F1 vêm em UTC).
    private val brasilia: ZoneId = ZoneId.systemDefault()
    private val idioma: Locale by lazy { Idioma.locale(this) }

    private lateinit var listaDetalhes: RecyclerView
    private val itensDetalhe = mutableListOf<DetalheListaAdapter.Item>()
    private val adapterDetalhes = DetalheListaAdapter()
    private var posicaoSessaoAvisada = RecyclerView.NO_POSITION

    data class Sessao(
        val nome: String,
        val data: LocalDate,
        val horario: ZonedDateTime?,
        val corrida: Boolean = false
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // O botão físico (ou o gesto) de voltar usa o mesmo slide do botão da tela.
        onBackPressedDispatcher.addCallback(
            this,
            object : androidx.activity.OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finish()
                    overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
                }
            }
        )

        montarTela()

        adicionarTexto(
            getString(R.string.f1_carregando),
            14f,
            verde,
            true
        )
        publicarDetalhes()

        ExecutoresDoApp.io.execute {
            try {
                val corrida = buscarCorridaSelecionada()
                val temporada = corrida?.optString("season", "")?.toIntOrNull()
                    ?: LocalDate.now(brasilia).year
                val corridas = runCatching {
                    carregarCorridasDaTemporada(temporada)
                }.getOrElse {
                    registrarFalha("F1Activity.carregarCalendarioParaSwipe", it)
                    JSONArray()
                }
                val listaCorridas = (0 until corridas.length()).map { corridas.getJSONObject(it) }

                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    try {
                        corridasDaTemporada = listaCorridas
                        if (corrida != null) {
                            mostrarEvento(corrida)
                        } else {
                            mostrarErro(
                                getString(R.string.f1_sem_proxima)
                            )
                        }
                    } catch (e: Exception) {
                        // Esta parte roda fora do try da thread: sem isto um dado
                        // inesperado fecharia o app em vez de mostrar o erro.
                        registrarFalha("F1Activity.mostrarEvento", e)
                        mostrarErro(getString(R.string.f1_erro_carregar))
                    }
                }
            } catch (e: Exception) {
                registrarFalha("F1Activity.onCreate", e)
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    mostrarErro(
                        getString(R.string.f1_erro_carregar)
                    )
                }
            }
        }
    }

    private fun montarTela() {
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(preto)
            setPadding(0, 0, 0, dp(20))
        }

        raiz.addView(
            estilo.cabecalho(getString(R.string.formula_1), getString(R.string.cd_voltar)) {
                finish()
                overridePendingTransition(
                    R.anim.slide_in_left,
                    R.anim.slide_out_right
                )
            },
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(14)
            }
        )

        listaDetalhes = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@F1Activity)
            adapter = adapterDetalhes
            setPadding(dp(18), dp(2), dp(18), dp(20))
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            itemAnimator = null
        }

        raiz.addView(
            listaDetalhes,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(raiz)
        aplicarInsetsDasBarras()

        // A janela e as barras do sistema seguem a cor do fundo, sem faixa mais escura.
        pintarBarrasDoSistema(
            preto,
            getColor(R.color.azul_marinho),
            getColor(R.color.azul_marinho)
        )
    }

    // false quando o usuário abriu uma corrida específica (não a próxima).
    private var corridaEhProxima = true
    private var corridasDaTemporada: List<JSONObject> = emptyList()

    /**
     * Usa a corrida escolhida pelo usuário (extra "RACE" ou
     * "CIRCUIT_ID_F1"). Sem escolha, ou se não achar, usa a próxima.
     */
    private fun buscarCorridaSelecionada(): JSONObject? {
        val corridaTexto = intent.getStringExtra("RACE")
        // O calendário envia a corrida em "RACE"; extraímos o circuito desse
        // objeto para localizar a versão detalhada salva, inclusive offline.
        val circuitId = intent.getStringExtra("CIRCUIT_ID_F1")
            ?.takeIf { it.isNotBlank() }
            ?: try {
                if (corridaTexto.isNullOrBlank()) {
                    null
                } else {
                    JSONObject(corridaTexto)
                        .optJSONObject("Circuit")
                        ?.optString("circuitId", "")
                        ?.takeIf { it.isNotBlank() }
                }
            } catch (e: Exception) {
                registrarFalha("F1Activity.buscarCorridaSelecionada", e)
                null
            }

        // A tela inicial pode enviar apenas um resumo da etapa, sem sessões.
        // Quando há circuito selecionado, prioriza o cache completo antes do resumo.
        if (!circuitId.isNullOrBlank()) {
            val jsonCache = F1CalendarApi.corridaJsonDoCache(this, circuitId)
            if (!jsonCache.isNullOrBlank()) {
                try {
                    val corridaCache = JSONObject(jsonCache)
                    val temSessoes = listOf(
                        "FirstPractice", "SecondPractice", "ThirdPractice",
                        "SprintQualifying", "SprintShootout", "Sprint", "Qualifying"
                    ).any { corridaCache.has(it) && corridaCache.optJSONObject(it) != null }

                    if (temSessoes || corridaTexto.isNullOrBlank()) {
                        corridaEhProxima = false
                        return corridaCache
                    }
                } catch (e: Exception) {
                    registrarFalha("F1Activity.buscarCorridaSelecionada", e)
                    // Cache inválido: tenta os outros caminhos.
                }
            }
        }

        // Usa o objeto recebido diretamente apenas se ele já tiver sessões,
        // ou se não houver um circuito para procurar uma versão mais completa.
        if (!corridaTexto.isNullOrBlank()) {
            try {
                val corridaRecebida = JSONObject(corridaTexto)
                val temSessoes = listOf(
                    "FirstPractice", "SecondPractice", "ThirdPractice",
                    "SprintQualifying", "SprintShootout", "Sprint", "Qualifying"
                ).any { corridaRecebida.has(it) && corridaRecebida.optJSONObject(it) != null }

                if (temSessoes || circuitId.isNullOrBlank()) {
                    corridaEhProxima = false
                    return corridaRecebida
                }
            } catch (e: Exception) {
                registrarFalha("F1Activity.buscarCorridaSelecionada", e)
                // Tenta a fonte online.
            }
        }

        if (!circuitId.isNullOrBlank()) {
            val selecionada = try {
                buscarCorridaPorCircuito(circuitId, corridaTexto)
            } catch (e: Exception) {
                registrarFalha("F1Activity.buscarCorridaSelecionada", e)
                null
            }

            if (selecionada != null) {
                corridaEhProxima = false
                return selecionada
            }

            // Uma etapa escolhida não pode ser substituída silenciosamente pela próxima corrida.
            corridaEhProxima = false
            return corridaTexto?.let {
                try {
                    JSONObject(it)
                } catch (e: Exception) {
                    registrarFalha("F1Activity.buscarCorridaSelecionada", e)
                    null
                }
            }
        }

        corridaEhProxima = true
        return buscarProximaCorrida()
    }

    private fun buscarCorridaPorCircuito(
        circuitId: String,
        corridaTexto: String?
    ): JSONObject? {
        val resumo = corridaTexto?.let {
            try {
                JSONObject(it)
            } catch (e: Exception) {
                registrarDescarte("F1Activity.buscarCorridaPorCircuito", e)
                null
            }
        }
        val temporada = resumo?.optString("season", "")?.toIntOrNull()
            ?: LocalDate.now(brasilia).year
        val races = carregarCorridasDaTemporada(temporada)
        return F1CalendarApi.encontrarCorridaCorrespondente(races, circuitId, resumo)
    }

    /** Prefere o cache detalhado da temporada pedida; usa a API básica só como reserva. */
    private fun carregarCorridasDaTemporada(temporada: Int): JSONArray {
        val arquivoCache = File(filesDir, "f1_races_cache.json")
        if (arquivoCache.isFile) {
            try {
                val tabela = JSONObject(arquivoCache.readText(Charsets.UTF_8))
                    .getJSONObject("MRData").getJSONObject("RaceTable")
                if (tabela.optString("season", "").toIntOrNull() == temporada) {
                    val corridas = tabela.getJSONArray("Races")
                    if (corridas.length() > 0) return corridas
                }
            } catch (e: Exception) {
                registrarDescarte("F1Activity.carregarCorridasDaTemporada.cache", e)
            }
        }

        val resposta = requisitarJson(
            "https://api.jolpi.ca/ergast/f1/$temporada/races/?limit=100"
        )
        val tabela = JSONObject(resposta).getJSONObject("MRData").getJSONObject("RaceTable")
        val temporadaResposta = tabela.optString("season", "").toIntOrNull()
        if (temporadaResposta != null && temporadaResposta != temporada) {
            throw java.io.IOException("A API retornou a temporada $temporadaResposta em vez de $temporada")
        }
        val corridas = tabela.getJSONArray("Races")
        if (corridas.length() == 0) {
            throw java.io.IOException("Calendário F1 $temporada vazio")
        }
        return corridas
    }

    private fun buscarProximaCorrida(): JSONObject? {
        val ano = LocalDate.now(brasilia).year
        val corridasAtuais = try { carregarCorridasDaTemporada(ano) } catch (e: Exception) {
            registrarFalha("F1Activity.buscarProximaCorrida.$ano", e)
            null
        }
        corridasAtuais?.let { encontrarProximaCorrida(it) }?.let { return it }

        // Depois da última corrida do ano, procura a etapa seguinte na temporada publicada.
        return try {
            encontrarProximaCorrida(carregarCorridasDaTemporada(ano + 1))
        } catch (e: Exception) {
            registrarFalha("F1Activity.buscarProximaCorrida.${ano + 1}", e)
            null
        }
    }

    private fun encontrarProximaCorrida(races: JSONArray): JSONObject? {
        val agora = Instant.now()
        val hoje = LocalDate.now(brasilia)
        var corridaSemHorarioHoje: JSONObject? = null

        for (i in 0 until races.length()) {
            val race = races.getJSONObject(i)
            val dataTexto = race.optString("date", "")
            val dataCorrida = try {
                LocalDate.parse(dataTexto)
            } catch (e: Exception) {
                registrarDescarte("F1Activity.encontrarProximaCorrida", e)
                continue
            }
            if (dataCorrida.isBefore(hoje)) continue
            val hora = race.optString("time", "")
            if (hora.isBlank()) {
                if (dataCorrida.isAfter(hoje)) return race
                if (dataCorrida == hoje && corridaSemHorarioHoje == null) corridaSemHorarioHoje = race
                continue
            }
            val instante = try {
                OffsetDateTime.parse("${dataTexto}T$hora").toInstant()
            } catch (e: Exception) {
                registrarDescarte("F1Activity.encontrarProximaCorrida", e)
                continue
            }
            if (instante.isAfter(agora)) return race
        }
        return corridaSemHorarioHoje
    }
    private fun requisitarJson(endereco: String): String {
        val conexao = URL(endereco).openConnection()
            as HttpURLConnection

        try {
            conexao.requestMethod = "GET"
            conexao.connectTimeout = 15000
            conexao.readTimeout = 15000

            conexao.setRequestProperty(
                "User-Agent",
                "CalendarioMotorsport/1.1"
            )

            conexao.setRequestProperty(
                "Accept",
                "application/json"
            )

            val codigo = conexao.responseCode

            val fluxo = if (codigo in 200..299) {
                conexao.inputStream
            } else {
                conexao.errorStream
            }

            val resposta = fluxo?.bufferedReader()?.use {
                it.readText()
            } ?: ""

            if (codigo !in 200..299) {
                throw Exception("Erro HTTP $codigo")
            }

            return resposta
        } finally {
            conexao.disconnect()
        }
    }

    private fun mostrarEvento(race: JSONObject) {
        limparDetalhes()
        val rodadaAtual = race.optString("round", "").toIntOrNull()
        if (rodadaAtual != null) {
            SwipeEtapas.anexar(
                listaDetalhes,
                corridasDaTemporada.mapNotNull { it.optString("round", "").toIntOrNull() },
                rodadaAtual
            ) { proximaRodada, avancando ->
                val proximaCorrida = corridasDaTemporada.firstOrNull {
                    it.optString("round", "").toIntOrNull() == proximaRodada
                }
                val circuitIdProximo = proximaCorrida
                    ?.optJSONObject("Circuit")?.optString("circuitId", "")
                if (!circuitIdProximo.isNullOrBlank()) {
                    val destino = android.content.Intent(this, F1Activity::class.java)
                        .putExtra("CIRCUIT_ID_F1", circuitIdProximo)
                        .putExtra("RACE", proximaCorrida.toString())
                    NavegacaoInterna.substituir(this, destino, avancando)
                }
            }
        }

        // O nome que a própria fonte dá à corrida, igual ao da tela inicial; só se ela não trouxer
        // nome é que vale a tabela do app.
        val nomeDaFonte = race.optString("raceName", "").trim()
            .takeIf { it.isNotBlank() && it != "Grande Prêmio" }

        val nomeGP = nomeDaFonte ?: Idioma.evento(
            this,
            NomesDeEventos.nome(
                "F1",
                race.optJSONObject("Circuit")?.optJSONObject("Location")
                    ?.optString("locality", "").orEmpty(),
                race.optJSONObject("Circuit")?.optString("circuitId", "").orEmpty(),
                race.optJSONObject("Circuit")?.optJSONObject("Location")
                    ?.optString("country", "").orEmpty()
            ) ?: obterTituloGrandPrix(
                race.optString("raceName", getString(R.string.grande_premio_nome))
            )
        )

        val circuito = race.optJSONObject("Circuit")
        val nomeCircuito =
            circuito?.optString("circuitName", "") ?: ""

        val localizacao = circuito?.optJSONObject("Location")
        val cidade = localizacao?.optString("locality", "") ?: ""
        val pais = localizacao?.optString("country", "") ?: ""

        val dataCorrida = try {
            Fuso.dataDaF1(race.optString("date", ""), race.optString("time", ""))
                ?: throw IllegalArgumentException("data da corrida inválida")
        } catch (e: Exception) {
            registrarDescarte("F1Activity.mostrarEvento", e)
            LocalDate.now(brasilia)
        }

        val (intervalo, inicioFimDeSemana, fimFimDeSemana) =
            intervaloDoFimDeSemana(race, dataCorrida)

        adicionarView(estilo.heroi(
                eyebrow = if (corridaEhProxima) getString(R.string.etapa_proxima) else getString(R.string.etapa),
                nome = nomeGP,
                circuito = nomeCircuito,
                bandeiraRes = obterRecursoBandeira(pais),
                local = listOf(cidade, pais)
                    .filter { it.isNotBlank() }
                    .joinToString(", "),
                periodo = intervalo,
                contador = estilo.contador(inicioFimDeSemana, fimFimDeSemana)
            ), margemInferiorDp = 18)

        adicionarTexto(
            getString(R.string.programacao),
            15f,
            verde,
            true
        ).apply {
            letterSpacing = 0.1f
            setPadding(0, dp(3), 0, dp(12))
        }

        val sessoes = obterSessoes(race)

        if (sessoes.isEmpty()) {
            adicionarTexto(
                getString(R.string.horarios_indisponiveis),
                14f,
                cinza,
                false
            )
            publicarDetalhes()
            return
        }

        val acoes = mutableListOf<() -> Unit>()
        val grupos = sessoes.groupBy { it.data }.toSortedMap()

        for ((data, sessoesDoDia) in grupos) {
            acoes += { adicionarGrupoDia(data) }
            for (sessao in sessoesDoDia.sortedBy { it.horario?.toInstant() ?: Instant.MAX }) {
                acoes += { adicionarSessao(sessao) }
            }
        }
        acoes.forEach { it() }
        publicarDetalhes()
    }

    private fun obterTituloGrandPrix(nome: String): String {
        val titulo = nome.trim()

        if (titulo.isBlank()) {
            return getString(R.string.grande_premio_titulo)
        }

        return if (titulo.endsWith("Grand Prix", ignoreCase = true)) {
            titulo
        } else {
            "$titulo Grand Prix"
        }
    }

    /** Período do fim de semana (do 1º treino à corrida), mais a primeira e a última data. */
    private fun intervaloDoFimDeSemana(
        race: JSONObject,
        dataCorrida: LocalDate
    ): Triple<String, LocalDate, LocalDate> {
        val campos = listOf(
            "FirstPractice",
            "SecondPractice",
            "ThirdPractice",
            "SprintQualifying",
            "SprintShootout",
            "Sprint",
            "Qualifying"
        )

        val datas = mutableListOf<LocalDate>()

        for (campo in campos) {
            val sessao = race.optJSONObject(campo) ?: continue
            val dataTexto = sessao.optString("date", "")

            try {
                datas.add(
                    Fuso.dataDaF1(dataTexto, sessao.optString("time", ""))
                        ?: throw IllegalArgumentException("data da sessão inválida")
                )
            } catch (e: Exception) {
                registrarDescarte("F1Activity.adicionarFimDeSemana", e)
                // Ignora datas ausentes ou inválidas.
            }
        }

        datas.add(dataCorrida)

        val inicio = datas.minOrNull() ?: dataCorrida
        val fim = dataCorrida

        val formatoDia = DateTimeFormatter.ofPattern(
            "dd",
            idioma
        )

        val formatoMes = DateTimeFormatter.ofPattern(
            "MMM",
            idioma
        )

        val formatoMesCompleto = DateTimeFormatter.ofPattern(
            "MMMM",
            idioma
        )

        val intervalo = when {
            inicio.year != fim.year -> {
                "${inicio.format(DateTimeFormatter.ofPattern("dd MMM yyyy", idioma))} – " +
                    fim.format(
                        DateTimeFormatter.ofPattern("dd MMM yyyy", idioma)
                    )
            }

            inicio.month != fim.month -> {
                "${inicio.format(formatoDia)} " +
                    "${inicio.format(formatoMes)} – " +
                    "${fim.format(DateTimeFormatter.ofPattern("dd MMM", idioma))}"
            }

            else -> {
                "${inicio.format(formatoDia)} – " +
                    "${fim.format(formatoDia)} " +
                    fim.format(formatoMesCompleto)
            }
        }.uppercase(idioma)

        return Triple(intervalo, inicio, fim)
    }

    private fun obterSessoes(race: JSONObject): List<Sessao> {
        val resultado = mutableListOf<Sessao>()

        val campos = listOf(
            "FirstPractice" to getString(R.string.sessao_treino_livre_1),
            "SecondPractice" to getString(R.string.sessao_treino_livre_2),
            "ThirdPractice" to getString(R.string.sessao_treino_livre_3),
            "SprintQualifying" to getString(R.string.sessao_classificacao_sprint),
            "SprintShootout" to getString(R.string.sessao_classificacao_sprint),
            "Sprint" to getString(R.string.sessao_corrida_sprint),
            "Qualifying" to getString(R.string.sessao_classificacao)
        )

        val nomesAdicionados = mutableSetOf<String>()

        for ((campo, nome) in campos) {
            if (!race.has(campo)) continue

            val sessao = race.optJSONObject(campo) ?: continue
            val dataTexto = sessao.optString("date", "")

            val data = try {
                LocalDate.parse(dataTexto)
            } catch (e: Exception) {
                registrarDescarte("F1Activity.obterSessoes", e)
                continue
            }

            if (nome in nomesAdicionados) continue

            val horaTexto = sessao.optString("time", "")
            val horario = converterHorario(dataTexto, horaTexto)

            resultado.add(
                Sessao(
                    nome = nome,
                    data = horario?.toLocalDate() ?: data,
                    horario = horario
                )
            )

            nomesAdicionados.add(nome)
        }

        val dataCorridaTexto = race.optString("date", "")
        val horaCorridaTexto = race.optString("time", "")

        val dataCorrida = try {
            LocalDate.parse(dataCorridaTexto)
        } catch (e: Exception) {
            registrarDescarte("F1Activity.obterSessoes", e)
            null
        }

        if (dataCorrida != null) {
            val horarioCorrida = converterHorario(
                dataCorridaTexto,
                horaCorridaTexto
            )

            resultado.add(
                Sessao(
                    nome = getString(R.string.sessao_corrida),
                    data = horarioCorrida?.toLocalDate() ?: dataCorrida,
                    horario = horarioCorrida,
                    corrida = true
                )
            )
        }

        return resultado
    }

    private fun converterHorario(
        dataTexto: String,
        horaTexto: String
    ): ZonedDateTime? {
        val horario = Fuso.horarioDaF1(dataTexto, horaTexto, brasilia)
        if (horario == null && dataTexto.isNotBlank() && horaTexto.isNotBlank()) {
            registrarDescarte("F1Activity.converterHorario", IllegalArgumentException("horário da F1 inválido"))
        }
        return horario
    }


    private fun adicionarGrupoDia(data: LocalDate) {
        val titulo = data.format(
            DateTimeFormatter.ofPattern(getString(R.string.formato_dia_semana), idioma)
        ).uppercase(idioma)
        adicionarItem(margemSuperiorDp = 7, margemInferiorDp = 9) { estilo.criarGrupoDia(titulo) }
    }
    private fun adicionarSessao(sessao: Sessao) {
        val horario = sessao.horario?.let { Hora.deZonedDateTime(this, it) }
            ?: getString(R.string.a_confirmar)
        val selecionada = SelecaoDeSessaoAvisada.corresponde(
            this,
            sessao.nome,
            sessao.horario,
            intent.getStringExtra(AgendadorDeAvisos.EXTRA_NOME).orEmpty(),
            intent.getLongExtra(AgendadorDeAvisos.EXTRA_INICIO_MS, 0L)
        )
        val posicao = itensDetalhe.size
        adicionarItem(margemInferiorDp = 6) {
            estilo.criarSessao(sessao.nome, horario, sessao.corrida, selecionadaAviso = selecionada)
        }
        if (selecionada) posicaoSessaoAvisada = posicao
    }
    private fun adicionarTexto(
        texto: String,
        tamanho: Float,
        cor: Int,
        negrito: Boolean
    ): TextView {
        val view = TextView(this).apply {
            text = texto
            textSize = tamanho
            setTextColor(cor)

            if (negrito) {
                typeface = Typeface.create(
                    "sans-serif",
                    Typeface.BOLD
                )
            }
        }

        adicionarView(view)

        return view
    }

    private fun mostrarErro(mensagem: String) {
        limparDetalhes()

        adicionarTexto(
            getString(R.string.f1_nao_foi_possivel),
            17f,
            verde,
            true
        )

        adicionarTexto(
            mensagem,
            14f,
            branco,
            false
        ).setPadding(0, dp(10), 0, dp(15))

        val tentarNovamente = TextView(this).apply {
            text = getString(R.string.f1_tentar_novamente)
            textSize = 13f
            setTextColor(verde)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(12), 0, dp(12))

            setOnClickListener {
                limparDetalhes()

                adicionarTexto(
                    getString(R.string.f1_carregando),
                    14f,
                    verde,
                    true
                )
                publicarDetalhes()

                ExecutoresDoApp.io.execute {
                    try {
                        val corrida = buscarCorridaSelecionada()

                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            try {
                                if (corrida != null) {
                                    mostrarEvento(corrida)
                                } else {
                                    mostrarErro(
                                        getString(R.string.f1_sem_proxima)
                                    )
                                }
                            } catch (e: Exception) {
                                registrarFalha("F1Activity.mostrarEvento", e)
                                mostrarErro(getString(R.string.f1_falha_conexao))
                            }
                        }
                    } catch (e: Exception) {
                        registrarFalha("F1Activity.mostrarErro", e)
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            mostrarErro(
                                getString(R.string.f1_falha_conexao)
                            )
                        }
                    }
                }
            }
        }

        adicionarView(tentarNovamente)
        publicarDetalhes()
    }

    private fun obterRecursoBandeira(pais: String): Int = Bandeiras.recurso(this, pais)

    private fun limparDetalhes() {
        itensDetalhe.clear()
        posicaoSessaoAvisada = RecyclerView.NO_POSITION
        adapterDetalhes.substituir(emptyList())
    }

    private fun adicionarItem(
        margemSuperiorDp: Int = 0,
        margemInferiorDp: Int = 0,
        criar: (android.content.Context) -> View
    ) {
        itensDetalhe += DetalheListaAdapter.Item(criar, margemSuperiorDp, margemInferiorDp)
    }

    private fun adicionarView(
        view: View,
        margemSuperiorDp: Int = 0,
        margemInferiorDp: Int = 0
    ) {
        adicionarItem(margemSuperiorDp, margemInferiorDp) { view }
    }

    private fun publicarDetalhes() {
        adapterDetalhes.substituir(itensDetalhe)
        if (posicaoSessaoAvisada != RecyclerView.NO_POSITION) {
            listaDetalhes.post { listaDetalhes.smoothScrollToPosition(posicaoSessaoAvisada) }
        }
    }

    private fun dp(valor: Int): Int {
        return (
            valor * resources.displayMetrics.density
        ).toInt()
    }
}