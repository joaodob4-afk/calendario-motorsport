package com.motorsport.calendario

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

class FormulaEActivity : AppCompatActivity() {

    // Visual igual ao da tela inicial: a cor de destaque é a da categoria (ver DetalheEstilo).
    private val estilo by lazy { DetalheEstilo(this, "Formula E") }
    private val preto: Int get() = estilo.fundo
    private val verde: Int get() = estilo.corDeDestaque
    private val branco: Int get() = estilo.textoPrincipal
    private val cinza: Int get() = estilo.textoSuave
    private val fundoCorrida: Int get() = estilo.fundoCorrida

    private val idioma: Locale by lazy { Idioma.locale(this) }
    private val formatoData = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    private lateinit var listaDetalhes: RecyclerView
    private val itensDetalhe = mutableListOf<DetalheListaAdapter.Item>()
    private val adapterDetalhes = DetalheListaAdapter()
    private var posicaoSessaoAvisada = RecyclerView.NO_POSITION
    private val executorCarregamento = Executors.newSingleThreadExecutor()
    private val handlerPrincipal = Handler(Looper.getMainLooper())
    private val geracaoCarregamento = AtomicInteger(0)

    data class Sessao(
        val nome: String,
        val data: LocalDate,
        val horario: String?,
        val corrida: Boolean,
        val nomeOriginal: String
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

        // Exibe o cache/asset imediatamente e redesenha quando o download terminar.
        GerenciadorAtualizacaoCalendarios.atualizar(this, CategoriaId.FORMULA_E) { resultado ->
            if (resultado == ResultadoAtualizacaoCalendario.ATUALIZADO &&
                !isFinishing && !isDestroyed
            ) {
                carregarEvento()
            }
        }

        carregarEvento()
    }

    private fun montarTela() {
        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(preto)
            setPadding(0, 0, 0, dp(20))
        }

        raiz.addView(
            estilo.cabecalho(getString(R.string.formula_e), getString(R.string.cd_voltar)) {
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
            layoutManager = LinearLayoutManager(this@FormulaEActivity)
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

    private fun lerData(texto: String): LocalDate? {
        return try {
            LocalDate.parse(texto, formatoData)
        } catch (e: Exception) {
            registrarDescarte("FormulaEActivity.lerData", e)
            null
        }
    }

    /** Lê e interpreta o calendário fora da thread principal. */
    private fun carregarEvento() {
        if (isFinishing || isDestroyed) return
        val geracao = geracaoCarregamento.incrementAndGet()
        executorCarregamento.execute {
            val resultado = runCatching { FormulaECalendarJson.carregar(this) }
            handlerPrincipal.post {
                if (geracao != geracaoCarregamento.get() || isFinishing || isDestroyed) return@post
                val eventos = resultado.getOrElse {
                    registrarFalha("FormulaEActivity.carregarEvento", it)
                    emptyList()
                }
                mostrarEventoCarregado(eventos)
            }
        }
    }

    private fun mostrarEventoCarregado(eventos: List<FormulaEEvent>) {
        if (isFinishing || isDestroyed) return
        limparDetalhes()
        if (eventos.isEmpty()) {
            mostrarErro(getString(R.string.calendario_nao_carregado, getString(R.string.nome_formula_e)))
            return
        }
        val hoje = LocalDate.now()
        val proximo = eventos.firstOrNull {
            val fim = lerData(it.fim)
            fim != null && !fim.isBefore(hoje)
        }
        val etapaEscolhida = intent.getIntExtra("ETAPA", -1)
        val evento = eventos.find { it.etapa == etapaEscolhida } ?: proximo
        if (evento == null) {
            mostrarErro(getString(R.string.temporada_terminou, getString(R.string.nome_formula_e)))
            return
        }
        SwipeEtapas.anexar(listaDetalhes, eventos.map { it.etapa }, evento.etapa) { proxima, avancando ->
            NavegacaoInterna.substituir(
                this,
                android.content.Intent(this, FormulaEActivity::class.java).putExtra("ETAPA", proxima),
                avancando
            )
        }
        mostrarEvento(evento, evento == proximo)
    }

    override fun onDestroy() {
        geracaoCarregamento.incrementAndGet()
        executorCarregamento.shutdownNow()
        super.onDestroy()
    }

    private fun mostrarEvento(
        evento: FormulaEEvent,
        ehProxima: Boolean
    ) {
        limparDetalhes()

        adicionarView(estilo.heroi(
                eyebrow = if (ehProxima) getString(R.string.etapa_proxima) else getString(R.string.etapa),
                nome = Idioma.evento(
                    this,
                    NomesDeEventos.nome("Formula E", evento.circuito)
                        ?: "${Idioma.lugar(this, evento.circuito)} E-Prix"
                ),
                circuito = evento.nomeCircuito.ifBlank {
                    if (evento.sessoes.size <= 1) getString(R.string.fe_formato_unico) else ""
                },
                bandeiraRes = obterRecursoBandeira(evento.pais),
                local = "${Idioma.lugar(this, evento.circuito)}, ${Idioma.lugar(this, evento.pais)}",
                periodo = textoDoIntervalo(evento),
                contador = estilo.contador(lerData(evento.inicio), lerData(evento.fim))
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

        val sessoes = obterSessoes(evento)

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
            for (sessao in sessoesDoDia.sortedBy { it.horario ?: "99:99" }) {
                acoes += { adicionarSessao(sessao) }
            }
        }
        acoes.forEach { it() }
        publicarDetalhes()

    }

    private fun textoDoIntervalo(evento: FormulaEEvent): String {
        val inicio = lerData(evento.inicio)
        val fim = lerData(evento.fim)

        if (inicio == null || fim == null) return ""

        if (Idioma.ingles(this)) {
            return Formatacao.periodoEmIngles(inicio, fim).orEmpty().uppercase(idioma)
        }

        val formatoDia = DateTimeFormatter.ofPattern("dd", idioma)
        val formatoMes = DateTimeFormatter.ofPattern("MMM", idioma)
        val formatoMesCompleto = DateTimeFormatter.ofPattern("MMMM", idioma)

        return when {
            inicio == fim ->
                fim.format(
                    DateTimeFormatter.ofPattern("dd MMMM yyyy", idioma)
                )

            inicio.year != fim.year ->
                "${inicio.format(DateTimeFormatter.ofPattern("dd MMM yyyy", idioma))} – " +
                    fim.format(DateTimeFormatter.ofPattern("dd MMM yyyy", idioma))

            inicio.month != fim.month ->
                "${inicio.format(formatoDia)} ${inicio.format(formatoMes)} – " +
                    fim.format(DateTimeFormatter.ofPattern("dd MMM", idioma))

            else ->
                "${inicio.format(formatoDia)} – ${fim.format(formatoDia)} " +
                    fim.format(formatoMesCompleto)
        }.uppercase(idioma)
    }

    private fun obterSessoes(evento: FormulaEEvent): List<Sessao> {
        val horaValida = Regex("^\\d{1,2}:\\d{2}$")
        val resultado = mutableListOf<Sessao>()

        for (sessao in evento.sessoes.map { it.noFusoDoAparelho() }) {
            val data = lerData(sessao.data) ?: continue

            val horario = sessao.horario.trim().takeIf {
                horaValida.matches(it)
            }

            resultado.add(
                Sessao(
                    nome = Idioma.sessao(this, sessao.nome).uppercase(idioma),
                    data = data,
                    horario = horario,
                    corrida = FormulaECalendarJson.ehCorrida(sessao.nome),
                    nomeOriginal = sessao.nome
                )
            )
        }

        return resultado
    }


    private fun adicionarGrupoDia(data: LocalDate) {
        val titulo = data.format(
            DateTimeFormatter.ofPattern(getString(R.string.formato_dia_semana), idioma)
        ).uppercase(idioma)
        adicionarItem(margemSuperiorDp = 7, margemInferiorDp = 9) { estilo.criarGrupoDia(titulo) }
    }
    private fun adicionarSessao(sessao: Sessao) {
        val horario = sessao.horario?.let { Hora.deTexto(this, it) }
            ?: getString(R.string.a_confirmar)
        val selecionada = SelecaoDeSessaoAvisada.corresponde(
            this,
            sessao.nomeOriginal,
            sessao.data.format(formatoData),
            sessao.horario.orEmpty(),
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
                carregarEvento()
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